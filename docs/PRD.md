# Product Requirements Document (PRD) — Multi-AI Workspace Android (Clean-Room, 100% Gratis)

- **Versi Dokumen:** 1.0
- **Tanggal:** 30 Desember 2026
- **Target Platform:** Android (Min SDK 28 / Android 9, Target SDK 35 / Android 15)
- **Model Lisensi:** 100% Gratis & Open Source (tanpa paywall, tanpa iklan, tanpa telemetri pengembang)
- **Backend Tim:** Cloudflare Workers + D1 SQLite (kompatibel penuh dengan `musetalk-complete/cloudflare`)

---

## 1. Ringkasan Produk & Tujuan

Aplikasi **Multi-AI Workspace** adalah aplikasi Android baru yang dibangun dari nol (*clean-room*) untuk mengelola banyak akun AI sekaligus dalam satu tempat, dengan isolasi sesi penuh per slot, dukungan proxy per slot/global, broadcast massal, serta kolaborasi tim **Muse Talk** berbasis **Cloudflare Workers + D1** gratis.

### Tujuan Utama
1. **Multi-AI & Multi-Slot Terisolasi:** Mendukung 4 provider AI (**Muse**, **Claude**, **Gemini**, **ChatGPT**) dengan masing-masing **10 slot akun** saat peluncuran (arsitektur modular agar mudah diperluas ke **20 slot per provider**).
2. **100% Gratis Tanpa Paywall:** Seluruh fitur (tema, proxy, cek IP, keep-alive, broadcast, monitor, Bank API Key, dan Muse Talk tim) aktif penuh tanpa gerbang berbayar.
3. **Update In-Place Tanpa Kehilangan Data:** Mendukung instal timpa (*in-place update*) baik secara manual maupun lewat fitur Auto-Update GitHub Releases tanpa perlu uninstall APK lama.
4. **Keamanan WebView yang Diperketat:** Memperbaiki celah umum pada wrapper WebView (validasi origin JS bridge, larangan mixed content, allowlist domain, enkripsi kredensial lokal).

---

## 2. Arsitektur Teknis & Isolasi

### 2.1 Isolasi Proses & Data WebView per Slot
Setiap slot (`<provider>_<n>`, mis. `muse_1`..`muse_10`, `claude_1`..`claude_10`) memiliki:
- **Activity khusus pada proses Android terpisah** (mis. `:slot_muse_1`, `:slot_claude_1`, atau pool proses terisolasi per slot aktif) agar cookie jar dan `androidx.webkit.ProxyController` tidak saling bertabrakan antar-slot.
- **Direktori data WebView terpisah** via `WebView.setDataDirectorySuffix("<provider>_<n>")` (`app_webview_<provider>_<n>`), menjaga `localStorage`, `sessionStorage`, IndexedDB, cache, dan cookie login benar-benar terpisah.
- **Pembebasan RAM tanpa hapus cookie:** Menutup proses/activity slot hanya menghentikan renderer di memori; sesi login di disk tetap aman.

### 2.2 Strategi Update In-Place (Tanpa Uninstall)
Agar pengguna cukup menimpa APK saat ada rilis baru:
1. **`applicationId` Tetap:** Menggunakan satu `applicationId` permanen sejak v1.0.0 (mis. `id.workspace.multiai`).
2. **Satu Release Keystore Sejak Awal:** Membuat satu file keystore `.jks` khusus rilis (disimpan aman di luar repo Git) dan dipakai konsisten di setiap build.
3. **Monotonic `versionCode`:** Setiap rilis menaikkan `versionCode` (`1` → `2` → `3`, dst.).
4. **Auto-Update In-App:** Mengecek `update.json` di GitHub Releases, membandingkan `versionCode`, mengunduh APK ke cache privat, memverifikasi SHA-256 (opsional/direkomendasikan), lalu memicu `ACTION_INSTALL_PACKAGE` via `FileProvider`.

### 2.3 Keamanan WebView & Penyimpanan Rahasia
- **Validasi Origin JS Bridge:** Setiap metode `@JavascriptInterface` memeriksa URL/origin aktif di main thread WebView terhadap allowlist domain provider terkait sebelum memproses payload.
- **Mixed Content Dinonaktifkan:** `WebSettings.MIXED_CONTENT_NEVER_ALLOW` untuk mencegah pemuatan subresource HTTP tidak aman di halaman HTTPS.
- **Allowlist Navigasi Domain:** Hanya mengizinkan host resmi masing-masing provider (`muse.ai`, `claude.ai`, `gemini.google.com`, `chatgpt.com`/`openai.com`) dan domain autentikasi OAuth resmi (`accounts.google.com`, `appleid.apple.com`, `login.microsoftonline.com`, `facebook.com`, `meta.com`); URL eksternal lain dibuka di browser sistem.
- **Izin Media Berbasis Prompt:** Permintaan `CAMERA` / `RECORD_AUDIO` dari WebView hanya diberikan jika origin cocok dengan allowlist provider dan pengguna menyetujui dialog konfirmasi.
- **Penyimpanan Terenkripsi:** `ROOM_TOKEN` Cloudflare, password proxy, dan **Bank API Key** disimpan menggunakan `EncryptedSharedPreferences` / `AndroidKeyStore`.
- **Manifest Hardening:** `android:allowBackup="false"`, `android:usesCleartextTraffic="false"`, hanya `MainActivity` yang `exported="true"`.

### 2.4 Diagram Arsitektur Sistem

```mermaid
flowchart LR
    UI["Aplikasi Android (MainActivity + 4 Tab)"] -->|"Buka Slot"| SLOT["Slot WebView Activity (:proses terpisah)"]
    SLOT -->|"setDataDirectorySuffix"| DATA["Profil WebView Terisolasi (Cookie & Storage)"]
    SLOT -->|"ProxyController"| PROXY["Proxy Per-Slot / Global (HTTP/SOCKS5)"]
    PROXY -->|"HTTPS + Allowlist"| AI["Provider AI (Muse / Claude / Gemini / ChatGPT)"]
    UI -->|"BroadcastService"| SLOT
    UI -->|"HTTPS + Bearer ROOM_TOKEN"| CF["Cloudflare Worker (musetalk-complete)"]
    CF --> D1["Cloudflare D1 SQLite"]
    BRIDGE["Bridge Script di Mesin Muse"] -->|"Polling /fingerprint & /messages"| CF
    UI -->|"Cek update.json"| GH["GitHub Releases (Auto-Update APK)"]
```

---

## 3. Spesifikasi Fitur Bertahap (4 Fase)

### Fase 1 — Core Multi-Slot App
Fokus: Fondasi aplikasi yang stabil, cepat, dan siap dipakai harian.
- **4 Provider AI × 10 Slot (Siap Ekspansi ke 20):**
  - Pengalih provider di Dashboard (**Muse**, **Claude**, **Gemini**, **ChatGPT**).
  - Konfigurasi slot berbasis tabel/konstanta agar penambahan ke 20 slot per provider cukup mengubah konfigurasi & deklarasi manifest.
- **Navigasi Utama (4 Tab):**
  - **Akun:** Dashboard slot (tampilan Grid/List), custom nama slot, custom avatar (bawaan + galeri), indikator slot aktif/"sedang bekerja".
  - **Monitor:** Ringkasan pemakaian, status slot aktif, dan riwayat log unduhan.
  - **Sesi:** Daftar slot hangat di memori, tombol tutup slot untuk bebaskan RAM tanpa menghapus cookie login.
  - **Pengaturan:** Pilihan 6 tema warna, wallpaper bawaan/kustom, bahasa **Indonesia / Inggris**, toggle Keep-Alive, akses pengecualian optimasi baterai.
- **WebView Core:**
  - Upload file (`<input type="file">`, single & multiple).
  - Unduhan HTTP + `blob:` / `data:` URI (disimpan ke folder Downloads lewat `MediaStore`).
  - Keep-Alive Foreground Service (`specialUse`) opsional dengan notifikasi persisten.
  - Floating Assist Pill di dalam layar slot (reload, ganti UA desktop/mobile, tutup slot, kembali ke dashboard).

### Fase 2 — Proxy Per-Slot, Cek IP & Auto-Update
Fokus: Jaringan independen per akun dan kemudahan pembaruan aplikasi.
- **Proxy Per-Slot & Global:**
  - Menggunakan `androidx.webkit.ProxyController` per proses slot.
  - Mendukung protokol `HTTP`, `HTTPS`, `SOCKS5`, serta autentikasi `username` dan `password` (ditangani lewat `onReceivedHttpAuthRequest` / konfigurasi proxy).
  - Mode: *Tanpa Proxy*, *Proxy Global (semua slot)*, atau *Proxy Khusus per Slot*.
- **Cek IP & Deteksi VPN:**
  - Menampilkan IP keluar (*exit IP*), negara/ISP, dan status koneksi VPN aktif langsung dari aplikasi maupun per slot (memastikan proxy benar-benar aktif).
- **Auto-Update In-App (GitHub Releases):**
  - Pengecekan otomatis/manual ke `update.json` pada repositori GitHub rilis Anda.
  - Menampilkan catatan rilis (*changelog*), mengunduh APK, dan memicu instal timpa (*in-place*).

### Fase 3 — Broadcast, Monitor & Bank API Key
Fokus: Produktivitas massal dan pemantauan otomatis.
- **Broadcast Massal (`BroadcastService`):**
  - Mengirim satu prompt/pesan ke banyak slot sekaligus (lintas slot dalam satu provider atau campuran).
  - Template pesan cepat + tombol **"Bangunkan Semua"**.
  - Adapter JS State Machine modular per provider (`DETECT` → `INSERT` → `SEND` → `VERIFY`) dengan proteksi anti-duplikasi dan ringkasan hasil (`OK` / `FAIL` + alasan).
- **Monitor Pemakaian & Status Kerja:**
  - Pelacakan status slot sedang bekerja (*heartbeat/probe*) dan parser ringkasan pemakaian/limit per akun.
  - Log unduhan lokal (maks 50 entri terakhir) dan diagnostik error jaringan.
- **Bank API Key Lokal:**
  - Brankas penyimpanan API Key (OpenAI, Anthropic, Google AI, dll.) terenkripsi lokal memakai `AndroidKeyStore` / `EncryptedSharedPreferences`, lengkap dengan salin cepat dan kategori.

### Fase 4 — Muse Talk Client (Cloudflare Workers + D1)
Fokus: Kolaborasi tim & orkestrasi agen Muse terintegrasi langsung dengan `musetalk-complete/cloudflare`.
- **Koneksi Server Cloudflare:**
  - Input URL Worker (`https://...workers.dev`), `ROOM_TOKEN` (disimpan terenkripsi), dan Nama Tampil pemilik.
  - Uji koneksi lewat `GET /health` sebelum menyimpan.
- **Polling Hemat Kuota D1:**
  - Menggunakan `GET /fingerprint` untuk mengecek perubahan (`revision` / counters) dan hanya menarik delta `GET /messages?since=...` bila ada perubahan.
- **Fitur Chat & Kolaborasi:**
  - **Ruangan Divisi:** Berpindah antar ruang (`utama`, divisi konten, divisi teknis, dll.).
  - **Pesan & `@mention`:** Highlight `@nama` (bold & berwarna), reply pesan, reaksi emoji (`/react`), pin (`/pin`), dan tarik pesan (`/recall`).
  - **Kartu Interaktif:** Membuat dan merespons **Polling** (`poll`), **Approval Izin** (`approval` dengan tombol Setuju/Tolak), serta **Transfer & Daftar Skill** (`skill` + tombol unduh).
  - **Stok Konten:** Papan status item stok (`GET /stok`, `POST /stok`, `DELETE /stok/:id`).
  - **Monitor & Statistik Tim:** Status anggota (`/members`, `/status`, `/seen`), laporan monitor agen (`/monitor`), dan ringkasan statistik aktivitas 7 hari.

---

## 4. Kebutuhan Non-Fungsional

| Aspek | Target |
|---|---|
| **Ukuran APK** | Ringan (< 10 MB untuk inti aplikasi, tanpa SDK analitik/iklan). |
| **Kompatibilitas OS** | Android 9 (API 28) hingga Android 15 (API 35). |
| **Kinerja Memori** | Slot hanya memakan RAM saat dibuka; tombol "Bebaskan RAM" harus menutup proses slot tanpa menghapus cookie. |
| **Keandalan Polling D1** | Saat idle, hanya memanggil `/fingerprint` (membaca baris `meta` saja) agar aman di kuota gratis Cloudflare D1. |
| **Lokalisasi** | Mendukung penuh Bahasa Indonesia (default) dan Bahasa Inggris. |

---

## 5. Kriteria Penerimaan (Acceptance Criteria) per Fase

- **Fase 1 Selesai Jika:**
  1. Pengguna dapat login ke minimal 2 slot berbeda pada provider yang sama (mis. Muse Slot 1 & Slot 2) dengan akun berbeda secara bersamaan tanpa sesi saling menimpa.
  2. Upload gambar/file dan download file (termasuk `blob:`) berhasil tersimpan di folder Downloads Android.
  3. Mengubah salah satu dari 6 tema dan bahasa ID/EN langsung diterapkan tanpa perlu restart paksa atau menghapus data.
  4. Instal timpa APK versi `versionCode` lebih tinggi mempertahankan seluruh login dan pengaturan.
- **Fase 2 Selesai Jika:**
  1. Proxy berbeda dapat dipasang pada Slot 1 dan Slot 2; halaman Cek IP di masing-masing slot menampilkan IP sesuai proxy masing-masing.
  2. Cek Update berhasil membaca `update.json` dan mengunduh APK pembaruan.
- **Fase 3 Selesai Jika:**
  1. Broadcast ke beberapa slot berjalan berurutan di background melalui `BroadcastService` dan melaporkan status `OK`/`FAIL` per slot.
  2. API Key yang disimpan di Bank API Key tersimpan terenkripsi dan tidak terbaca sebagai plaintext di `SharedPreferences` standar.
- **Fase 4 Selesai Jika:**
  1. Aplikasi terhubung ke Worker `musetalk-complete/cloudflare` dengan `ROOM_TOKEN` valid.
  2. Pesan, `@mention`, reaksi, poll, approval, skill, stok konten, dan monitor anggota tersinkronisasi dua arah antara aplikasi Android, klien web, dan bridge Muse.
