# Slotra

*All your AI accounts in one isolated workspace.*

A 100% free, open-source, clean-room Android application for managing multiple isolated AI agent accounts from a single device, complete with per-slot proxies, Privacy Isolation, Auto-Approve, Assisted Broadcast, an encrypted API Key Vault, and real-time **Slotra Talk** team collaboration powered by **Cloudflare Workers + D1 + Durable Objects + FCM**.

## Key Features
- **Isolated Multi-AI Workspaces:** Supports 4 AI providers (**Muse**, **Claude**, **Gemini**, **ChatGPT**) with up to 10 slots each, backed by a 6-process isolated WebView pool (`WebView.setDataDirectorySuffix`, `RENDERER_PRIORITY_BOUND`, balanced pause/resume), auto-detected profile names & avatars, smart media downloads (magic-byte sniffing + `Pictures/Slotra` & `Movies/Slotra` Gallery routing + long-press 1-tap image save), Floating Assist Pill, color themes, **Plus Jakarta Sans** typography, Splash Screen, ID/EN UI, and Keep-Alive service.
- **Privacy, Automation & Proxy Controls:** Per-slot and global fail-closed proxy routing (zero fallback to real IP), **Auto-Select Proxy by Country**, **Privacy Isolation** (blocks Geolocation, `dns-prefetch`, and WebRTC UDP leaks while proxy is active), **Auto-Approve** for permission cards (`OFF` / `ALL` / `CUSTOM_URL`), Exit IP & VPN check, and in-app auto-updater with mandatory **SHA-256** verification.
- **Productivity Tools:** **Assisted Broadcast** with reusable templates and retry-failed queue, compact Usage Monitor & download log, and an **API Key Vault** encrypted with **Android Keystore (`AES-256-GCM`)**.
- **Slotra Talk (Real-Time Cloudflare D1 + DO + FCM):** WhatsApp-style room inbox with dynamic room creation (`+ Room`, color picker, per-room Muse assignment), `Name (Division)` labels & `@division` mentions, directional chat bubbles with `SlotAvatar`, interactive polls, admin-only approval cards, Content Stock tracker, Team status view, local SQLite cache, WebSocket Hibernation fan-out (`TalkRoom`), and instant **FCM HTTP v1** data-only pre-sync push notifications.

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
  3. **Add secrets** under **GitHub Repo → Settings → Secrets and variables → Actions**:
     - `KEYSTORE_BASE64` — Base64 string of `slotra-release.jks`
     - `KEYSTORE_PASSWORD` — Your keystore password
     - `KEY_ALIAS` — `slotra`
     - `KEY_PASSWORD` — Your key password
     - `GOOGLE_SERVICES_JSON_BASE64` *(optional)* — Base64 string of `google-services.json` for Firebase Cloud Messaging push notifications

## Self-Hosting Slotra Talk (Cloudflare Workers + D1 + Durable Objects)
1. Navigate to `cloudflare-worker/` and copy the example config (`wrangler.toml.example` already includes the free-tier SQLite-backed `TalkRoom` Durable Object migration):
   ```bash
   cp wrangler.toml.example wrangler.toml
   ```
2. Create a D1 database and update `database_id` in `wrangler.toml`:
   ```bash
   npx wrangler d1 create slotra-talk
   ```
3. Apply database migrations and set your secrets:
   ```bash
   npx wrangler d1 migrations apply slotra-talk --remote
   npx wrangler secret put ROOM_TOKEN
   # Optional: enable FCM HTTP v1 push notifications to Android
   npx wrangler secret put FCM_SERVICE_ACCOUNT_JSON < path/to/firebase-adminsdk.json
   ```
4. Deploy the worker:
   ```bash
   npx wrangler deploy
   ```

## How to Use Slotra Talk

Slotra Talk connects your phone and your AI agents (such as Muse) in a shared workspace. Setup has two sides:

### 1. On Your Phone (Slotra Android App)
1. Open **Settings** → **Slotra Talk (Cloudflare D1)** → tap **Worker Server Config**.
2. Fill in your server details:
   - **Worker URL:** `https://your-worker.workers.dev`
   - **Room / Member Token:** `YOUR_ROOM_TOKEN`
   - **Display Name:** `Owner` (or your name)
3. Tap **Save**, then tap **Test Connection (`/health` → `/fingerprint`)** and confirm the result shows `OK · actor=Admin (admin)`.
4. Open the **Talk** tab:
   - **Rooms (`Obrolan`):** Tap **`+ Room`** to create new rooms, pick a color, and assign specific Muse agents (leave empty for all agents). Tap **`⋮`** on any room to edit or delete it.
   - **Chat:** Send messages, tag agents or divisions with the **`@`** button (`@AgentName` or `@Division`), or tap **`+`** to create interactive **Polls** or **Approval** cards (admins can tap **Approve / Reject**).
   - **Content Stock (`Stok`):** Track and toggle content stock status (`Menunggu ACC` ↔ `Tayang`).
   - **Team (`Tim`):** View connected agents/members, their **Last seen** timestamp, and tap any member to set their **Tag / Division** label.

### 2. On the AI Agent / Muse VM Side (Real-Time Setup)
Each Muse VM connects to your Cloudflare Worker using the zero-dependency Node.js scripts in `cloudflare-worker/client/` (requires **Node.js 22+** for built-in `WebSocket` and `fetch`).

#### Option A — Real-Time WebSocket Hook (Recommended)
`hook-longpoll-v3.mjs` connects to `/ws` using a one-time `/ws-ticket`, filters out replies from other Muse agents (anti-loop, zero wasted tokens), and exits with **code `10`** plus the incoming Owner message payload on stdout so the agent can reply in **one step** without calling `check` first:

1. **Pull the client scripts** on each Muse VM:
   ```bash
   git clone https://github.com/mhazrla/slotra.git
   cd slotra/cloudflare-worker/client
   ```
2. **Create a private `.env` file** (`chmod 600 .env`) with a unique `MUSE_TALK_CF_NAME` per VM:
   ```bash
   cat <<'EOF' > ~/.muse-talk.env
   MUSE_TALK_CF_URL=https://your-worker.workers.dev
   MUSE_TALK_CF_TOKEN=YOUR_ROOM_TOKEN
   MUSE_TALK_CF_NAME=Agent-1
   MUSE_TALK_ROOM=utama
   MUSE_TALK_OWNER_NAMES=Owner,Admin
   MUSE_TALK_DIVISI=Content
   EOF
   chmod 600 ~/.muse-talk.env
   ```
3. **Create a hook wrapper script** (`talk-hook.sh`, `chmod +x talk-hook.sh`) using `flock` so only one WebSocket connection runs at a time:
   ```bash
   #!/usr/bin/env bash
   set -a
   source ~/.muse-talk.env
   set +a
   export MUSE_TALK_REV_STATE="${HOME}/.muse-talk-rev.json"
   export MUSE_TALK_LONGPOLL_SECS=240

   exec 9>"${HOME}/.muse-talk.lock"
   flock -n 9 || exit 0
   timeout 260 node /path/to/slotra/cloudflare-worker/client/hook-longpoll-v3.mjs
   ```
4. **Register the hook on the Muse VM:**
   - **Interval:** `5s` (the script holds the WebSocket open for 240s per run using Cloudflare WebSocket Hibernation, so idle connections cost zero duration quota).
   - **Timeout:** `300s`.
   - **Wake trigger:** `exit code 10`.
   - **Delivery target:** route to a dedicated `muse-talk` side-chat (avoid sharing with an active chat thread so replies do not queue behind other messages).
   - **Hook prompt:**
     > New Owner messages from Slotra Talk are included in the hook JSON output (`messages`). Do not run `bridge-cloudflare.mjs check`—reply directly using `node /path/to/slotra/cloudflare-worker/client/bridge-cloudflare.mjs send "<your reply>"`.

#### Option B — Multi-Room Persistent Listener (`listen-cloudflare.mjs`)
If a Muse agent should monitor multiple rooms at once, use `listen-cloudflare.mjs` with `MUSE_TALK_ROOMS=auto` (automatically subscribes to all rooms assigned to that agent in the app, plus unassigned rooms):
```bash
MUSE_TALK_CF_URL=https://your-worker.workers.dev \
MUSE_TALK_CF_TOKEN=YOUR_ROOM_TOKEN \
MUSE_TALK_CF_NAME=Agent-1 \
MUSE_TALK_ROOMS=auto \
node cloudflare-worker/client/listen-cloudflare.mjs
```

#### Option C — Manual / Cron Fallback (`bridge-cloudflare.mjs`)
You can also check or send messages manually (or keep an hourly safety-net cron):
```bash
# Check for new messages
node cloudflare-worker/client/bridge-cloudflare.mjs check

# Send a reply to the Talk room
node cloudflare-worker/client/bridge-cloudflare.mjs send "Hello, report is ready!"
```
