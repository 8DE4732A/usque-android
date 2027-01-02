package win.liuping.usque_android.ui.viewmodel

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import win.liuping.usque_android.data.ConfigRepository
import win.liuping.usque_android.data.IpGeoInfo
import win.liuping.usque_android.data.IpRefreshCoordinator
import win.liuping.usque_android.data.IpRoute
import win.liuping.usque_android.data.fetchIpGeo
import win.liuping.usque_android.data.selectIpKind
import win.liuping.usque_android.service.TunnelState
import win.liuping.usque_android.service.TunnelTelemetry

enum class TunnelStatus { IDLE, CONNECTING, CONNECTED, RECONNECTING, STOPPING, ERROR }

data class HomeUiState(
    val status: TunnelStatus = TunnelStatus.IDLE,
    val ipv4: String = "",
    val ipv6: String = "",
    val errorMessage: String = "",
    val telemetry: TunnelTelemetry = TunnelTelemetry(),
    val localGeo: IpGeoInfo? = null,
    val proxyGeo: IpGeoInfo? = null,
    val localGeoLoading: Boolean = false,
    val proxyGeoLoading: Boolean = false,
    val localGeoStale: Boolean = false,
    val proxyGeoStale: Boolean = false,
    val localGeoFailed: Boolean = false,
    val proxyGeoFailed: Boolean = false,
)

private fun statusOf(raw: String) = when {
    raw == "connecting" -> TunnelStatus.CONNECTING
    raw == "connected" -> TunnelStatus.CONNECTED
    raw == "reconnecting" -> TunnelStatus.RECONNECTING
    raw == "stopping" -> TunnelStatus.STOPPING
    raw.startsWith("error:") -> TunnelStatus.ERROR
    else -> TunnelStatus.IDLE
}

class HomeViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = ConfigRepository(app)
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(HomeUiState(status = statusOf(TunnelState.status.value)))
    val state: StateFlow<HomeUiState> = _state
    private val refresh = IpRefreshCoordinator(viewModelScope, SystemClock::elapsedRealtime, ::lookup)

    private val callback = object : ConnectivityManager.NetworkCallback() {
        private fun changed() {
            viewModelScope.launch { updateTarget() }
        }
        override fun onAvailable(network: Network) = changed()
        override fun onLost(network: Network) = changed()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = changed()
    }

    init {
        reloadConfig()
        cm.registerDefaultNetworkCallback(callback)
        viewModelScope.launch {
            refresh.state.collect { values ->
                _state.update { it.copy(
                    localGeo = values.local.geo,
                    proxyGeo = values.exit.geo,
                    localGeoLoading = values.local.loading,
                    proxyGeoLoading = values.exit.loading,
                    localGeoStale = values.local.stale,
                    proxyGeoStale = values.exit.stale,
                    localGeoFailed = values.local.failed,
                    proxyGeoFailed = values.exit.failed,
                ) }
            }
        }
        viewModelScope.launch {
            TunnelState.telemetry.collect { telemetry -> _state.update { it.copy(telemetry = telemetry) } }
        }
        viewModelScope.launch {
            TunnelState.status.collect { raw ->
                val status = statusOf(raw)
                _state.update { it.copy(status = status,
                    errorMessage = if (status == TunnelStatus.ERROR) raw.removePrefix("error:") else "") }
                updateTarget()
            }
        }
    }

    private fun reloadConfig() {
        val cfg = repo.loadConfig()
        _state.update { it.copy(ipv4 = cfg?.ipv4.orEmpty(), ipv6 = cfg?.ipv6.orEmpty()) }
    }

    /**
     * Before connection, query only the current non-VPN default network; after
     * connection, query only the current VPN default network. While the
     * system is changing routes, wait for its callback instead of mislabeling
     * a late response as the other IP or bypassing the VPN.
     */
    private fun currentRoute(): Pair<IpRoute, Network>? {
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return null
        val vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        val status = statusOf(TunnelState.status.value)
        val kind = selectIpKind(
            connected = status == TunnelStatus.CONNECTED,
            disconnected = status == TunnelStatus.IDLE || status == TunnelStatus.ERROR,
            vpn = vpn,
        ) ?: return null
        return IpRoute(kind, network.networkHandle) to network
    }

    private suspend fun lookup(route: IpRoute): IpGeoInfo? {
        val snapshot = currentRoute() ?: return null
        if (snapshot.first != route) return null
        val result = fetchIpGeo(snapshot.second)
        return result.takeIf { currentRoute()?.first == route }
    }

    private fun updateTarget() {
        val status = statusOf(TunnelState.status.value)
        refresh.setTarget(currentRoute()?.first, clearExit =
            status == TunnelStatus.IDLE || status == TunnelStatus.ERROR)
    }

    fun setHomeVisible(visible: Boolean) {
        if (visible) {
            reloadConfig()
            updateTarget()
        }
        refresh.setVisible(visible)
    }

    fun refreshIp() {
        updateTarget()
        refresh.refresh(force = true)
    }

    override fun onCleared() {
        cm.unregisterNetworkCallback(callback)
        super.onCleared()
    }
}
