package id.workspace.multiai.core

object Strings {
    fun tr(lang: AppLanguage, id: String, en: String): String =
        if (lang == AppLanguage.EN) en else id

    fun tabAccounts(lang: AppLanguage) = tr(lang, "Akun", "Accounts")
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
    fun themeLabel(lang: AppLanguage) = tr(lang, "Tema Warna (6 Gratis)", "Color Theme (6 Free)")
    fun languageLabel(lang: AppLanguage) = tr(lang, "Bahasa", "Language")
    fun layoutLabel(lang: AppLanguage) = tr(lang, "Tampilan Daftar Akun", "Accounts Layout")

    fun networkSection(lang: AppLanguage) = tr(lang, "Jaringan (Fase 2)", "Network (Phase 2)")
    fun networkDesc(lang: AppLanguage) = tr(
        lang,
        "Proxy per-slot & global (HTTP/SOCKS5) serta Cek IP akan hadir di Fase 2.",
        "Per-slot & global proxy (HTTP/SOCKS5) and IP Check will arrive in Phase 2."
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

    fun onboardingTitle(lang: AppLanguage) = tr(lang, "Selamat Datang di Multi-AI Workspace", "Welcome to Multi-AI Workspace")
    fun onboardingSubtitle(lang: AppLanguage) = tr(
        lang,
        "Kelola hingga 10 akun terisolasi per AI secara gratis tanpa batas.",
        "Manage up to 10 isolated accounts per AI for free without limits."
    )
    fun startFirstAccount(lang: AppLanguage) = tr(lang, "Tambah Akun Pertama", "Add First Account")
    fun skipToDashboard(lang: AppLanguage) = tr(lang, "Masuk ke Dashboard", "Go to Dashboard")

    fun reload(lang: AppLanguage) = tr(lang, "Muat ulang", "Reload")
    fun backToDashboard(lang: AppLanguage) = tr(lang, "Dashboard", "Dashboard")
    fun closeAndFreeRam(lang: AppLanguage) = tr(lang, "Tutup & Bebas RAM", "Close & Free RAM")
}
