package com.nothingvpn.app

data class DnsProvider(
    val id: String,
    val name: String,
    val host: String,
    val label: String
)

object DnsProviders {
    val all = listOf(
        DnsProvider("comss", "dns.comss.one", "109.73.193.146", "109.73.193.146")
    )
    val default = all.first()
}
