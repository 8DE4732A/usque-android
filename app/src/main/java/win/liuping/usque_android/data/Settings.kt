package win.liuping.usque_android.data

import kotlinx.serialization.Serializable

@Serializable
data class Settings(
    val sni: String = "",
    val useIPv6: Boolean = false,
    val useHTTP2: Boolean = false,
    val mtu: Int = 1280,
    val dnsAddrs: String = "1.1.1.1,1.0.0.1",
    val listenAddr: String = "127.0.0.1:1080",
    val upstreamSocks5: String = "",
    val directTunEnabled: Boolean = true,
    val ruleRoutingEnabled: Boolean = false,
    val routingRules: String = "# DOMAIN-SUFFIX,example.com,DIRECT\n# IP-CIDR,192.168.0.0/16,DIRECT,no-resolve\n# GEOSITE,cn,DIRECT\n# GEOIP,CN,DIRECT\nMATCH,WARP",
    val directDnsAddrs: String = "",
)
