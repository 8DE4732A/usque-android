package win.liuping.usque_android.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import win.liuping.usque_android.data.GeoDataStore
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import win.liuping.usque_android.data.Settings
import win.liuping.usque_android.nativebridge.ErrorCode
import win.liuping.usque_android.ui.viewmodel.EnrollUiState
import win.liuping.usque_android.ui.viewmodel.SettingsViewModel

@Composable
fun SettingsScreen(
    vm: SettingsViewModel = viewModel(),
    onReRegister: () -> Unit = {},
) {
    val settings by vm.settings.collectAsState()
    val config by vm.config.collectAsState()
    val enrollState by vm.enrollState.collectAsState()
    val geoBusy by vm.geoBusy.collectAsState()
    val geoMessage by vm.geoMessage.collectAsState()
    val geoSummary by vm.geoSummary.collectAsState()
    val geoGroups by vm.geoGroups.collectAsState()
    val sitePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importGeo(GeoDataStore.Kind.SITE, it) }
    }
    val ipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.importGeo(GeoDataStore.Kind.IP, it) }
    }
    geoGroups?.let { groups ->
        var query by remember(groups) { mutableStateOf("") }
        val matches = remember(groups, query) { groups.split(", ").filter { it.contains(query, ignoreCase = true) } }
        AlertDialog(
            onDismissRequest = vm::dismissGeoGroups,
            title = { Text("Available rule groups (${matches.size})") },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, label = { Text("Search group") }, singleLine = true)
                    Text(matches.take(250).joinToString(", ") + if (matches.size > 250) " …" else "",
                        modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton(onClick = vm::dismissGeoGroups) { Text("Close") } },
        )
    }

    var showEnrollDialog by remember { mutableStateOf(false) }
    var showReRegisterDialog by remember { mutableStateOf(false) }

    if (showEnrollDialog) {
        EnrollDialog(
            enrollState = enrollState,
            onConfirm = { jwt -> vm.enroll(jwt) },
            onDismiss = {
                vm.resetEnrollState()
                showEnrollDialog = false
            },
        )
    }

    if (showReRegisterDialog) {
        AlertDialog(
            onDismissRequest = { showReRegisterDialog = false },
            title = { Text("Re-register account") },
            text = {
                Text("This will delete the current config and start a new registration. The existing account and keys will be lost.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.clearConfig()
                        showReRegisterDialog = false
                        onReRegister()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text("Delete & Re-register")
                }
            },
            dismissButton = {
                TextButton(onClick = { showReRegisterDialog = false }) { Text("Cancel") }
            },
        )
    }

    LaunchedEffect(enrollState) {
        if (enrollState is EnrollUiState.Success) {
            showEnrollDialog = false
            vm.resetEnrollState()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        // ── Tunnel settings ──────────────────────────────────────────────
        SectionLabel("Tunnel")

        OutlinedTextField(
            value = settings.sni,
            onValueChange = { vm.update(settings.copy(sni = it)) },
            label = { Text("SNI override") },
            placeholder = { Text("consumer-masque.cloudflareclient.com") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        OutlinedTextField(
            value = settings.dnsAddrs,
            onValueChange = { vm.update(settings.copy(dnsAddrs = it)) },
            label = { Text("DNS servers (comma-separated)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        OutlinedTextField(
            value = settings.listenAddr,
            onValueChange = { vm.update(settings.copy(listenAddr = it)) },
            label = { Text("SOCKS5 listen address") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        OutlinedTextField(
            value = settings.upstreamSocks5,
            onValueChange = { vm.update(settings.copy(upstreamSocks5 = it)) },
            label = { Text("Upstream SOCKS5 (tun2socks mode)") },
            placeholder = { Text("100.96.0.1:1080") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        OutlinedTextField(
            value = settings.mtu.toString(),
            onValueChange = { s -> s.toIntOrNull()?.let { vm.update(settings.copy(mtu = it)) } },
            label = { Text("MTU") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Use IPv6 endpoint")
            Switch(
                checked = settings.useIPv6,
                onCheckedChange = { vm.update(settings.copy(useIPv6 = it)) },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Use HTTP/2 (TCP) instead of HTTP/3 (QUIC)")
            Switch(
                checked = settings.useHTTP2,
                onCheckedChange = { vm.update(settings.copy(useHTTP2 = it)) },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Direct TUN (recommended)")
                Text("Single-hop only; disable for local SOCKS5. Reconnect to apply.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = settings.directTunEnabled && settings.upstreamSocks5.isBlank() && !settings.ruleRoutingEnabled,
                enabled = settings.upstreamSocks5.isBlank() && !settings.ruleRoutingEnabled,
                onCheckedChange = { vm.update(settings.copy(directTunEnabled = it)) },
            )
        }

        SectionLabel("Rule routing (experimental)")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Enable Fake-IP rules")
                Text("Selected connections bypass WARP. Reconnect to apply.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = settings.ruleRoutingEnabled,
                onCheckedChange = { vm.update(settings.copy(ruleRoutingEnabled = it)) },
            )
        }
        if (settings.ruleRoutingEnabled) {
            var rulesDraft by remember(settings.routingRules) { mutableStateOf(settings.routingRules) }
            val ruleMessage by vm.ruleMessage.collectAsState()
            OutlinedTextField(
                value = settings.directDnsAddrs,
                onValueChange = { vm.update(settings.copy(directDnsAddrs = it)) },
                label = { Text("Direct DNS (optional)") },
                placeholder = { Text("Inherit DNS servers") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
            )
            OutlinedTextField(
                value = rulesDraft,
                onValueChange = { rulesDraft = it },
                label = { Text("Routing rules · first match wins") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 5,
                maxLines = 12,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { vm.saveRoutingRules(rulesDraft) }, enabled = !geoBusy) { Text("Validate & save rules") }
                TextButton(onClick = {
                    rulesDraft = "GEOIP,private,DIRECT,no-resolve\nGEOSITE,google,WARP\nGEOSITE,cn,DIRECT\nGEOIP,CN,DIRECT\nMATCH,WARP"
                }, enabled = !geoBusy) { Text("CN preset") }
            }
            ruleMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text("DOMAIN, DOMAIN-SUFFIX, IP-CIDR, IP-CIDR6, GEOSITE, GEOIP, MATCH. Targets: DIRECT / WARP. Unmatched traffic uses WARP. Encrypted DNS may bypass Fake-IP.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Text("Geo databases", style = MaterialTheme.typography.titleMedium)
            Text("V2Fly GeoSite and GeoIP. Download/update through the current network, or import compatible .dat files. Only referenced groups are loaded. No database is bundled.",
                style = MaterialTheme.typography.bodySmall)
            for (kind in GeoDataStore.Kind.entries) {
                Text("${kind.fileName} · ${geoSummary[kind] ?: "Checking…"}", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(onClick = { vm.downloadGeo(kind) }, enabled = !geoBusy) { Text(if (geoSummary[kind] == "Not installed") "Download" else "Update") }
                    TextButton(onClick = {
                        if (kind == GeoDataStore.Kind.SITE) sitePicker.launch(arrayOf("*/*"))
                        else ipPicker.launch(arrayOf("*/*"))
                    }, enabled = !geoBusy) { Text("Import") }
                    TextButton(onClick = { vm.showGeoGroups(kind) }, enabled = !geoBusy) { Text("Groups") }
                }
            }
            if (geoBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            geoMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text("Example: GEOSITE,cn,DIRECT · GEOSITE,google,WARP · GEOIP,CN,DIRECT · MATCH,WARP. GeoSite has only groups present in the selected file; US is normally a GeoIP group, not a GeoSite group.",
                style = MaterialTheme.typography.bodySmall)

        }

        // ── Config / Endpoint overrides ──────────────────────────────────
        SectionLabel("Config overrides")

        ConfigTextField(
            label = "Endpoint IPv4 (endpoint_v4)",
            value = config.endpoint_v4,
            onSave = { vm.updateConfigField("endpoint_v4", it) },
        )

        ConfigTextField(
            label = "Endpoint IPv6 (endpoint_v6)",
            value = config.endpoint_v6,
            onSave = { vm.updateConfigField("endpoint_v6", it) },
        )

        ConfigTextField(
            label = "Endpoint H2 IPv4 (endpoint_h2_v4)",
            value = config.endpoint_h2_v4,
            onSave = { vm.updateConfigField("endpoint_h2_v4", it) },
        )

        ConfigTextField(
            label = "Endpoint H2 IPv6 (endpoint_h2_v6)",
            value = config.endpoint_h2_v6,
            onSave = { vm.updateConfigField("endpoint_h2_v6", it) },
        )

        // ── Enroll ───────────────────────────────────────────────────────
        SectionLabel("Account")

        OutlinedButton(
            onClick = { showEnrollDialog = true },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Re-enroll device key")
        }
        Text(
            "Re-enroll refreshes IP addresses and endpoint info from Cloudflare servers. Useful for ZeroTrust where IPv6 may change.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Spacer(Modifier.height(4.dp))

        OutlinedButton(
            onClick = { showReRegisterDialog = true },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
        ) {
            Text("Re-register (delete account)")
        }
        Text(
            "Delete current config and register a new account from scratch.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp),
    )
    HorizontalDivider()
}

@Composable
private fun ConfigTextField(
    label: String,
    value: String,
    onSave: (String) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value) }
    val changed = text != value

    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        trailingIcon = {
            if (changed) {
                TextButton(onClick = { onSave(text) }) { Text("Save") }
            }
        },
    )
}

@Composable
private fun EnrollDialog(
    enrollState: EnrollUiState,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var jwt by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = { if (enrollState !is EnrollUiState.Loading) onDismiss() },
        title = { Text("Re-enroll device key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "This will re-enroll the existing private key with Cloudflare and refresh IP addresses.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "For ZeroTrust, provide a team token (JWT). Leave empty for personal WARP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = jwt,
                    onValueChange = { jwt = it },
                    label = { Text("Team token (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                when (val s = enrollState) {
                    is EnrollUiState.Loading -> {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(Modifier.size(20.dp))
                            Text("Enrolling…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is EnrollUiState.Error -> {
                        val msg = when (s.code) {
                            ErrorCode.NETWORK -> "Network error. Check your connection."
                            ErrorCode.AUTH -> "Authentication failed."
                            ErrorCode.INVALID_PUBKEY -> "Invalid public key — try registering a new account."
                            else -> s.message
                        }
                        Text(msg, color = MaterialTheme.colorScheme.error)
                    }
                    else -> {}
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(jwt.trim()) },
                enabled = enrollState !is EnrollUiState.Loading,
            ) {
                Text("Enroll")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = enrollState !is EnrollUiState.Loading,
            ) {
                Text("Cancel")
            }
        },
    )
}
