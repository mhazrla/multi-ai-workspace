package id.workspace.multiai.core

import kotlinx.serialization.Serializable

@Serializable
enum class AppThemeId(val labelId: String, val labelEn: String) {
    DARK_LIME("Dark Lime", "Dark Lime"),
    MIDNIGHT_CYAN("Midnight Cyan", "Midnight Cyan"),
    OBSIDIAN_VIOLET("Obsidian Violet", "Obsidian Violet"),
    EMERALD_SLATE("Emerald Slate", "Emerald Slate"),
    AMBER_CARBON("Amber Carbon", "Amber Carbon"),
    CLEAN_LIGHT("Clean Light", "Clean Light")
}

@Serializable
enum class AppLanguage {
    ID, EN
}

@Serializable
enum class LayoutMode {
    GRID, LIST
}

@Serializable
data class SlotItem(
    val slotId: String,          // e.g. "muse_1"
    val providerId: String,      // e.g. "muse"
    val index: Int,              // 1..10
    val name: String,            // Display name
    val avatarColorIndex: Int = 0,
    val desktopMode: Boolean = false,
    val lastOpenedAt: Long = 0L,
    val hasSessionHint: Boolean = false
)

@Serializable
data class PoolLease(
    val poolIndex: Int,          // 1..6
    val slotId: String,
    val providerId: String,
    val slotName: String,
    val startedAt: Long,
    val lastActiveAt: Long
)

@Serializable
data class DownloadEntry(
    val id: String,
    val slotId: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val timestamp: Long,
    val success: Boolean,
    val note: String = ""
)

@Serializable
data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val language: AppLanguage = AppLanguage.ID,
    val themeId: AppThemeId = AppThemeId.DARK_LIME,
    val layoutMode: LayoutMode = LayoutMode.GRID,
    val keepAliveEnabled: Boolean = false,
    val selectedProviderId: String = AiProvider.MUSE.id
)
