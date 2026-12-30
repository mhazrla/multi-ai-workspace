package id.workspace.multiai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.AiProvider
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.DownloadEntry
import id.workspace.multiai.core.PoolLease
import id.workspace.multiai.core.SlotItem
import id.workspace.multiai.core.SlotUsageEstimate
import id.workspace.multiai.core.Strings
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MonitorScreen(
    lang: AppLanguage,
    slots: List<SlotItem>,
    liveLeases: List<PoolLease>,
    usages: Map<String, SlotUsageEstimate>,
    downloads: List<DownloadEntry>,
    onClearDownloads: () -> Unit
) {
    val palette = LocalWorkspacePalette.current
    val liveIds = liveLeases.map { it.slotId }.toSet()

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        item {
            Text(
                text = Strings.tabMonitor(lang),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = Strings.monitorSubtitle(lang),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            OutlinedCard(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = Strings.tr(lang, "Total Slot", "Total Slots"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${slots.size}",
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                    Column {
                        Text(
                            text = Strings.tr(lang, "Proses Hidup", "Live Processes"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${liveLeases.size} / 6",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.statusOk
                        )
                    }
                }
            }
        }

        items(slots, key = { it.slotId }) { slot ->
            val provider = AiProvider.fromId(slot.providerId)
            val isLive = slot.slotId in liveIds
            val est = usages[slot.slotId]
            OutlinedCard(
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${slot.name} (${provider.displayName})",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (isLive) Strings.liveStatus(lang) else Strings.readyStatus(lang),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isLive) palette.statusOk else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (est != null) {
                        val summary = listOf(est.plan, est.usageSummary, est.resetHint)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        Text(
                            text = "[${Strings.estimateBadge(lang)}] $summary (${formatTime(est.updatedAt)})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "[${Strings.estimateBadge(lang)}] ${Strings.tr(lang, "Belum ada data (buka slot untuk memantau)", "No data yet (open slot to probe)")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = Strings.downloadLogTitle(lang),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                if (downloads.isNotEmpty()) {
                    TextButton(onClick = onClearDownloads) {
                        Text(Strings.clearLog(lang))
                    }
                }
            }
        }

        if (downloads.isEmpty()) {
            item {
                Text(
                    text = Strings.noDownloads(lang),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(downloads, key = { it.id }) { entry ->
                OutlinedCard(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = entry.fileName,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "${entry.slotId} · ${formatSize(entry.sizeBytes)} · ${if (entry.success) "OK" else "FAIL"} · ${formatTime(entry.timestamp)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (entry.success) palette.statusOk else palette.statusError
                        )
                    }
                }
            }
        }
    }
}

private fun formatTime(ts: Long): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    return fmt.format(Date(ts))
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    return if (kb < 1024.0) {
        String.format(Locale.US, "%.1f KB", kb)
    } else {
        String.format(Locale.US, "%.2f MB", kb / 1024.0)
    }
}
