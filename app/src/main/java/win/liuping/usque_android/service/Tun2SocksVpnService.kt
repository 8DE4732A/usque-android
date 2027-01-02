package win.liuping.usque_android.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import win.liuping.usque_android.data.ConfigRepository
import win.liuping.usque_android.data.GeoDataStore
import win.liuping.usque_android.nativebridge.UsqueNative
import win.liuping.usque_android.net.NetworkMonitor
import win.liuping.usque_android.ui.MainActivity
import java.util.concurrent.atomic.AtomicBoolean

class Tun2SocksVpnService : VpnService(), mobile.SocketProtector {

    override fun protect(fd: Long): Boolean = protect(fd.toInt())

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // The service reference is main-thread confined; the native session is
    // single-use and safely retires even if Stop arrives before native Start.
    private var active: Session? = null
    @Volatile private var destroyed = false

    private class Session(val token: Long) {
        val core = UsqueNative.getController()
        val bridge = UsqueNative.getTun2SocksController()
        val stopping = AtomicBoolean(false)
        var monitor: NetworkMonitor? = null
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            requestStop()
            if (active == null) stopSelf()
            return START_NOT_STICKY
        }
        if (active != null) return START_NOT_STICKY
        // A previous service instance may still be retiring its native fd.
        val token = TunnelState.begin() ?: run { stopSelf(); return START_NOT_STICKY }
        val session = try {
            Session(token)
        } catch (e: Exception) {
            TunnelState.finish(token, "Native controller unavailable")
            stopSelf()
            return START_NOT_STICKY
        }
        active = session
        try {
            startForeground(NOTIFICATION_ID, buildNotification())
            var lastAvailable: Boolean? = null
            val monitor = NetworkMonitor(this, scope) { available ->
                session.core.setNetworkAvailable(available)
                if (available && lastAvailable == true) session.core.notifyNetworkChanged()
                lastAvailable = available
            }
            session.monitor = monitor
            lastAvailable = monitor.register()
            session.core.setNetworkAvailable(lastAvailable == true)
        } catch (e: Exception) {
            session.monitor?.unregister()
            active = null
            TunnelState.finish(token, "Unable to start VPN service")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        scope.launch { runSession(session) }
        return START_NOT_STICKY
    }

    private suspend fun runSession(s: Session) {
        var failure: String? = null
        try {
            val repo = ConfigRepository(applicationContext)
            val configJson = requireNotNull(repo.loadConfigJson()) { "No config found" }
            val cfg = requireNotNull(repo.loadConfig()) { "Invalid config" }
            val settings = repo.loadSettings()
            val plan = buildVpnPlan(settings)
            if (plan.rulesEnabled) GeoDataStore.withPaths(applicationContext) { site, ip ->
                mobile.Mobile.validateRoutingRulesWithGeo(plan.rules, site, ip)
            }
            val v4 = numericAddress(cfg.ipv4)
            val v6 = numericAddress(cfg.ipv6)
            require(v4?.address?.size == 4 && v6?.address?.size == 16) { "Invalid VPN IPv4/IPv6 config" }
            if (s.stopping.get()) return

            // Kotlin owns the descriptor until detach; native takes ownership
            // on every StartFull/StartVpnProtected exit, even on error.
            val builder = Builder()
                .addAddress(cfg.ipv4, 32)
                .addAddress(cfg.ipv6, 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .setMtu(plan.mtu)
                .setBlocking(false)
                .setSession("Usque")
            plan.dns.forEach { builder.addDnsServer(it) }
            val descriptor = requireNotNull(builder.establish()) { "VPN establish failed" }
            descriptor.use { owned ->
                if (s.stopping.get()) return
                val dns = plan.dns.joinToString(",")
                if (plan.direct) {
                    s.core.startVpnProtected(configJson, owned.detachFd().toLong(), dns,
                        settings.sni, plan.mtu.toLong(), settings.useIPv6, settings.useHTTP2,
                        this@Tun2SocksVpnService)
                } else {
                    if (plan.rulesEnabled) {
                        GeoDataStore.withPaths(applicationContext) { site, ip ->
                            s.core.startSocksGeoRules(configJson, plan.firstHop, dns,
                                settings.sni, plan.mtu.toLong(), settings.useIPv6, settings.useHTTP2,
                                this@Tun2SocksVpnService, plan.rules, plan.upstream, plan.directDns.joinToString(","), site, ip)
                        }
                    } else {
                        s.core.startSocksAsync(configJson, plan.firstHop, dns,
                            settings.sni, plan.mtu.toLong(), settings.useIPv6, settings.useHTTP2,
                            this@Tun2SocksVpnService)
                    }
                    val deadline = SystemClock.elapsedRealtime() + 10_000
                    while (!s.core.getSocksReady() && !s.stopping.get()) {
                        check(s.core.getRunning()) { s.core.getStatus().removePrefix("error:") }
                        check(SystemClock.elapsedRealtime() < deadline) { "SOCKS listener startup timeout" }
                        delay(100)
                    }
                    if (s.stopping.get()) return
                    if (plan.rulesEnabled) {
                        s.bridge.startFullRules(owned.detachFd().toLong(), cfg.ipv4, cfg.ipv6, dns,
                            plan.firstHop, plan.mtu.toLong(), s.core)
                    } else {
                        s.bridge.startFull(owned.detachFd().toLong(), cfg.ipv4, cfg.ipv6, dns,
                            plan.firstHop, plan.upstream, plan.mtu.toLong())
                    }
                }
            }

            // Report the MASQUE handshake, not merely a locally bound port.
            val mode = when {
                plan.rulesEnabled && plan.upstream.isNotEmpty() -> "Rule · Two-hop SOCKS"
                plan.rulesEnabled -> "Rule · Single-hop SOCKS"
                plan.direct -> "Direct TUN"
                plan.upstream.isNotEmpty() -> "Two-hop SOCKS"
                else -> "Single-hop SOCKS"
            }
            val transport = if (settings.useHTTP2) "HTTP/2" else "HTTP/3"
            while (!s.stopping.get()) {
                val status = s.core.getStatus()
                if (status.startsWith("error:")) error(status.removePrefix("error:"))
                check(s.core.getRunning()) { "MASQUE engine stopped" }
                if (!plan.direct) check(s.bridge.getRunning()) { s.bridge.getError().ifBlank { "TUN forwarding stopped" } }
                if (!s.stopping.get()) {
                    TunnelState.update(s.token, status)
                    TunnelState.updateTelemetry(s.token, readTelemetry(s, mode, transport, plan.direct))
                }
                delay(1_000)
            }
        } catch (e: Exception) {
            if (!s.stopping.get()) {
                failure = e.message ?: "VPN startup or forwarding failed"
                Log.w(TAG, "VPN session failed: ${e.javaClass.simpleName}")
            }
        } finally {
            // The same owner handles normal stop, failed startup, revoke and destroy.
            withContext(NonCancellable + Dispatchers.IO) {
                s.stopping.set(true)
                TunnelState.update(s.token, "stopping")
                s.bridge.stop()
                s.core.stop()
                // Native Stop is bounded; never publish idle while a previous
                // session still owns a TUN/listener.
                while (s.core.getRunning() || s.bridge.getRunning()) delay(200)
                withContext(Dispatchers.Main.immediate) {
                    s.monitor?.unregister()
                    if (active === s) {
                        active = null
                        TunnelState.finish(s.token, failure)
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        TunnelState.finish(s.token, failure)
                    }
                }
            }
            if (destroyed) scope.cancel()
        }
    }

    private fun readTelemetry(s: Session, mode: String, transport: String, direct: Boolean): TunnelTelemetry {
        return runCatching {
            val core = Json.parseToJsonElement(s.core.getStatsJson()).jsonObject
            val bridge = if (direct) core else Json.parseToJsonElement(s.bridge.getStatsJson()).jsonObject
            fun coreLong(key: String) = core[key]?.jsonPrimitive?.longOrNull ?: 0
            fun bridgeLong(key: String) = bridge[key]?.jsonPrimitive?.longOrNull ?: 0
            TunnelTelemetry(mode, transport, coreLong("txBytes"), coreLong("rxBytes"),
                coreLong("reconnects"), coreLong("handshakeMs"), bridgeLong("droppedPackets"), bridgeLong("udpFlows"),
                coreLong("directFlows"), coreLong("warpFlows"), coreLong("failedFlows"), coreLong("dnsQueries"))
        }.getOrDefault(TunnelTelemetry(mode = mode, transport = transport))
    }

    private fun requestStop() {
        val s = active ?: return
        if (!s.stopping.compareAndSet(false, true)) return
        TunnelState.update(s.token, "stopping")
        s.monitor?.unregister()
        // Stop may precede either native start; native controllers are single-use.
        scope.launch { s.bridge.stop(); s.core.stop() }
    }

    override fun onRevoke() {
        requestStop()
        super.onRevoke()
    }

    override fun onDestroy() {
        destroyed = true
        requestStop()
        if (active == null) scope.cancel()
        // Do not cancel the cleanup worker while it owns native resources.
        super.onDestroy()
    }

    private fun buildNotification() = run {
        val channelId = createNotificationChannel()
        val stopIntent = PendingIntent.getService(this, 0,
            Intent(this, Tun2SocksVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(this, channelId)
            .setContentTitle("Usque VPN")
            .setContentText("VPN session active")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
            .setContentIntent(PendingIntent.getActivity(this, 0,
                Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    private fun createNotificationChannel(): String {
        val id = "usque_vpn"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(id, "VPN", NotificationManager.IMPORTANCE_LOW))
        }
        return id
    }

    companion object {
        private const val TAG = "Tun2SocksVpnService"
        private const val NOTIFICATION_ID = 1002
        const val ACTION_STOP = "win.liuping.usque_android.STOP_VPN"
    }
}
