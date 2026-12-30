package id.workspace.multiai.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import id.workspace.multiai.BuildConfig
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.AppThemeId
import id.workspace.multiai.core.AutoApproveMode
import id.workspace.multiai.core.IpCheckResult
import id.workspace.multiai.core.LayoutMode
import id.workspace.multiai.core.ProxyConfig
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkServerConfig
import id.workspace.multiai.core.UpdateManifest
import id.workspace.multiai.core.WebViewStatus
import id.workspace.multiai.ui.components.AppIcons
import id.workspace.multiai.ui.components.ProxyConfigDialog
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    webViewStatus: WebViewStatus,
    ipCheckResult: IpCheckResult?,
    isCheckingIp: Boolean,
    updateProgress: Float?,
    availableUpdate: UpdateManifest?,
    onSelectTheme: (AppThemeId) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectLayout: (LayoutMode) -> Unit,
    onUpdateGlobalProxy: (ProxyConfig) -> Unit,
    onUpdateIpCheckUrl: (String) -> Unit,
    onRunIpCheck: () -> Unit,
    onUpdateManifestUrl: (String) -> Unit,
    onCheckUpdate: () -> Unit,
    onInstallAvailableUpdate: (UpdateManifest) -> Unit,
    onDismissAvailableUpdate: () -> Unit,
    onToggleKeepAlive: (Boolean) -> Unit,
    onOpenBatteryOptimization: () -> Unit,
    onOpenApiKeyVault: () -> Unit,
    onUpdateTalkConfig: (TalkServerConfig) -> Unit,
    onUpdateAutoApprove: (AutoApproveMode, String) -> Unit,
    onTogglePrivacyIsolation: (Boolean) -> Unit
) {
    val lang = settings.language
    val scope = rememberCoroutineScope()
    var showGlobalProxyDialog by remember { mutableStateOf(false) }
    var showIpUrlDialog by remember { mutableStateOf(false) }
    var showManifestUrlDialog by remember { mutableStateOf(false) }
    var showTalkConfigDialog by remember { mutableStateOf(false) }
    var showAutoApproveDialog by remember { mutableStateOf(false) }
    var talkTestResult by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = Strings.tabSettings(lang),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground
        )

        SettingsGroupCard(title = Strings.appearanceSection(lang)) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(Strings.themeLabel(lang), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppThemeId.entries.forEach { t ->
                        FilterChip(
                            selected = settings.themeId == t,
                            onClick = { onSelectTheme(t) },
                            label = { Text(if (lang == AppLanguage.EN) t.labelEn else t.labelId) }
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(Strings.languageLabel(lang), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = lang == AppLanguage.ID,
                        onClick = { onSelectLanguage(AppLanguage.ID) },
                        label = { Text("Indonesia") }
                    )
                    FilterChip(
                        selected = lang == AppLanguage.EN,
                        onClick = { onSelectLanguage(AppLanguage.EN) },
                        label = { Text("English") }
                    )
                }

                Spacer(Modifier.height(12.dp))
                Text(Strings.layoutLabel(lang), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.layoutMode == LayoutMode.GRID,
                        onClick = { onSelectLayout(LayoutMode.GRID) },
                        label = { Text("Grid") }
                    )
                    FilterChip(
                        selected = settings.layoutMode == LayoutMode.LIST,
                        onClick = { onSelectLayout(LayoutMode.LIST) },
                        label = { Text("List") }
                    )
                }
            }
        }

        SettingsGroupCard(title = Strings.networkSection(lang)) {
            GroupedListItem(
                headline = Strings.globalProxyLabel(lang),
                supporting = if (settings.globalProxy.isValid) settings.globalProxy.shortLabel() else Strings.proxyDirect(lang),
                leading = { Icon(AppIcons.Globe, contentDescription = null) },
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = { showGlobalProxyDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.ipCheckUrlLabel(lang),
                supporting = settings.ipCheckUrl.ifBlank { "Default (api.ipify.org)" },
                leading = { Icon(AppIcons.Info, contentDescription = null) },
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = { showIpUrlDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.checkIpLabel(lang),
                supporting = when {
                    isCheckingIp -> Strings.tr(lang, "Mengecek...", "Checking...")
                    ipCheckResult == null -> Strings.tr(lang, "Ketuk untuk cek IP keluar & VPN", "Tap to check exit IP & VPN")
                    ipCheckResult.success -> "IP: ${ipCheckResult.ip} · ${ipCheckResult.viaProxy} · VPN: ${if (ipCheckResult.vpnActive) "ON" else "OFF"}"
                    else -> "${Strings.proxyFailedBlocked(lang)} (${ipCheckResult.errorMessage})"
                },
                leading = { Icon(AppIcons.Monitor, contentDescription = null) },
                onClick = if (!isCheckingIp) onRunIpCheck else null
            )
            if (isCheckingIp) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp))
            }
        }

        SettingsGroupCard(title = "Muse Talk (Cloudflare D1)") {
            GroupedListItem(
                headline = Strings.tr(lang, "Konfigurasi Server Worker", "Worker Server Config"),
                supporting = if (settings.talkConfig.workerUrl.isBlank()) Strings.tr(lang, "Belum diatur", "Not configured")
                else "${settings.talkConfig.workerUrl} (${settings.talkConfig.displayName})",
                leading = { Icon(AppIcons.Chat, contentDescription = null) },
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = { showTalkConfigDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.talkTestConnection(lang),
                supporting = talkTestResult ?: Strings.tr(lang, "Ketuk untuk uji /health lalu /fingerprint", "Tap to test /health then /fingerprint"),
                leading = { Icon(AppIcons.Refresh, contentDescription = null) },
                onClick = {
                    val cfg = settings.talkConfig
                    val tok = SecureVault.decrypt(cfg.encryptedToken)
                    if (cfg.workerUrl.isBlank() || tok.isBlank()) {
                        talkTestResult = Strings.tr(lang, "URL dan token wajib diisi.", "URL and token are required.")
                    } else {
                        talkTestResult = Strings.tr(lang, "Menguji...", "Testing...")
                        scope.launch {
                            val res = TalkClient.testConnection(cfg.workerUrl, tok)
                            talkTestResult = res.fold(
                                onSuccess = { fp -> "OK · actor=${fp.actor} (${fp.role}) · rev=${fp.rev}" },
                                onFailure = { err -> "Gagal: ${err.message}" }
                            )
                        }
                    }
                }
            )
        }

        SettingsGroupCard(title = Strings.tr(lang, "Otomasi & Privasi", "Automation & Privacy")) {
            val approveSummary = when (settings.autoApproveMode) {
                AutoApproveMode.OFF -> Strings.tr(lang, "Mati", "Off")
                AutoApproveMode.ALL -> Strings.tr(lang, "Semua (ALL)", "All cards (ALL)")
                AutoApproveMode.CUSTOM_URL -> Strings.tr(
                    lang,
                    "Custom URL (${settings.autoApproveUrls.ifBlank { "-" }})",
                    "Custom URL (${settings.autoApproveUrls.ifBlank { "-" }})"
                )
            }
            GroupedListItem(
                headline = Strings.tr(lang, "Auto-Approve Kartu Izin", "Auto-Approve Permission Cards"),
                supporting = approveSummary,
                leading = { Icon(AppIcons.Check, contentDescription = null) },
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = { showAutoApproveDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(Strings.tr(lang, "Privacy Isolation", "Privacy Isolation")) },
                supportingContent = {
                    Text(
                        Strings.tr(
                            lang,
                            "Blokir Geolocation & kebocoran WebRTC saat proxy aktif",
                            "Block Geolocation & WebRTC IP leak while proxy is active"
                        )
                    )
                },
                leadingContent = { Icon(AppIcons.Globe, contentDescription = null) },
                trailingContent = {
                    Switch(
                        checked = settings.privacyIsolationEnabled,
                        onCheckedChange = onTogglePrivacyIsolation
                    )
                }
            )
        }

        SettingsGroupCard(title = Strings.powerSection(lang)) {
            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text(Strings.keepAliveLabel(lang)) },
                supportingContent = { Text(Strings.keepAliveDesc(lang)) },
                leadingContent = { Icon(AppIcons.Power, contentDescription = null) },
                trailingContent = {
                    Switch(
                        checked = settings.keepAliveEnabled,
                        onCheckedChange = onToggleKeepAlive
                    )
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.batteryOptLabel(lang),
                supporting = Strings.batteryOptDesc(lang),
                leading = { Icon(AppIcons.Settings, contentDescription = null) },
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = onOpenBatteryOptimization
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.apiKeyVaultTitle(lang),
                supporting = Strings.apiKeyVaultDesc(lang),
                leading = { Icon(AppIcons.Key, contentDescription = null) },
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = onOpenApiKeyVault
            )
        }

        SettingsGroupCard(title = Strings.aboutSection(lang)) {
            GroupedListItem(
                headline = "Slotra",
                supporting = "v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) · ${BuildConfig.APPLICATION_ID}",
                leading = { Icon(AppIcons.Info, contentDescription = null) }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.checkUpdateLabel(lang),
                supporting = if (updateProgress != null) "${(updateProgress * 100).toInt()}%" else settings.updateManifestUrl,
                leading = { Icon(AppIcons.Refresh, contentDescription = null) },
                onClick = if (updateProgress == null) onCheckUpdate else null
            )
            if (updateProgress != null) {
                LinearProgressIndicator(
                    progress = { updateProgress },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.tr(lang, "URL Manifest Update", "Update Manifest URL"),
                supporting = settings.updateManifestUrl,
                trailing = { Icon(AppIcons.ChevronRight, contentDescription = null) },
                onClick = { showManifestUrlDialog = true }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            GroupedListItem(
                headline = Strings.webViewLabel(lang),
                supporting = "${webViewStatus.packageName} (${webViewStatus.versionName})"
            )
        }
        Spacer(Modifier.height(12.dp))
    }

    if (showGlobalProxyDialog) {
        ProxyConfigDialog(
            title = Strings.globalProxyLabel(lang),
            lang = lang,
            initialProxy = settings.globalProxy,
            ipCheckUrl = settings.ipCheckUrl,
            showSlotModeSelector = false,
            onDismiss = { showGlobalProxyDialog = false },
            onSave = { _, cfg ->
                onUpdateGlobalProxy(cfg)
                showGlobalProxyDialog = false
            }
        )
    }

    if (showIpUrlDialog) {
        var text by remember(settings.ipCheckUrl) { mutableStateOf(settings.ipCheckUrl) }
        AlertDialog(
            onDismissRequest = { showIpUrlDialog = false },
            title = { Text(Strings.ipCheckUrlLabel(lang)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("https://your-worker.workers.dev/ip") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateIpCheckUrl(text.trim())
                    showIpUrlDialog = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { showIpUrlDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    if (showAutoApproveDialog) {
        var pickedMode by remember(settings.autoApproveMode) { mutableStateOf(settings.autoApproveMode) }
        var customUrls by remember(settings.autoApproveUrls) { mutableStateOf(settings.autoApproveUrls) }
        AlertDialog(
            onDismissRequest = { showAutoApproveDialog = false },
            title = { Text(Strings.tr(lang, "Auto-Approve Kartu Izin", "Auto-Approve Cards")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            AutoApproveMode.OFF to Strings.tr(lang, "Mati", "Off"),
                            AutoApproveMode.ALL to Strings.tr(lang, "Semua (ALL)", "All"),
                            AutoApproveMode.CUSTOM_URL to "Custom URL"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = pickedMode == mode,
                                onClick = { pickedMode = mode },
                                label = { Text(label) }
                            )
                        }
                    }
                    if (pickedMode == AutoApproveMode.CUSTOM_URL) {
                        OutlinedTextField(
                            value = customUrls,
                            onValueChange = { customUrls = it },
                            label = { Text(Strings.tr(lang, "Daftar URL / Domain", "Allowed URLs / Domains")) },
                            placeholder = { Text("muse.ai, docs.google.com, github.com") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else if (pickedMode == AutoApproveMode.ALL) {
                        Text(
                            Strings.tr(
                                lang,
                                "Semua kartu Allow/Setujui yang terdeteksi akan disetujui otomatis.",
                                "All detected Allow/Approve cards will be accepted automatically."
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateAutoApprove(pickedMode, customUrls.trim())
                        showAutoApproveDialog = false
                    }
                ) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { showAutoApproveDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    if (showManifestUrlDialog) {
        var text by remember(settings.updateManifestUrl) { mutableStateOf(settings.updateManifestUrl) }
        AlertDialog(
            onDismissRequest = { showManifestUrlDialog = false },
            title = { Text("Update Manifest URL") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (text.isNotBlank()) onUpdateManifestUrl(text.trim())
                    showManifestUrlDialog = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { showManifestUrlDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    if (showTalkConfigDialog) {
        var workerUrl by remember(settings.talkConfig.workerUrl) { mutableStateOf(settings.talkConfig.workerUrl) }
        var displayName by remember(settings.talkConfig.displayName) { mutableStateOf(settings.talkConfig.displayName) }
        var rawToken by remember(settings.talkConfig.encryptedToken) {
            mutableStateOf(SecureVault.decrypt(settings.talkConfig.encryptedToken))
        }
        AlertDialog(
            onDismissRequest = { showTalkConfigDialog = false },
            title = { Text("Muse Talk (Cloudflare D1)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = workerUrl,
                        onValueChange = { workerUrl = it.trim() },
                        label = { Text("Worker URL") },
                        placeholder = { Text("https://your-worker.workers.dev") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = rawToken,
                        onValueChange = { rawToken = it.trim() },
                        label = { Text("Room / Member Token") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text(Strings.tr(lang, "Nama Tampil", "Display Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val enc = if (rawToken.isNotBlank()) SecureVault.encrypt(rawToken) else ""
                    onUpdateTalkConfig(
                        TalkServerConfig(
                            workerUrl = workerUrl.trim().trimEnd('/'),
                            encryptedToken = enc,
                            displayName = displayName.trim().ifBlank { "Owner" },
                            role = settings.talkConfig.role
                        )
                    )
                    showTalkConfigDialog = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { showTalkConfigDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    availableUpdate?.let { manifest ->
        AlertDialog(
            onDismissRequest = onDismissAvailableUpdate,
            title = { Text(Strings.updateAvailable(lang, manifest.versionName)) },
            text = {
                Text(
                    buildString {
                        append("VersionCode: ${manifest.versionCode}\n")
                        append("SHA-256: ${manifest.sha256.take(16)}...\n")
                        if (manifest.notes.isNotBlank()) {
                            append("\n${manifest.notes}")
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = { onInstallAvailableUpdate(manifest) }) {
                    Text(Strings.installUpdate(lang))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissAvailableUpdate) {
                    Text(Strings.cancel(lang))
                }
            }
        )
    }
}

@Composable
private fun SettingsGroupCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
        ) {
            Column(content = content)
        }
    }
}

@Composable
private fun GroupedListItem(
    headline: String,
    supporting: String,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(headline) },
        supportingContent = { Text(supporting) },
        leadingContent = leading,
        trailingContent = trailing,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    )
}
