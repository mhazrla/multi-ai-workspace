package id.workspace.multiai.core

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

private val Context.workspaceDataStore by preferencesDataStore(name = "workspace_prefs")

object WorkspaceStore {
    private val KEY_SETTINGS = stringPreferencesKey("settings_json")
    private val KEY_SLOTS = stringPreferencesKey("slots_json")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun settingsFlow(context: Context): Flow<AppSettings> =
        context.workspaceDataStore.data.map { prefs ->
            prefs[KEY_SETTINGS]?.let { raw ->
                runCatching { json.decodeFromString<AppSettings>(raw) }.getOrNull()
            } ?: AppSettings()
        }

    fun slotsFlow(context: Context): Flow<List<SlotItem>> =
        context.workspaceDataStore.data.map { prefs ->
            prefs[KEY_SLOTS]?.let { raw ->
                runCatching { json.decodeFromString<List<SlotItem>>(raw) }.getOrNull()
            } ?: emptyList()
        }

    suspend fun getSettings(context: Context): AppSettings = settingsFlow(context).first()

    suspend fun updateSettings(context: Context, transform: (AppSettings) -> AppSettings) {
        context.workspaceDataStore.edit { prefs ->
            val current = prefs[KEY_SETTINGS]?.let {
                runCatching { json.decodeFromString<AppSettings>(it) }.getOrNull()
            } ?: AppSettings()
            prefs[KEY_SETTINGS] = json.encodeToString(transform(current))
        }
    }

    suspend fun getSlots(context: Context): List<SlotItem> = slotsFlow(context).first()

    suspend fun saveSlots(context: Context, slots: List<SlotItem>) {
        context.workspaceDataStore.edit { prefs ->
            prefs[KEY_SLOTS] = json.encodeToString(slots)
        }
    }

    suspend fun addNextSlot(context: Context, provider: AiProvider): SlotItem? {
        val all = getSlots(context).toMutableList()
        val usedIndices = all.filter { it.providerId == provider.id }.map { it.index }.toSet()
        val nextIdx = (1..AiProvider.MAX_SLOTS_PER_PROVIDER).firstOrNull { it !in usedIndices }
            ?: return null
        val item = SlotItem(
            slotId = "${provider.id}_$nextIdx",
            providerId = provider.id,
            index = nextIdx,
            name = "${provider.displayName} $nextIdx",
            avatarColorIndex = (nextIdx - 1) % 6,
            lastOpenedAt = System.currentTimeMillis()
        )
        all.add(item)
        saveSlots(context, all)
        return item
    }

    suspend fun updateSlot(context: Context, slotId: String, transform: (SlotItem) -> SlotItem) {
        val all = getSlots(context).map { if (it.slotId == slotId) transform(it) else it }
        saveSlots(context, all)
    }

    suspend fun removeSlot(context: Context, slotId: String) {
        val all = getSlots(context).filterNot { it.slotId == slotId }
        saveSlots(context, all)
    }

    // --- Cross-process safe runtime files (used by :pool1..:pool6 and MainActivity) ---

    private fun runtimeDir(context: Context): File =
        File(context.filesDir, "runtime").apply { mkdirs() }

    private fun leaseFile(context: Context, poolIndex: Int): File =
        File(runtimeDir(context), "pool_$poolIndex.json")

    fun writePoolLease(context: Context, lease: PoolLease) {
        val target = leaseFile(context, lease.poolIndex)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(json.encodeToString(lease))
        if (!tmp.renameTo(target)) {
            target.writeText(json.encodeToString(lease))
            tmp.delete()
        }
    }

    fun clearPoolLease(context: Context, poolIndex: Int) {
        leaseFile(context, poolIndex).delete()
    }

    fun readAllPoolLeases(context: Context): List<PoolLease> {
        val dir = runtimeDir(context)
        return (1..PoolManager.MAX_POOL_SIZE).mapNotNull { idx ->
            val f = File(dir, "pool_$idx.json")
            if (!f.exists()) null
            else runCatching { json.decodeFromString<PoolLease>(f.readText()) }.getOrNull()
        }
    }

    private fun downloadLogFile(context: Context): File =
        File(runtimeDir(context), "downloads.json")

    @Synchronized
    fun appendDownload(context: Context, entry: DownloadEntry) {
        val current = readDownloads(context).toMutableList()
        current.add(0, entry)
        val trimmed = current.take(50)
        val target = downloadLogFile(context)
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(json.encodeToString(trimmed))
        if (!tmp.renameTo(target)) {
            target.writeText(json.encodeToString(trimmed))
            tmp.delete()
        }
    }

    fun readDownloads(context: Context): List<DownloadEntry> {
        val f = downloadLogFile(context)
        if (!f.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<DownloadEntry>>(f.readText()) }
            .getOrDefault(emptyList())
    }
}
