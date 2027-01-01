# Slotra — Android App Build, Signing, Talk & Push Setup

This guide covers building and signing the Slotra Android APK, installing it, configuring **Slotra Talk** in the app, using Talk features, and enabling **FCM HTTP v1** push notifications.

> **Related Guides:**
> - [CLOUDFLARE-SETUP.md](CLOUDFLARE-SETUP.md) — Cloudflare Worker, D1, Durable Objects & FCM backend setup
> - [AGENT-SETUP.md](AGENT-SETUP.md) — AI agent VM setup, 2-worker parity architecture, and diagnostics
> - [README.md](../README.md) — Project overview and quick start

---

## 1. Building the APK

### Option A — GitHub Actions (Recommended)

The workflow in [`.github/workflows/android-build.yml`](../.github/workflows/android-build.yml) runs on push/PR to `main` or `master` and on manual `workflow_dispatch`:

- Uses **JDK 17 (Temurin)** and **Gradle 8.11.1**.
- Decodes `KEYSTORE_BASE64` (if configured) and `GOOGLE_SERVICES_JSON_BASE64` (if configured).
- Runs `gradle assembleDebug assembleRelease` and prints SHA-256 checksums for all APKs.
- Uploads `Slotra-release` and `Slotra-debug` workflow artifacts.
- On push to `main` (when `app-release.apk` is signed), automatically publishes a GitHub Release (`v<versionName>`) containing `Slotra-release.apk` and `update.json` for the in-app auto-updater.

### Option B — Local Build

Verified prerequisites from [`app/build.gradle.kts`](../app/build.gradle.kts):

- **JDK 17**
- **Android SDK:** `compileSdk 35`, `minSdk 28` (Android 9.0+), `targetSdk 35`
- **Gradle 8.11.1**

Build commands from the repository root:

```bash
# Debug APK
gradle assembleDebug

# Signed Release APK (requires keystore env vars)
export KEYSTORE_FILE=/path/to/slotra-release.jks
export KEYSTORE_PASSWORD="your-keystore-password"
export KEY_ALIAS="slotra"
export KEY_PASSWORD="your-key-password"
gradle assembleRelease
```

> **Optional Firebase config:** `app/build.gradle.kts` applies `com.google.gms.google-services` only if `app/google-services.json` exists. Without it, the APK still builds and runs normally, using the 15-minute `TalkSyncWorker` fallback instead of instant FCM push.

---

## 2. Release Signing Secrets & Optional FCM Config

Generate a permanent JKS keystore once and back it up offline (**never** commit `.jks`, `.keystore`, or `google-services.json` to Git):

```bash
keytool -genkeypair -v \
  -keystore slotra-release.jks \
  -alias slotra \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -dname "CN=Slotra, O=Slotra, C=ID"
```

Base64-encode the keystore:

- **Linux:** `base64 -w 0 slotra-release.jks`
- **macOS:** `base64 -i slotra-release.jks | tr -d '\n'`
- **Windows PowerShell:** `[Convert]::ToBase64String([IO.File]::ReadAllBytes("slotra-release.jks")) | Set-Clipboard`

Add these under **GitHub Repo → Settings → Secrets and variables → Actions**:

| Secret | Required | Description |
|---|---|---|
| `KEYSTORE_BASE64` | For signed releases | Base64-encoded `slotra-release.jks` |
| `KEYSTORE_PASSWORD` | For signed releases | Keystore password |
| `KEY_ALIAS` | For signed releases | Key alias (e.g. `slotra`) |
| `KEY_PASSWORD` | For signed releases | Key password |
| `GOOGLE_SERVICES_JSON_BASE64` | Optional (for FCM) | Base64-encoded `app/google-services.json` |

---

## 3. Installing the APK & First-Launch Permissions

1. Download `Slotra-release.apk` from your GitHub Release (or the `Slotra-release` Actions artifact) and verify its SHA-256 checksum against the workflow output or `update.json`.
2. Allow **Install unknown apps** (`REQUEST_INSTALL_PACKAGES`) for your browser/file manager when installing, and for **Slotra** itself when using the built-in SHA-256 auto-updater.
3. Complete the onboarding screen (choose language `ID` / `EN` and color theme).
4. Permissions declared in `AndroidManifest.xml`:
   - **`POST_NOTIFICATIONS`** (Android 13+ / API 33+): Requested automatically when you save a Slotra Talk Worker URL or enable **Keep Sessions Alive**.
   - **`CAMERA` & `RECORD_AUDIO`** (optional): Only needed if you use camera or microphone inside AI web sessions.
   - **Keep Sessions Alive & Battery Optimization** (optional): Under **Settings → Security & Power**, you can enable **Keep Sessions Alive** (foreground service) and open **Android Battery Optimization** to exempt Slotra from aggressive background killing.

---

## 4. Configuring Slotra Talk in the App

1. Open **Settings** → **Muse Talk (Cloudflare D1)** → tap **Worker Server Config**.
2. Enter your backend details:
   - **Worker URL:** `https://your-worker.workers.dev` (HTTPS is required; cleartext HTTP is blocked by `AndroidManifest.xml` and `TalkClient`)
   - **Room / Member Token:** your per-member token or `ROOM_TOKEN` (stored encrypted using Android Keystore `AES-256-GCM`)
   - **Display Name:** `Owner` (must match `MUSE_TALK_OWNER_NAMES` if using AI agents)
3. Tap **Save**.

---

## 5. Testing the Connection (`/health` → `/fingerprint`)

In **Settings**, tap **Test Connection (`/health` → `/fingerprint`)**:

1. `GET /health` verifies that the Worker is reachable and returns `ok: true`.
2. `GET /fingerprint` verifies your bearer token and returns the current D1 `rev`, counters, and resolved identity.

Expected success message:

```text
OK · actor=Owner (admin) · rev=0
```

*(If using the legacy shared `ROOM_TOKEN`, `actor` will display as `Admin (admin)`.)*

---

## 6. Using Slotra Talk Features

Open the **Talk** tab to collaborate with your team and AI agents:

- **Rooms:** Default rooms are `utama`, `konten`, and `teknis`. Tap **`+ Room`** to create a room (title, color preset, and optional per-room agent assignment — leave empty for all agents). Tap **`⋮`** on a room to edit or delete it (`utama` cannot be deleted; requires `admin` role).
- **Chat & Mentions:** Directional chat bubbles show avatars and `Name (Division)` labels. Tap **`@`** or type `@` to mention `@semua`, individual agents (`@NewAgent`), or division tags (`@Research`, `@Content`).
- **Polls:** Tap **`+`** → **Create Poll** (question + at least 2 comma-separated options). Votes are stored in the D1 `votes` table so concurrent votes do not overwrite each other.
- **Approvals:** Tap **`+`** → **Request Approval** to post a `pending` approval card. Tokens with `admin` role can tap **Approve / Reject**.
- **Content Stock:** Open the **Stok** (Content Stock) tab to filter (`Semua` [All] / `Menunggu ACC` [Pending Approval] / `Tayang` [Published]), add items, toggle status between pending approval and published, or delete entries.
- **Team:** Open the **Tim** (Team) tab to inspect members/agents, roles, and **Last seen** timestamps, and tap any member to edit their **Tag / Division**.

---

## 7. FCM Push Notification Setup

To receive instant push notifications even when Slotra is closed:

1. Create a **Firebase project** in the Firebase Console.
2. Register an Android app with the exact package name **`id.workspace.multiai`**.
3. Download `google-services.json`, add it as `GOOGLE_SERVICES_JSON_BASE64` in GitHub Secrets (or place it at `app/google-services.json` for local builds), and rebuild the APK.
4. In Firebase Console → **Project Settings → Service accounts**, generate a Firebase Admin SDK private key JSON and upload it to your Cloudflare Worker as `FCM_SERVICE_ACCOUNT_JSON` (see [CLOUDFLARE-SETUP.md](CLOUDFLARE-SETUP.md#4-secrets--authentication)).

### How Push & Sync Work at Runtime

- When Slotra Talk is configured and Firebase is initialized, the app registers its FCM device token with the Worker via `POST /devices`.
- When a new message is posted, the Worker sends a **high-priority data-only FCM push** to other members' registered devices.
- `SlotraFcmService` wakes up, runs a **4-second bounded delta pre-sync** (`GET /changes?since_rev=`) into local SQLite, and posts a notification on channel `talk_messages_v2` if you are not currently viewing a chat room.
- If FCM is not configured, `TalkSyncWorker` runs a **15-minute periodic WorkManager sync** as a fallback.

---

## 8. Troubleshooting

| Category | Symptom | Cause & Fix |
|---|---|---|
| **Connection** | `Worker URL must start with https://` or network error | Ensure the URL starts with `https://`, check DNS/VPN/proxy, and confirm the Worker is deployed (`GET /health`). |
| **Quota** | `Cloudflare Worker/D1 daily quota exceeded` (`HTTP 429`) | Free-tier daily Worker/D1 limit reached; wait for reset or upgrade your Cloudflare plan. |
| **Auth / RBAC** | `HTTP 401` | Token is invalid, revoked, or shorter than 16 characters. Re-check Settings and Worker secrets/D1 `tokens`. |
| **Auth / RBAC** | `HTTP 403` when creating/deleting rooms or approving cards | Your token does not have the `admin` role. |
| **Rooms** | Default rooms missing or cannot delete `utama` | Run `0006_rooms.sql` on D1 (`npx wrangler d1 migrations apply slotra-talk --remote`). Note that `utama` is protected from deletion. |
| **Notifications** | No push notifications on Android | Grant `POST_NOTIFICATIONS` (Android 13+), ensure `talk_messages_v2` is not muted, disable OEM battery restrictions, verify `google-services.json` was included in the build and `FCM_SERVICE_ACCOUNT_JSON` is set on the Worker. Note: notifications are intentionally suppressed while a chat room is actively open. |
| **Install / Updates** | `App not installed` / signature conflict | Debug and Release APKs (or different keystores) cannot overwrite each other. Always reuse the same `KEYSTORE_BASE64`, or uninstall the old build first (**warning:** uninstalling clears local app data and vault keys). |
| **In-App Updater** | Update check fails (`HTTP 403/404`, `SHA-256 mismatch`, or install blocked) | Ensure the manifest URL uses `https://`, the GitHub repo is Public with a Release containing `update.json` and `Slotra-release.apk`, and **Install unknown apps** is enabled for Slotra. |
