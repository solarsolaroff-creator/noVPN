package io.github.romanvht.byedpi.core

object TProxyService {
    init {
        // libbyedpi.so contains the JNI bridge and dlopens libhev-socks5-tunnel.so itself.
        System.loadLibrary("byedpi")
    }

    external fun startTunnel(config: String, fd: Int): Int

    external fun stopTunnel()
}
