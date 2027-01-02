package win.liuping.usque_android.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tracks physical internet-capable networks, excluding this VPN itself. */
class NetworkMonitor(
    context: Context,
    private val scope: CoroutineScope,
    private val onNetworkChanged: (Boolean) -> Unit,
) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val networks = mutableMapOf<Network, String>()
    private var registered = false
    private var debounceJob: Job? = null
    private var published = emptyMap<Network, String>()

    private fun signature(caps: NetworkCapabilities?): String? {
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        return listOf(
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
        ).joinToString()
    }

    private fun update(network: Network, caps: NetworkCapabilities?) {
        if (!registered) return
        val sig = signature(caps)
        if (sig == null) networks.remove(network) else networks[network] = sig
        debounceJob?.cancel()
        debounceJob = scope.launch(Dispatchers.Main.immediate) {
            delay(500)
            val next = networks.toMap()
            if (next != published) {
                published = next
                onNetworkChanged(next.isNotEmpty())
            }
        }
    }

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            scope.launch(Dispatchers.Main.immediate) { update(network, cm.getNetworkCapabilities(network)) }
        }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            scope.launch(Dispatchers.Main.immediate) { update(network, caps) }
        }
        override fun onLost(network: Network) {
            scope.launch(Dispatchers.Main.immediate) { update(network, null) }
        }
    }

    // register/unregister are called on the main thread.
    fun register(): Boolean {
        if (!registered) {
            registered = true
            @Suppress("DEPRECATION")
            for (network in cm.allNetworks) {
                signature(cm.getNetworkCapabilities(network))?.let { networks[network] = it }
            }
            published = networks.toMap()
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            try {
                cm.registerNetworkCallback(req, callback)
            } catch (e: Exception) {
                registered = false
                throw e
            }
        }
        return networks.isNotEmpty()
    }

    fun unregister() {
        if (!registered) return
        registered = false
        debounceJob?.cancel()
        runCatching { cm.unregisterNetworkCallback(callback) }
        networks.clear()
    }
}
