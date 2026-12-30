package id.workspace.multiai.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.PasswordVisualTransformation
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkServerConfig
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.workspace.multiai.BuildConfig
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.AppThemeId
import id.workspace.multiai.core.IpCheckResult
import id.workspace.multiai.core.LayoutMode
import id.workspace.multiai.core.ProxyConfig
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.UpdateManifest
import id.workspace.multiai.core.WebViewStatus
import id.workspace.multiai.ui.components.ProxyConfigDialog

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
    onUpdateTalkConfig: (TalkServerConfig) -> Unit
) {
    val lang = settings.language
    val scope = rememberCoroutineScope()
    var showGlobalProxyDialog by remember { mutableStateOf(false) }
    var showIpUrlDialog by remember { mutableStateOf(false) }
    var showManifestUrlDialog by remember { mutableStateOf(false) }
    var showTalkConfigDialog by remember { mutableStateOf(false) }
    var talkTestResult by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp)
    ) {
        Text(
            text = Strings.tabSettings(lang),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        SectionHeader(Strings.appearanceSection(lang))
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(Strings.themeLabel(lang), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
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
            Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.height(8.dp))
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

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        SectionHeader(Strings.networkSection(lang))
        ListItem(
            headlineContent = { Text(Strings.globalProxyLabel(lang)) },
            supportingContent = {
                Text(
                    if (settings.globalProxy.isValid) settings.globalProxy.shortLabel()
                    else Strings.proxyDirect(lang)
                )
            },
            modifier = Modifier.clickable { showGlobalProxyDialog = true }
        )
        ListItem(
            headlineContent = { Text(Strings.ipCheckUrlLabel(lang)) },
            supportingContent = {
                Text(settings.ipCheckUrl.ifBlank { "Default (api.ipify.org)" })
            },
            modifier = Modifier.clickable { showIpUrlDialog = true }
        )
        ListItem(
            headlineContent = { Text(Strings.checkIpLabel(lang)) },
            supportingContent = {
                when {
                    isCheckingIp -> Text(Strings.tr(lang, "Mengecek...", "Checking..."))
                    ipCheckResult == null -> Text(Strings.tr(lang, "Ketuk untuk cek IP keluar & VPN", "Tap to check exit IP & VPN"))
                    ipCheckResult.success -> Text("IP: ${ipCheckResult.ip} · ${ipCheckResult.viaProxy} · VPN: ${if (ipCheckResult.vpnActive) "ON" else "OFF"}")
                    else -> Text("${Strings.proxyFailedBlocked(lang)} (${ipCheckResult.errorMessage})")
                }
            },
            modifier = Modifier.clickable(enabled = !isCheckingIp, onClick = onRunIpCheck)
        )
        if (isCheckingIp) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        SectionHeader("Muse Talk (Cloudflare D1)")
        ListItem(
            headlineContent = { Text(Strings.tr(lang, "Konfigurasi Server Worker", "Worker Server Config")) },
            supportingContent = {
                Text(
                    if (settings.talkConfig.workerUrl.isBlank()) Strings.tr(lang, "Belum diatur", "Not configured")
                    else "${settings.talkConfig.workerUrl} (${settings.talkConfig.displayName})"
                )
            },
            modifier = Modifier.clickable { showTalkConfigDialog = true }
        )
        ListItem(
            headlineContent = { Text(Strings.talkTestConnection(lang)) },
            supportingContent = {
                Text(talkTestResult ?: Strings.tr(lang, "Ketuk untuk uji /health lalu /fingerprint", "Tap to test /health then /fingerprint"))
            },
            modifier = Modifier.clickable {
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

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        SectionHeader(Strings.powerSection(lang))
        ListItem(
            headlineContent = { Text(Strings.keepAliveLabel(lang)) },
            supportingContent = { Text(Strings.keepAliveDesc(lang)) },
            trailingContent = {
                Switch(
                    checked = settings.keepAliveEnabled,
                    onCheckedChange = onToggleKeepAlive
                )
            }
        )
        ListItem(
            headlineContent = { Text(Strings.batteryOptLabel(lang)) },
            supportingContent = { Text(Strings.batteryOptDesc(lang)) },
            modifier = Modifier.clickable(onClick = onOpenBatteryOptimization)
        )
        ListItem(
            headlineContent = { Text(Strings.apiKeyVaultTitle(lang)) },
            supportingContent = { Text(Strings.apiKeyVaultDesc(lang)) },
            modifier = Modifier.clickable(onClick = onOpenApiKeyVault)
        )

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        SectionHeader(Strings.aboutSection(lang))
        ListItem(
            headlineContent = { Text("Multi-AI Workspace") },
            supportingContent = {
                Text("v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) · ${BuildConfig.APPLICATION_ID}")
            }
        )
        ListItem(
            headlineContent = { Text(Strings.checkUpdateLabel(lang)) },
            supportingContent = {
                Text(
                    if (updateProgress != null) "${(updateProgress * 100).toInt()}%"
                    else settings.updateManifestUrl
                )
            },
            modifier = Modifier.clickable(enabled = updateProgress == null, onClick = onCheckUpdate)
        )
        if (updateProgress != null) {
            LinearProgressIndicator(
                progress = { updateProgress },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }
        ListItem(
            headlineContent = { Text(Strings.tr(lang, "URL Manifest Update", "Update Manifest URL")) },
            supportingContent = { Text(settings.updateManifestUrl) },
            modifier = Modifier.clickable { showManifestUrlDialog = true }
        )
        ListItem(
            headlineContent = { Text(Strings.webViewLabel(lang)) },
            supportingContent = {
                Text("${webViewStatus.packageName} (${webViewStatus.versionName})")
            }
        )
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
                    placeholder = { Text("https://worker-kamu.workers.dev/ip") },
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
                        placeholder = { Text("https://muse-talk.akun.workers.dev") },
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
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}
