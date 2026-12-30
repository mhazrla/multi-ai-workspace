package id.workspace.multiai.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.ProxyConfig
import id.workspace.multiai.core.ProxyFetcher
import id.workspace.multiai.core.ProxyProtocol
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.SlotProxyMode
import id.workspace.multiai.core.Strings
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxyConfigDialog(
    title: String,
    lang: AppLanguage,
    initialProxy: ProxyConfig,
    ipCheckUrl: String = "",
    showSlotModeSelector: Boolean = false,
    initialSlotMode: SlotProxyMode = SlotProxyMode.INHERIT_GLOBAL,
    onDismiss: () -> Unit,
    onSave: (SlotProxyMode, ProxyConfig) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalWorkspacePalette.current

    var slotMode by remember { mutableStateOf(initialSlotMode) }
    var enabled by remember { mutableStateOf(initialProxy.enabled) }
    var protocol by remember { mutableStateOf(initialProxy.protocol) }
    var host by remember { mutableStateOf(initialProxy.host) }
    var portText by remember { mutableStateOf(initialProxy.port.toString()) }
    var username by remember { mutableStateOf(initialProxy.username) }
    var password by remember {
        mutableStateOf(
            if (initialProxy.encryptedPassword.isNotBlank()) {
                SecureVault.decrypt(initialProxy.encryptedPassword)
            } else {
                ""
            }
        )
    }

    var selectedCountry by remember { mutableStateOf("SG") }
    var isFetchingProxy by remember { mutableStateOf(false) }
    var autoStatus by remember { mutableStateOf<String?>(null) }

    val showFields = if (showSlotModeSelector) slotMode == SlotProxyMode.CUSTOM else enabled

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showSlotModeSelector) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = slotMode == SlotProxyMode.INHERIT_GLOBAL,
                            onClick = { slotMode = SlotProxyMode.INHERIT_GLOBAL },
                            label = { Text(Strings.proxyInheritGlobal(lang)) }
                        )
                        FilterChip(
                            selected = slotMode == SlotProxyMode.DIRECT,
                            onClick = { slotMode = SlotProxyMode.DIRECT },
                            label = { Text(Strings.proxyDirect(lang)) }
                        )
                    }
                    FilterChip(
                        selected = slotMode == SlotProxyMode.CUSTOM,
                        onClick = { slotMode = SlotProxyMode.CUSTOM },
                        label = { Text(Strings.proxyCustom(lang)) }
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(Strings.tr(lang, "Aktifkan Proxy", "Enable Proxy"))
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }

                if (showFields) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProxyProtocol.entries.forEach { proto ->
                            FilterChip(
                                selected = protocol == proto,
                                onClick = { protocol = proto },
                                label = { Text(proto.name) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it.trim() },
                        label = { Text("Host / IP") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter(Char::isDigit) },
                        label = { Text("Port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (protocol == ProxyProtocol.HTTP) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it.trim() },
                            label = { Text(Strings.tr(lang, "Username (opsional)", "Username (optional)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(Strings.tr(lang, "Password (opsional)", "Password (optional)")) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = Strings.socksAuthNote(lang),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Text(
                        text = Strings.tr(lang, "Auto-Select Proxy Publik", "Auto-Select Public Proxy"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = Strings.tr(
                            lang,
                            "Cocok untuk uji coba/cadangan. Proxy publik cepat mati dan kadang kena CAPTCHA.",
                            "Best for testing/fallback. Public proxies may drop or trigger CAPTCHAs."
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ProxyFetcher.SUPPORTED_COUNTRIES.forEach { cc ->
                            FilterChip(
                                selected = selectedCountry == cc,
                                onClick = { selectedCountry = cc },
                                label = { Text(cc) }
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isFetchingProxy = true
                                autoStatus = Strings.tr(lang, "Menguji proxy...", "Testing proxies...")
                                val res = ProxyFetcher.fetchAndSelectFastest(
                                    context = context,
                                    countryCode = selectedCountry,
                                    protocol = protocol,
                                    customIpCheckUrl = ipCheckUrl
                                )
                                isFetchingProxy = false
                                if (res.success && res.proxy != null) {
                                    host = res.proxy.host
                                    portText = res.proxy.port.toString()
                                    username = ""
                                    password = ""
                                    autoStatus = "OK: ${res.proxy.host}:${res.proxy.port} (IP ${res.exitIp}, ${res.latencyMs}ms)"
                                } else {
                                    autoStatus = res.errorMessage
                                }
                            }
                        },
                        enabled = !isFetchingProxy,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(Strings.tr(lang, "Cari & Pilih Tercepat", "Find & Select Fastest"))
                    }
                    if (isFetchingProxy) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    autoStatus?.let { statusText ->
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (statusText.startsWith("OK:")) palette.statusOk else palette.statusError
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val parsedPort = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 8080
                val isEnabled = if (showSlotModeSelector) slotMode == SlotProxyMode.CUSTOM else enabled
                val encPass = if (protocol == ProxyProtocol.HTTP && password.isNotEmpty()) {
                    SecureVault.encrypt(password)
                } else {
                    ""
                }
                val cfg = ProxyConfig(
                    enabled = isEnabled,
                    protocol = protocol,
                    host = host.trim(),
                    port = parsedPort,
                    username = if (protocol == ProxyProtocol.HTTP) username.trim() else "",
                    encryptedPassword = encPass
                )
                onSave(slotMode, cfg)
            }) {
                Text(Strings.save(lang))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(Strings.cancel(lang))
            }
        }
    )
}
