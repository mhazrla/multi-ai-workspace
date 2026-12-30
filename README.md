# Multi-AI Workspace (v1.0.0)

Aplikasi Android (*clean-room*, 100% gratis & open source) untuk mengelola banyak akun AI agent secara terisolasi dari satu HP, lengkap dengan proxy per-slot, Broadcast mode bantu, Bank API Key terenkripsi, dan kolaborasi tim **Muse Talk** berbasis **Cloudflare Workers + D1**.

## Fitur Lengkap (Fase 1–4)
- **Fase 1 (Inti):** 4 Provider AI (**Muse**, **Claude**, **Gemini**, **ChatGPT**) × 10 slot, pool 6 proses terisolasi (`:pool1`–`:pool6`) + `WebView.setDataDirectorySuffix`, upload & unduh (`MediaStore` + `blob:`/`data:` + long-press gambar), Floating Assist Pill, 6 tema gratis, Bahasa ID/EN, Keep-Alive.
- **Fase 2 (Jaringan):** Proxy per-slot & global (*fail-closed*, tanpa fallback IP asli), **Auto-Select Proxy per Negara** (uji paralel & pilih tercepat), Cek IP & status VPN, serta Auto-Update in-app dengan verifikasi wajib **SHA-256**.
- **Fase 3 (Produktivitas):** Broadcast **Mode Bantu** + template + ulangi yang gagal, Monitor perkiraan pemakaian & log unduhan, serta **Bank API Key** terenkripsi **Android Keystore (`AES-256-GCM`)**.
- **Fase 4 (Muse Talk — Cloudflare D1):** Tab **Talk** (Chat ruangan, `@mention`, Polling, Approval izin khusus admin, Stok Konten, status Tim), cache SQLite lokal, WorkManager sinkronisasi latar belakang, dan backend Worker yang ditingkatkan (`cloudflare-worker/`).

## Build APK & Deploy Backend
- **APK:** Push ke `main` memicu GitHub Actions (`.github/workflows/android-build.yml`) menghasilkan Debug & Release APK di tab **Actions → Artifacts**.
- **Cloudflare Worker + D1:** Lihat panduan di [cloudflare-worker/README.md](cloudflare-worker/README.md).
- **Bridge Muse:** Gunakan `cloudflare-worker/client/bridge-cloudflare.mjs` (Node.js 18+ tanpa dependency eksternal).

## Dokumentasi
- [PRD & UI/UX v1.1](docs/PRD%20dan%20UI%20UX%20Multi-AI%20Workspace%20v1.1%20(export).md)
- [PRD](docs/PRD.md) · [UI/UX](docs/UI_UX.md)
