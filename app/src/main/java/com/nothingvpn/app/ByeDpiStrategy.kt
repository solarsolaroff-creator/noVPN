package com.nothingvpn.app

object ByeDpiStrategy {
    // Strategy for YouTube and foreign sites (ByeDPI / ciadpi format)
    const val FLAGS =
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s18+s -d21+s -s24+s " +
        "-d27+s -s30+s -d33+s -s36+s -r1+s -f-1 -t5 -a5 -At " +
        "-d1 -s1+s -d3+s -s6+s -d9+s -s12+s -d15+s -s18+s -d21+s -s24+s " +
        "-d27+s -s30+s -r1+s -f-1 -S -t3 -a5"

    const val PROXY_HOST = "127.0.0.1"
    const val PROXY_PORT = 1080

    val proxyArgs: Array<String>
        get() = (listOf("ciadpi", "-i$PROXY_HOST", "-p$PROXY_PORT") + FLAGS.split(" "))
            .toTypedArray()

    const val TUNNEL_CONFIG = """
tunnel:
  mtu: 8500
misc:
  task-stack-size: 81920
socks5:
  address: 127.0.0.1
  port: 1080
  udp: udp
"""
}
