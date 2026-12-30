package id.workspace.multiai.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.workspace.multiai.core.AiProvider
import id.workspace.multiai.core.AppLanguage
import id.workspace.multiai.core.AppSettings
import id.workspace.multiai.core.LayoutMode
import id.workspace.multiai.core.NetworkUtils
import id.workspace.multiai.core.PoolLease
import id.workspace.multiai.core.ProxyConfig
import id.workspace.multiai.core.SlotItem
import id.workspace.multiai.core.SlotProfileCache
import id.workspace.multiai.core.SlotProxyMode
import id.workspace.multiai.core.Strings
import id.workspace.multiai.ui.components.AppIcons
import id.workspace.multiai.ui.components.ProxyConfigDialog
import id.workspace.multiai.ui.components.SlotAvatar
import id.workspace.multiai.ui.theme.LocalWorkspacePalette

private val AvatarColors = listOf(
    Color(0xFF4F46E5),
    Color(0xFF0891B2),
    Color(0xFF059669),
    Color(0xFFD97706),
    Color(0xFFDB2777),
    Color(0xFF7C3AED)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    settings: AppSettings,
    slots: List<SlotItem>,
    profiles: Map<String, SlotProfileCache>,
    liveLeases: List<PoolLease>,
    onSelectProvider: (AiProvider) -> Unit,
    onToggleLayout: () -> Unit,
    onOpenBroadcast: () -> Unit,
    onAddSlot: (AiProvider) -> Unit,
    onOpenSlot: (SlotItem) -> Unit,
    onRenameSlot: (SlotItem, String) -> Unit,
    onUpdateSlotTag: (SlotItem, String) -> Unit,
    onCycleAvatarColor: (SlotItem) -> Unit,
    onToggleDesktopMode: (SlotItem) -> Unit,
    onUpdateSlotProxy: (SlotItem, SlotProxyMode, ProxyConfig) -> Unit,
    onFreeRamSlot: (Int) -> Unit,
    onResetSlot: (SlotItem) -> Unit,
    onRemoveSlot: (SlotItem) -> Unit
) {
    val lang = settings.language
    val palette = LocalWorkspacePalette.current
    val provider = AiProvider.fromId(settings.selectedProviderId)
    val providerSlots = remember(slots, provider) {
        slots.filter { it.providerId == provider.id }.sortedBy { it.index }
    }
    val liveMap = remember(liveLeases) { liveLeases.associateBy { it.slotId } }

    var sheetSlot by remember { mutableStateOf<SlotItem?>(null) }
    var renameTarget by remember { mutableStateOf<SlotItem?>(null) }
    var tagTarget by remember { mutableStateOf<SlotItem?>(null) }
    var proxyTarget by remember { mutableStateOf<SlotItem?>(null) }
    var resetTarget by remember { mutableStateOf<SlotItem?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Slotra",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(
                    onClick = onOpenBroadcast,
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Icon(AppIcons.Broadcast, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(Strings.broadcastTitle(lang), style = MaterialTheme.typography.labelMedium)
                }
                IconButton(onClick = onToggleLayout) {
                    Icon(
                        imageVector = if (settings.layoutMode == LayoutMode.GRID) AppIcons.List else AppIcons.Grid,
                        contentDescription = Strings.layoutLabel(lang),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(vertical = 8.dp)
        ) {
            items(AiProvider.entries) { p ->
                FilterChip(
                    selected = p == provider,
                    onClick = { onSelectProvider(p) },
                    label = { Text(p.displayName) }
                )
            }
        }

        Text(
            text = "${provider.displayName} · ${Strings.activeCount(lang, liveMap.values.count { it.providerId == provider.id })}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )

        val canAddMore = providerSlots.size < AiProvider.MAX_SLOTS_PER_PROVIDER

        if (settings.layoutMode == LayoutMode.GRID) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(providerSlots, key = { it.slotId }) { slot ->
                    val effectiveProxy = NetworkUtils.resolveEffectiveProxy(slot, settings)
                    val proxyBadge = effectiveProxy?.shortLabel() ?: Strings.noProxy(lang)
                    val prof = profiles[slot.slotId]
                    val displayName = if (slot.customRenamed) slot.name else (prof?.detectedName?.ifBlank { slot.name } ?: slot.name)
                    SlotCard(
                        slot = slot,
                        displayName = displayName,
                        avatarUpdatedAt = prof?.updatedAt ?: 0L,
                        isLive = liveMap.containsKey(slot.slotId),
                        proxyLabel = proxyBadge,
                        lang = lang,
                        statusColor = if (liveMap.containsKey(slot.slotId)) palette.statusOk else palette.textSecondary,
                        onClick = { onOpenSlot(slot) },
                        onMore = { sheetSlot = slot }
                    )
                }
                if (canAddMore) {
                    item(span = { GridItemSpan(2) }) {
                        AddAccountButton(lang = lang, onClick = { onAddSlot(provider) })
                    }
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(providerSlots, key = { it.slotId }) { slot ->
                    val effectiveProxy = NetworkUtils.resolveEffectiveProxy(slot, settings)
                    val proxyBadge = effectiveProxy?.shortLabel() ?: Strings.noProxy(lang)
                    val prof = profiles[slot.slotId]
                    val displayName = if (slot.customRenamed) slot.name else (prof?.detectedName?.ifBlank { slot.name } ?: slot.name)
                    SlotCard(
                        slot = slot,
                        displayName = displayName,
                        avatarUpdatedAt = prof?.updatedAt ?: 0L,
                        isLive = liveMap.containsKey(slot.slotId),
                        proxyLabel = proxyBadge,
                        lang = lang,
                        statusColor = if (liveMap.containsKey(slot.slotId)) palette.statusOk else palette.textSecondary,
                        onClick = { onOpenSlot(slot) },
                        onMore = { sheetSlot = slot }
                    )
                }
                if (canAddMore) {
                    item {
                        AddAccountButton(lang = lang, onClick = { onAddSlot(provider) })
                    }
                }
            }
        }
    }

    sheetSlot?.let { target ->
        val lease = liveMap[target.slotId]
        val providerName = AiProvider.fromId(target.providerId).displayName
        val prof = profiles[target.slotId]
        val displayName = if (target.customRenamed) target.name else (prof?.detectedName?.ifBlank { target.name } ?: target.name)
        ModalBottomSheet(onDismissRequest = { sheetSlot = null }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    SlotAvatar(
                        slotId = target.slotId,
                        displayName = displayName,
                        colorIndex = target.avatarColorIndex,
                        size = 40.dp,
                        avatarUpdatedAt = prof?.updatedAt ?: 0L
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(displayName, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "$providerName · Slot ${target.index}" + if (target.tag.isNotBlank()) " · #${target.tag}" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                androidx.compose.material3.HorizontalDivider(
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
                ListItem(
                    headlineContent = { Text(Strings.rename(lang)) },
                    leadingContent = { Icon(AppIcons.Account, contentDescription = null) },
                    modifier = Modifier.clickable {
                        sheetSlot = null
                        renameTarget = target
                    }
                )
                ListItem(
                    headlineContent = { Text(Strings.setSlotTag(lang)) },
                    leadingContent = { Icon(AppIcons.Chat, contentDescription = null) },
                    modifier = Modifier.clickable {
                        sheetSlot = null
                        tagTarget = target
                    }
                )
                ListItem(
                    headlineContent = { Text(Strings.slotProxyLabel(lang)) },
                    leadingContent = { Icon(AppIcons.Monitor, contentDescription = null) },
                    modifier = Modifier.clickable {
                        sheetSlot = null
                        proxyTarget = target
                    }
                )
                ListItem(
                    headlineContent = { Text(Strings.avatarColor(lang)) },
                    leadingContent = { Icon(AppIcons.Refresh, contentDescription = null) },
                    modifier = Modifier.clickable {
                        onCycleAvatarColor(target)
                        sheetSlot = null
                    }
                )
                ListItem(
                    headlineContent = { Text(Strings.desktopMode(lang)) },
                    leadingContent = { Icon(AppIcons.Desktop, contentDescription = null) },
                    trailingContent = {
                        Switch(
                            checked = target.desktopMode,
                            onCheckedChange = {
                                onToggleDesktopMode(target)
                                sheetSlot = null
                            }
                        )
                    }
                )
                if (lease != null) {
                    ListItem(
                        headlineContent = { Text(Strings.freeRam(lang)) },
                        leadingContent = { Icon(AppIcons.Power, contentDescription = null) },
                        modifier = Modifier.clickable {
                            onFreeRamSlot(lease.poolIndex)
                            sheetSlot = null
                        }
                    )
                }
                ListItem(
                    headlineContent = { Text(Strings.resetSlot(lang), color = palette.statusError) },
                    leadingContent = { Icon(AppIcons.Warning, contentDescription = null, tint = palette.statusError) },
                    modifier = Modifier.clickable {
                        sheetSlot = null
                        resetTarget = target
                    }
                )
                ListItem(
                    headlineContent = { Text(Strings.removeSlot(lang), color = palette.statusError) },
                    leadingContent = { Icon(AppIcons.Close, contentDescription = null, tint = palette.statusError) },
                    modifier = Modifier.clickable {
                        onRemoveSlot(target)
                        sheetSlot = null
                    }
                )
            }
        }
    }

    proxyTarget?.let { target ->
        ProxyConfigDialog(
            title = "${Strings.slotProxyLabel(lang)} — ${target.name}",
            lang = lang,
            initialProxy = target.customProxy,
            ipCheckUrl = settings.ipCheckUrl,
            showSlotModeSelector = true,
            initialSlotMode = target.proxyMode,
            onDismiss = { proxyTarget = null },
            onSave = { mode, cfg ->
                onUpdateSlotProxy(target, mode, cfg)
                proxyTarget = null
            }
        )
    }

    renameTarget?.let { target ->
        var text by remember(target.slotId) { mutableStateOf(target.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text(Strings.rename(lang)) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = text.trim()
                    if (trimmed.isNotEmpty()) onRenameSlot(target, trimmed)
                    renameTarget = null
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    tagTarget?.let { target ->
        var tagText by remember(target.slotId) { mutableStateOf(target.tag) }
        AlertDialog(
            onDismissRequest = { tagTarget = null },
            title = { Text(Strings.setSlotTag(lang)) },
            text = {
                OutlinedTextField(
                    value = tagText,
                    onValueChange = { tagText = it },
                    placeholder = { Text("Konten / Riset / Teknis") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateSlotTag(target, tagText.trim())
                    tagTarget = null
                }) { Text(Strings.save(lang)) }
            },
            dismissButton = {
                TextButton(onClick = { tagTarget = null }) { Text(Strings.cancel(lang)) }
            }
        )
    }

    resetTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { resetTarget = null },
            title = { Text(Strings.confirmResetTitle(lang)) },
            text = { Text(Strings.confirmResetBody(lang, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    onResetSlot(target)
                    resetTarget = null
                }) { Text(Strings.confirm(lang), color = palette.statusError) }
            },
            dismissButton = {
                TextButton(onClick = { resetTarget = null }) { Text(Strings.cancel(lang)) }
            }
        )
    }
}

@Composable
private fun SlotCard(
    slot: SlotItem,
    displayName: String,
    avatarUpdatedAt: Long,
    isLive: Boolean,
    proxyLabel: String,
    lang: AppLanguage,
    statusColor: Color,
    onClick: () -> Unit,
    onMore: () -> Unit
) {
    OutlinedCard(
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    SlotAvatar(
                        slotId = slot.slotId,
                        displayName = displayName,
                        colorIndex = slot.avatarColorIndex,
                        size = 34.dp,
                        avatarUpdatedAt = avatarUpdatedAt
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (slot.tag.isNotBlank()) {
                            Text(
                                text = "#${slot.tag}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
                    Icon(AppIcons.MoreVert, contentDescription = null)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (isLive) Strings.liveStatus(lang) else Strings.readyStatus(lang),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = AppIcons.Globe,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = proxyLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AddAccountButton(lang: AppLanguage, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
    ) {
        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(Strings.addAccount(lang))
    }
}
