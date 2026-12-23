package com.nothingvpn.app

data class DnsProvider(
    val id: String,
    val name: String,
    val host: String,
    val label: String
)

object DnsProviders {
    val all = listOf(
        DnsProvider("cloudflare", "Cloudflare", "1.1.1.1", "1.1.1.1"),
        DnsProvider("cloudflare2", "Cloudflare Alt", "1.0.0.1", "1.0.0.1"),
        DnsProvider("google", "Google", "8.8.8.8", "8.8.8.8"),
        DnsProvider("quad9", "Quad9", "9.9.9.9", "9.9.9.9"),
        DnsProvider("adguard", "AdGuard", "94.140.14.14", "94.140.14.14")
    )
    val default = all.first()
}
