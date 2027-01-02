package win.liuping.usque_android.service

import win.liuping.usque_android.data.Settings
import java.net.InetAddress

internal data class VpnPlan(
    val dns: List<String>,
    val firstHop: String,
    val upstream: String,
    val direct: Boolean,
    val mtu: Int,
    val rulesEnabled: Boolean = false,
    val rules: String = "",
    val directDns: List<String> = emptyList(),
)

internal fun numericAddress(value: String): InetAddress? {
    val text = value.trim()
    if (text.isEmpty()) return null
    if (':' in text) {
        if (text.any { it !in "0123456789abcdefABCDEF:." }) return null
    } else {
        val parts = text.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } ||
                (it.toIntOrNull() ?: -1) !in 0..255 }) return null
    }
    return runCatching { InetAddress.getByName(text) }.getOrNull()
}

private fun hostPort(text: String): Pair<String, Int> {
    val value = text.trim()
    val colon = value.lastIndexOf(':')
    require(colon > 0) { "Expected host:port" }
    val port = value.substring(colon + 1).toIntOrNull()
    require(port != null && port in 1..65535) { "Invalid SOCKS port" }
    val rawHost = value.substring(0, colon)
    val host = if (rawHost.startsWith('[') && rawHost.endsWith(']')) rawHost.drop(1).dropLast(1) else rawHost
    require(host.isNotBlank()) { "SOCKS host is empty" }
    return host to port
}

internal fun buildVpnPlan(settings: Settings): VpnPlan {
    require(settings.mtu in 1280..1500) { "MTU must be between 1280 and 1500" }
    val dns = settings.dnsAddrs.ifBlank { "1.1.1.1,1.0.0.1" }.split(',')
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    require(dns.isNotEmpty() && dns.size <= 8 && dns.all {
        val address = numericAddress(it)
        address != null && !address.isAnyLocalAddress && !address.isMulticastAddress && !address.isLoopbackAddress
    }) { "DNS servers must be numeric IP addresses" }

    val rawUpstream = settings.upstreamSocks5.trim()
    val upstream = if (rawUpstream.isNotBlank()) {
        val (hostname, port) = hostPort(rawUpstream)
        require(numericAddress(hostname) != null ||
            (hostname.length <= 255 && hostname.all { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' })) {
            "Invalid upstream SOCKS host"
        }
        if (':' in hostname) "[$hostname]:$port" else "$hostname:$port"
    } else ""
    val rulesEnabled = settings.ruleRoutingEnabled
    val directDns = if (rulesEnabled && settings.directDnsAddrs.isNotBlank()) {
        settings.directDnsAddrs.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().also { servers ->
            require(servers.isNotEmpty() && servers.size <= 8 && servers.all {
                val address = numericAddress(it)
                address != null && !address.isAnyLocalAddress && !address.isMulticastAddress && !address.isLoopbackAddress
            }) { "Direct DNS servers must be numeric IP addresses" }
        }
    } else emptyList()
    if (rulesEnabled) require(settings.routingRules.toByteArray(Charsets.UTF_8).size <= 256 * 1024) { "Rules are too large" }
    val direct = settings.directTunEnabled && upstream.isEmpty() && !rulesEnabled
    val firstHop = if (direct) "127.0.0.1:1080" else {
        val (raw, port) = hostPort(settings.listenAddr.ifBlank { "127.0.0.1:1080" })
        val host = if (raw.equals("localhost", ignoreCase = true)) "127.0.0.1" else raw
        require(numericAddress(host)?.isLoopbackAddress == true) { "VPN SOCKS listener must be loopback" }
        if (':' in host) "[$host]:$port" else "$host:$port"
    }
    return VpnPlan(dns, firstHop, upstream, direct, settings.mtu, rulesEnabled, settings.routingRules, directDns)
}
