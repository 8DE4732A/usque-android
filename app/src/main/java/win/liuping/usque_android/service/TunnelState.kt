package win.liuping.usque_android.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class TunnelTelemetry(
    val mode: String = "",
    val transport: String = "",
    val txBytes: Long = 0,
    val rxBytes: Long = 0,
    val reconnects: Long = 0,
    val handshakeMs: Long = 0,
    val droppedPackets: Long = 0,
    val udpFlows: Long = 0,
    val directFlows: Long = 0,
    val warpFlows: Long = 0,
    val failedFlows: Long = 0,
    val dnsQueries: Long = 0,
    val failedDns: Long = 0,
    val failedConnect: Long = 0,
    val unsupportedUdp: Long = 0,
    val fakePoolExhausted: Long = 0,
)

/** A generation fences late writes from services that Android has already retired. */
object TunnelState {
    private val _status = MutableStateFlow("idle")
    val status: StateFlow<String> = _status
    private val _telemetry = MutableStateFlow(TunnelTelemetry())
    val telemetry: StateFlow<TunnelTelemetry> = _telemetry
    private var generation = 0L
    private var active = false

    @Synchronized fun begin(): Long? {
        if (active) return null
        active = true
        generation++
        _status.value = "connecting"
        _telemetry.value = TunnelTelemetry()
        return generation
    }

    @Synchronized fun update(token: Long, status: String) {
        if (active && token == generation && (_status.value != "stopping" || status == "stopping")) _status.value = status
    }

    @Synchronized fun updateTelemetry(token: Long, info: TunnelTelemetry) {
        if (active && token == generation) _telemetry.value = info
    }

    @Synchronized fun finish(token: Long, error: String?) {
        if (!active || generation != token) return
        active = false
        _status.value = error?.let { "error:$it" } ?: "idle"
    }

    // Retain source compatibility with the private legacy SOCKS service.
    @Synchronized fun update(status: String) {
        if (!active) _status.value = status
    }
}
