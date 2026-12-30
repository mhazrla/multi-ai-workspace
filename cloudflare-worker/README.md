# Muse Talk Cloudflare Worker + D1 (v1.1)

Backend gratis untuk **Multi-AI Workspace** (termasuk endpoint `/ip` untuk Cek IP Fase 2 dan `/changes?since_rev=` untuk delta sync Muse Talk Fase 4).

## Langkah Deploy Gratis

1. Masuk ke folder `cloudflare-worker/` dan pasang Wrangler:
   ```bash
   npm install
   npx wrangler login
   ```
2. Buat database D1:
   ```bash
   npx wrangler d1 create muse-talk
   ```
   Salin `database_id` ke `wrangler.toml`.
3. Buat token admin (minimal 16 karakter):
   ```bash
   npx wrangler secret put ROOM_TOKEN
   ```
   *(Opsional)* Untuk token per-anggota/agent:
   ```bash
   npx wrangler secret put MEMBER_TOKENS
   # Contoh isi JSON: {"token-muse-1":{"name":"Muse-1","role":"agent"},"token-admin-1":{"name":"Owner","role":"admin"}}
   ```
4. Jalankan seluruh migrasi D1:
   ```bash
   npx wrangler d1 migrations apply muse-talk --remote
   ```
5. Deploy Worker:
   ```bash
   npx wrangler deploy
   ```
6. Uji endpoint `/health` dan `/ip`, lalu masukkan URL Worker & token Anda di aplikasi Android (**Atur → Muse Talk**).
