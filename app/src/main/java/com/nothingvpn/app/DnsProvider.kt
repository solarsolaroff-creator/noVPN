package com.nothingvpn.app

import android.content.Context
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.random.Random

data class DnsProvider(
    val id: String,
    val name: String,
    val host: String,
    val label: String
)

object DnsProviders {
    val all = listOf(
        DnsProvider("comss", "dns.comss.one", "dns.comss.one", "dns.comss.one")
    )
    val default = all.first()
}

/** Resolves the current IP of the single configured DNS hostname (dns.comss.one)
 *  and probes it so a stale/dead IP never breaks name resolution. */
object DnsResolver {
    private const val HOST = "dns.comss.one"
    private const val LEGACY_IP = "109.73.193.146"
    private const val PREFS = "nothing_vpn"
    private const val KEY_LAST_IP = "last_dns_ip"

    fun resolveWorkingIp(context: Context? = null): String {
        val prefs = try {
            context?.applicationContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        } catch (_: Exception) {
            null
        }
        val cached = try { prefs?.getString(KEY_LAST_IP, null) } catch (_: Exception) { null }

        val resolved = try {
            InetAddress.getAllByName(HOST)
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress ?: "" }
                .filter { it.isNotEmpty() }
                .distinct()
        } catch (_: Exception) {
            emptyList()
        }
        val candidates = (listOfNotNull(cached) + resolved + LEGACY_IP).distinct()
        for (ip in candidates) {
            if (respondsToDns(ip)) {
                try { prefs?.edit()?.putString(KEY_LAST_IP, ip)?.apply() } catch (_: Exception) {}
                return ip
            }
        }
        val fallback = resolved.firstOrNull() ?: cached ?: LEGACY_IP
        return fallback
    }

    private fun respondsToDns(ip: String): Boolean {
        return try {
            val tid = Random.nextInt(0, 65536)
            val query = buildQuery("youtube.com", tid)
            val socket = DatagramSocket()
            try {
                socket.soTimeout = 1500
                socket.send(DatagramPacket(query, query.size, InetAddress.getByName(ip), 53))
                val buf = ByteArray(512)
                val response = DatagramPacket(buf, buf.size)
                socket.receive(response)
                val len = response.length
                if (len < 12) return false
                val rid = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                val flags = ((buf[2].toInt() and 0xFF) shl 8) or (buf[3].toInt() and 0xFF)
                val rcode = flags and 0x0F
                val ancount = ((buf[6].toInt() and 0xFF) shl 8) or (buf[7].toInt() and 0xFF)
                // Valid answer: matching ID, response flag, NOERROR and at least one record
                rid == tid && (flags and 0x8000) != 0 && rcode == 0 && ancount > 0
            } finally {
                socket.close()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun buildQuery(host: String, tid: Int): ByteArray {
        val out = ByteArrayOutputStreamCompat()
        out.writeShort(tid)
        out.writeShort(0x0100) // standard query, recursion desired
        out.writeShort(1)      // questions
        out.writeShort(0)      // answers
        out.writeShort(0)      // authority
        out.writeShort(0)      // additional
        for (label in host.split('.')) {
            val bytes = label.toByteArray(Charsets.US_ASCII)
            out.writeByte(bytes.size)
            out.write(bytes)
        }
        out.writeByte(0)
        out.writeShort(1)      // type A
        out.writeShort(1)      // class IN
        return out.toByteArray()
    }

    private class ByteArrayOutputStreamCompat {
        private val data = java.io.ByteArrayOutputStream()
        fun writeByte(v: Int) = data.write(v and 0xFF)
        fun writeShort(v: Int) {
            writeByte((v ushr 8) and 0xFF)
            writeByte(v and 0xFF)
        }
        fun write(bytes: ByteArray) = data.write(bytes)
        fun toByteArray(): ByteArray = data.toByteArray()
    }
}
