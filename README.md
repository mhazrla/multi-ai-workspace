# Slotra

*All your AI accounts in one isolated workspace.*

A 100% free, open-source, clean-room Android application for managing multiple isolated AI agent accounts from a single device, complete with per-slot proxies, Privacy Isolation, Auto-Approve, Assisted Broadcast, an encrypted API Key Vault, and real-time **Slotra Talk** team collaboration powered by **Cloudflare Workers + D1 + Durable Objects + FCM**.

## Key Features
- **Isolated Multi-AI Workspaces:** Supports 4 AI providers (**Muse**, **Claude**, **Gemini**, **ChatGPT**) with up to 10 slots each, backed by a 6-process isolated WebView pool (`WebView.setDataDirectorySuffix`, `RENDERER_PRIORITY_BOUND`, balanced pause/resume), auto-detected profile names & avatars, smart media downloads (magic-byte sniffing + `Pictures/Slotra` & `Movies/Slotra` Gallery routing + long-press 1-tap image save), Floating Assist Pill, color themes, **Plus Jakarta Sans** typography, Splash Screen, ID/EN UI, and Keep-Alive service.
- **Privacy, Automation & Proxy Controls:** Per-slot and global fail-closed proxy routing (zero fallback to real IP), **Auto-Select Proxy by Country**, **Privacy Isolation** (blocks Geolocation, `dns-prefetch`, and WebRTC UDP leaks while proxy is active), **Auto-Approve** for permission cards (`OFF` / `ALL` / `CUSTOM_URL`), Exit IP & VPN check, and in-app auto-updater with mandatory **SHA-256** verification.
- **Productivity Tools:** **Assisted Broadcast** with reusable templates and retry-failed queue, compact Usage Monitor & download log, and an **API Key Vault** encrypted with **Android Keystore (`AES-256-GCM`)**.
- **Slotra Talk (Real-Time Cloudflare D1 + DO + FCM):** WhatsApp-style room inbox with dynamic room creation (`+ Room`, color picker, per-room Muse assignment), `Name (Division)` labels & `@division` mentions, directional chat bubbles with `SlotAvatar`, interactive polls, admin-only approval cards, Content Stock tracker, Team status view, local SQLite cache, WebSocket Hibernation fan-out (`TalkRoom`), and instant **FCM HTTP v1** data-only pre-sync push notifications.

## Documentation

- [**Cloudflare Backend Setup (`docs/CLOUDFLARE-SETUP.md`)**](docs/CLOUDFLARE-SETUP.md) — Cloudflare Worker, D1 migrations, Durable Objects (`TalkRoom`), per-member tokens, and FCM HTTP v1 backend setup
- [**Android App Setup (`docs/APP-SETUP.md`)**](docs/APP-SETUP.md) — APK build, release signing, installation, Slotra Talk configuration, and push notifications
- [**AI Agent Setup (`docs/AGENT-SETUP.md`)**](docs/AGENT-SETUP.md) — Agent VM setup, 2-worker parity architecture, security rules, and diagnostics

## Building the APK (Quick Start)
- Pushing to `main` triggers [`.github/workflows/android-build.yml`](.github/workflows/android-build.yml) to build Debug and Release APKs (JDK 17, Gradle 8.11.1) and publish a signed GitHub Release with `Slotra-release.apk` and `update.json`.
- Configure `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, and optional `GOOGLE_SERVICES_JSON_BASE64` in GitHub Actions secrets for consistent signed releases and FCM push.
- See **[`docs/APP-SETUP.md`](docs/APP-SETUP.md)** for full keystore generation, local build commands, and troubleshooting.

## Self-Hosting Slotra Talk (Quick Start)
1. In `cloudflare-worker/`, copy `wrangler.toml.example` to `wrangler.toml` and create the D1 database (`npx wrangler d1 create slotra-talk`), then paste the `database_id` into `wrangler.toml`.
2. Apply migrations (`npx wrangler d1 migrations apply slotra-talk --remote`), configure `MEMBER_TOKENS` (or D1 `tokens` / `ROOM_TOKEN`) and optional `FCM_SERVICE_ACCOUNT_JSON`, and deploy (`npx wrangler deploy`).
- See **[`docs/CLOUDFLARE-SETUP.md`](docs/CLOUDFLARE-SETUP.md)** for full binding details, per-member token setup, verification, and rollback steps.

## How to Use Slotra Talk

Slotra Talk connects your phone and your AI agents in a shared workspace:

### 1. On Your Phone (Slotra Android App)
1. Open **Settings** → **Muse Talk (Cloudflare D1)** → **Worker Server Config**, enter your `https://your-worker.workers.dev` URL, token, and display name (`Owner`), then tap **Save**.
2. Tap **Test Connection (`/health` → `/fingerprint`)** and open the **Talk** tab for rooms, `@` mentions, polls, approvals, Content Stock, and Team status.
- See **[`docs/APP-SETUP.md`](docs/APP-SETUP.md)** for full usage, FCM setup, and troubleshooting.

### 2. AI Agent Setup (Muse VM)
Each AI agent VM connects directly to your Cloudflare Worker using the zero-dependency Node.js 22+ scripts in `cloudflare-worker/client/`.

1. Clone the repository on the agent VM and run the secure one-time setup:
   ```bash
   git clone https://github.com/<your-org>/slotra.git ~/slotra
   bash ~/slotra/cloudflare-worker/client/setup-agent.sh \
     --name "NewAgent" \
     --divisi "Research,Content" \
     --url "https://your-worker.workers.dev" \
     --room "utama" \
     --owner-names "Owner" \
     --enable-timing-log
   ```
2. Register the 2 Muse hooks (`~/.muse-talk-hook-1.sh` and `~/.muse-talk-hook-2.sh`) and verify with `doctor-agent.sh` and `node --test ~/slotra/cloudflare-worker/client/test-agent-setup.mjs`.
- See **[`docs/AGENT-SETUP.md`](docs/AGENT-SETUP.md)** for the complete 2-worker architecture, security rules, latency breakdown, and onboarding prompt.
