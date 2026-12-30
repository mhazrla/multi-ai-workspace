package id.workspace.multiai.core

enum class AiProvider(
    val id: String,
    val displayName: String,
    val initial: String,
    val homeUrl: String,
    val allowedHosts: Set<String>,
    val originRules: Set<String>
) {
    MUSE(
        id = "muse",
        displayName = "Muse",
        initial = "M",
        homeUrl = "https://muse.ai",
        allowedHosts = setOf("muse.ai", "www.muse.ai", "app.muse.ai"),
        originRules = setOf("https://muse.ai", "https://*.muse.ai")
    ),
    CLAUDE(
        id = "claude",
        displayName = "Claude",
        initial = "C",
        homeUrl = "https://claude.ai",
        allowedHosts = setOf("claude.ai", "www.claude.ai", "console.anthropic.com", "anthropic.com"),
        originRules = setOf("https://claude.ai", "https://*.claude.ai")
    ),
    GEMINI(
        id = "gemini",
        displayName = "Gemini",
        initial = "G",
        homeUrl = "https://gemini.google.com",
        allowedHosts = setOf("gemini.google.com", "aistudio.google.com", "bard.google.com"),
        originRules = setOf("https://gemini.google.com", "https://aistudio.google.com", "https://*.google.com")
    ),
    CHATGPT(
        id = "chatgpt",
        displayName = "ChatGPT",
        initial = "O",
        homeUrl = "https://chatgpt.com",
        allowedHosts = setOf("chatgpt.com", "chat.openai.com", "auth.openai.com", "openai.com", "auth0.openai.com"),
        originRules = setOf("https://chatgpt.com", "https://*.chatgpt.com", "https://*.openai.com")
    );

    companion object {
        const val MAX_SLOTS_PER_PROVIDER = 10

        val OAUTH_HOSTS: Set<String> = setOf(
            "accounts.google.com",
            "accounts.youtube.com",
            "appleid.apple.com",
            "login.microsoftonline.com",
            "login.live.com",
            "facebook.com",
            "m.facebook.com",
            "www.facebook.com",
            "meta.com",
            "www.meta.com",
            "instagram.com",
            "www.instagram.com"
        )

        fun fromId(id: String?): AiProvider =
            entries.firstOrNull { it.id == id } ?: MUSE

        fun isHostAllowed(provider: AiProvider, host: String?): Boolean {
            if (host.isNullOrBlank()) return false
            val lower = host.lowercase()
            if (matchesDomainSet(lower, provider.allowedHosts)) return true
            return matchesDomainSet(lower, OAUTH_HOSTS)
        }

        fun isProviderOrigin(provider: AiProvider, host: String?): Boolean {
            if (host.isNullOrBlank()) return false
            return matchesDomainSet(host.lowercase(), provider.allowedHosts)
        }

        private fun matchesDomainSet(host: String, domains: Set<String>): Boolean {
            return domains.any { allowed ->
                host == allowed || host.endsWith(".$allowed")
            }
        }
    }
}
