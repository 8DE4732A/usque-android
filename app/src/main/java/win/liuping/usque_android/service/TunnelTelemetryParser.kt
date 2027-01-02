package win.liuping.usque_android.service

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

internal fun parseTunnelTelemetry(coreJson: String, bridgeJson: String, mode: String, transport: String): TunnelTelemetry {
    val core = Json.parseToJsonElement(coreJson).jsonObject
    val bridge = Json.parseToJsonElement(bridgeJson).jsonObject
    fun coreLong(key: String) = (core[key] as? JsonPrimitive)?.longOrNull ?: 0L
    fun bridgeLong(key: String) = (bridge[key] as? JsonPrimitive)?.longOrNull ?: 0L
    return TunnelTelemetry(
        mode = mode, transport = transport,
        txBytes = coreLong("txBytes"), rxBytes = coreLong("rxBytes"),
        reconnects = coreLong("reconnects"), handshakeMs = coreLong("handshakeMs"),
        droppedPackets = bridgeLong("droppedPackets"), udpFlows = bridgeLong("udpFlows"),
        directFlows = coreLong("directFlows"), warpFlows = coreLong("warpFlows"),
        failedFlows = coreLong("failedFlows"), dnsQueries = coreLong("dnsQueries"),
        failedDns = coreLong("failedDNS"), failedConnect = coreLong("failedConnect"),
        unsupportedUdp = coreLong("unsupportedUDP"), fakePoolExhausted = coreLong("fakePoolExhausted"),
    )
}
