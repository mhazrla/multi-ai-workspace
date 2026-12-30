package id.workspace.multiai.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.ApiKeyItem
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.Strings
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import java.util.UUID

@Composable
fun ApiKeyVaultScreen(
    lang: AppLanguage,
    keys: List<ApiKeyItem>,
    onBack: () -> Unit,
    onSaveKey: (ApiKeyItem) -> Unit,
    onDeleteKey: (String) -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val palette = LocalWorkspacePalette.current
    var showAddDialog by remember { mutableStateOf(false) }
    var revealedIds by remember { mutableStateOf(emptySet<String>()) }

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
                text = Strings.apiKeyVaultTitle(lang),
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.padding(horizontal = 16.dp))
        }

        Text(
            text = Strings.apiKeyVaultDesc(lang),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp)
        )

        Button(
            onClick = { showAddDialog = true },
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
        ) {
            Text(Strings.addApiKey(lang))
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(keys, key = { it.id }) { item ->
                val isRevealed = item.id in revealedIds
                val plain = remember(item.encryptedKey, isRevealed) {
                    if (isRevealed) SecureVault.decrypt(item.encryptedKey) else ""
                }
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
                            Text(item.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                item.providerTag,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isRevealed) plain else "••••••••••••••••••••",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (item.note.isNotBlank()) {
                            Text(
                                text = item.note,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                revealedIds = if (isRevealed) revealedIds - item.id else revealedIds + item.id
                            }) {
                                Text(
                                    if (isRevealed) Strings.tr(lang, "Sembunyikan", "Hide")
                                    else Strings.tr(lang, "Lihat", "Show")
                                )
                            }
                            TextButton(onClick = {
                                val secret = SecureVault.decrypt(item.encryptedKey)
                                copySensitive(context, item.label, secret)
                                onCopied(Strings.copied(lang))
                            }) {
                                Text(Strings.copy(lang))
                            }
                            TextButton(onClick = { onDeleteKey(item.id) }) {
                                Text(Strings.delete(lang), color = palette.statusError)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        var label by remember { mutableStateOf("") }
        var tag by remember { mutableStateOf("OpenAI") }
        var rawKey by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text(Strings.addApiKey(lang)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = label,
                        onValueChange = { label = it },
                        label = { Text(Strings.tr(lang, "Nama key", "Key label")) },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = tag,
                        onValueChange = { tag = it },
                        label = { Text("Provider (OpenAI / Anthropic / Gemini)") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = rawKey,
                        onValueChange = { rawKey = it.trim() },
                        label = { Text("API Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation()
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        label = { Text(Strings.tr(lang, "Catatan (opsional)", "Note (optional)")) },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (label.isNotBlank() && rawKey.isNotBlank()) {
                        val enc = SecureVault.encrypt(rawKey)
                        onSaveKey(
                            ApiKeyItem(
                                id = UUID.randomUUID().toString(),
                                label = label.trim(),
                                providerTag = tag.trim().ifBlank { "Custom" },
                                encryptedKey = enc,
                                note = note.trim(),
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                    showAddDialog = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }
}

private fun copySensitive(context: Context, label: String, value: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, value)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
    }
    cm.setPrimaryClip(clip)
}
