package id.workspace.multiai.core

object Strings {
    fun tr(lang: AppLanguage, id: String, en: String): String =
        if (lang == AppLanguage.EN) en else id

    fun tabAccounts(lang: AppLanguage) = tr(lang, "Akun", "Accounts")
    fun tabTalk(lang: AppLanguage) = tr(lang, "Talk", "Talk")
    fun tabMonitor(lang: AppLanguage) = tr(lang, "Monitor", "Monitor")
    fun tabSessions(lang: AppLanguage) = tr(lang, "Sesi", "Sessions")
    fun tabSettings(lang: AppLanguage) = tr(lang, "Atur", "Settings")

    fun addAccount(lang: AppLanguage) = tr(lang, "Tambah akun", "Add account")
    fun slotDefaultName(index: Int) = "Slot $index"
    fun activeCount(lang: AppLanguage, count: Int) =
        tr(lang, "$count aktif", "$count active")
    fun readyStatus(lang: AppLanguage) = tr(lang, "Siap", "Ready")
    fun liveStatus(lang: AppLanguage) = tr(lang, "Aktif", "Live")
    fun noProxy(lang: AppLanguage) = tr(lang, "Tanpa proxy", "No proxy")

    fun rename(lang: AppLanguage) = tr(lang, "Ubah nama", "Rename")
    fun avatarColor(lang: AppLanguage) = tr(lang, "Warna avatar", "Avatar color")
    fun desktopMode(lang: AppLanguage) = tr(lang, "Mode desktop", "Desktop mode")
    fun freeRam(lang: AppLanguage) = tr(lang, "Tutup proses (bebaskan RAM)", "Close process (free RAM)")
    fun resetSlot(lang: AppLanguage) = tr(lang, "Reset data slot", "Reset slot data")
    fun removeSlot(lang: AppLanguage) = tr(lang, "Hapus slot", "Remove slot")

    fun confirmResetTitle(lang: AppLanguage) = tr(lang, "Reset data slot?", "Reset slot data?")
    fun confirmResetBody(lang: AppLanguage, name: String) = tr(
        lang,
        "Semua cookie, login, dan cache untuk \"$name\" akan dihapus permanen.",
        "All cookies, login sessions, and cache for \"$name\" will be permanently deleted."
    )
    fun confirm(lang: AppLanguage) = tr(lang, "Ya, lanjutkan", "Confirm")
    fun cancel(lang: AppLanguage) = tr(lang, "Batal", "Cancel")
    fun save(lang: AppLanguage) = tr(lang, "Simpan", "Save")

    fun sessionsNote(lang: AppLanguage) = tr(
        lang,
        "Membebaskan RAM hanya menutup proses WebView di memori. Cookie dan sesi login tetap tersimpan aman.",
        "Freeing RAM only closes the WebView process in memory. Login cookies and sessions remain safely stored."
    )
    fun closeAllSessions(lang: AppLanguage) = tr(lang, "Tutup Semua Sesi", "Close All Sessions")
    fun noLiveSessions(lang: AppLanguage) = tr(
        lang,
        "Belum ada proses slot yang aktif di memori.",
        "No slot processes are currently running in memory."
    )

    fun monitorSubtitle(lang: AppLanguage) = tr(
        lang,
        "Status slot dan log unduhan terbaru (data pemakaian bersifat perkiraan).",
        "Slot status and recent download logs (usage metrics are estimates)."
    )
    fun downloadLogTitle(lang: AppLanguage) = tr(lang, "Log Unduhan", "Download Log")
    fun noDownloads(lang: AppLanguage) = tr(lang, "Belum ada riwayat unduhan.", "No download history yet.")

    fun appearanceSection(lang: AppLanguage) = tr(lang, "Tampilan & Bahasa", "Appearance & Language")
    fun themeLabel(lang: AppLanguage) = tr(lang, "Tema Warna", "Color Theme")
    fun languageLabel(lang: AppLanguage) = tr(lang, "Bahasa", "Language")
    fun layoutLabel(lang: AppLanguage) = tr(lang, "Tampilan Daftar Akun", "Accounts Layout")

    fun networkSection(lang: AppLanguage) = tr(lang, "Jaringan & Proxy", "Network & Proxy")
    fun globalProxyLabel(lang: AppLanguage) = tr(lang, "Proxy Global (Semua Slot)", "Global Proxy (All Slots)")
    fun slotProxyLabel(lang: AppLanguage) = tr(lang, "Atur Proxy Slot", "Configure Slot Proxy")
    fun checkIpLabel(lang: AppLanguage) = tr(lang, "Cek IP & Status VPN", "Check IP & VPN Status")
    fun ipCheckUrlLabel(lang: AppLanguage) = tr(lang, "URL Cek IP (Worker opsional)", "IP Check URL (optional Worker)")
    fun proxyInheritGlobal(lang: AppLanguage) = tr(lang, "Ikuti Global", "Follow Global")
    fun proxyDirect(lang: AppLanguage) = tr(lang, "Tanpa Proxy", "Direct (No Proxy)")
    fun proxyCustom(lang: AppLanguage) = tr(lang, "Proxy Khusus", "Custom Proxy")
    fun proxyFailedBlocked(lang: AppLanguage) = tr(
        lang,
        "Proxy gagal — koneksi diblokir (tidak beralih ke IP asli).",
        "Proxy failed — connection blocked (no fallback to real IP)."
    )
    fun retry(lang: AppLanguage) = tr(lang, "Coba lagi", "Retry")
    fun socksAuthNote(lang: AppLanguage) = tr(
        lang,
        "Catatan: Android WebView hanya mendukung auth pada HTTP proxy. SOCKS5 tanpa username/password.",
        "Note: Android WebView only supports auth on HTTP proxy. Use SOCKS5 without credentials."
    )
    fun checkUpdateLabel(lang: AppLanguage) = tr(lang, "Cek Update Sekarang", "Check for Updates")
    fun checkingUpdate(lang: AppLanguage) = tr(lang, "Memeriksa pembaruan...", "Checking for updates...")
    fun downloadingUpdate(lang: AppLanguage, percent: Int) = tr(
        lang,
        "Mengunduh pembaruan... $percent%",
        "Downloading update... $percent%"
    )
    fun checkUpdateSupporting(lang: AppLanguage, versionName: String) = tr(
        lang,
        "Versi saat ini v$versionName · Ketuk untuk periksa",
        "Current version v$versionName · Tap to check"
    )
    fun updateCheckFailed(lang: AppLanguage, detail: String?) = if (!detail.isNullOrBlank()) {
        tr(lang, "Gagal memeriksa pembaruan ($detail)", "Update check failed ($detail)")
    } else {
        tr(lang, "Gagal memeriksa pembaruan.", "Update check failed.")
    }
    fun updateDownloadFailed(lang: AppLanguage, detail: String?) = if (!detail.isNullOrBlank()) {
        tr(lang, "Gagal mengunduh pembaruan ($detail)", "Update download failed ($detail)")
    } else {
        tr(lang, "Gagal mengunduh pembaruan.", "Update download failed.")
    }
    fun upToDate(lang: AppLanguage) = tr(lang, "Aplikasi sudah versi terbaru.", "App is up to date.")
    fun updateAvailable(lang: AppLanguage, version: String) = tr(
        lang,
        "Versi baru tersedia: $version",
        "New version available: $version"
    )
    fun installUpdate(lang: AppLanguage) = tr(lang, "Unduh & Pasang", "Download & Install")
    fun grantInstallPerm(lang: AppLanguage) = tr(
        lang,
        "Izinkan pemasangan dari sumber ini di Pengaturan, lalu tekan Pasang lagi.",
        "Allow installs from this source in Settings, then tap Install again."
    )

    // Phase 3: Assisted Broadcast, Monitor Estimates & Encrypted API Key Vault
    fun broadcastTitle(lang: AppLanguage) = tr(lang, "Broadcast", "Broadcast")
    fun broadcastAssistedHint(lang: AppLanguage) = tr(
        lang,
        "Mode Bantu: prompt diisi otomatis, periksa lalu tekan Kirim di halaman AI.",
        "Assisted Mode: prompt is auto-filled, review and tap Send on the AI page."
    )
    fun broadcastStart(lang: AppLanguage, count: Int) = tr(
        lang,
        "Mulai Broadcast ($count Slot)",
        "Start Broadcast ($count Slots)"
    )
    fun broadcastRefill(lang: AppLanguage) = tr(lang, "Isi Ulang", "Refill")
    fun broadcastMarkOk(lang: AppLanguage) = tr(lang, "OK & Lanjut", "OK & Next")
    fun broadcastMarkFail(lang: AppLanguage) = tr(lang, "Gagal", "Fail")
    fun broadcastCancel(lang: AppLanguage) = tr(lang, "Batalkan", "Cancel")
    fun broadcastRetryFailed(lang: AppLanguage) = tr(lang, "Ulangi yang Gagal", "Retry Failed")
    fun addTemplate(lang: AppLanguage) = tr(lang, "+ Template", "+ Template")

    fun estimateBadge(lang: AppLanguage) = tr(lang, "Perkiraan", "Estimate")
    fun clearLog(lang: AppLanguage) = tr(lang, "Bersihkan Log", "Clear Log")

    fun apiKeyVaultTitle(lang: AppLanguage) = tr(lang, "Bank API Key", "API Key Vault")
    fun apiKeyVaultDesc(lang: AppLanguage) = tr(
        lang,
        "Terenkripsi lokal (Android Keystore). Hanya brankas & salin cepat.",
        "Locally encrypted (Android Keystore). Vault & quick-copy only."
    )
    fun addApiKey(lang: AppLanguage) = tr(lang, "Tambah API Key", "Add API Key")
    fun copy(lang: AppLanguage) = tr(lang, "Salin", "Copy")
    fun copied(lang: AppLanguage) = tr(lang, "Disalin ke clipboard.", "Copied to clipboard.")
    fun delete(lang: AppLanguage) = tr(lang, "Hapus", "Delete")
    fun back(lang: AppLanguage) = tr(lang, "Kembali", "Back")

    // Phase 4: Muse Talk (Cloudflare Workers + D1)
    fun talkTitle(lang: AppLanguage) = "Muse Talk"
    fun talkSetupRequired(lang: AppLanguage) = tr(
        lang,
        "Muse Talk belum diatur. Ikuti 3 langkah berikut untuk menghubungkan Cloudflare Worker + D1 gratis milik tim Anda:",
        "Muse Talk is not configured yet. Follow 3 steps to connect your team's free Cloudflare Worker + D1:"
    )
    fun talkOpenSettings(lang: AppLanguage) = tr(lang, "Buka Pengaturan Muse Talk", "Open Muse Talk Settings")
    fun talkTestConnection(lang: AppLanguage) = tr(lang, "Uji Koneksi (/health → /fingerprint)", "Test Connection (/health → /fingerprint)")
    fun talkQuotaExceeded(lang: AppLanguage) = tr(
        lang,
        "Kuota Cloudflare Worker/D1 habis. Coba lagi setelah reset pukul 07.00 WIB.",
        "Cloudflare Worker/D1 quota reached. Retry after reset at 07:00 WIB."
    )

    fun powerSection(lang: AppLanguage) = tr(lang, "Keamanan & Daya", "Security & Power")
    fun keepAliveLabel(lang: AppLanguage) = tr(lang, "Jaga Sesi Tetap Hidup (Keep-Alive)", "Keep Sessions Alive")
    fun keepAliveDesc(lang: AppLanguage) = tr(
        lang,
        "Menjalankan layanan latar depan agar sesi aktif tidak mudah dimatikan sistem.",
        "Runs a foreground service so active sessions are less likely to be killed by the OS."
    )
    fun batteryOptLabel(lang: AppLanguage) = tr(lang, "Optimasi Baterai Android", "Android Battery Optimization")
    fun batteryOptDesc(lang: AppLanguage) = tr(
        lang,
        "Buka pengaturan baterai untuk mengizinkan aplikasi berjalan tanpa batas.",
        "Open battery settings to allow unrestricted background execution."
    )

    fun aboutSection(lang: AppLanguage) = tr(lang, "Tentang & Kompatibilitas", "About & Compatibility")
    fun webViewLabel(lang: AppLanguage) = tr(lang, "System WebView", "System WebView")
    fun webViewUpdateHint(lang: AppLanguage) = tr(
        lang,
        "Beberapa fitur WebView modern belum didukung. Perbarui Android System WebView di Play Store.",
        "Some modern WebView features are unsupported. Please update Android System WebView."
    )

    fun onboardingTitle(lang: AppLanguage) = tr(lang, "Selamat Datang di Slotra", "Welcome to Slotra")
    fun onboardingSubtitle(lang: AppLanguage) = tr(
        lang,
        "Semua akun AI dalam satu ruang terisolasi. Gratis 100% tanpa batas.",
        "All your AI accounts in one isolated workspace. 100% free without limits."
    )
    fun startFirstAccount(lang: AppLanguage) = tr(lang, "Tambah Akun Pertama", "Add First Account")
    fun skipToDashboard(lang: AppLanguage) = tr(lang, "Masuk ke Dashboard", "Go to Dashboard")

    fun reload(lang: AppLanguage) = tr(lang, "Muat ulang", "Reload")
    fun backToDashboard(lang: AppLanguage) = tr(lang, "Dashboard", "Dashboard")
    fun closeAndFreeRam(lang: AppLanguage) = tr(lang, "Tutup & Bebas RAM", "Close & Free RAM")
    fun tagMember(lang: AppLanguage) = tr(lang, "Tag anggota", "Tag member")
    fun setSlotTag(lang: AppLanguage) = tr(lang, "Atur Tag / Divisi", "Set Tag / Division")
}
