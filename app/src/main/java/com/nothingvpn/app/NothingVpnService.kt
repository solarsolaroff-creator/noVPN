package com.nothingvpn.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class NothingVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.nothingvpn.app.CONNECT"
        const val ACTION_DISCONNECT = "com.nothingvpn.app.DISCONNECT"
        const val EXTRA_DNS_HOST = "dns_host"
        const val EXTRA_DNS_NAME = "dns_name"

        const val VPN_ADDRESS = "10.0.0.2"
        const val VPN_DNS = "10.0.0.1"
        const val VPN_ROUTE = "0.0.0.0"

        private const val CHANNEL_ID = "nothing_vpn"
        private const val NOTIF_ID = 1

        val running = AtomicBoolean(false)
        val connectedSince = AtomicLong(0L)
        val activeDnsName = java.util.concurrent.atomic.AtomicReference("dns.comss.one")
        val bytesIn = AtomicLong(0L)
        val bytesOut = AtomicLong(0L)
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private var job: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                stopVpn()
                return START_NOT_STICKY
            }
            else -> {
                val dnsHost = intent?.getStringExtra(EXTRA_DNS_HOST) ?: "109.73.193.146"
                val dnsName = intent?.getStringExtra(EXTRA_DNS_NAME) ?: "dns.comss.one"
                startVpn(dnsHost, dnsName)
                return START_STICKY
            }
        }
    }

    private fun startVpn(dnsHost: String, dnsName: String) {
        if (running.get()) stopVpn(cleanStateOnly = true)
        createChannel()
        startForeground(NOTIF_ID, buildNotification(dnsName, true))

        val builder = Builder()
            .setSession("Nothing VPN")
            .addAddress(VPN_ADDRESS, 24)
            .addDnsServer(VPN_DNS)
            .addRoute(VPN_DNS, 32)
            .setBlocking(true)
            .setMtu(1500)

        // Allow bypass for our own app is not needed; we protect sockets explicitly.
        try {
            builder.addDisallowedApplication(packageName)
        } catch (_: Exception) {
            // ignore on older/edge cases
        }

        val fd = try {
            builder.establish()
        } catch (e: Exception) {
            null
        }

        if (fd == null) {
            running.set(false)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        vpnInterface = fd
        running.set(true)
        connectedSince.set(System.currentTimeMillis())
        activeDnsName.set(dnsName)
        bytesIn.set(0)
        bytesOut.set(0)

        job = scope.launch { runTunnel(fd, dnsHost) }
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
            // tunnel closed or interrupted
        } finally {
            try { input.close() } catch (_: Exception) {}
            try { output.close() } catch (_: Exception) {}
        }
    }

    private fun handlePacket(packet: ByteArray, upstream: InetAddress, output: FileOutputStream) {
        try {
            if (packet.size < 20) return
            val version = (packet[0].toInt() shr 4) and 0xF
            if (version != 4) return // IPv4 only for our simple tunnel

            val ihl = (packet[0].toInt() and 0x0F) * 4
            if (packet.size < ihl + 8) return
            val protocol = packet[9].toInt() and 0xFF
            if (protocol != 17) return // UDP only (DNS)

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

            // Forward DNS query to upstream via a protected socket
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
            // drop malformed packet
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

        // IPv4 header
        buf.put(0x45.toByte()) // version + IHL
        buf.put(0x00.toByte()) // DSCP/ECN
        buf.putShort(totalLen.toShort())
        buf.putShort(0) // identification
        buf.putShort(0x4000.toShort()) // flags + fragment (don't fragment)
        buf.put(64.toByte()) // TTL
        buf.put(17.toByte()) // UDP
        buf.putShort(0) // checksum placeholder
        buf.put(srcIp)
        buf.put(dstIp)

        // IP checksum
        val ipChecksum = checksum(buf.array(), 0, ihl)
        buf.putShort(10, ipChecksum.toShort())

        // UDP header
        buf.putShort(srcPort.toShort())
        buf.putShort(dstPort.toShort())
        buf.putShort(udpLen.toShort())
        buf.putShort(0) // UDP checksum (optional for IPv4)

        buf.put(payload)

        // UDP checksum (optional, compute for correctness)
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
        // pseudo header
        for (i in 0..3 step 2) {
            sum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
        }
        for (i in 0..3 step 2) {
            sum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
        }
        sum += 17 // protocol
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

    private fun buildNotification(dnsName: String, connected: Boolean): Notification {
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

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("Nothing VPN")
            .setContentText(if (connected) "Protected • $dnsName DNS" else "Disconnected")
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
        stopVpn(cleanStateOnly = true)
        scope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopVpn()
        super.onRevoke()
    }
}
