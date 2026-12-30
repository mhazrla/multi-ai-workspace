# Spesifikasi UI/UX — Multi-AI Workspace Android

- **Versi Dokumen:** 1.0
- **Tanggal:** 30 Desember 2026
- **Pendekatan Visual:** Modern Dark-First Glassmorphic UI (dengan opsi mode terang & 6 palet aksen gratis)

---

## 1. Prinsip Desain & Design System

1. **Satu Layar, Satu Fokus:** Setiap tab memiliki hierarki visual yang jelas—header ringkas, kontrol filter/provider di atas, dan konten utama di bawah.
2. **Bebas Paywall & Tanpa Clutter Promosi:** Tidak ada badge "PRO", ikon gembok palsu, atau tombol checkout. Semua fitur tampil setara dan siap pakai.
3. **Kontras & Keterbacaan:** Mengutamakan kontras minimal WCAG AA (`>= 4.5:1` untuk teks normal, `>= 3:1` untuk teks besar/ikon), ukuran target sentuh minimal `48dp × 48dp`.
4. **Feedback Status yang Jelas:** Pengguna selalu tahu slot mana yang sedang login, mana yang aktif di memori (hangat), mana yang sedang bekerja, dan proxy mana yang sedang dipakai.

### 1.1 Design Tokens

| Token | Nilai Default (Dark Lime) | Penggunaan |
|---|---|---|
| `bg.canvas` | `#090B10` | Latar belakang utama layar |
| `bg.surface` | `#121620` | Kartu, bottom sheet, panel |
| `bg.surfaceGlass` | `rgba(255, 255, 255, 0.06)` | Kartu transparan / pill |
| `border.subtle` | `rgba(255, 255, 255, 0.12)` | Garis tepi kartu & pemisah |
| `text.primary` | `#F4F6FA` | Judul & teks utama |
| `text.muted` | `#9AA4B2` | Subjudul, metadata, hint |
| `accent.primary` | `#A3E635` (Theme 1: Lime) | Tombol utama, tab aktif, badge |
| `status.ok` | `#22C55E` | Online, terkirim, proxy aktif |
| `status.warn` | `#F59E0B` | Sedang bekerja, memuat |
| `status.error` | `#EF4444` | Gagal, terputus, timeout |
| `radius.card` | `20dp` | Sudut kartu utama |
| `radius.pill` | `24dp` | Tombol utama & chip |
| `space.unit` | `4dp` (skala: `8, 12, 16, 20, 24`) | Padding & margin konsisten |

### 1.2 Enam Preset Tema Gratis (Tanpa Kunci)
1. **Dark Lime** (Default) — `#A3E635` di atas `#090B10`
2. **Midnight Cyan** — `#22D3EE` di atas `#070B14`
3. **Obsidian Violet** — `#A78BFA` di atas `#0B0914`
4. **Emerald Slate** — `#34D399` di atas `#08100E`
5. **Amber Carbon** — `#FBBF24` di atas `#110D08`
6. **Clean Light** — `#2563EB` di atas `#F8FAFC` (mode terang)

---

## 2. Arsitektur Navigasi

Aplikasi menggunakan **5 Tab Navigasi Bawah** (*Bottom Navigation*) di `MainActivity` agar seluruh fitur inti dan **Muse Talk (D1)** mudah dijangkau dalam 1 ketukan:

1. **Akun** — Provider switcher (`Muse`, `Claude`, `Gemini`, `ChatGPT`), daftar slot (Grid/List), tombol cepat Broadcast.
2. **Muse Talk** — Kolaborasi tim Cloudflare D1 (Ruangan, Chat + `@mention`, Poll, Approval, Stok, Skill, Statistik).
3. **Monitor** — Status kerja real-time, ringkasan pemakaian per slot, dan Log Unduhan.
4. **Sesi** — Manajemen RAM slot aktif (bebaskan RAM tanpa menghapus cookie login).
5. **Pengaturan** — Tema & Wallpaper, Bahasa (ID/EN), Proxy & Cek IP, Keep-Alive, Koneksi Cloudflare D1, Bank API Key, dan Cek Update.

---

## 3. Wireframe & Spesifikasi Layar Utama

### 3.1 Tab Akun (Dashboard Multi-AI)

```text
+------------------------------------------+
|  Multi-AI Workspace        [Broadcast]   |
|  [Muse] [Claude] [Gemini] [ChatGPT]      |
+------------------------------------------+
|  Slot Muse (10)            [Grid | List] |
|  +----------------+  +----------------+  |
|  | (AV) Slot 1    |  | (AV) Slot 2    |  |
|  | Akun Utama     |  | Riset Konten   |  |
|  | ● Aktif  [IP1] |  | ○ Siap   [IP2] |  |
|  +----------------+  +----------------+  |
|  +----------------+  +----------------+  |
|  | (AV) Slot 3    |  | (+) Slot 4     |  |
|  | ...            |  | Tap untuk buka |  |
|  +----------------+  +----------------+  |
+------------------------------------------+
| [Akun] [Talk] [Monitor] [Sesi] [Atur]    |
+------------------------------------------+
```

**Interaksi:**
- **Tap kartu slot:** Membuka proses WebView terisolasi untuk slot tersebut.
- **Tekan lama kartu slot:** Membuka *bottom sheet* aksi slot (Ubah Nama, Ganti Avatar, Atur Proxy Khusus, Reset Data Slot, Tutup Proses RAM).
- **Badge status:** Titik hijau = sesi hangat di memori; titik kuning berdenyut = sedang bekerja; tag `[IP]` kecil = proxy khusus aktif.

### 3.2 Layar Slot WebView + Floating Assist Pill

```text
+------------------------------------------+
|  (WebView: https://muse.ai / claude.ai)  |
|                                          |
|                                          |
|                                          |
|                                          |
|                     +------------------+ |
|                     | [≡] Slot 1  [×]  | |
|                     +------------------+ |
+------------------------------------------+
```

**Interaksi:**
- **Floating Assist Pill** dapat digeser (*draggable*) ke tepi layar agar tidak menutupi kolom input chat AI.
- Tap `[≡]` membuka menu ringkas: *Reload Halaman*, *Mode Desktop/Mobile*, *Cek IP Slot Ini*, *Kembali ke Dashboard* (tanpa mematikan sesi), atau *Tutup & Bebaskan RAM*.

### 3.3 Tab Muse Talk (Cloudflare D1)

```text
+------------------------------------------+
|  Muse Talk  ● LIVE   [Ruang: #utama v]   |
|  [Chat] [Stok] [Skill] [Tim & Statistik] |
+------------------------------------------+
|  [Admin]: @Muse-1 cek stok artikel hari  |
|           ini ya.                        |
|                                          |
|  [Muse-1]: Siap! Ini statusnya:          |
|  +------------------------------------+  |
|  | [APPROVAL] Publikasi 5 Artikel     |  |
|  | Status: Menunggu | [Setuju] [Tolak]|  |
|  +------------------------------------+  |
|                                          |
|  +------------------------------------+  |
|  | [POLL] Fokus konten besok?         |  |
|  | ( ) Tutorial AI   [60%]            |  |
|  | ( ) Berita Tech   [40%]            |  |
|  +------------------------------------+  |
+------------------------------------------+
|  [Ketik pesan / @mention...]     [Kirim] |
+------------------------------------------+
```

**Interaksi:**
- Mengetik `@` memunculkan *autocomplete* daftar anggota & agen Muse yang terdaftar di tabel `members`.
- Sub-tab **Stok** menampilkan papan status (`Menunggu ACC`, `Revisi`, `Siap Tayang`, `Tayang`) dengan tombol tambah/ubah status.
- Sub-tab **Skill** menampilkan paket skill dari pesan bertipe `skill` beserta tombol unduh.
- Sub-tab **Tim & Statistik** menampilkan status `last_seen`, laporan `/monitor`, dan ringkasan aktivitas 7 hari.

### 3.4 Tab Monitor & Tab Sesi

- **Tab Monitor:** Kartu ringkasan atas (Jumlah slot aktif, slot sedang bekerja, akses cepat ke **Log Unduhan**), diikuti daftar kartu pemakaian per slot (plan, kuota/limit, waktu reset).
- **Tab Sesi:** Daftar proses slot yang sedang hidup di RAM beserta tombol **"Bebaskan RAM"** per slot atau **"Tutup Semua Sesi"** dengan keterangan jelas bahwa *cookie login tetap tersimpan*.

### 3.5 Layar Broadcast

```text
+------------------------------------------+
|  < Kembali    Broadcast Massal           |
+------------------------------------------+
|  Template: [Cek Tugas] [Lapor] [Ringkas] |
|  +------------------------------------+  |
|  | Tulis prompt yang dikirim ke       |  |
|  | semua slot terpilih...             |  |
|  +------------------------------------+  |
|  Pilih Provider: [Muse v]  [Pilih Semua] |
|  [✓] Slot 1 (Akun Utama)                 |
|  [✓] Slot 2 (Riset Konten)               |
|  [ ] Slot 3 (Belum login)                |
|                                          |
|  [      Kirim Broadcast (2 Slot)      ]  |
+------------------------------------------+
```

### 3.6 Tab Pengaturan

Dikelompokkan menjadi 5 bagian rapi:
1. **Tampilan & Bahasa:** Pilih 6 Tema Warna, Wallpaper (8 bawaan + pilih dari galeri), Layout (Grid/List), Bahasa (ID/EN).
2. **Jaringan & Proxy:** Mode Proxy (Mati / Global / Per-Slot), Input Host/Port/Username/Password (HTTP/SOCKS5), tombol **Cek IP & Status VPN**.
3. **Koneksi Muse Talk (Cloudflare D1):** URL Worker, `ROOM_TOKEN` (terenkripsi), Nama Tampil, tombol **Uji Koneksi (`/health`)**.
4. **Keamanan & Daya:** **Bank API Key** (terenkripsi lokal), Keep-Alive Foreground Service, Pengecualian Optimasi Baterai.
5. **Tentang & Pembaruan:** Versi aplikasi (`versionName` & `versionCode`), tombol **Cek Update Sekarang** (via GitHub Releases, instal timpa langsung).

---

## 4. Diagram Alur Pengguna

### 4.1 Setup Cloudflare D1 & Update In-Place

```mermaid
flowchart TD
    A["Buka Pengaturan -> Muse Talk"] --> B["Isi URL Worker + ROOM_TOKEN + Nama"]
    B --> C["Tap Uji Koneksi (/health)"]
    C -->|"200 OK"| D["Simpan Token di EncryptedSharedPreferences"]
    D --> E["Tab Muse Talk Aktif (Polling /fingerprint)"]
    C -->|"Gagal / 401"| F["Tampilkan Pesan Error Spesifik"]

    U1["Tap Cek Update di Pengaturan"] --> U2["Ambil update.json dari GitHub Releases"]
    U2 -->|"versionCode > saat ini"| U3["Unduh APK & Verifikasi"]
    U3 --> U4["Instal Timpa (Data & Sesi Tetap Aman)"]
```

---

## 5. Checklist Kualitas & Edge States

- **Empty State:** Jika Cloudflare D1 belum dikonfigurasi, tab Muse Talk menampilkan panduan ringkas 3 langkah + tombol langsung menuju Pengaturan.
- **Loading State:** Indikator shimmer/progress tipis saat WebView memuat atau saat sinkronisasi delta D1 berjalan.
- **Error State:** Halaman error jaringan di WebView menyediakan tombol *Muat Ulang*, *Cek Proxy/IP*, dan *Buka di Browser*.
- **Tap Target & Gestur:** Semua tombol aksi utama minimal tinggi `48dp`; dialog penting (seperti *Reset Slot*) selalu meminta konfirmasi agar tidak terhapus tidak sengaja.
