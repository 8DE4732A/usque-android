package win.liuping.usque_android.ui.screens

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import win.liuping.usque_android.data.IpGeoInfo
import win.liuping.usque_android.service.ServiceController
import win.liuping.usque_android.ui.viewmodel.HomeViewModel
import win.liuping.usque_android.ui.viewmodel.TunnelStatus

private val LocalGreen = Color(0xFF4CAF50)
private val ExitOrange = Color(0xFFFF7043)
private val LineBlue = Color(0xFF42A5F5)

@Composable
fun HomeScreen(vm: HomeViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(vm, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> vm.setHomeVisible(true)
                Lifecycle.Event.ON_PAUSE -> vm.setHomeVisible(false)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        vm.setHomeVisible(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        onDispose {
            lifecycle.removeObserver(observer)
            vm.setHomeVisible(false)
        }
    }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            ServiceController.startTun2Socks(context)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(48.dp))

        Text("Usque", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)

        Spacer(Modifier.height(8.dp))

        // Status indicator
        val statusColor = when (state.status) {
            TunnelStatus.CONNECTED -> LocalGreen
            TunnelStatus.CONNECTING, TunnelStatus.RECONNECTING, TunnelStatus.STOPPING -> LineBlue
            TunnelStatus.ERROR -> MaterialTheme.colorScheme.error
            TunnelStatus.IDLE -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        val statusText = when (state.status) {
            TunnelStatus.IDLE -> "Disconnected"
            TunnelStatus.CONNECTING -> "Connecting…"
            TunnelStatus.CONNECTED -> "Connected"
            TunnelStatus.RECONNECTING -> "Reconnecting…"
            TunnelStatus.STOPPING -> "Stopping…"
            TunnelStatus.ERROR -> "Error: ${state.errorMessage}"
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Box(
                Modifier
                    .size(8.dp)
                    .background(statusColor, CircleShape)
            )
            Spacer(Modifier.width(6.dp))
            Text(statusText, style = MaterialTheme.typography.titleMedium, color = statusColor)
        }

        Spacer(Modifier.height(40.dp))

        // Connect / Disconnect button
        val isIdle = state.status == TunnelStatus.IDLE || state.status == TunnelStatus.ERROR

        Button(
            onClick = {
                if (!isIdle) {
                    ServiceController.stopTun2Socks(context)
                } else {
                    // IP lookup is informational; it must never delay VPN setup.
                    val vpnIntent = VpnService.prepare(context)
                    if (vpnIntent != null) {
                        vpnPermissionLauncher.launch(vpnIntent)
                    } else {
                        ServiceController.startTun2Socks(context)
                    }
                }
            },
            enabled = state.status != TunnelStatus.STOPPING,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isIdle) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error,
            ),
        ) {
            Text(
                if (state.status == TunnelStatus.STOPPING) "Stopping…" else if (isIdle) "Connect" else "Disconnect",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.height(32.dp))

        ConnectionCard(
            localGeo = state.localGeo,
            proxyGeo = state.proxyGeo,
            localLoading = state.localGeoLoading,
            proxyLoading = state.proxyGeoLoading,
            localStale = state.localGeoStale,
            proxyStale = state.proxyGeoStale,
            localFailed = state.localGeoFailed,
            proxyFailed = state.proxyGeoFailed,
            onRefresh = vm::refreshIp,
            connected = state.status == TunnelStatus.CONNECTED,
        )
        if (state.telemetry.mode.isNotBlank() && !isIdle) {
            Spacer(Modifier.height(16.dp))
            val t = state.telemetry
            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${t.mode} · ${t.transport}", fontWeight = FontWeight.SemiBold)
                    Text("↑ ${formatBytes(t.txBytes)}   ↓ ${formatBytes(t.rxBytes)}")
                    Text("Handshake: ${t.handshakeMs} ms · Reconnects: ${t.reconnects}")
                    if (t.mode != "Direct TUN") Text("UDP flows: ${t.udpFlows} · Dropped: ${t.droppedPackets}")
                    if (t.mode.startsWith("Rule")) {
                        Text("DIRECT: ${t.directFlows} · WARP: ${t.warpFlows}")
                        Text("Failed flows: ${t.failedFlows}")
                        Text("Unsupported UDP: ${t.unsupportedUdp} · DNS: ${t.failedDns} · Connect: ${t.failedConnect}",
                            style = MaterialTheme.typography.bodySmall)
                        if (t.fakePoolExhausted > 0) {
                            Text("Fake-IP pool full: ${t.fakePoolExhausted} queries. Restart the app to clear the pool.",
                                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Fake-IP DNS queries: ${t.dnsQueries}")
                        Text("Traffic totals show WARP bytes; IP checks follow rules.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (t.mode.contains("Two-hop")) Text("Double-hop WARP UDP: DNS only", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ConnectionCard(
    localGeo: IpGeoInfo?,
    proxyGeo: IpGeoInfo?,
    localLoading: Boolean,
    proxyLoading: Boolean,
    localStale: Boolean,
    proxyStale: Boolean,
    localFailed: Boolean,
    proxyFailed: Boolean,
    onRefresh: () -> Unit,
    connected: Boolean,
) {
    val dashOffset = if (connected) {
        val dashAnim = rememberInfiniteTransition(label = "dash")
        dashAnim.animateFloat(
        initialValue = 0f,
        targetValue = 40f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "dashOffset",
        ).value
    } else 0f

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp,
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Connection Route", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onRefresh, enabled = !localLoading && !proxyLoading) {
                    Text("Refresh")
                }
            }

            Spacer(Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Local IP node
                IpNode(
                    modifier = Modifier.weight(1f),
                    label = "Your IP",
                    geo = localGeo,
                    dotColor = LocalGreen,
                    align = Alignment.Start,
                    isLoading = localLoading,
                    stale = localStale,
                    failed = localFailed,
                )

                // Middle: line (shown when connected) or spacer
                AnimatedVisibility(
                    visible = connected,
                    modifier = Modifier.weight(1.2f),
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .drawBehind {
                                val cy = size.height / 2f
                                val pathEffect = PathEffect.dashPathEffect(
                                    floatArrayOf(12f, 8f), phase = dashOffset,
                                )
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        listOf(LocalGreen, LineBlue, ExitOrange)
                                    ),
                                    start = Offset(8f, cy),
                                    end = Offset(size.width - 8f, cy),
                                    strokeWidth = 2.5f,
                                    cap = StrokeCap.Round,
                                    pathEffect = pathEffect,
                                )
                                val ax = size.width - 8f
                                drawLine(ExitOrange, Offset(ax - 10f, cy - 6f), Offset(ax, cy), 2.5f, cap = StrokeCap.Round)
                                drawLine(ExitOrange, Offset(ax - 10f, cy + 6f), Offset(ax, cy), 2.5f, cap = StrokeCap.Round)
                            }
                    )
                }

                // Exit IP node — shown when connected
                AnimatedVisibility(
                    visible = connected,
                    modifier = Modifier.weight(1f),
                    enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
                    exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
                ) {
                    IpNode(
                        modifier = Modifier.fillMaxWidth(),
                        label = "Exit IP",
                        geo = proxyGeo,
                        dotColor = ExitOrange,
                        align = Alignment.End,
                        isLoading = proxyLoading,
                        stale = proxyStale,
                        failed = proxyFailed,
                    )
                }
            }
        }
    }
}

@Composable
private fun IpNode(
    modifier: Modifier = Modifier,
    label: String,
    geo: IpGeoInfo?,
    dotColor: Color,
    align: Alignment.Horizontal,
    isLoading: Boolean = false,
    stale: Boolean = false,
    failed: Boolean = false,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = align,
    ) {
        // Dot + label row
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (align == Alignment.Start)
                Arrangement.Start else Arrangement.End,
        ) {
            if (align == Alignment.Start) {
                Box(Modifier.size(10.dp).background(dotColor, CircleShape))
                Spacer(Modifier.width(5.dp))
                Text(label, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(label, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(5.dp))
                Box(Modifier.size(10.dp).background(dotColor, CircleShape))
            }
        }

        Spacer(Modifier.height(6.dp))

        if (isLoading && geo == null) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp).run {
                    if (align == Alignment.End) padding(end = 0.dp) else this
                },
                strokeWidth = 1.5.dp,
                color = dotColor,
            )
        } else if (geo != null) {
            Text(
                geo.ip,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val location = buildString {
                if (geo.city.isNotEmpty()) append(geo.city)
                if (geo.city.isNotEmpty() && geo.country.isNotEmpty()) append(", ")
                append(geo.country)
            }
            if (stale || isLoading) {
                Text(if (isLoading) "Refreshing…" else "Last known",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (location.isNotEmpty()) {
                Text(
                    location,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Text(
                if (failed) "Unavailable" else "—",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KiB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MiB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GiB".format(bytes / (1024.0 * 1024 * 1024))
}
