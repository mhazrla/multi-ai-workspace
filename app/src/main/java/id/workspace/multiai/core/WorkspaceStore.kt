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
    private val KEY_API_KEYS = stringPreferencesKey("api_keys_json")
    private val KEY_TEMPLATES = stringPreferencesKey("broadcast_templates_json")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val defaultTemplates = listOf(
        BroadcastTemplate("t1", "Cek Tugas", "Halo, tolong cek status tugas terbaru dan laporkan progresnya."),
        BroadcastTemplate("t2", "Ringkas", "Ringkas poin utama dari pekerjaan terakhir dalam 3 bullet singkat."),
        BroadcastTemplate("t3", "Cek Stok", "Tolong cek kesiapan stok konten dan daftar item yang menunggu review.")
    )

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

    fun apiKeysFlow(context: Context): Flow<List<ApiKeyItem>> =
        context.workspaceDataStore.data.map { prefs ->
            prefs[KEY_API_KEYS]?.let { raw ->
                runCatching { json.decodeFromString<List<ApiKeyItem>>(raw) }.getOrNull()
            } ?: emptyList()
        }

    fun templatesFlow(context: Context): Flow<List<BroadcastTemplate>> =
        context.workspaceDataStore.data.map { prefs ->
            val saved = prefs[KEY_TEMPLATES]?.let { raw ->
                runCatching { json.decodeFromString<List<BroadcastTemplate>>(raw) }.getOrNull()
            }
            if (saved.isNullOrEmpty()) defaultTemplates else saved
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

    suspend fun saveApiKeys(context: Context, keys: List<ApiKeyItem>) {
        context.workspaceDataStore.edit { prefs ->
            prefs[KEY_API_KEYS] = json.encodeToString(keys)
        }
    }

    suspend fun saveTemplates(context: Context, templates: List<BroadcastTemplate>) {
        context.workspaceDataStore.edit { prefs ->
            prefs[KEY_TEMPLATES] = json.encodeToString(templates)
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

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }

    private fun leaseFile(context: Context, poolIndex: Int): File =
        File(runtimeDir(context), "pool_$poolIndex.json")

    fun writePoolLease(context: Context, lease: PoolLease) {
        writeAtomic(leaseFile(context, lease.poolIndex), json.encodeToString(lease))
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
        writeAtomic(downloadLogFile(context), json.encodeToString(current.take(50)))
    }

    fun readDownloads(context: Context): List<DownloadEntry> {
        val f = downloadLogFile(context)
        if (!f.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<DownloadEntry>>(f.readText()) }
            .getOrDefault(emptyList())
    }

    @Synchronized
    fun clearDownloads(context: Context) {
        downloadLogFile(context).delete()
    }

    fun writeSlotUsage(context: Context, usage: SlotUsageEstimate) {
        val safeId = usage.slotId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(runtimeDir(context), "usage_$safeId.json")
        writeAtomic(file, json.encodeToString(usage))
    }

    fun readAllSlotUsages(context: Context): Map<String, SlotUsageEstimate> {
        val dir = runtimeDir(context)
        val files = dir.listFiles { _, name -> name.startsWith("usage_") && name.endsWith(".json") }
            ?: return emptyMap()
        return files.mapNotNull { f ->
            runCatching { json.decodeFromString<SlotUsageEstimate>(f.readText()) }.getOrNull()
        }.associateBy { it.slotId }
    }

    private fun broadcastStepFile(context: Context): File =
        File(runtimeDir(context), "bc_step.json")

    fun writeBroadcastStepResult(context: Context, result: BroadcastStepResult) {
        writeAtomic(broadcastStepFile(context), json.encodeToString(result))
    }

    fun consumeBroadcastStepResult(context: Context, jobId: String): BroadcastStepResult? {
        val f = broadcastStepFile(context)
        if (!f.exists()) return null
        val parsed = runCatching { json.decodeFromString<BroadcastStepResult>(f.readText()) }.getOrNull()
            ?: return null
        if (parsed.jobId != jobId) return null
        f.delete()
        return parsed
    }

    fun avatarFile(context: Context, slotId: String): File {
        val safeId = slotId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(runtimeDir(context), "avatar_$safeId.jpg")
    }

    fun writeSlotProfile(context: Context, profile: SlotProfileCache) {
        val safeId = profile.slotId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        val file = File(runtimeDir(context), "profile_$safeId.json")
        writeAtomic(file, json.encodeToString(profile))
    }

    private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun readAllSlotProfiles(context: Context): Map<String, SlotProfileCache> {
        val dir = runtimeDir(context)
        val files = dir.listFiles { _, name -> name.startsWith("profile_") && name.endsWith(".json") }
            ?: return emptyMap()
        return files.mapNotNull { f ->
            runCatching { json.decodeFromString<SlotProfileCache>(f.readText()) }.getOrNull()
        }.map { p ->
            if (uuidRegex.matches(p.detectedName.trim())) p.copy(detectedName = "") else p
        }.associateBy { it.slotId }
    }

    fun clearSlotProfile(context: Context, slotId: String) {
        val safeId = slotId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        File(runtimeDir(context), "profile_$safeId.json").delete()
        avatarFile(context, slotId).delete()
    }
}
