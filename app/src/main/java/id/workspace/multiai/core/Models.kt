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
enum class AutoApproveMode {
    OFF, ALL, CUSTOM_URL
}

@Serializable
enum class ProxyProtocol {
    HTTP, SOCKS5
}

@Serializable
enum class SlotProxyMode {
    INHERIT_GLOBAL,
    DIRECT,
    CUSTOM
}

@Serializable
data class ProxyConfig(
    val enabled: Boolean = false,
    val protocol: ProxyProtocol = ProxyProtocol.HTTP,
    val host: String = "",
    val port: Int = 8080,
    val username: String = "",
    val encryptedPassword: String = ""
) {
    val isValid: Boolean
        get() = enabled && host.isNotBlank() && port in 1..65535

    fun shortLabel(): String = "${protocol.name} $host:$port"

    fun webViewProxyUrl(): String = when (protocol) {
        ProxyProtocol.HTTP -> "http://$host:$port"
        ProxyProtocol.SOCKS5 -> "socks5://$host:$port"
    }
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
    val hasSessionHint: Boolean = false,
    val proxyMode: SlotProxyMode = SlotProxyMode.INHERIT_GLOBAL,
    val customProxy: ProxyConfig = ProxyConfig(),
    val customRenamed: Boolean = false,
    val tag: String = ""
)

@Serializable
data class SlotProfileCache(
    val slotId: String,
    val detectedName: String = "",
    val avatarUrl: String = "",
    val updatedAt: Long = 0L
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
data class ApiKeyItem(
    val id: String,
    val label: String,
    val providerTag: String,
    val encryptedKey: String,
    val note: String = "",
    val updatedAt: Long = 0L
)

@Serializable
data class BroadcastTemplate(
    val id: String,
    val title: String,
    val body: String
)

@Serializable
data class SlotUsageEstimate(
    val slotId: String,
    val plan: String = "",
    val usageSummary: String = "",
    val resetHint: String = "",
    val updatedAt: Long = 0L
)

@Serializable
data class BroadcastStepResult(
    val jobId: String,
    val slotId: String,
    val status: String, // "OK", "FAIL", "CANCEL"
    val note: String = "",
    val timestamp: Long = 0L
)

@Serializable
data class TalkServerConfig(
    val workerUrl: String = "",
    val encryptedToken: String = "",
    val displayName: String = "Owner",
    val role: String = "admin"
)

@Serializable
data class AppSettings(
    val onboardingCompleted: Boolean = false,
    val language: AppLanguage = AppLanguage.ID,
    val themeId: AppThemeId = AppThemeId.DARK_LIME,
    val layoutMode: LayoutMode = LayoutMode.GRID,
    val keepAliveEnabled: Boolean = false,
    val selectedProviderId: String = AiProvider.MUSE.id,
    val globalProxy: ProxyConfig = ProxyConfig(),
    val ipCheckUrl: String = "",
    val updateManifestUrl: String = "https://github.com/mhazrla/slotra/releases/latest/download/update.json",
    val talkConfig: TalkServerConfig = TalkServerConfig(),
    val autoApproveMode: AutoApproveMode = AutoApproveMode.OFF,
    val autoApproveUrls: String = "",
    val privacyIsolationEnabled: Boolean = true
)
