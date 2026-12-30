package id.workspace.multiai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.AiProvider
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.BroadcastTemplate
import id.workspace.multiai.core.SlotItem
import id.workspace.multiai.core.Strings
import id.workspace.multiai.ui.theme.LocalWorkspacePalette

data class BroadcastQueueState(
    val jobId: String,
    val prompt: String,
    val queueSlotIds: List<String>,
    val currentIndex: Int,
    val results: Map<String, String>, // slotId -> "OK" | "FAIL" | "CANCEL"
    val running: Boolean
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BroadcastScreen(
    lang: AppLanguage,
    slots: List<SlotItem>,
    templates: List<BroadcastTemplate>,
    queueState: BroadcastQueueState?,
    onBack: () -> Unit,
    onAddTemplate: (String, String) -> Unit,
    onStartBroadcast: (String, List<SlotItem>) -> Unit,
    onCancelBroadcast: () -> Unit,
    onRetryFailed: () -> Unit
) {
    val palette = LocalWorkspacePalette.current
    var prompt by remember { mutableStateOf("") }
    var selectedIds by remember(slots) { mutableStateOf(emptySet<String>()) }
    var filterProvider by remember { mutableStateOf<AiProvider?>(null) }
    var showAddTemplateDialog by remember { mutableStateOf(false) }

    val filteredSlots = remember(slots, filterProvider) {
        if (filterProvider == null) slots else slots.filter { it.providerId == filterProvider?.id }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("‹ ${Strings.back(lang)}") }
            Text(
                text = Strings.broadcastTitle(lang),
                style = MaterialTheme.typography.titleLarge
            )
            TextButton(onClick = { showAddTemplateDialog = true }) {
                Text(Strings.addTemplate(lang))
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                Text(
                    text = Strings.broadcastAssistedHint(lang),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    templates.forEach { tpl ->
                        FilterChip(
                            selected = prompt == tpl.body,
                            onClick = { prompt = tpl.body },
                            label = { Text(tpl.title) }
                        )
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text(Strings.tr(lang, "Tulis prompt broadcast", "Enter broadcast prompt")) },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            if (queueState != null) {
                item {
                    OutlinedCard(
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = if (queueState.running) {
                                    Strings.tr(
                                        lang,
                                        "Berjalan: ${queueState.currentIndex + 1} / ${queueState.queueSlotIds.size}",
                                        "Running: ${queueState.currentIndex + 1} / ${queueState.queueSlotIds.size}"
                                    )
                                } else {
                                    Strings.tr(lang, "Broadcast Selesai", "Broadcast Finished")
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Spacer(Modifier.height(6.dp))
                            queueState.queueSlotIds.forEach { sid ->
                                val sName = slots.firstOrNull { it.slotId == sid }?.name ?: sid
                                val st = queueState.results[sid] ?: Strings.tr(lang, "Menunggu", "Pending")
                                val color = when (st) {
                                    "OK" -> palette.statusOk
                                    "FAIL", "CANCEL" -> palette.statusError
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(sName, style = MaterialTheme.typography.bodyMedium)
                                    Text(st, style = MaterialTheme.typography.labelMedium, color = color)
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (queueState.running) {
                                    OutlinedButton(onClick = onCancelBroadcast) {
                                        Text(Strings.broadcastCancel(lang))
                                    }
                                } else if (queueState.results.values.any { it == "FAIL" }) {
                                    Button(onClick = onRetryFailed) {
                                        Text(Strings.broadcastRetryFailed(lang))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = filterProvider == null,
                        onClick = { filterProvider = null },
                        label = { Text(Strings.tr(lang, "Semua AI", "All AI")) }
                    )
                    AiProvider.entries.forEach { p ->
                        FilterChip(
                            selected = filterProvider == p,
                            onClick = { filterProvider = p },
                            label = { Text(p.displayName) }
                        )
                    }
                }
            }

            items(filteredSlots, key = { it.slotId }) { slot ->
                val checked = slot.slotId in selectedIds
                OutlinedCard(
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selectedIds = if (checked) selectedIds - slot.slotId else selectedIds + slot.slotId
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                selectedIds = if (isChecked) selectedIds + slot.slotId else selectedIds - slot.slotId
                            }
                        )
                        Column {
                            Text(slot.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                AiProvider.fromId(slot.providerId).displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            item {
                val chosen = slots.filter { it.slotId in selectedIds }
                Button(
                    onClick = { onStartBroadcast(prompt.trim(), chosen) },
                    enabled = prompt.isNotBlank() && chosen.isNotEmpty() && queueState?.running != true,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text(Strings.broadcastStart(lang, chosen.size))
                }
            }
        }
    }

    if (showAddTemplateDialog) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf(prompt) }
        AlertDialog(
            onDismissRequest = { showAddTemplateDialog = false },
            title = { Text(Strings.addTemplate(lang)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text(Strings.tr(lang, "Judul singkat", "Short title")) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = body,
                        onValueChange = { body = it },
                        label = { Text(Strings.tr(lang, "Isi prompt", "Prompt body")) },
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank() && body.isNotBlank()) {
                        onAddTemplate(title.trim(), body.trim())
                    }
                    showAddTemplateDialog = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { showAddTemplateDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }
}
