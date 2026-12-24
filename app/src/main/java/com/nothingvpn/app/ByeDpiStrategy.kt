package com.nothingvpn.app

data class DpiConfig(
    val args: Array<String>,
    val proxyPort: Int,
    val tunnelConfig: String
)

object ByeDpiStrategy {
    // Exact strategy for YouTube and foreign sites (ciadpi / ByeDPI format)
    const val YOUTUBE_FLAGS =
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s18+s -d21+s -s24+s " +
        "-d27+s -s30+s -d33+s -s36+s -r1+s -f-1 -t5 -a5 -At " +
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s18+s -d21+s -s24+s " +
        "-d27+s -s30+s -r1+s -f-1 -S -t3 -a5"

    // Separate strategy for Telegram (own local port, no clash with YouTube)
    const val TELEGRAM_FLAGS =
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -r1+s -f-1 -t5 -a5 -At " +
        "-r1+s -f-1 -S -t3 -a5"

    const val PROXY_HOST = "127.0.0.1"
    const val YOUTUBE_PORT = 1080
    const val TELEGRAM_PORT = 1081

    fun configFor(mode: String): DpiConfig {
        val flags = if (mode == NothingVpnService.MODE_TELEGRAM) TELEGRAM_FLAGS else YOUTUBE_FLAGS
        val port = if (mode == NothingVpnService.MODE_TELEGRAM) TELEGRAM_PORT else YOUTUBE_PORT
        val args = (listOf("ciadpi", "-i$PROXY_HOST", "-p$port") + flags.split(" "))
            .filter { it.isNotEmpty() }
            .toTypedArray()
        return DpiConfig(
            args = args,
            proxyPort = port,
            tunnelConfig = buildString {
                appendLine("tunnel:")
                appendLine("  mtu: 8500")
                appendLine("misc:")
                appendLine("  task-stack-size: 81920")
                appendLine("socks5:")
                appendLine("  address: $PROXY_HOST")
                appendLine("  port: $port")
                appendLine("  udp: udp")
            }
        )
    }
}
