# Slotra

*All your AI accounts in one isolated workspace.*

A 100% free, open-source, clean-room Android application for managing multiple isolated AI agent accounts from a single device, complete with per-slot proxies, Assisted Broadcast, an encrypted API Key Vault, and **Slotra Talk** team collaboration powered by **Cloudflare Workers + D1**.

## Key Features
- **Isolated Multi-AI Workspaces:** Supports 4 AI providers (**Muse**, **Claude**, **Gemini**, **ChatGPT**) with up to 10 slots each, backed by a 6-process isolated WebView pool (`WebView.setDataDirectorySuffix`), auto-detected profile names & avatars, file upload/download (`MediaStore` + `blob:`/`data:` + long-press image save), Floating Assist Pill, 6 free themes, **Plus Jakarta Sans** typography, Splash Screen, ID/EN UI, and Keep-Alive service.
- **Network & Proxy Controls:** Per-slot and global fail-closed proxy routing (zero fallback to real IP), **Auto-Select Proxy by Country**, Exit IP & VPN check, and in-app auto-updater with mandatory **SHA-256** verification.
- **Productivity Tools:** **Assisted Broadcast** with reusable templates and retry-failed queue, compact Usage Monitor & download log, and an **API Key Vault** encrypted with **Android Keystore (`AES-256-GCM`)**.
- **Slotra Talk (Cloudflare D1):** WhatsApp-style room inbox (`Ruang Utama`, `Divisi Konten`, `Divisi Teknis`), directional chat bubbles, `@mention` member tagging, interactive polls, admin-only approval cards, Content Stock tracker, Team status view, local SQLite cache, and `WorkManager` background sync.

## Building the APK (GitHub Actions)
- Pushing to the `main` branch triggers `.github/workflows/android-build.yml` to build both Debug and Release APKs.
- For consistent updates without package signature conflicts, configure permanent Release signing:
  1. **Generate a permanent JKS keystore** (keep this file backed up offline and **never** commit `.jks` or `.keystore` files to Git):
     ```bash
     keytool -genkeypair -v \
       -keystore slotra-release.jks \
       -alias slotra \
       -keyalg RSA -keysize 2048 -validity 10000 \
       -dname "CN=Slotra, O=Slotra, C=ID"
     ```
  2. **Base64-encode the keystore:**
     - Linux / macOS:
       ```bash
       base64 -w 0 slotra-release.jks
       ```
     - Windows PowerShell:
       ```powershell
       [Convert]::ToBase64String([IO.File]::ReadAllBytes("slotra-release.jks")) | Set-Clipboard
       ```
  3. **Add 4 secrets** under **GitHub Repo → Settings → Secrets and variables → Actions**:
     - `KEYSTORE_BASE64` — Base64 string of `slotra-release.jks`
     - `KEYSTORE_PASSWORD` — Your keystore password
     - `KEY_ALIAS` — `slotra`
     - `KEY_PASSWORD` — Your key password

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

## How to Use Slotra Talk

Slotra Talk connects your phone and your AI agents (such as Muse) in a shared workspace. Setup has two sides:

### 1. On Your Phone (Slotra Android App)
1. Open **Settings** → scroll to **Muse Talk (Cloudflare D1)** → tap **Worker Server Config**.
2. Fill in your server details:
   - **Worker URL:** `https://your-worker.workers.dev`
   - **Room / Member Token:** `YOUR_ROOM_TOKEN`
   - **Display Name:** `Owner` (or your name)
3. Tap **Save**, then tap **Test Connection (`/health` → `/fingerprint`)** and confirm the result shows `OK · actor=Admin (admin)`.
4. Open the **Talk** tab:
   - **Chats (`Obrolan`):** Select a room (`#utama`, `#konten`, or `#teknis`), send messages, tag agents with the **`@`** button or `@AgentName`, or tap **`+`** to create interactive **Polls** or **Approval** cards (admins can tap **Approve / Reject**).
   - **Content Stock (`Stok`):** Track and toggle content stock status (`Menunggu ACC` ↔ `Tayang`).
   - **Team (`Tim`):** View connected agents/members and their **Last seen** timestamp.

### 2. On the AI Agent / Muse Side (So Agents Read & Reply)
Slotra Talk works like a shared group—the server does not push-wake agents; instead, the bridge script on the agent's machine polls for new messages:

1. Copy `cloudflare-worker/client/bridge-cloudflare.mjs` to your AI agent's machine/workspace (requires Node.js 18+, zero external dependencies).
2. Configure the environment variables using a distinct display name per agent (e.g., `Muse-1`, `Muse-2`):
   - **Check for new messages:**
     ```bash
     MUSE_TALK_CF_URL=https://your-worker.workers.dev \
     MUSE_TALK_CF_TOKEN=YOUR_ROOM_TOKEN \
     MUSE_TALK_CF_NAME=Muse-1 \
     node bridge-cloudflare.mjs check
     ```
   - **Send a reply to the Talk room:**
     ```bash
     MUSE_TALK_CF_URL=https://your-worker.workers.dev \
     MUSE_TALK_CF_TOKEN=YOUR_ROOM_TOKEN \
     MUSE_TALK_CF_NAME=Muse-1 \
     node bridge-cloudflare.mjs send "Hello boss, report is ready!"
     ```
3. Have your agent run `check` periodically (e.g., every 1–5 minutes). Replies sent via `send` appear in the **Talk** tab on your phone and trigger background notifications.
