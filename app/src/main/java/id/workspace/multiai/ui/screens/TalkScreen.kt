package id.workspace.multiai.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.QuotaExceededException
import id.workspace.multiai.core.SecureVault
import id.workspace.multiai.core.SlotItem
import id.workspace.multiai.core.SlotProfileCache
import id.workspace.multiai.core.Strings
import id.workspace.multiai.core.TalkClient
import id.workspace.multiai.core.TalkLocalDb
import id.workspace.multiai.core.TalkMember
import id.workspace.multiai.core.TalkMessage
import id.workspace.multiai.core.TalkRoom
import id.workspace.multiai.core.TalkStokItem
import id.workspace.multiai.core.TalkVote
import id.workspace.multiai.service.TalkSyncBus
import id.workspace.multiai.ui.components.AppIcons
import id.workspace.multiai.ui.components.SlotAvatar
import id.workspace.multiai.ui.theme.LocalWorkspacePalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private val LocalTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
private val LocalDateTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())

private fun formatIsoToLocalTime(iso: String?): String {
    if (iso.isNullOrBlank()) return ""
    return runCatching {
        Instant.parse(iso.trim()).atZone(ZoneId.systemDefault()).format(LocalTimeFormatter)
    }.getOrElse {
        if (iso.length >= 16) iso.substring(11, 16) else ""
    }
}

private fun formatIsoToLocalDateTime(iso: String?): String {
    if (iso.isNullOrBlank()) return "-"
    return runCatching {
        Instant.parse(iso.trim()).atZone(ZoneId.systemDefault()).format(LocalDateTimeFormatter)
    }.getOrElse {
        iso.take(16).replace('T', ' ').ifBlank { "-" }
    }
}

private val MemberAvatarPalette = listOf(
    Color(0xFF4F46E5),
    Color(0xFF0891B2),
    Color(0xFF059669),
    Color(0xFFD97706),
    Color(0xFFDB2777),
    Color(0xFF7C3AED)
)

private val RoomColorPresets = listOf(
    "#059669",
    "#4F46E5",
    "#0891B2",
    "#D97706",
    "#DB2777",
    "#7C3AED"
)

private fun parseRoomColor(hex: String): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }
        .getOrDefault(Color(0xFF059669))

private fun parseAssignedMembers(raw: String): List<String> =
    runCatching {
        Json.parseToJsonElement(raw).jsonArray.mapNotNull { it.jsonPrimitive.content.trim().ifBlank { null } }
    }.getOrDefault(emptyList())

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TalkScreen(
    settings: AppSettings,
    slots: List<SlotItem>,
    profiles: Map<String, SlotProfileCache>,
    onOpenSettings: () -> Unit,
    onInChatRoomChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lang = settings.language
    val palette = LocalWorkspacePalette.current
    val cfg = settings.talkConfig
    val token = remember(cfg.encryptedToken) { SecureVault.decrypt(cfg.encryptedToken) }

    if (cfg.workerUrl.isBlank() || token.isBlank()) {
        LaunchedEffect(Unit) { onInChatRoomChanged(false) }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("Slotra Talk", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        Strings.talkSetupRequired(lang),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("1. Deploy folder cloudflare-worker/ ke Cloudflare.", style = MaterialTheme.typography.bodyMedium)
                    Text("2. Set ROOM_TOKEN (atau MEMBER_TOKENS).", style = MaterialTheme.typography.bodyMedium)
                    Text("3. Masukkan URL Worker & Token di Pengaturan.", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text(Strings.talkOpenSettings(lang))
                    }
                }
            }
        }
        return
    }

    val db = remember { TalkLocalDb(context) }
    var selectedRoom by remember { mutableStateOf("utama") }
    var viewMode by remember { mutableIntStateOf(0) } // 0: Inbox, 1: Stok, 2: Tim, 3: Active Chat Room
    var rooms by remember { mutableStateOf<List<TalkRoom>>(emptyList()) }
    var messages by remember { mutableStateOf<List<TalkMessage>>(emptyList()) }
    var lastMessageByRoom by remember { mutableStateOf<Map<String, TalkMessage>>(emptyMap()) }
    var members by remember { mutableStateOf<List<TalkMember>>(emptyList()) }
    var stokList by remember { mutableStateOf<List<TalkStokItem>>(emptyList()) }
    var votesMap by remember { mutableStateOf<Map<Long, List<TalkVote>>>(emptyMap()) }
    var syncStatus by remember { mutableStateOf("Menghubungkan...") }
    var isConnected by remember { mutableStateOf(false) }
    var quotaBlocked by remember { mutableStateOf(false) }

    var inputText by remember { mutableStateOf("") }
    var showTagPicker by remember { mutableStateOf(false) }
    var showAttachSheet by remember { mutableStateOf(false) }
    var showCreatePoll by remember { mutableStateOf(false) }
    var showCreateApproval by remember { mutableStateOf(false) }
    var showAddStok by remember { mutableStateOf(false) }
    var showRoomDialog by remember { mutableStateOf(false) }
    var editingRoom by remember { mutableStateOf<TalkRoom?>(null) }
    var editingMember by remember { mutableStateOf<TalkMember?>(null) }
    var stokFilter by remember { mutableStateOf("Semua") }

    val memberDivisiMap = remember(members, slots, profiles) {
        val map = mutableMapOf<String, String>()
        members.forEach { m ->
            val d = m.divisi.trim()
            if (m.name.isNotBlank() && d.isNotBlank()) {
                map[m.name.trim().lowercase()] = d
            }
        }
        // Override with tag set on Muse accounts in the Akun tab
        val slotTagByIndex = mutableMapOf<Int, String>()
        slots.forEach { s ->
            val tag = s.tag.trim()
            if (tag.isNotBlank()) {
                if (s.providerId == "muse") slotTagByIndex[s.index] = tag
                val effectiveName = if (s.customRenamed) s.name else (profiles[s.slotId]?.detectedName?.ifBlank { s.name } ?: s.name)
                listOf(s.name, effectiveName, effectiveName.replace(" ", "-"), "Muse-${s.index}")
                    .map { it.trim().lowercase() }
                    .filter { it.isNotBlank() }
                    .forEach { key -> map[key] = tag }
            }
        }
        // Also map members whose statusText is "Muse-1"/"Muse-2"/etc. to that slot's tag
        members.forEach { m ->
            val match = Regex("^muse[-_\\s]?(\\d+)$", RegexOption.IGNORE_CASE).find(m.statusText.trim())
            val idx = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            val slotTag = idx?.let { slotTagByIndex[it] }
            if (!slotTag.isNullOrBlank() && m.name.isNotBlank()) {
                map[m.name.trim().lowercase()] = slotTag
            }
        }
        map
    }

    val memberSlotMap = remember(members, slots, profiles) {
        val map = mutableMapOf<String, SlotItem>()
        val museByIndex = mutableMapOf<Int, SlotItem>()
        slots.forEach { s ->
            if (s.providerId == "muse") museByIndex[s.index] = s
            val effectiveName = if (s.customRenamed) s.name else (profiles[s.slotId]?.detectedName?.ifBlank { s.name } ?: s.name)
            listOf(s.name, effectiveName, effectiveName.replace(" ", "-"), "Muse-${s.index}")
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() }
                .forEach { key -> map[key] = s }
        }
        members.forEach { m ->
            val match = Regex("^muse[-_\\s]?(\\d+)$", RegexOption.IGNORE_CASE).find(m.statusText.trim())
            val idx = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            val slot = idx?.let { museByIndex[it] }
            if (slot != null && m.name.isNotBlank()) {
                map[m.name.trim().lowercase()] = slot
            }
        }
        map
    }

    val listState = rememberLazyListState()

    LaunchedEffect(viewMode) {
        val inRoom = (viewMode == 3)
        TalkSyncBus.isChatScreenActive = inRoom
        onInChatRoomChanged(inRoom)
    }
    DisposableEffect(Unit) {
        onDispose {
            TalkSyncBus.isChatScreenActive = false
            onInChatRoomChanged(false)
        }
    }
    BackHandler(enabled = viewMode == 3) {
        viewMode = 0
    }

    suspend fun reloadFromDb() {
        val loaded = withContext(Dispatchers.IO) {
            listOf(
                db.getMessages(selectedRoom),
                db.getLastMessagePerRoom(),
                db.getMembers(),
                db.getStok(),
                db.getVotesMap(),
                db.getRooms()
            )
        }
        @Suppress("UNCHECKED_CAST")
        messages = loaded[0] as List<TalkMessage>
        @Suppress("UNCHECKED_CAST")
        lastMessageByRoom = loaded[1] as Map<String, TalkMessage>
        @Suppress("UNCHECKED_CAST")
        members = loaded[2] as List<TalkMember>
        @Suppress("UNCHECKED_CAST")
        stokList = loaded[3] as List<TalkStokItem>
        @Suppress("UNCHECKED_CAST")
        votesMap = loaded[4] as Map<Long, List<TalkVote>>
        @Suppress("UNCHECKED_CAST")
        rooms = loaded[5] as List<TalkRoom>
    }

    suspend fun syncOnce(skipFingerprint: Boolean = false) {
        if (quotaBlocked) return
        val lastRev = withContext(Dispatchers.IO) { db.getLastRev() }
        val hasRooms = withContext(Dispatchers.IO) { db.hasSyncedRooms() }

        if (skipFingerprint) {
            TalkClient.fetchChanges(cfg.workerUrl, token, lastRev).onSuccess { delta ->
                isConnected = true
                syncStatus = "Tersambung · rev ${delta.rev}"
                if (delta.messages.isNotEmpty() || delta.members.isNotEmpty() || delta.stok.isNotEmpty() || delta.votes.isNotEmpty() || delta.rooms.isNotEmpty()) {
                    withContext(Dispatchers.IO) { db.applyChanges(delta) }
                    reloadFromDb()
                }
            }.onFailure { err ->
                if (err is QuotaExceededException) quotaBlocked = true
                syncStatus = err.message ?: "sync error"
            }
        } else {
            val fp = TalkClient.fingerprint(cfg.workerUrl, token)
            fp.onSuccess { f ->
                isConnected = true
                syncStatus = "Tersambung · rev ${f.rev}"
                if (f.rev > lastRev) {
                    val ch = TalkClient.fetchChanges(cfg.workerUrl, token, lastRev)
                    ch.onSuccess { delta ->
                        withContext(Dispatchers.IO) { db.applyChanges(delta) }
                        reloadFromDb()
                    }.onFailure { err ->
                        if (err is QuotaExceededException) quotaBlocked = true
                        syncStatus = err.message ?: "sync error"
                    }
                }
            }.onFailure { err ->
                isConnected = false
                if (err is QuotaExceededException) quotaBlocked = true
                syncStatus = err.message ?: "Offline"
            }
        }

        if (!hasRooms) {
            TalkClient.fetchRooms(cfg.workerUrl, token).onSuccess { serverRooms ->
                if (serverRooms.isNotEmpty()) {
                    withContext(Dispatchers.IO) { db.replaceRooms(serverRooms) }
                    reloadFromDb()
                }
            }
        }
    }

    LaunchedEffect(selectedRoom) {
        reloadFromDb()
        var idleTicks = 0
        while (true) {
            val prevCount = messages.size
            syncOnce()
            idleTicks = if (messages.size == prevCount) idleTicks + 1 else 0
            delay(if (idleTicks >= 3) 30_000L else 12_000L)
        }
    }

    LaunchedEffect(Unit) {
        TalkSyncBus.incomingEvents.collect {
            reloadFromDb()
            syncOnce(skipFingerprint = true)
        }
    }

    LaunchedEffect(messages.size, viewMode) {
        if (viewMode == 3 && messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.lastIndex)
        }
    }

    if (viewMode == 3) {
        val roomMeta = rooms.firstOrNull { it.id == selectedRoom }
            ?: TalkRoom(id = selectedRoom, title = "#$selectedRoom")
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            // WhatsApp-style Active Chat Header
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp)
                    ) {
                        IconButton(onClick = { viewMode = 0 }) {
                            Icon(AppIcons.ArrowBack, contentDescription = Strings.back(lang))
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(parseRoomColor(roomMeta.color))
                        ) {
                            Text("#", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable { viewMode = 2 }
                        ) {
                            Text(
                                text = roomMeta.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = syncStatus,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isConnected) palette.statusOk else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = { scope.launch { syncOnce() } }) {
                            Icon(AppIcons.Refresh, contentDescription = Strings.reload(lang))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                }
            }

            if (quotaBlocked) {
                Surface(
                    color = palette.statusError.copy(alpha = 0.16f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = Strings.talkQuotaExceeded(lang),
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.statusError,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }

            if (messages.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp)
                ) {
                    Text(
                        text = Strings.tr(
                            lang,
                            "Belum ada percakapan di #${roomMeta.id}. Mulai kirim pesan di bawah.",
                            "No messages in #${roomMeta.id} yet. Start typing below."
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    item {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface
                            ) {
                                Text(
                                    text = Strings.tr(lang, "Hari ini", "Today"),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    itemsIndexed(messages, key = { _, m -> m.id }) { idx, msg ->
                        val prev = messages.getOrNull(idx - 1)
                        val isOutgoing = msg.sender.equals(cfg.displayName, ignoreCase = true) ||
                            (cfg.role == "admin" && msg.sender.equals("Admin", ignoreCase = true))
                        val prevOutgoing = prev != null && (prev.sender.equals(cfg.displayName, ignoreCase = true) ||
                            (cfg.role == "admin" && prev.sender.equals("Admin", ignoreCase = true)))
                        val sameSender = prev != null && prev.sender == msg.sender && prevOutgoing == isOutgoing

                        val matchedSlot = memberSlotMap[msg.sender.trim().lowercase()]
                        WhatsAppBubble(
                            msg = msg,
                            isOutgoing = isOutgoing,
                            sameSender = sameSender,
                            senderDivisi = memberDivisiMap[msg.sender.trim().lowercase()].orEmpty(),
                            avatarSlotId = matchedSlot?.slotId,
                            avatarUpdatedAt = matchedSlot?.let { profiles[it.slotId]?.updatedAt ?: 0L } ?: 0L,
                            votes = votesMap[msg.id].orEmpty(),
                            isAdmin = cfg.role == "admin",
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
            }

            // Tag Anggota (@mention) strip: opens via '@' button OR when typing '@'
            val tagCandidates = remember(members, slots, profiles) {
                val names = linkedSetOf("semua")
                members.forEach { if (it.name.isNotBlank()) names.add(it.name) }
                members.forEach { m ->
                    val d = m.divisi.trim()
                    if (d.isNotBlank() && !d.equals("Umum", ignoreCase = true)) {
                        names.add(d.replace(" ", "-"))
                    }
                }
                slots.forEach { s ->
                    val n = if (s.customRenamed) s.name else (profiles[s.slotId]?.detectedName?.ifBlank { s.name } ?: s.name)
                    if (n.isNotBlank()) names.add(n.replace(" ", "-"))
                    val t = s.tag.trim()
                    if (t.isNotBlank()) names.add(t.replace(" ", "-"))
                }
                names.toList()
            }
            val lastWord = inputText.substringAfterLast(' ')
            val typedAt = lastWord.startsWith("@")
            if (showTagPicker || typedAt) {
                val query = if (typedAt) lastWord.drop(1).lowercase() else ""
                val matched = tagCandidates.filter { it.lowercase().contains(query) }.take(8)
                if (matched.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        matched.forEach { name ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    if (typedAt) {
                                        val prefix = inputText.dropLast(lastWord.length)
                                        inputText = "$prefix@$name "
                                    } else {
                                        val spacer = if (inputText.isEmpty() || inputText.endsWith(" ")) "" else " "
                                        inputText = "$inputText$spacer@$name "
                                    }
                                    showTagPicker = false
                                },
                                label = { Text("@$name") }
                            )
                        }
                    }
                }
            }

            // WhatsApp-style Bottom Composer
            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 4.dp, end = 8.dp)
                    ) {
                        IconButton(onClick = { showAttachSheet = true }, modifier = Modifier.size(38.dp)) {
                            Icon(
                                AppIcons.Add,
                                contentDescription = Strings.tr(lang, "Lampiran", "Attach"),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable { showTagPicker = !showTagPicker }
                        ) {
                            Text(
                                text = "@",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (showTagPicker) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            placeholder = { Text(Strings.tr(lang, "Ketik pesan...", "Type a message...")) },
                            shape = RoundedCornerShape(24.dp),
                            maxLines = 4,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = if (inputText.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = inputText.isNotBlank()) {
                            val txt = inputText.trim()
                            if (txt.isNotEmpty()) {
                                inputText = ""
                                val mentions = Regex("@([A-Za-z0-9_-]+)")
                                    .findAll(txt)
                                    .map { it.groupValues[1] }
                                    .toList()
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
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = AppIcons.Send,
                            contentDescription = Strings.tr(lang, "Kirim", "Send"),
                            tint = if (inputText.isNotBlank()) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    } else {
        // Inbox / Stok / Tim Hub (no horizontal scrollbar on pills)
        Column(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Slotra Talk", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = if (isConnected) "Tersambung" else "Offline",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isConnected) palette.statusOk else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = {
                            editingRoom = null
                            showRoomDialog = true
                        }
                    ) {
                        Text(Strings.tr(lang, "+ Ruang", "+ Room"), fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                // 3-column full-width segmented grid (zero horizontal overflow)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val tabs = listOf(
                        "Obrolan (${rooms.size})" to 0,
                        "Stok (${stokList.size})" to 1,
                        "Tim (${members.size})" to 2
                    )
                    tabs.forEach { (label, idx) ->
                        val active = viewMode == idx
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .clickable { viewMode = idx }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            when (viewMode) {
                0 -> {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(rooms, key = { it.id }) { room ->
                            val last = lastMessageByRoom[room.id]
                            val assigned = remember(room.assignedMembers) { parseAssignedMembers(room.assignedMembers) }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedRoom = room.id
                                        viewMode = 3
                                    }
                                    .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(parseRoomColor(room.color))
                                ) {
                                    Text("#", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(room.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                        Text(
                                            text = formatIsoToLocalTime(last?.createdAt),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = last?.let { "${it.sender}: ${it.text}" } ?: Strings.tr(lang, "Ketuk untuk membuka ruang #${room.id}", "Tap to open #${room.id}"),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (assigned.isNotEmpty()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "Muse: ${assigned.joinToString(", ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingRoom = room
                                        showRoomDialog = true
                                    }
                                ) {
                                    Icon(
                                        AppIcons.MoreVert,
                                        contentDescription = Strings.tr(lang, "Atur ruang", "Manage room"),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(start = 78.dp)
                            )
                        }
                    }
                }

                1 -> {
                    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Semua", "Menunggu ACC", "Tayang").forEach { st ->
                                FilterChip(
                                    selected = stokFilter == st,
                                    onClick = { stokFilter = st },
                                    label = { Text(st) }
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { showAddStok = true },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text(Strings.tr(lang, "Tambah Stok Konten", "Add Content Stock"))
                        }
                        Spacer(Modifier.height(10.dp))
                        val filteredStok = if (stokFilter == "Semua") stokList else stokList.filter { it.status == stokFilter }
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(filteredStok, key = { it.id }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(14.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                            Surface(
                                                shape = RoundedCornerShape(12.dp),
                                                color = (if (item.status == "Tayang") palette.statusOk else palette.statusProcess).copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    item.status,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = if (item.status == "Tayang") palette.statusOk else palette.statusProcess,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                        if (item.note.isNotBlank()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(item.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                }

                2 -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(members, key = { it.name }) { m ->
                            val avatarColor = MemberAvatarPalette[abs(m.name.hashCode()) % MemberAvatarPalette.size]
                            val matchedSlot = memberSlotMap[m.name.trim().lowercase()]
                            val resolvedTag = memberDivisiMap[m.name.trim().lowercase()] ?: m.divisi.trim()
                            val displayTitle = if (resolvedTag.isNotBlank()) "${m.name} ($resolvedTag)" else m.name
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable { editingMember = m }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth().padding(14.dp)
                                ) {
                                    if (matchedSlot != null) {
                                        SlotAvatar(
                                            slotId = matchedSlot.slotId,
                                            displayName = m.name,
                                            colorIndex = matchedSlot.avatarColorIndex,
                                            size = 40.dp,
                                            avatarUpdatedAt = profiles[matchedSlot.slotId]?.updatedAt ?: 0L
                                        )
                                    } else {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.size(40.dp).clip(CircleShape).background(avatarColor)
                                        ) {
                                            Text(
                                                text = m.name.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(displayTitle, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                            Text(
                                                m.role,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (m.statusText.isNotBlank()) {
                                            Text(m.statusText, style = MaterialTheme.typography.bodyMedium)
                                        }
                                        Text(
                                            text = "Terakhir cek: ${formatIsoToLocalDateTime(m.lastSeen)} · Ketuk atur tag",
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
        }
    }

    if (showAttachSheet) {
        ModalBottomSheet(onDismissRequest = { showAttachSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                ListItem(
                    headlineContent = { Text(Strings.tr(lang, "Buat Polling", "Create Poll")) },
                    supportingContent = { Text(Strings.tr(lang, "Kumpulkan suara anggota tim", "Collect team votes")) },
                    leadingContent = { Icon(AppIcons.Monitor, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showAttachSheet = false
                        showCreatePoll = true
                    }
                )
                ListItem(
                    headlineContent = { Text(Strings.tr(lang, "Minta Approval Izin", "Request Approval")) },
                    supportingContent = { Text(Strings.tr(lang, "Kartu Setuju / Tolak untuk admin", "Approve / Reject card for admins")) },
                    leadingContent = { Icon(AppIcons.Check, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showAttachSheet = false
                        showCreateApproval = true
                    }
                )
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

    if (showRoomDialog) {
        val current = editingRoom
        var roomTitle by remember(current) { mutableStateOf(current?.title ?: "") }
        var roomColor by remember(current) { mutableStateOf(current?.color ?: RoomColorPresets.first()) }
        var selectedMuses by remember(current) {
            mutableStateOf(
                current?.let { parseAssignedMembers(it.assignedMembers).toSet() } ?: emptySet()
            )
        }
        val availableMuses = remember(members, slots, profiles, cfg.displayName) {
            val set = linkedSetOf<String>()
            members.forEach { m ->
                if (m.name.isNotBlank() && !m.name.equals(cfg.displayName, ignoreCase = true) && !m.name.equals("Admin", ignoreCase = true) && !m.name.equals("Owner", ignoreCase = true)) {
                    set.add(m.name)
                }
            }
            slots.forEach { s ->
                val n = if (s.customRenamed) s.name else (profiles[s.slotId]?.detectedName?.ifBlank { s.name } ?: s.name)
                if (n.isNotBlank()) set.add(n.replace(" ", "-"))
            }
            set.toList()
        }

        AlertDialog(
            onDismissRequest = { showRoomDialog = false },
            title = {
                Text(
                    if (current == null) Strings.tr(lang, "Buat Ruang Baru", "Create Room")
                    else Strings.tr(lang, "Atur Ruang #${current.id}", "Manage #${current.id}")
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = roomTitle,
                        onValueChange = { roomTitle = it },
                        label = { Text(Strings.tr(lang, "Nama Ruang", "Room Name")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            Strings.tr(lang, "Warna Ruang", "Room Color"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            RoomColorPresets.forEach { hex ->
                                val picked = roomColor.equals(hex, ignoreCase = true)
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(parseRoomColor(hex))
                                        .then(
                                            if (picked) Modifier.border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                            else Modifier
                                        )
                                        .clickable { roomColor = hex }
                                )
                            }
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            Strings.tr(lang, "Assign Muse (kosongkan = semua Muse)", "Assign Muses (empty = all)"),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (availableMuses.isEmpty()) {
                            Text(
                                Strings.tr(lang, "Belum ada agen Muse terdaftar di tab Tim.", "No Muse agents registered yet."),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                availableMuses.forEach { museName ->
                                    val checked = selectedMuses.contains(museName)
                                    FilterChip(
                                        selected = checked,
                                        onClick = {
                                            selectedMuses = if (checked) selectedMuses - museName else selectedMuses + museName
                                        },
                                        label = { Text(museName) }
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (current != null && current.id != "utama") {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    TalkClient.deleteRoom(cfg.workerUrl, token, current.id)
                                    if (selectedRoom == current.id) selectedRoom = "utama"
                                    syncOnce(skipFingerprint = true)
                                }
                                showRoomDialog = false
                            }
                        ) {
                            Text(Strings.tr(lang, "Hapus", "Delete"), color = palette.statusError)
                        }
                    }
                    TextButton(
                        onClick = {
                            if (roomTitle.isNotBlank()) {
                                scope.launch {
                                    TalkClient.upsertRoom(
                                        cfg.workerUrl,
                                        token,
                                        current?.id,
                                        roomTitle.trim(),
                                        roomColor,
                                        selectedMuses.toList()
                                    )
                                    syncOnce(skipFingerprint = true)
                                }
                            }
                            showRoomDialog = false
                        }
                    ) {
                        Text(Strings.save(lang))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showRoomDialog = false }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    editingMember?.let { member ->
        var divisiText by remember(member) { mutableStateOf(member.divisi) }
        val divisiPresets = listOf("Konten", "Teknis", "Riset", "Marketing", "Umum")
        AlertDialog(
            onDismissRequest = { editingMember = null },
            title = { Text(Strings.tr(lang, "Tag / Divisi · ${member.name}", "Tag / Division · ${member.name}")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = divisiText,
                        onValueChange = { divisiText = it },
                        label = { Text(Strings.tr(lang, "Nama Tag / Divisi", "Tag / Division")) },
                        placeholder = { Text("Konten / Teknis / Riset") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        divisiPresets.forEach { preset ->
                            FilterChip(
                                selected = divisiText.equals(preset, ignoreCase = true),
                                onClick = { divisiText = preset },
                                label = { Text(preset) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val nextDivisi = divisiText.trim()
                        scope.launch {
                            TalkClient.upsertMember(
                                cfg.workerUrl,
                                token,
                                member.name,
                                member.role,
                                nextDivisi
                            )
                            syncOnce(skipFingerprint = true)
                        }
                        editingMember = null
                    }
                ) {
                    Text(Strings.save(lang))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMember = null }) { Text(Strings.cancel(lang)) }
            }
        )
    }
}

@Composable
private fun WhatsAppBubble(
    msg: TalkMessage,
    isOutgoing: Boolean,
    sameSender: Boolean,
    senderDivisi: String = "",
    avatarSlotId: String? = null,
    avatarUpdatedAt: Long = 0L,
    votes: List<TalkVote>,
    isAdmin: Boolean,
    onVote: (Int) -> Unit,
    onApprove: (Boolean) -> Unit
) {
    val palette = LocalWorkspacePalette.current
    val payloadObj = remember(msg.payload) {
        runCatching { Json.parseToJsonElement(msg.payload).jsonObject }.getOrNull()
    }
    val bubbleShape = if (isOutgoing) {
        RoundedCornerShape(topStart = 16.dp, topEnd = if (sameSender) 16.dp else 4.dp, bottomStart = 16.dp, bottomEnd = 16.dp)
    } else {
        RoundedCornerShape(topStart = if (sameSender) 4.dp else 16.dp, topEnd = 16.dp, bottomStart = 4.dp, bottomEnd = 16.dp)
    }
    val bubbleColor = if (isOutgoing) palette.outgoingBubble else MaterialTheme.colorScheme.surface
    val textColor = if (isOutgoing) palette.outgoingBubbleText else MaterialTheme.colorScheme.onSurface
    val timeText = remember(msg.createdAt) {
        formatIsoToLocalTime(msg.createdAt)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = if (sameSender) 0.dp else 6.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOutgoing) {
            if (sameSender) {
                Spacer(Modifier.width(36.dp))
            } else if (!avatarSlotId.isNullOrBlank()) {
                Box(modifier = Modifier.padding(end = 8.dp)) {
                    SlotAvatar(
                        slotId = avatarSlotId,
                        displayName = msg.sender,
                        colorIndex = abs(msg.sender.hashCode()),
                        size = 28.dp,
                        avatarUpdatedAt = avatarUpdatedAt
                    )
                }
            } else {
                val avatarColor = MemberAvatarPalette[abs(msg.sender.hashCode()) % MemberAvatarPalette.size]
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(end = 8.dp)
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(avatarColor)
                ) {
                    Text(
                        text = msg.sender.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Surface(
            shape = bubbleShape,
            color = bubbleColor,
            modifier = Modifier.widthIn(min = 100.dp, max = 300.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (!isOutgoing && !sameSender) {
                    val senderLabel = if (senderDivisi.isNotBlank()) "${msg.sender} ($senderDivisi)" else msg.sender
                    Text(
                        text = senderLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(2.dp))
                }

                val accentColor = MaterialTheme.colorScheme.primary
                val annotated = remember(msg.text, accentColor) {
                    buildAnnotatedString {
                        val words = msg.text.split(" ")
                        words.forEachIndexed { idx, w ->
                            if (w.startsWith("@") && w.length > 1) {
                                withStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Bold)) {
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
                    Text(text = annotated, style = MaterialTheme.typography.bodyMedium, color = textColor)
                }

                payloadObj?.get("poll")?.jsonObject?.let { poll ->
                    val options = poll["options"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
                    val totalVotes = votes.size.coerceAtLeast(1)
                    Spacer(Modifier.height(8.dp))
                    options.forEachIndexed { idx, opt ->
                        val count = votes.count { it.optionIndex == idx }
                        val ratio = count.toFloat() / totalVotes.toFloat()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { onVote(idx) }
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(opt, style = MaterialTheme.typography.labelMedium, color = textColor)
                                Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            }
                            Spacer(Modifier.height(5.dp))
                            LinearProgressIndicator(
                                progress = { ratio },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                            )
                        }
                    }
                }

                payloadObj?.get("approval")?.jsonObject?.let { app ->
                    val status = app["status"]?.jsonPrimitive?.content ?: "pending"
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Approval: $status",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = when (status) {
                                    "approved" -> palette.statusOk
                                    "rejected" -> palette.statusError
                                    else -> palette.statusProcess
                                }
                            )
                            if (status == "pending" && isAdmin) {
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { onApprove(false) }) {
                                        Text("Tolak", color = palette.statusError)
                                    }
                                    Button(onClick = { onApprove(true) }, shape = RoundedCornerShape(20.dp)) {
                                        Text("Setujui")
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(3.dp))
                Row(
                    modifier = Modifier.align(Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = timeText,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (isOutgoing) {
                        Icon(
                            imageVector = AppIcons.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}
