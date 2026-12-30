# Slotra (v1.1.0)

*Semua akun AI dalam satu ruang terisolasi.*

Aplikasi Android (*clean-room*, 100% gratis & open source) untuk mengelola banyak akun AI agent secara terisolasi dari satu HP, lengkap dengan proxy per-slot, Broadcast mode bantu, Bank API Key terenkripsi, dan kolaborasi tim **Slotra Talk** berbasis **Cloudflare Workers + D1**.

## Fitur Lengkap
- **Multi-AI Terisolasi:** 4 Provider AI (**Muse**, **Claude**, **Gemini**, **ChatGPT**) × 10 slot, pool 6 proses terisolasi + `WebView.setDataDirectorySuffix`, upload & unduh (`MediaStore` + `blob:`/`data:` + long-press gambar), Floating Assist Pill, 6 tema gratis, tipografi **Plus Jakarta Sans**, Splash Screen, Bahasa ID/EN, Keep-Alive.
- **Jaringan & Proxy:** Proxy per-slot & global (*fail-closed*, tanpa fallback IP asli), **Auto-Select Proxy per Negara**, Cek IP & status VPN, serta Auto-Update in-app dengan verifikasi wajib **SHA-256**.
- **Produktivitas:** Broadcast **Mode Bantu** + template + ulangi yang gagal, Monitor perkiraan pemakaian & log unduhan ringkas, serta **Bank API Key** terenkripsi **Android Keystore (`AES-256-GCM`)**.
- **Slotra Talk (Cloudflare D1):** Inbox ruangan bergaya WhatsApp (`Ruang Utama`, `Divisi Konten`, `Divisi Teknis`), gelembung chat terarah, `@mention`, Polling interaktif, Approval izin khusus admin, Stok Konten, status Tim, cache SQLite lokal, dan sinkronisasi latar belakang `WorkManager`.

## Build APK & Deploy Backend
- **APK:** Push ke `main` memicu GitHub Actions (`.github/workflows/android-build.yml`) menghasilkan Debug & Release APK (dengan signing keystore permanen via GitHub Secrets).
- **Cloudflare Worker + D1:** Lihat panduan di [cloudflare-worker/README.md](cloudflare-worker/README.md).
- **Bridge Muse:** Gunakan `cloudflare-worker/client/bridge-cloudflare.mjs` (Node.js 18+ tanpa dependency eksternal).

## Dokumentasi
- [UI/UX Mobile Prototype (HTML)](docs/ui-preview.html)
- [PRD & UI/UX v1.1](docs/PRD%20dan%20UI%20UX%20Multi-AI%20Workspace%20v1.1%20(export).md)
- [PRD](docs/PRD.md) · [UI/UX](docs/UI_UX.md)
