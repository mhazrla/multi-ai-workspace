# Slotra

*All your AI accounts in one isolated workspace.*

A 100% free, open-source, clean-room Android application for managing multiple isolated AI agent accounts from a single device, complete with per-slot proxies, Assisted Broadcast, an encrypted API Key Vault, and **Slotra Talk** team collaboration powered by **Cloudflare Workers + D1**.

## Key Features
- **Isolated Multi-AI Workspaces:** Supports 4 AI providers (**Muse**, **Claude**, **Gemini**, **ChatGPT**) with up to 10 slots each, backed by a 6-process isolated WebView pool (`WebView.setDataDirectorySuffix`), auto-detected profile names & avatars, file upload/download (`MediaStore` + `blob:`/`data:` + long-press image save), Floating Assist Pill, 6 free themes, **Plus Jakarta Sans** typography, Splash Screen, ID/EN UI, and Keep-Alive service.
- **Network & Proxy Controls:** Per-slot and global fail-closed proxy routing (zero fallback to real IP), **Auto-Select Proxy by Country**, Exit IP & VPN check, and in-app auto-updater with mandatory **SHA-256** verification.
- **Productivity Tools:** **Assisted Broadcast** with reusable templates and retry-failed queue, compact Usage Monitor & download log, and an **API Key Vault** encrypted with **Android Keystore (`AES-256-GCM`)**.
- **Slotra Talk (Cloudflare D1):** WhatsApp-style room inbox (`Ruang Utama`, `Divisi Konten`, `Divisi Teknis`), directional chat bubbles, `@mention` member tagging, interactive polls, admin-only approval cards, Content Stock tracker, Team status view, local SQLite cache, and `WorkManager` background sync.

## Building the APK (GitHub Actions)
- Pushing to the `slotra` branch triggers `.github/workflows/android-build.yml` to build both Debug and Release APKs.
- For consistent updates without package signature conflicts, configure these optional GitHub Repository Secrets for permanent Release signing:
  - `KEYSTORE_BASE64`
  - `KEYSTORE_PASSWORD`
  - `KEY_ALIAS`
  - `KEY_PASSWORD`

## Self-Hosting Slotra Talk (Cloudflare Workers + D1)
1. Navigate to `cloudflare-worker/` and copy the example config:
   ```bash
   cp wrangler.toml.example wrangler.toml
   ```
2. Create a D1 database and update `database_id` in `wrangler.toml`:
   ```bash
   npx wrangler d1 create slotra-talk
   ```
3. Apply database migrations and set your room token secret:
   ```bash
   npx wrangler d1 migrations apply slotra-talk --remote
   npx wrangler secret put ROOM_TOKEN
   ```
4. Deploy the worker:
   ```bash
   npx wrangler deploy
   ```
5. Optionally, run `cloudflare-worker/client/bridge-cloudflare.mjs` (Node.js 18+ with zero external dependencies) to bridge Muse sessions.
