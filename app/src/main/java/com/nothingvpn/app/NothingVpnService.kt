package com.nothingvpn.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import io.github.romanvht.byedpi.core.ByeDpiProxy
import io.github.romanvht.byedpi.core.TProxyService
import kotlinx.coroutines.*
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

class NothingVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.nothingvpn.app.CONNECT"
        const val ACTION_DISCONNECT = "com.nothingvpn.app.DISCONNECT"
        const val EXTRA_MODE = "mode"
        const val EXTRA_DNS_HOST = "dns_host"
        const val EXTRA_DNS_NAME = "dns_name"

        const val MODE_DNS = "dns"
        const val MODE_BYEDPI = "byedpi"

        const val VPN_ADDRESS = "10.0.0.2"
        const val VPN_DNS = "10.0.0.1"
        const val DNS_UPSTREAM = "109.73.193.146"
        const val DNS_NAME = "dns.comss.one"

        private const val CHANNEL_ID = "nothing_vpn"
        private const val NOTIF_ID = 1

        val running = AtomicBoolean(false)
        val activeMode = AtomicReference(MODE_DNS)
        val connectedSince = AtomicLong(0L)
        val activeDnsName = AtomicReference(DNS_NAME)
        val lastError = AtomicReference<String?>(null)
        val bytesIn = AtomicLong(0L)
        val bytesOut = AtomicLong(0L)
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var job: Job? = null
    private var proxyThread: Thread? = null
    private var tunnelThread: Thread? = null
    private var byeDpiProxy: ByeDpiProxy? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                stopVpnAsync()
                return START_NOT_STICKY
            }
            else -> {
                val mode = intent?.getStringExtra(EXTRA_MODE) ?: MODE_DNS
                val dnsHost = intent?.getStringExtra(EXTRA_DNS_HOST) ?: DNS_UPSTREAM
                val dnsName = intent?.getStringExtra(EXTRA_DNS_NAME) ?: DNS_NAME
                createChannel()
                startForegroundCompat(buildNotification("Подключение...", true, mode))
                lastError.set(null)
                // All native/VPN work goes off the main thread to avoid ANR/crash
                Thread({
                    try {
                        startVpn(mode, dnsHost, dnsName)
                    } catch (t: Throwable) {
                        lastError.set(t.message ?: "Ошибка подключения")
                        running.set(false)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }, "NothingVPN-Start").apply { isDaemon = true; start() }
                return START_STICKY
            }
        }
    }

    private fun startVpn(mode: String, dnsHost: String, dnsName: String) {
        if (running.get()) stopVpn(cleanStateOnly = true)
        val ok = if (mode == MODE_BYEDPI) {
            startByeDpi(dnsHost)
        } else {
            startDnsTunnel(dnsHost, dnsName)
        }
        if (ok) {
            startForegroundCompat(buildNotification(dnsName, true, mode))
        } else {
            lastError.set("Не удалось запустить туннель")
            running.set(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopVpnAsync() {
        Thread({ stopVpn() }, "NothingVPN-Stop").apply { isDaemon = true; start() }
    }

    private fun startDnsTunnel(dnsHost: String, dnsName: String): Boolean {
        val builder = Builder()
            .setSession("Nothing VPN")
            .addAddress(VPN_ADDRESS, 24)
            .addDnsServer(VPN_DNS)
            .addRoute(VPN_DNS, 32)
            .setBlocking(true)
            .setMtu(1500)

        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {
        }

        val fd = try { builder.establish() } catch (_: Exception) { null } ?: return false

        vpnInterface = fd
        activeMode.set(MODE_DNS)
        running.set(true)
        connectedSince.set(System.currentTimeMillis())
        activeDnsName.set(dnsName)
        bytesIn.set(0)
        bytesOut.set(0)

        job = scope.launch { runTunnel(fd, dnsHost) }
        return true
    }

    private fun startByeDpi(dnsHost: String): Boolean {
        val proxy = try {
            ByeDpiProxy()
        } catch (t: Throwable) {
            lastError.set("Нативные библиотеки недоступны: ${t.message}")
            return false
        }
        byeDpiProxy = proxy
        proxyThread = Thread({
            try {
                proxy.startProxy(ByeDpiStrategy.proxyArgs)
            } catch (_: Throwable) {
            }
        }, "NothingVPN-ByeDPI").apply { start() }

        // Wait for local SOCKS5 proxy to become ready
        val ready = awaitProxy()
        if (!ready) {
            try { proxy.stopProxy() } catch (_: Throwable) {}
            return false
        }

        val builder = Builder()
            .setSession("Nothing VPN")
            .addAddress("10.10.10.10", 32)
            .addRoute("0.0.0.0", 0)
            .addDnsServer(dnsHost)
            .setMtu(8500)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setMetered(false) }

        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {
        }

        val fd = try { builder.establish() } catch (_: Exception) { null }
        if (fd == null) {
            try { proxy.stopProxy() } catch (_: Throwable) {}
            return false
        }
        vpnInterface = fd

        tunnelThread = Thread({
            try {
                TProxyService.startTunnel(ByeDpiStrategy.TUNNEL_CONFIG.trimIndent(), fd.fd)
            } catch (_: Throwable) {
            }
        }, "NothingVPN-HEV").apply { start() }

        activeMode.set(MODE_BYEDPI)
        running.set(true)
        connectedSince.set(System.currentTimeMillis())
        activeDnsName.set(DNS_NAME)
        bytesIn.set(0)
        bytesOut.set(0)
        return true
    }

    private fun awaitProxy(timeoutMs: Long = 10_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val ok = try {
                Socket().use { socket ->
                    socket.connect(
                        InetSocketAddress(ByeDpiStrategy.PROXY_HOST, ByeDpiStrategy.PROXY_PORT),
                        250
                    )
                    socket.soTimeout = 250
                    socket.getOutputStream().write(byteArrayOf(5, 1, 0))
                    val input = socket.getInputStream()
                    input.read() == 5 && input.read() == 0
                }
            } catch (_: Exception) {
                false
            }
            if (ok) return true
            Thread.sleep(50)
        }
        return false
    }

    private suspend fun runTunnel(fd: ParcelFileDescriptor, upstreamDns: String) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buffer = ByteArray(32767)
        val upstream = InetAddress.getByName(upstreamDns)

        try {
            while (running.get()) {
                val length = withContext(Dispatchers.IO) { input.read(buffer) }
                if (length <= 0) {
                    delay(10)
                    continue
                }
                val packet = buffer.copyOf(length)
                bytesOut.addAndGet(length.toLong())
                handlePacket(packet, upstream, output)
            }
        } catch (_: Exception) {
        } finally {
            try { input.close() } catch (_: Exception) {}
            try { output.close() } catch (_: Exception) {}
        }
    }

    private fun handlePacket(packet: ByteArray, upstream: InetAddress, output: FileOutputStream) {
        try {
            if (packet.size < 20) return
            val version = (packet[0].toInt() shr 4) and 0xF
            if (version != 4) return

            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (packet.size < ihl + 8) return
            val protocol = packet[9].toInt() and 0xFF
            if (protocol != 17) return

            val srcIp = packet.copyOfRange(12, 16)
            val dstIp = packet.copyOfRange(16, 20)

            val udpStart = ihl
            val srcPort = readU16(packet, udpStart)
            val dstPort = readU16(packet, udpStart + 2)
            val udpLen = readU16(packet, udpStart + 4)
            if (dstPort != 53) return
            val payloadStart = udpStart + 8
            val payloadEnd = minOf(packet.size, udpStart + udpLen)
            if (payloadEnd <= payloadStart) return
            val dnsPayload = packet.copyOfRange(payloadStart, payloadEnd)

            val response = forwardDns(dnsPayload, upstream) ?: return

            val responsePacket = buildUdpResponse(
                srcIp = dstIp,
                dstIp = srcIp,
                srcPort = 53,
                dstPort = srcPort,
                payload = response
            )
            synchronized(output) {
                output.write(responsePacket)
                output.flush()
            }
            bytesIn.addAndGet(responsePacket.size.toLong())
        } catch (_: Exception) {
        }
    }

    private fun forwardDns(payload: ByteArray, upstream: InetAddress): ByteArray? {
        return try {
            val socket = DatagramSocket()
            protect(socket)
            socket.soTimeout = 3000
            val req = DatagramPacket(payload, payload.size, upstream, 53)
            socket.send(req)
            val buf = ByteArray(4096)
            val resp = DatagramPacket(buf, buf.size)
            socket.receive(resp)
            socket.close()
            buf.copyOf(resp.length)
        } catch (_: Exception) {
            null
        }
    }

    private fun buildUdpResponse(
        srcIp: ByteArray,
        dstIp: ByteArray,
        srcPort: Int,
        dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val ihl = 20
        val udpLen = 8 + payload.size
        val totalLen = ihl + udpLen
        val buf = ByteBuffer.allocate(totalLen)

        buf.put(0x45.toByte())
        buf.put(0x00.toByte())
        buf.putShort(totalLen.toShort())
        buf.putShort(0)
        buf.putShort(0x4000.toShort())
        buf.put(64.toByte())
        buf.put(17.toByte())
        buf.putShort(0)
        buf.put(srcIp)
        buf.put(dstIp)

        val ipChecksum = checksum(buf.array(), 0, ihl)
        buf.putShort(10, ipChecksum.toShort())

        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort(udpLen.toShort())
        buf.putShort(0)

        buf.put(payload)

        val udpChecksum = udpChecksum(buf.array(), ihl, udpLen, srcIp, dstIp)
        buf.putShort(ihl + 6, udpChecksum.toShort())

        return buf.array()
    }

    private fun checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        while (i < offset + length - 1) {
            sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < offset + length) {
            sum += (data[i].toInt() and 0xFF) shl 8
        }
        while ((sum shr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        return (sum.inv() and 0xFFFF).toInt()
    }

    private fun udpChecksum(packet: ByteArray, udpOffset: Int, udpLen: Int, srcIp: ByteArray, dstIp: ByteArray): Int {
        var sum = 0L
        for (i in 0..3 step 2) {
            sum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
        }
        for (i in 0..3 step 2) {
            sum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
        }
        sum += 17
        sum += udpLen.toLong()

        var i = udpOffset
        val end = udpOffset + udpLen
        while (i < end - 1) {
            sum += ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) {
            sum += (packet[i].toInt() and 0xFF) shl 8
        }
        while ((sum shr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }
        val res = (sum.inv() and 0xFFFF).toInt()
        return if (res == 0) 0xFFFF else res
    }

    private fun readU16(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(CHANNEL_ID, "Nothing VPN", NotificationManager.IMPORTANCE_LOW)
            channel.description = "VPN connection status"
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(dnsName: String, connected: Boolean, mode: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectIntent = Intent(this, NothingVpnService::class.java).apply { action = ACTION_DISCONNECT }
        val pendingDisconnect = PendingIntent.getService(
            this, 1, disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val label = if (mode == MODE_BYEDPI) "Для YouTube" else "DNS • $dnsName"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Nothing VPN")
            .setContentText(if (connected) "Protected • $label" else "Disconnected")
            .setContentIntent(pendingOpen)
            .setOngoing(connected)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setColor(0xFFD71921.toInt())

        if (connected) {
            builder.addAction(0, "Disconnect", pendingDisconnect)
        }
        return builder.build()
    }

    private fun stopVpn(cleanStateOnly: Boolean = false) {
        running.set(false)
        job?.cancel()
        job = null
        if (byeDpiProxy != null || tunnelThread != null) {
            try { TProxyService.stopTunnel() } catch (_: Throwable) {}
            try { byeDpiProxy?.stopProxy() } catch (_: Throwable) {}
        }
        try { tunnelThread?.join(2000) } catch (_: Throwable) {}
        try { proxyThread?.join(2000) } catch (_: Throwable) {}
        tunnelThread = null
        proxyThread = null
        byeDpiProxy = null
        try { vpnInterface?.close() } catch (_: Exception) {}
        vpnInterface = null
        connectedSince.set(0L)
        bytesIn.set(0)
        bytesOut.set(0)
        if (!cleanStateOnly) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        stopVpnAsync()
        scope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopVpnAsync()
        super.onRevoke()
    }
}
