package io.github.romanvht.byedpi.core

object TProxyService {
    init {
        System.loadLibrary("byedpi")
        System.loadLibrary("hev-socks5-tunnel")
    }

    external fun startTunnel(config: String, fd: Int): Int

    external fun stopTunnel()
}
