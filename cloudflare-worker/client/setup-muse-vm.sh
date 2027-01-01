#!/usr/bin/env bash
# DEPRECATED: Prefer setup-agent.sh (secure hidden token prompt / keyring,
# 2-worker even/odd parity, owner filter, direct-mention fast path, doctor).
# Kept only for backward compatibility.
# Usage: bash setup-muse-vm.sh <AGENT_NAME> <WORKER_URL> <ROOM_TOKEN> [DIVISI]
set -euo pipefail
umask 077

echo "WARN: setup-muse-vm.sh is deprecated (passes token in CLI args and sets up only 1 worker)." >&2
echo "      Use: bash $(dirname "$0")/setup-agent.sh --name <AGENT_NAME> --url <WORKER_URL> --divisi <DIVISI>" >&2

AGENT_NAME="${1:-}"
WORKER_URL="${2:-}"
ROOM_TOKEN="${3:-}"
DIVISI="${4:-}"

if [ -z "$AGENT_NAME" ] || [ -z "$WORKER_URL" ] || [ -z "$ROOM_TOKEN" ]; then
  echo "Usage: bash setup-muse-vm.sh <AGENT_NAME> <WORKER_URL> <ROOM_TOKEN> [DIVISI]"
  exit 1
fi

NODE_MAJOR=$(node -v 2>/dev/null | sed -E 's/^v([0-9]+).*/\1/' || echo "0")
if [ "$NODE_MAJOR" -lt 22 ]; then
  echo "ERROR: Node.js 22+ required (found: $(node -v 2>/dev/null || echo none))"
  exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/../.." && pwd)"

if [ -d "$REPO_DIR/.git" ]; then
  echo "[1/4] Updating repo in $REPO_DIR..."
  git -C "$REPO_DIR" pull --ff-only origin main || true
fi

ENV_FILE="${HOME}/.muse-talk.env"
HOOK_FILE="${HOME}/.muse-talk-hook.sh"

echo "[2/4] Writing $ENV_FILE (chmod 600)..."
cat > "$ENV_FILE" <<EOF
MUSE_TALK_CF_URL=${WORKER_URL%/}
MUSE_TALK_CF_TOKEN=${ROOM_TOKEN}
MUSE_TALK_CF_NAME=${AGENT_NAME}
MUSE_TALK_ROOM=utama
MUSE_TALK_DIVISI=${DIVISI}
MUSE_TALK_LONGPOLL_SECS=240
MUSE_TALK_INFLIGHT_SECS=120
MUSE_TALK_DEBOUNCE_SECS=3
EOF
chmod 600 "$ENV_FILE"

echo "[3/4] Writing $HOOK_FILE (chmod +x)..."
cat > "$HOOK_FILE" <<EOF
#!/usr/bin/env bash
set -a
source "${ENV_FILE}"
set +a
export MUSE_TALK_REV_STATE="\${HOME}/.muse-talk-rev.json"

exec 9>"\${HOME}/.muse-talk.lock"
flock -n 9 || exit 0
timeout 260 node "${SCRIPT_DIR}/hook-longpoll-v3.mjs"
EOF
chmod +x "$HOOK_FILE"

echo "[4/4] Stopping stale listeners and verifying connection..."
pkill -f 'hook-longpoll-v2\.mjs' 2>/dev/null || true
pkill -f 'hook-longpoll-v3\.mjs' 2>/dev/null || true
pkill -f 'listen-cloudflare\.mjs' 2>/dev/null || true

set -a
source "$ENV_FILE"
set +a

node -e "
const base = process.env.MUSE_TALK_CF_URL;
const token = process.env.MUSE_TALK_CF_TOKEN;
const name = process.env.MUSE_TALK_CF_NAME;
(async () => {
  const fp = await fetch(base + '/fingerprint', { headers: { authorization: 'Bearer ' + token } }).then(r => r.json());
  if (!fp.ok) throw new Error('fingerprint failed');
  const tk = await fetch(base + '/ws-ticket', {
    method: 'POST',
    headers: { authorization: 'Bearer ' + token, 'content-type': 'application/json' },
    body: JSON.stringify({ room: 'utama', name })
  }).then(r => r.json());
  if (!tk.ok || !tk.ticket) throw new Error('ws-ticket failed');
  console.log('OK · agent=' + name + ' · rev=' + fp.rev + ' · ws-ticket=ready');
})().catch(e => { console.error('FAIL:', e.message); process.exit(1); });
"

echo ""
echo "Done! Hook wrapper: $HOOK_FILE"
echo "Set hook: interval=5s, timeout=300s, trigger=exit code 10, delivery=dedicated 'muse-talk' side-chat."
