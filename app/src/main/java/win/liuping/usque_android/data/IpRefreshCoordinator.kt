package win.liuping.usque_android.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

internal enum class IpKind { LOCAL, EXIT }
internal data class IpRoute(val kind: IpKind, val networkHandle: Long)

internal fun selectIpKind(connected: Boolean, disconnected: Boolean, vpn: Boolean): IpKind? =
    when {
        connected && vpn -> IpKind.EXIT
        disconnected && !vpn -> IpKind.LOCAL
        else -> null
    }

internal data class IpReading(
    val route: IpRoute? = null,
    val geo: IpGeoInfo? = null,
    val loading: Boolean = false,
    val stale: Boolean = false,
    val failed: Boolean = false,
)
internal data class IpReadings(
    val local: IpReading = IpReading(),
    val exit: IpReading = IpReading(),
) {
    fun get(kind: IpKind) = if (kind == IpKind.LOCAL) local else exit
    fun with(kind: IpKind, reading: IpReading) =
        if (kind == IpKind.LOCAL) copy(local = reading) else copy(exit = reading)
}

/** Main-thread-confined IP refresh policy; no persistence of public IPs. */
internal class IpRefreshCoordinator(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val lookup: suspend (IpRoute) -> IpGeoInfo?,
    private val ttlMs: Long = 5 * 60_000,
    private val retryMs: Long = 30_000,
) {
    private val _state = MutableStateFlow(IpReadings())
    val state: StateFlow<IpReadings> = _state
    private var target: IpRoute? = null
    private var visible = false
    private var job: Job? = null
    private var generation = 0L
    private var lastAttempt: Long? = null

    fun setVisible(value: Boolean) {
        visible = value
        if (value) refresh()
    }

    /** Route changes retire requests before scheduling a new one. */
    fun setTarget(next: IpRoute?, clearExit: Boolean) {
        if (next != target) {
            generation++
            job?.cancel()
            job = null
            target = next
            lastAttempt = null
            var updated = _state.value.copy(
                local = _state.value.local.copy(loading = false),
                exit = IpReading(),
            )
            if (next != null) {
                val previous = updated.get(next.kind)
                updated = updated.with(
                    next.kind,
                    if (previous.route == next) previous.copy(stale = previous.geo != null)
                    else IpReading(route = next),
                )
            }
            _state.value = updated
        }
        if (clearExit) _state.value = _state.value.copy(
            exit = IpReading(),
            local = if (next == null) _state.value.local.copy(stale = _state.value.local.geo != null)
                else _state.value.local,
        )
        refresh()
    }

    fun refresh(force: Boolean = false) {
        val route = target ?: return
        if (!visible || job?.isActive == true) return
        val reading = _state.value.get(route.kind)
        val last = lastAttempt
        val window = if (reading.failed) retryMs else ttlMs
        if (!force && last != null && clock() - last < window) return

        val token = ++generation
        lastAttempt = clock()
        _state.value = _state.value.with(route.kind, reading.copy(
            route = route, loading = true, failed = false,
        ))
        job = scope.launch {
            val value = try {
                lookup(route)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (token != generation || target != route) return@launch
            // Never wipe a still useful same-route value after a transient error.
            val old = _state.value.get(route.kind)
            _state.value = _state.value.with(route.kind, if (value != null) {
                IpReading(route = route, geo = value)
            } else {
                old.copy(loading = false, stale = old.geo != null, failed = true)
            })
        }
    }
}
