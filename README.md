# Multi-AI Workspace

Aplikasi Android (*clean-room*, 100% gratis & open source) untuk mengelola banyak akun AI agent secara terisolasi dari satu HP.

## Fitur Fase 1 (Inti)
- **4 Provider AI × 10 Slot:** Muse, Claude, Gemini, dan ChatGPT.
- **Isolasi Proses & Data WebView:** Pool 6 proses terpisah (`:pool1`–`:pool6`) dengan `WebView.setDataDirectorySuffix` per slot agar sesi login tidak saling menimpa.
- **Hardened WebView:** `MIXED_CONTENT_NEVER_ALLOW`, allowlist domain provider & OAuth resmi, validasi origin pada `addWebMessageListener`, konfirmasi eksplisit kamera/mikrofon.
- **Upload & Download:** Dukungan `<input type="file">`, `DownloadManager`, serta unduhan `blob:`/`data:` ke folder Downloads via `MediaStore`.
- **Floating Assist Pill:** Muat ulang, Mode Desktop/Mobile, kembali ke Dashboard tanpa mematikan sesi, dan Tutup & Bebas RAM.
- **UI & Pengaturan:** 6 tema warna gratis, tampilan Grid/List, Bahasa Indonesia & Inggris, serta Keep-Alive foreground service opsional.

## Tech Stack
- Kotlin + Coroutines, Jetpack Compose (Material 3)
- `androidx.webkit`, DataStore Preferences, `kotlinx.serialization`, OkHttp

## Build APK
- **GitHub Actions:** Push ke branch `main` untuk memicu workflow `.github/workflows/android-build.yml` dan mengunduh APK dari tab **Actions → Artifacts**.
- **Lokal:** Buka folder ini di Android Studio atau jalankan `gradle assembleDebug` dengan JDK 17 & Android SDK (API 35).

## Dokumentasi
- [PRD & UI/UX v1.1](docs/PRD%20dan%20UI%20UX%20Multi-AI%20Workspace%20v1.1%20(export).md)
- [PRD](docs/PRD.md)
- [UI/UX](docs/UI_UX.md)
