package com.nothingvpn.app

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

    fun resolveWorkingIp(): String {
        val resolved = try {
            InetAddress.getAllByName(HOST)
                .filterIsInstance<Inet4Address>()
                .map { it.hostAddress ?: "" }
                .filter { it.isNotEmpty() }
                .distinct()
        } catch (_: Exception) {
            emptyList()
        }
        val candidates = (resolved + LEGACY_IP).distinct()
        for (ip in candidates) {
            if (respondsToDns(ip)) return ip
        }
        return resolved.firstOrNull() ?: LEGACY_IP
    }

    private fun respondsToDns(ip: String): Boolean {
        return try {
            val query = buildQuery("youtube.com")
            val socket = DatagramSocket()
            try {
                socket.soTimeout = 1500
                socket.send(DatagramPacket(query, query.size, InetAddress.getByName(ip), 53))
                val buf = ByteArray(512)
                val response = DatagramPacket(buf, buf.size)
                socket.receive(response)
                response.length >= 12 && (response.data[3].toInt() and 0x0F) > 0
            } finally {
                socket.close()
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun buildQuery(host: String): ByteArray {
        val out = ByteArrayOutputStreamCompat()
        val tid = Random.nextInt(0, 65536)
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
