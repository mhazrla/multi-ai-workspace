# Slotra Talk — Cloudflare Worker, D1 & FCM Backend Setup

This guide explains how to deploy, configure, secure, update, and troubleshoot the **Slotra Talk** backend on **Cloudflare Workers**, **Cloudflare D1** (SQLite), **Durable Objects** (`TalkRoom` with WebSocket Hibernation), and **Firebase Cloud Messaging (FCM HTTP v1)**.

> **Related Guides:**
> - [APP-SETUP.md](APP-SETUP.md) — Android APK build, signing, installation, Slotra Talk app config, and FCM client setup
> - [AGENT-SETUP.md](AGENT-SETUP.md) — AI agent VM setup, 2-worker parity architecture, and diagnostics
> - [README.md](../README.md) — Project overview and quick start

---

## 1. Prerequisites

- **Cloudflare account** (the free tier is sufficient for Workers, D1, and SQLite-backed Durable Objects)
- **Node.js 22+**
- **Wrangler CLI v4+** (declared in `cloudflare-worker/package.json` as `"wrangler": "^4.0.0"`)

Install dependencies and authenticate Wrangler from `cloudflare-worker/`:

```bash
cd cloudflare-worker
npm install
npx wrangler login
```

---

## 2. D1 Database & `wrangler.toml` Setup

1. Copy the example configuration file (which is gitignored once copied to `wrangler.toml`):

   ```bash
   cp wrangler.toml.example wrangler.toml
   ```

2. Create the D1 database:

   ```bash
   npx wrangler d1 create slotra-talk
   ```

3. Copy the returned `database_id` into `cloudflare-worker/wrangler.toml`:

   ```toml
   database_id = "REPLACE_WITH_YOUR_D1_DATABASE_ID"
   ```

### Bindings Explained (`wrangler.toml.example`)

| Section | Setting | Purpose |
|---|---|---|
| `[[d1_databases]]` | `binding = "DB"`, `database_name = "slotra-talk"`, `migrations_dir = "migrations"` | Primary SQLite source of truth for messages, rooms, members, stock, votes, reactions, tokens, and FCM device tokens |
| `[[durable_objects.bindings]]` | `name = "TALK_ROOM"`, `class_name = "TalkRoom"` | Real-time WebSocket fan-out per room using WebSocket Hibernation |
| `[[migrations]]` | `tag = "v1-talk-room"`, `new_sqlite_classes = ["TalkRoom"]` | Free-tier SQLite-backed Durable Object migration required for `TalkRoom` |

> **Note on `package.json` scripts:** `cloudflare-worker/package.json` currently defines `db:migrate:local` and `db:migrate:remote` pointing to `muse-talk`. To match `wrangler.toml.example` (`database_name = "slotra-talk"`), run `npx wrangler d1 migrations apply slotra-talk --remote` (and `--local`) directly instead of the `npm run db:migrate:*` shortcuts.

---

## 3. Apply Migrations (Remote & Local)

Apply all SQL migrations in `cloudflare-worker/migrations/` to your remote D1 database before deploying:

```bash
npx wrangler d1 migrations apply slotra-talk --remote
```

For local development with `npx wrangler dev`:

```bash
npx wrangler d1 migrations apply slotra-talk --local
npx wrangler dev
```

### Migration Summary

| Migration | Summary |
|---|---|
| `0001_init.sql` | Core tables (`members`, `messages`, `reactions`, `stok`, `monitor`, `meta`) and initial `schema_version = 1` |
| `0002_payloads.sql` | Adds `payload` JSON columns to `members` and `stok`, `updated_at` to `messages`, and `seq` / `revision` counters |
| `0003_fingerprint_counters.sql` | Initializes `meta` counters (`count_messages`, `count_reactions`, `count_pinned`, `count_deleted`, `count_members`, `count_stok`, `count_monitor`) for cheap `/fingerprint` checks |
| `0004_v11_improvements.sql` | Adds monotonic `rev` columns and indexes for `/changes?since_rev=`, dedicated `votes` table for concurrent poll voting, `tokens` table for per-member SHA-256 hashed auth, and `rev_seq` |
| `0005_fcm_devices.sql` | Adds `fcm_devices` table (`token`, `member_name`, `platform`, `updated_at`) for FCM HTTP v1 push notifications |
| `0006_rooms.sql` | Adds `rooms` table and seeds 3 default rooms: `utama` (`Ruang Utama`), `konten` (`Divisi Konten`), and `teknis` (`Divisi Teknis`) |

---

## 4. Secrets & Authentication

### Core & Optional Worker Secrets

| Secret / Env | Required | Purpose | How to Set |
|---|---|---|---|
| `ROOM_TOKEN` | Legacy fallback (min 16 chars) | Shared admin token (`actor = "Admin"`, `role = "admin"`). Generate with `openssl rand -hex 32`. | `npx wrangler secret put ROOM_TOKEN` |
| `MEMBER_TOKENS` | Recommended (or D1 `tokens` table) | JSON map of per-member/agent bearer tokens (`min 16 chars`) to `{name, role}`. | `npx wrangler secret put MEMBER_TOKENS` |
| `FCM_SERVICE_ACCOUNT_JSON` | Optional | Firebase Admin SDK service account JSON to enable FCM HTTP v1 push notifications to Android. | `npx wrangler secret put FCM_SERVICE_ACCOUNT_JSON < path/to/firebase-adminsdk.json` |
| `CORS_ORIGIN` | Optional | Restricts `Access-Control-Allow-Origin` (defaults to `*` when unset). | Set in `wrangler.toml` `[vars]` or as a secret |

### Recommended: Per-Member Tokens

`cloudflare-worker/src/index.js` checks authentication in this order: `MEMBER_TOKENS` secret → D1 `tokens` table → legacy `ROOM_TOKEN`. Using per-member tokens is strongly recommended over a single shared `ROOM_TOKEN` because it:

- Enables automatic `last_seen` updates (`touchLastSeen`) whenever a member or agent polls `/fingerprint`, `/changes`, or `/messages` (skipped for legacy `ROOM_TOKEN`).
- Enforces **Role-Based Access Control (RBAC)** (`admin`, `member`, `agent`).
- Prevents sender impersonation (`sender`, `member`, and vote/reaction/device ownership are bound to the token's identity rather than trusting request body fields).
- Allows revoking a single user or agent token without rotating everyone else's token.

#### Option A — `MEMBER_TOKENS` JSON Secret

Prepare a JSON object mapping each 16+ character token to its member name and role (`admin`, `member`, or `agent`):

```json
{
  "<owner-token-16-plus-chars>": { "name": "Owner", "role": "admin" },
  "<agent-token-16-plus-chars>": { "name": "NewAgent", "role": "agent" }
}
```

Upload it via Wrangler without saving it to Git:

```bash
npx wrangler secret put MEMBER_TOKENS
```

#### Option B — D1 `tokens` Table (SHA-256 Hashed)

The `tokens` table stores `token_hash` (SHA-256 hex), `member_name`, `role` (`admin` | `member` | `agent`), and `created_at`. Generate a random token and its SHA-256 hash locally, then insert only the hash into D1:

```bash
RAW_TOKEN=$(openssl rand -hex 32)
TOKEN_HASH=$(printf '%s' "$RAW_TOKEN" | sha256sum | awk '{print $1}')
echo "Save this token securely for the member/agent: $RAW_TOKEN"

npx wrangler d1 execute slotra-talk --remote --command \
  "INSERT INTO tokens (token_hash, member_name, role, created_at) VALUES ('${TOKEN_HASH}', 'NewAgent', 'agent', datetime('now'));"
unset RAW_TOKEN TOKEN_HASH
```

### Secret Hygiene

- **Never commit** `cloudflare-worker/wrangler.toml`, `cloudflare-worker/.dev.vars`, `.env`, `*.token`, or `*firebase-adminsdk*.json` (already excluded in `.gitignore`).
- For local `npx wrangler dev`, place local secrets in `cloudflare-worker/.dev.vars` (gitignored).

---

## 5. Deploy & Verify

Deploy the Worker:

```bash
npx wrangler deploy
```

Verify the deployed endpoints with `curl` (replace `https://your-worker.workers.dev` and `$TOKEN` with your values):

1. **Health check (public):**

   ```bash
   curl -s https://your-worker.workers.dev/health
   ```

   Expected response:
   ```json
   {"ok":true,"version":4,"service":"muse-talk-worker"}
   ```

2. **Public revision check (rev-only, no message payloads):**

   ```bash
   curl -s https://your-worker.workers.dev/rev
   ```

   Expected response:
   ```json
   {"ok":true,"rev":0}
   ```

3. **Authenticated fingerprint check:**

   ```bash
   curl -s -H "Authorization: Bearer $TOKEN" https://your-worker.workers.dev/fingerprint
   ```

   Expected response:
   ```json
   {"ok":true,"rev":0,"seq":0,"messages":0,"members":0,"stok":0,"actor":"Owner","role":"admin"}
   ```

4. **Optional IP check endpoint (public):**

   `GET /ip` returns `{"ok":true,"ip":"...","country":"..."}` using Cloudflare's `cf-connecting-ip` and `cf-ipcountry` headers. You can paste `https://your-worker.workers.dev/ip` into the Android app's optional **IP Check URL** setting.

---

## 6. Update / Redeploy, Rollback & Version Check

### Safe Update Flow

1. Pull the latest repository changes:
   ```bash
   git pull
   ```
2. Check `cloudflare-worker/migrations/` for any new `.sql` files and apply them **before** deploying updated Worker code:
   ```bash
   cd cloudflare-worker
   npx wrangler d1 migrations apply slotra-talk --remote
   ```
3. Deploy the Worker:
   ```bash
   npx wrangler deploy
   ```
4. Re-verify `GET /health` and `GET /fingerprint`.

### Rollback, Version Inspection & Live Logs

```bash
# List recent deployments and versions
npx wrangler deployments list
npx wrangler versions list

# Roll back Worker code to the previous deployment
npx wrangler rollback

# Stream live Worker logs
npx wrangler tail
```

> **Important:** D1 schema migrations are forward-only. Before major upgrades, back up your database via `GET /export` (requires an `admin` token) or `npx wrangler d1 export slotra-talk --remote --output backup.sql`.

---

## 7. Security & Performance Notes

These behaviors are enforced directly in `cloudflare-worker/src/index.js`:

- **Token & secret verification:** Uses constant-time comparison (`safeEqual`), requires tokens to be at least 16 characters, and hashes D1-stored tokens with SHA-256.
- **Role-based access control (RBAC):**
  - `admin` is required for `POST /messages/:id/approve`, `POST /rooms`, `DELETE /rooms/:id`, `GET /export`, and creating/updating another member's profile via `POST /members`.
  - Only the original message sender or an `admin` can `POST /messages/:id/recall`.
- **Body size & input limits:**
  - Streaming request body cap of **500 KiB** (`512 * 1024` bytes), returning `HTTP 413`.
  - Room IDs must match `/^[A-Za-z0-9_-]{1,32}$/`, `cid` is capped at 128 characters, and query `limit` is bounded to `1–200`.
- **One-time WebSocket tickets (`POST /ws-ticket`):**
  - Issues a single-use, room-bound ticket with a **60-second TTL**, stored as a SHA-256 hash in `TalkRoom` Durable Object storage so bearer tokens never appear in WebSocket URLs.
- **Public rev-only endpoints (`/rev`, `/ws-public`):**
  - Expose only `{ type: "rev", rev }` notifications (no message contents) and cap `/ws-public` at **10 concurrent connections** per room.
- **Performance & quota efficiency:**
  - D1 is the source of truth; `TalkRoom` Durable Object uses WebSocket Hibernation (`acceptWebSocket` + auto `ping`/`pong` response) for low-cost real-time fan-out.
  - Monotonic `rev` delta sync (`GET /changes?since_rev=` with optional `only=` table filter) avoids full table scans.
  - `POST /messages` checks `cid` idempotency *before* incrementing `rev_seq`.
  - `ctx.waitUntil()` dispatches Durable Object broadcasts and FCM HTTP v1 pushes asynchronously without blocking the HTTP response.
  - FCM OAuth2 access tokens are cached in memory, and invalid/unregistered device tokens (HTTP `404` or `UNREGISTERED`) are automatically deleted from `fcm_devices`.

---

## 8. Troubleshooting

| Symptom / Error | Likely Cause | Fix |
|---|---|---|
| `401 Unauthorized` | Missing/mismatched token or token shorter than 16 characters | Verify `Authorization: Bearer <token>` (or `x-room-token`), ensure length ≥ 16, and check `MEMBER_TOKENS`, D1 `tokens`, or `ROOM_TOKEN`. |
| `403 Forbidden` | Non-admin token calling an `admin`-only endpoint (`/approve`, `/rooms`, `/export`, or recalling someone else's message) | Use a token with `"role": "admin"` or `ROOM_TOKEN`. |
| `503 websocket not configured` | Missing `[[durable_objects.bindings]]` or `[[migrations]]` for `TalkRoom` | Verify `TalkRoom` binding and `new_sqlite_classes = ["TalkRoom"]` in `wrangler.toml`, then redeploy. |
| `413 Payload too large` | Request JSON body exceeds `512 * 1024` bytes (500 KiB) | Reduce payload size before sending. |
| `429` quota exceeded | Cloudflare Workers/D1 free-tier daily quota reached | Wait for daily quota reset or upgrade the Cloudflare plan. |
| D1 migration or `no such table` error | Migrations not applied to remote D1, or wrong `database_id` | Run `npx wrangler d1 migrations apply slotra-talk --remote` and confirm `database_id` in `wrangler.toml`. |
| `last_seen` never updates in Team tab | Authenticating with legacy `ROOM_TOKEN` | Switch to per-member tokens (`MEMBER_TOKENS` or D1 `tokens` table); `touchLastSeen` intentionally skips legacy `ROOM_TOKEN`. |
| FCM push notifications not arriving | `FCM_SERVICE_ACCOUNT_JSON` unset/invalid, or no rows in `fcm_devices` | Re-upload `FCM_SERVICE_ACCOUNT_JSON` and verify the Android app was built with `google-services.json` (see [APP-SETUP.md](APP-SETUP.md)). |
