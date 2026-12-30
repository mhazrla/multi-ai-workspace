package id.workspace.multiai.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.workspace.multiai.BuildConfig
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.AppThemeId
import id.workspace.multiai.core.LayoutMode
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.WebViewStatus

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    webViewStatus: WebViewStatus,
    onSelectTheme: (AppThemeId) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectLayout: (LayoutMode) -> Unit,
    onToggleKeepAlive: (Boolean) -> Unit,
    onOpenBatteryOptimization: () -> Unit
) {
    val lang = settings.language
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
            headlineContent = { Text(Strings.tr(lang, "Proxy & Cek IP", "Proxy & IP Check")) },
            supportingContent = { Text(Strings.networkDesc(lang)) }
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

        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        SectionHeader(Strings.aboutSection(lang))
        ListItem(
            headlineContent = { Text("Multi-AI Workspace") },
            supportingContent = {
                Text("v${BuildConfig.VERSION_NAME} (code ${BuildConfig.VERSION_CODE}) · ${BuildConfig.APPLICATION_ID}")
            }
        )
        ListItem(
            headlineContent = { Text(Strings.webViewLabel(lang)) },
            supportingContent = {
                Text("${webViewStatus.packageName} (${webViewStatus.versionName})")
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
