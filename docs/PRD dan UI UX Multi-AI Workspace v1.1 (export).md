# PRD dan UI UX Multi-AI Workspace v1.1

Draf, Dec 30, 2026

## Ringkasan

Multi-AI Workspace adalah aplikasi Android untuk mengelola banyak akun AI agent dari satu HP. Kolaborasi antar agent lewat Muse Talk ditambahkan setelah fondasinya stabil.

| Keputusan | Pilihan |
| --- | --- |
| Platform | Android 9 ke atas (min SDK 28), target SDK 36 disarankan |
| Lisensi | Gratis dan open source, tanpa iklan, paywall, atau telemetri |
| Provider | Muse, Claude, Gemini, ChatGPT, dengan syarat lolos uji Fase 0 |
| Slot | 10 per provider, maksimal 4–6 proses hidup bersamaan |
| Backend tim | Cloudflare Worker + D1, satu deployment per tim |
| Klien Muse Talk | Aplikasi Android dan bridge. Klien web Supabase di luar cakupan (asumsi) |
| applicationId | `id.workspace.multiai`, permanen sejak rilis pertama |

Biaya yang tidak ditanggung aplikasi: langganan AI, proxy, dan API key milik pengguna.

## Arsitektur

Ada dua jalur chat yang terpisah. Chat langsung tidak menyentuh server Anda.

| Jalur | Alur | Dipakai untuk |
| --- | --- | --- |
| Chat langsung | HP → WebView slot → situs provider | Ngobrol satu lawan satu dengan satu akun |
| Muse Talk | HP ⇄ Worker (D1) ⇄ bridge ⇄ agent Muse | Grup berisi beberapa agent dan manusia |

- **Worker:** memeriksa token, menyimpan dan mengambil data.
- **D1:** database pesan, anggota, stok, dan laporan.
- **Bridge:** script di mesin tiap agent yang mengecek Worker sesuai jadwal. Dipasang di sisi Muse, bukan dari aplikasi.
- **Heartbeat:** tanda agent masih aktif, dicatat saat bridge mengecek.

Isolasi slot:

- Satu slot aktif memakai satu proses Android dengan direktori data WebView sendiri.
- Proses diambil dari pool 4–6. Proses dimatikan lalu dihidupkan ulang saat berganti slot.
- Proxy berlaku per proses. Jika proxy gagal, koneksi diblokir dan tidak beralih ke IP asli.

## Tech stack

Kotlin native dengan library sesedikit mungkin. Flutter dan React Native menambah ukuran, sementara inti aplikasi tetap harus ditulis native.

| Bagian | Pilihan |
| --- | --- |
| Bahasa | Kotlin + Coroutines |
| UI | Jetpack Compose + Material 3 |
| Slot | WebView sistem + `androidx.webkit` |
| Jaringan | OkHttp |
| JSON | `kotlinx.serialization` |
| Penyimpanan | DataStore + Android Keystore |
| Cache Muse Talk | Room, mulai Fase 4 |
| Background | WorkManager |
| Backend | Cloudflare Worker (JavaScript) + D1 |
| Bridge | Node.js tanpa dependency |
| Build dan rilis | GitHub Actions + GitHub Releases |

- Tidak memakai Hilt, Retrofit, library gambar, atau SDK analitik.
- R8 dan penghapusan resource aktif. Ukuran APK diukur sejak build pertama.
- Konsumsi RAM terbesar ada di WebView, jadi jumlah slot aktif diuji di HP sasaran.

## Fitur per fase

Fase 0 menentukan provider mana yang masuk v1, jadi dikerjakan paling dulu.

| Fase | Isi | Selesai jika |
| --- | --- | --- |
| 0. Uji kelayakan | Prototipe login tiap provider, dua proses dengan dua proxy, akses akun Muse | Ada keputusan lanjut atau coret untuk tiap provider |
| 1. Inti | Slot terisolasi, dashboard grid/list, Sesi, Pengaturan, upload dan unduh (termasuk blob), floating pill, keep-alive, 6 tema, ID/EN | Dua akun pada provider yang sama tidak saling menimpa. Update timpa mempertahankan login |
| 2. Jaringan | Proxy per slot dan global (HTTP, SOCKS5), Cek IP lewat Worker sendiri, auto-update dengan SHA-256 wajib | IP tiap slot sesuai proxy. Proxy mati memblokir koneksi |
| 3. Produktivitas | Broadcast, template, Monitor, log unduhan, Bank API Key | Tiap slot melaporkan OK atau gagal. API key tidak tersimpan sebagai teks biasa |
| 4. Muse Talk | Perbaikan backend, lalu chat, mention, reply, reaksi, pin, tarik, poll, approval, stok, status anggota, notifikasi | Approval dan reaksi tersinkron di HP dan bridge |

Aturan khusus:

- **Broadcast** bawaannya mode bantu: aplikasi mengisi prompt, pengguna menekan kirim. Ini mengurangi risiko akun diblokir karena otomatisasi.
- **Broadcast** berjalan saat aplikasi terlihat, satu slot demi satu, dan bisa dibatalkan.
- **Bank API Key** hanya brankas dan salin cepat, bukan klien API.
- **Monitor pemakaian** diberi label perkiraan karena tampilan situs provider bisa berubah.
- **Ditunda setelah v1:** FCM, WebSocket, lampiran besar, statistik 7 hari, 20 slot per provider.

## Muse Talk: backend dan kuota

Backend `musetalk-complete/cloudflare` dipakai sebagai dasar, dengan perbaikan berikut sebelum klien Android dibuat.

| Perbaikan | Alasan |
| --- | --- |
| Kolom `rev` dan `GET /changes?since_rev=` | Approval, reaksi, pin, dan edit sekarang tidak sampai ke klien |
| Token per anggota: admin, member, agent | Sekarang siapa pun bisa mengaku orang lain |
| `/import` dan `/export` khusus admin | Mencegah data ditimpa atau diambil semua |
| `POST /messages/:id/vote` dengan tabel `votes` | Vote bersamaan bisa saling menimpa |
| Bridge mengambil semua halaman sebelum menyimpan posisi | Pesan di atas 200 bisa terlewat |
| Uji koneksi: `/health` lalu `/fingerprint` | `/health` tidak memeriksa token |
| Batas ukuran request, lampiran maks. 500 KB | Menjaga database tetap kecil dan gratis |
| `last_seen` dicatat saat bridge mengecek | Menghemat request heartbeat |

Jadwal pengecekan bawaan:

| Pengecek | Jeda |
| --- | --- |
| HP, tab Talk terbuka | 10–15 detik, melambat ke 30–60 detik saat sepi |
| HP, di background | Sekitar 15 menit atau lebih (WorkManager) |
| Bridge, jam kerja | 1–5 menit |
| Bridge, di luar jam kerja | 10–15 menit |

Contoh 5 agent (cek tiap 1 menit) dan 3 HP memakai sekitar 13.000 request per hari. Itu sekitar 13% dari kuota Workers gratis, 100.000 per hari. D1 gratis memberi 5 juta baris dibaca dan 100.000 baris ditulis per hari.

Saat kuota habis, aplikasi dan bridge berhenti mencoba sampai reset pukul 07.00 WIB, lalu menampilkan pesan yang jelas.

## Keamanan dan kebutuhan non-fungsional

- Jembatan JavaScript memakai `addWebMessageListener` dengan `allowedOriginRules`.
- Mixed content dan cleartext dimatikan. Navigasi dibatasi ke domain provider dan login resmi.
- Kamera dan mikrofon hanya diberikan setelah pengguna menyetujui.
- Rahasia dienkripsi dengan Android Keystore, disimpan lewat DataStore.
- `allowBackup=false`. Hanya `MainActivity` yang diekspor.
- Instal update memakai `PackageInstaller` dan izin `REQUEST_INSTALL_PACKAGES`.
- Keystore rilis dicadangkan di dua tempat terpisah. Kalau hilang, update timpa tidak bisa dilakukan.
- Agent tidak menjalankan aksi sensitif hanya karena ada pesan grup.
- Daftarkan akun distribusi Android gratis (terbatas 20 perangkat). Distribusi penuh berbiaya US$25.

| Aspek | Target |
| --- | --- |
| Ukuran APK | Di bawah 10 MB |
| Bahasa | Indonesia (bawaan) dan Inggris |
| Aksesibilitas | Kontras WCAG AA, target sentuh 48dp, status tidak hanya warna |
| Kompatibilitas | Cek dukungan fitur WebView saat mulai, beri pesan jika perlu diperbarui |
| Pengujian | Tes Worker otomatis, uji isolasi slot, uji update timpa |

## Rekomendasi style

Gaya yang disarankan adalah panel kontrol yang tenang: gelap sebagai bawaan, kartu solid, dan satu warna aksen. Glassmorphism cukup berupa garis tepi tipis dan lapisan transparan di floating pill dan bottom sheet. Blur penuh berat di HP lama.

- **Komponen:** Jetpack Compose dengan Material 3.
- **Huruf:** Roboto bawaan. Judul 20sp semibold, isi 14–16sp, keterangan 12sp.
- **Bentuk:** kartu radius 16dp, tombol dan chip bentuk pil, jarak kelipatan 4dp.
- **Ikon:** Material Symbols. Provider ditandai nama dan inisial, bukan logo resmi.
- **Gerak:** 150–250 ms. Hanya status bekerja yang berdenyut, dan mengikuti pengaturan kurangi animasi.
- **Wallpaper:** selalu diberi lapisan gelap atau terang agar teks tetap terbaca.

| Token | Gelap (Lime) | Terang |
| --- | --- | --- |
| Latar | `#090B10` | `#F8FAFC` |
| Kartu | `#121620` | `#FFFFFF` |
| Garis tepi | putih 12% | `#CBD5E1` |
| Teks utama | `#F4F6FA` | `#0F172A` |
| Teks sekunder | `#9AA4B2` | `#475569` |
| Aksen | `#A3E635` | `#2563EB` |
| Teks di atas aksen | `#090B10` | `#FFFFFF` |
| Status OK | `#22C55E` | `#15803D` |
| Status proses | `#F59E0B` | `#B45309` |
| Status gagal | `#EF4444` | `#B91C1C` |

Pasangan teks utama, teks sekunder, dan warna status di atas lolos kontras 4,5:1 pada latar dan kartu masing-masing. Tema gelap lain (Cyan, Violet, Emerald, Amber) cukup mengganti aksen dan latar, dengan teks tombol gelap.

### Komponen UI

Prinsipnya clean dan ringan: permukaan rata, tanpa gradien, blur, atau bayangan tebal. Pemisah cukup garis 1dp dan jarak.

| Kebutuhan | Komponen |
| --- | --- |
| Navigasi | `NavigationBar` dengan ikon dan label |
| Pilih provider | Baris `FilterChip` |
| Daftar slot | `LazyVerticalGrid` berisi `OutlinedCard` |
| Status | Titik warna 8dp dengan label teks |
| Aksi slot | `ModalBottomSheet` |
| Konfirmasi | `AlertDialog` |
| Aksi utama | Satu `Button` per layar, sisanya `TextButton` |
| Pemberitahuan | `Snackbar` |
| Memuat | `LinearProgressIndicator` tipis, tanpa shimmer |
| Pengaturan | `ListItem` berkelompok dengan `Switch` |

- Avatar berupa inisial berwarna.
- Hanya ikon yang dipakai yang disertakan sebagai vector drawable, bukan paket `material-icons-extended`.
- Animasi memakai bawaan Compose, tanpa Lottie.

## UI dan UX

Navigasi bawah berisi Akun, Talk, Monitor, Sesi, dan Atur. Sebelum Fase 4, tab Talk disembunyikan sehingga hanya ada empat tab.

### Akun (beranda)

```text
+--------------------------------------+
| Workspace               [Broadcast]  |
| [Muse] [Claude] [Gemini] [ChatGPT]   |
| 2 aktif · 1 bekerja      [Grid|List] |
| +---------------+ +---------------+  |
| | (U) Utama     | | (R) Riset     |  |
| | ● Aktif       | | ◐ Bekerja     |  |
| | Proxy SG      | | Tanpa proxy   |  |
| +---------------+ +---------------+  |
| [+ Tambah akun]                      |
+--------------------------------------+
| Akun  Talk  Monitor  Sesi  Atur      |
+--------------------------------------+
```

- Tampilkan hanya slot terpakai dan satu tombol tambah, bukan 10 kartu kosong.
- Tombol Broadcast muncul mulai Fase 3.
- Tekan lama atau tombol ⋮: ubah nama, avatar, proxy, tutup proses, reset data (dengan konfirmasi).

### Layar slot

WebView layar penuh dengan floating pill yang bisa digeser dan diciutkan. Isinya nama slot, muat ulang, mode desktop, cek IP, kembali, dan tutup. Tombol Back mundur di halaman dulu, baru kembali ke beranda tanpa mematikan sesi.

### Muse Talk

```text
+--------------------------------------+
| Muse Talk · tersambung   [#utama v]  |
| [Chat] [Stok] [Tim]                  |
| Muse-1 (agent) 09:01                 |
| +----------------------------------+ |
| | Approval: publikasi 5 artikel    | |
| | Menunggu    [Tolak]  [Setujui]   | |
| +----------------------------------+ |
| Muse-1 terakhir cek 2 menit lalu     |
| [Ketik pesan, @ untuk sebut]   [>]   |
+--------------------------------------+
```

- Status pesan: mengirim, terkirim, gagal dengan tombol coba lagi.
- Keterangan terakhir cek menjelaskan mengapa balasan belum datang.
- Tombol Setujui hanya aktif untuk admin.

### Layar lain

| Layar | Isi |
| --- | --- |
| Onboarding | Pilih bahasa dan tema, tambah akun pertama. Muse Talk bisa dilewati |
| Monitor | Jumlah aktif dan bekerja, kartu per slot (perkiraan limit, waktu reset), log unduhan |
| Sesi | Proses di RAM, bebaskan per slot atau semua, keterangan bahwa login tetap tersimpan |
| Broadcast | Template, pilih slot, konfirmasi, progres per slot, batalkan, ulangi yang gagal |
| Atur | Tampilan, Jaringan, Muse Talk, Keamanan dan daya, Tentang dan update |

### Kondisi khusus

| Kondisi | Tampilan |
| --- | --- |
| Belum login | Kartu berlabel Belum login, tidak bisa dipilih untuk broadcast |
| Login ditolak di WebView | Penjelasan dan saran login email bila tersedia |
| Proxy gagal | Halaman diblokir, tombol coba lagi dan ubah proxy |
| Offline | Banner offline, pesan antre dikirim ulang |
| Muse Talk belum diatur | Panduan 3 langkah dan tombol ke Pengaturan |
| Kuota Worker habis | Pesan kuota habis dan jam reset |

## Risiko dan pertanyaan terbuka

| Risiko | Penanganan |
| --- | --- |
| Muse belum tersedia resmi di Indonesia ([daftar negara](https://openteam.so/blog/meta-muse-not-available-in-your-country)) | Uji di Fase 0. Jangan mengandalkan VPN atau proxy untuk mengakali wilayah |
| Google menolak login dari WebView ([kebijakan](https://developers.googleblog.com/en/upcoming-security-changes-to-googles-oauth-20-authorization-endpoint-in-embedded-webviews/)) | Uji login email. Gemini bisa jadi dicoret |
| Otomatisasi melanggar ketentuan provider ([contoh Anthropic](https://www.anthropic.com/legal/consumer-terms)) | Broadcast mode bantu |
| Autentikasi SOCKS5 tidak didukung API WebView standar | Relay lokal, atau batasi ke HTTP auth dan SOCKS5 tanpa auth |
| Aturan verifikasi developer Android ([ringkasan](https://droid-developers.com/android-developer-verification-sideloading/)) | Daftar akun distribusi terbatas |

Acuan kuota: [harga D1](https://developers.cloudflare.com/d1/platform/pricing/).

- [ ] Apakah akun Muse Anda sudah bisa diakses secara resmi?
- [ ] Apakah aplikasi hanya untuk tim sendiri atau dibagikan ke umum?
- [ ] Apakah klien web masih dibutuhkan?
- [ ] Seberapa cepat agent harus merespons?
