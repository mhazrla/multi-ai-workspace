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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.QuotaExceededException
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkLocalDb
import id.workspace.multiai.core.TalkMember
import id.workspace.multiai.core.TalkMessage
import id.workspace.multiai.core.TalkStokItem
import id.workspace.multiai.core.TalkVote
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TalkScreen(
    settings: AppSettings,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lang = settings.language
    val palette = LocalWorkspacePalette.current
    val cfg = settings.talkConfig
    val token = remember(cfg.encryptedToken) { SecureVault.decrypt(cfg.encryptedToken) }

    if (cfg.workerUrl.isBlank() || token.isBlank()) {
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
        ) {
            Text(Strings.talkTitle(lang), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                Strings.talkSetupRequired(lang),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Text("1. Deploy `cloudflare-worker/` ke Cloudflare Workers + D1.", style = MaterialTheme.typography.bodyMedium)
            Text("2. Set `ROOM_TOKEN` (atau `MEMBER_TOKENS`).", style = MaterialTheme.typography.bodyMedium)
            Text("3. Masukkan URL & Token di Pengaturan.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onOpenSettings,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Text(Strings.talkOpenSettings(lang))
            }
        }
        return
    }

    val db = remember { TalkLocalDb(context) }
    var selectedRoom by remember { mutableStateOf("utama") }
    var subTab by remember { mutableIntStateOf(0) } // 0: Chat, 1: Stok, 2: Tim
    var messages by remember { mutableStateOf<List<TalkMessage>>(emptyList()) }
    var members by remember { mutableStateOf<List<TalkMember>>(emptyList()) }
    var stokList by remember { mutableStateOf<List<TalkStokItem>>(emptyList()) }
    var votesMap by remember { mutableStateOf<Map<Long, List<TalkVote>>>(emptyMap()) }
    var syncStatus by remember { mutableStateOf("Sinkron...") }
    var quotaBlocked by remember { mutableStateOf(false) }

    var inputText by remember { mutableStateOf("") }
    var showCreatePoll by remember { mutableStateOf(false) }
    var showCreateApproval by remember { mutableStateOf(false) }
    var showAddStok by remember { mutableStateOf(false) }

    fun reloadFromDb() {
        messages = db.getMessages(selectedRoom)
        members = db.getMembers()
        stokList = db.getStok()
        votesMap = db.getVotesMap()
    }

    suspend fun syncOnce() {
        if (quotaBlocked) return
        val lastRev = db.getLastRev()
        val fp = TalkClient.fingerprint(cfg.workerUrl, token)
        fp.onSuccess { f ->
            syncStatus = "rev ${f.rev}"
            if (f.rev > lastRev) {
                val ch = TalkClient.fetchChanges(cfg.workerUrl, token, lastRev)
                ch.onSuccess { delta ->
                    db.applyChanges(delta)
                    reloadFromDb()
                }.onFailure { err ->
                    if (err is QuotaExceededException) quotaBlocked = true
                    syncStatus = err.message ?: "sync error"
                }
            }
        }.onFailure { err ->
            if (err is QuotaExceededException) quotaBlocked = true
            syncStatus = err.message ?: "offline"
        }
    }

    LaunchedEffect(selectedRoom) {
        reloadFromDb()
        var idleTicks = 0
        while (true) {
            val prevCount = messages.size
            syncOnce()
            idleTicks = if (messages.size == prevCount) idleTicks + 1 else 0
            // Adaptive polling: 12s when active, slows to 30s when quiet (PRD v1.1)
            delay(if (idleTicks >= 3) 30_000L else 12_000L)
        }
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
            Column {
                Text(Strings.talkTitle(lang), style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${cfg.displayName} · $syncStatus",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (quotaBlocked) palette.statusError else palette.statusOk
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("utama", "konten", "teknis").forEach { room ->
                    FilterChip(
                        selected = selectedRoom == room,
                        onClick = { selectedRoom = room },
                        label = { Text("#$room") }
                    )
                }
            }
        }

        if (quotaBlocked) {
            Surface(
                color = palette.statusError.copy(alpha = 0.16f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            ) {
                Text(
                    text = Strings.talkQuotaExceeded(lang),
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.statusError,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 6.dp)
        ) {
            FilterChip(selected = subTab == 0, onClick = { subTab = 0 }, label = { Text("Chat") })
            FilterChip(selected = subTab == 1, onClick = { subTab = 1 }, label = { Text("Stok (${stokList.size})") })
            FilterChip(selected = subTab == 2, onClick = { subTab = 2 }, label = { Text("Tim (${members.size})") })
        }

        when (subTab) {
            0 -> {
                LazyColumn(
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(messages, key = { it.id }) { msg ->
                        TalkMessageCard(
                            msg = msg,
                            votes = votesMap[msg.id].orEmpty(),
                            isAdmin = cfg.role == "admin",
                            accent = MaterialTheme.colorScheme.primary,
                            onVote = { optIdx ->
                                scope.launch {
                                    TalkClient.votePoll(cfg.workerUrl, token, msg.id, optIdx)
                                    syncOnce()
                                }
                            },
                            onApprove = { approved ->
                                scope.launch {
                                    TalkClient.decideApproval(cfg.workerUrl, token, msg.id, approved)
                                    syncOnce()
                                }
                            }
                        )
                    }
                }

                if (members.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        members.take(5).forEach { m ->
                            FilterChip(
                                selected = false,
                                onClick = { inputText = "${inputText}@${m.name} " },
                                label = { Text("@${m.name}") }
                            )
                        }
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    TextButton(onClick = { showCreatePoll = true }) { Text("+Poll") }
                    TextButton(onClick = { showCreateApproval = true }) { Text("+Izin") }
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = { Text(Strings.tr(lang, "Pesan / @sebut...", "Message / @mention...")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val txt = inputText.trim()
                            if (txt.isNotEmpty()) {
                                inputText = ""
                                val mentions = Regex("@([A-Za-z0-9_-]+)").findAll(txt).map { it.groupValues[1] }.toList()
                                scope.launch {
                                    TalkClient.sendMessage(
                                        cfg.workerUrl,
                                        token,
                                        cfg.displayName,
                                        selectedRoom,
                                        txt,
                                        mentions
                                    )
                                    syncOnce()
                                }
                            }
                        },
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(">")
                    }
                }
            }

            1 -> {
                Button(
                    onClick = { showAddStok = true },
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
                ) {
                    Text(Strings.tr(lang, "+ Tambah Stok Konten", "+ Add Content Stock"))
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(stokList, key = { it.id }) { item ->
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
                                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        item.status,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (item.note.isNotBlank()) {
                                    Text(item.note, style = MaterialTheme.typography.bodyMedium)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        val nextStatus = if (item.status == "Menunggu ACC") "Tayang" else "Menunggu ACC"
                                        scope.launch {
                                            TalkClient.upsertStok(cfg.workerUrl, token, item.id, item.title, nextStatus, item.owner, item.note)
                                            syncOnce()
                                        }
                                    }) { Text(Strings.tr(lang, "Ubah Status", "Toggle Status")) }
                                    TextButton(onClick = {
                                        scope.launch {
                                            TalkClient.deleteStok(cfg.workerUrl, token, item.id)
                                            db.deleteStokLocal(item.id)
                                            reloadFromDb()
                                        }
                                    }) { Text(Strings.delete(lang), color = palette.statusError) }
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(members, key = { it.name }) { m ->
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
                                    Text("${m.name} (${m.role})", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        m.divisi.ifBlank { "Umum" },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (m.statusText.isNotBlank()) {
                                    Text(m.statusText, style = MaterialTheme.typography.bodyMedium)
                                }
                                Text(
                                    text = "Last seen: ${m.lastSeen?.take(19)?.replace('T', ' ') ?: "-"}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreatePoll) {
        var q by remember { mutableStateOf("") }
        var opts by remember { mutableStateOf("Opsi A, Opsi B") }
        AlertDialog(
            onDismissRequest = { showCreatePoll = false },
            title = { Text("Buat Polling") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = q, onValueChange = { q = it }, label = { Text("Pertanyaan") })
                    OutlinedTextField(value = opts, onValueChange = { opts = it }, label = { Text("Opsi (pisah koma)") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val options = opts.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    if (q.isNotBlank() && options.size >= 2) {
                        val payload = buildJsonObject {
                            put("poll", buildJsonObject {
                                put("question", q.trim())
                                put("options", JsonArray(options.map { JsonPrimitive(it) }))
                            })
                        }
                        scope.launch {
                            TalkClient.sendMessage(cfg.workerUrl, token, cfg.displayName, selectedRoom, q.trim(), kind = "poll", extraPayload = payload)
                            syncOnce()
                        }
                    }
                    showCreatePoll = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = { TextButton(onClick = { showCreatePoll = false }) { Text(Strings.cancel(lang)) } }
        )
    }

    if (showCreateApproval) {
        var title by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateApproval = false },
            title = { Text("Buat Permintaan Approval") },
            text = {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Deskripsi izin") })
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank()) {
                        val payload = buildJsonObject {
                            put("approval", buildJsonObject {
                                put("title", title.trim())
                                put("status", "pending")
                            })
                        }
                        scope.launch {
                            TalkClient.sendMessage(cfg.workerUrl, token, cfg.displayName, selectedRoom, title.trim(), kind = "approval", extraPayload = payload)
                            syncOnce()
                        }
                    }
                    showCreateApproval = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = { TextButton(onClick = { showCreateApproval = false }) { Text(Strings.cancel(lang)) } }
        )
    }

    if (showAddStok) {
        var title by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddStok = false },
            title = { Text("Tambah Stok Konten") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Judul konten") })
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Catatan") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank()) {
                        scope.launch {
                            TalkClient.upsertStok(cfg.workerUrl, token, null, title.trim(), "Menunggu ACC", cfg.displayName, note.trim())
                            syncOnce()
                        }
                    }
                    showAddStok = false
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = { TextButton(onClick = { showAddStok = false }) { Text(Strings.cancel(lang)) } }
        )
    }
}

@Composable
private fun TalkMessageCard(
    msg: TalkMessage,
    votes: List<TalkVote>,
    isAdmin: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onVote: (Int) -> Unit,
    onApprove: (Boolean) -> Unit
) {
    val palette = LocalWorkspacePalette.current
    val payloadObj = remember(msg.payload) {
        runCatching { Json.parseToJsonElement(msg.payload).jsonObject }.getOrNull()
    }

    OutlinedCard(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(msg.sender, style = MaterialTheme.typography.titleMedium, color = accent)
                Text(
                    msg.createdAt.take(16).replace('T', ' '),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))

            val annotated = remember(msg.text) {
                buildAnnotatedString {
                    val words = msg.text.split(" ")
                    words.forEachIndexed { idx, w ->
                        if (w.startsWith("@") && w.length > 1) {
                            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
                                append(w)
                            }
                        } else {
                            append(w)
                        }
                        if (idx < words.lastIndex) append(" ")
                    }
                }
            }
            if (msg.text.isNotBlank()) {
                Text(annotated, style = MaterialTheme.typography.bodyMedium)
            }

            // Poll card
            payloadObj?.get("poll")?.jsonObject?.let { poll ->
                val options = poll["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
                Spacer(Modifier.height(8.dp))
                options.forEachIndexed { idx, opt ->
                    val count = votes.count { it.optionIndex == idx }
                    OutlinedButton(
                        onClick = { onVote(idx) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        Text("$opt ($count)")
                    }
                }
            }

            // Approval card
            payloadObj?.get("approval")?.jsonObject?.let { app ->
                val status = app["status"]?.jsonPrimitive?.content ?: "pending"
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Approval: $status",
                    style = MaterialTheme.typography.labelMedium,
                    color = when (status) {
                        "approved" -> palette.statusOk
                        "rejected" -> palette.statusError
                        else -> palette.statusProcess
                    }
                )
                if (status == "pending" && isAdmin) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onApprove(false) }) {
                            Text("Tolak", color = palette.statusError)
                        }
                        Button(onClick = { onApprove(true) }) {
                            Text("Setujui")
                        }
                    }
                }
            }
        }
    }
}
