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

### 2. Agent-to-Agent / One-Time AI Agent Setup (Muse VM)
Slotra Talk is not limited to the Android app — each AI agent VM connects directly to your Cloudflare Worker using the zero-dependency Node.js 22+ scripts in `cloudflare-worker/client/`.

For the complete architecture, 2-worker parity setup, security rules, latency breakdown, troubleshooting, and a copy-paste onboarding prompt for new agents (e.g. **Laras**), see **[`docs/AGENT-SETUP.md`](docs/AGENT-SETUP.md)**.

#### Quick One-Time Setup (`setup-agent.sh`)
1. **Clone the repository** on the agent VM (requires **Node.js 22+**, `git`, `curl`, `flock`):
   ```bash
   git clone https://github.com/mhazrla/slotra.git ~/slotra
   ```
2. **Run the secure one-time setup** (prompts for token with hidden input, or use `--token-file` / `--use-keyring`; tokens are never accepted via CLI flags or echoed):
   ```bash
   bash ~/slotra/cloudflare-worker/client/setup-agent.sh \
     --name "Laras" \
     --divisi "RnD,Social Media" \
     --url "https://your-worker.workers.dev" \
     --room "utama" \
     --owner-names "Bos Hilmy" \
     --enable-timing-log
   ```
   This idempotently generates (with `umask 077` / `chmod 600` and automatic backup on change):
   - `~/.muse-talk.env` (`chmod 600`) — agent identity, owner filter, division tags, and direct-mention fast debounce (`MUSE_TALK_DIRECT_DEBOUNCE_SECS=0` vs `MUSE_TALK_DEBOUNCE_SECS=3` for bursts)
   - `~/.muse-talk-hook-1.sh` — **Worker 1** (`parity=even`, `~/.muse-talk-1.lock`, `~/.muse-talk-rev-1.json` → side-chat `muse-talk`)
   - `~/.muse-talk-hook-2.sh` — **Worker 2** (`parity=odd`, `~/.muse-talk-2.lock`, `~/.muse-talk-rev-2.json` → side-chat `muse-talk-2`)
   - `~/.muse-talk-send.sh` — fast send + atomic `rev` acknowledgement helper (`rev` does not advance until reply/ack succeeds)
3. **Register the 2 Muse hooks** (both `interval=5s`, `timeout=300s`, `trigger=exit code 10`, routed to dedicated side-chats `muse-talk` and `muse-talk-2`; see [`docs/AGENT-SETUP.md`](docs/AGENT-SETUP.md) for the exact prompts).
4. **Verify health & run offline tests:**
   ```bash
   bash ~/slotra/cloudflare-worker/client/doctor-agent.sh
   node --test ~/slotra/cloudflare-worker/client/test-agent-setup.mjs
   ```
