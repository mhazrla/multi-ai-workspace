#!/usr/bin/env bash
# Diagnostic & health check for Slotra Talk agent setup.
# NEVER prints tokens or message content.
# Usage: bash doctor-agent.sh [--offline|--dry-run] [--env-file <path>]
set -euo pipefail

DRY_RUN_PLACEHOLDER="DRY_RUN_PLACEHOLDER_TOKEN_DO_NOT_USE"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENV_FILE="${HOME}/.muse-talk.env"
OFFLINE=0

usage() {
  cat <<'EOF'
Usage: bash doctor-agent.sh [options]

Options:
  --offline, --dry-run   Skip live network checks (/health, /fingerprint, /ws-ticket)
  --env-file <PATH>      Path to env file (default: ~/.muse-talk.env)
  -h, --help             Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --offline|--dry-run) OFFLINE=1; shift ;;
    --env-file) ENV_FILE="${2:-}"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "ERROR: Unknown option: $1" >&2; exit 2 ;;
  esac
done

PASS=0
WARN=0
FAIL=0

ok()   { PASS=$((PASS + 1)); printf '[PASS] %s\n' "$1"; }
warn() { WARN=$((WARN + 1)); printf '[WARN] %s\n' "$1"; }
fail() { FAIL=$((FAIL + 1)); printf '[FAIL] %s\n' "$1"; }

echo "=== Slotra Talk Agent Doctor ==="

# 1. Runtime & tools
if command -v node >/dev/null 2>&1; then
  NODE_VER="$(node -v 2>/dev/null || echo 'unknown')"
  NODE_MAJ="$(printf '%s' "$NODE_VER" | sed -E 's/^v([0-9]+).*/\1/' || echo '0')"
  if [[ "$NODE_MAJ" =~ ^[0-9]+$ ]] && [[ "$NODE_MAJ" -ge 22 ]]; then
    ok "Node.js ${NODE_VER} (>= 22)"
  else
    fail "Node.js ${NODE_VER} (need >= 22)"
  fi
  if node -e "if (typeof fetch !== 'function' || typeof WebSocket !== 'function') process.exit(1)" 2>/dev/null; then
    ok "Node global fetch & WebSocket available"
  else
    fail "Node missing global fetch or WebSocket"
  fi
else
  fail "Node.js not installed"
fi

for bin in git curl flock; do
  if command -v "$bin" >/dev/null 2>&1; then
    ok "Tool available: ${bin}"
  else
    fail "Missing required tool: ${bin}"
  fi
done

# 2. Client scripts present & valid syntax
for js in talk-state.mjs ws-daemon.mjs hook-longpoll-v3.mjs bridge-cloudflare.mjs; do
  path="${SCRIPT_DIR}/${js}"
  if [[ -f "$path" ]]; then
    if node --check "$path" 2>/dev/null; then
      ok "Client script valid: ${js}"
    else
      fail "Syntax error in ${path}"
    fi
  else
    fail "Missing client script: ${path}"
  fi
done

# 3. Config file & permissions (never echo token)
HAS_REAL_TOKEN=0
LOADED_URL=""
LOADED_NAME=""
LOADED_ROOM=""
LOADED_OWNERS=""
LOADED_DIVISI=""
LOADED_TOKEN_FILE=""
LOADED_TOKEN_KEYRING="0"
LOADED_TOKEN_LEN=0
LOADED_TOKEN_IS_PLACEHOLDER=0
LOADED_USE_DAEMON="0"
ENV_SAFE_FOR_LIVE=0

if [[ -L "$ENV_FILE" ]]; then
  fail "Env file ${ENV_FILE} is a symlink (refusing to read)"
elif [[ -f "$ENV_FILE" ]]; then
  PERM="$(stat -c '%a' "$ENV_FILE" 2>/dev/null || echo 'unknown')"
  if [[ "$PERM" == "600" || "$PERM" == "400" ]]; then
    ok "Env file ${ENV_FILE} exists with secure permissions (${PERM})"
    ENV_SAFE_FOR_LIVE=1
  else
    fail "Env file ${ENV_FILE} has unsafe permissions (${PERM}); run: chmod 600 ${ENV_FILE}"
  fi

  # Non-executing static parser (never runs source or eval on ENV_FILE)
  while IFS= read -r -d '' _k && IFS= read -r -d '' _v; do
    case "$_k" in
      LOADED_URL) LOADED_URL="$_v" ;;
      LOADED_NAME) LOADED_NAME="$_v" ;;
      LOADED_ROOM) LOADED_ROOM="$_v" ;;
      LOADED_OWNERS) LOADED_OWNERS="$_v" ;;
      LOADED_DIVISI) LOADED_DIVISI="$_v" ;;
      LOADED_TOKEN_FILE) LOADED_TOKEN_FILE="$_v" ;;
      LOADED_TOKEN_KEYRING) LOADED_TOKEN_KEYRING="$_v" ;;
      LOADED_TOKEN_LEN) LOADED_TOKEN_LEN="$_v" ;;
      LOADED_TOKEN_IS_PLACEHOLDER) LOADED_TOKEN_IS_PLACEHOLDER="$_v" ;;
      LOADED_USE_DAEMON) LOADED_USE_DAEMON="$_v" ;;
    esac
  done < <(
    ENV_PATH="$ENV_FILE" PLACEHOLDER="$DRY_RUN_PLACEHOLDER" node -e '
      const fs = require("fs");
      const { execFileSync } = require("child_process");
      const raw = fs.readFileSync(process.env.ENV_PATH, "utf8");
      const unquote = (s) => {
        const t = s.trim();
        if (t.startsWith("'\''") && t.endsWith("'\''") && t.length >= 2) {
          return t.slice(1, -1).replace(/'\''\\'\'''\''/g, "'\''");
        }
        if (t.startsWith("\"") && t.endsWith("\"") && t.length >= 2) {
          return t.slice(1, -1).replace(/\\(.)/g, "$1");
        }
        return t;
      };
      const map = {};
      for (const line of raw.split(/\r?\n/)) {
        const trimmed = line.trim();
        if (!trimmed || trimmed.startsWith("#")) continue;
        const m = trimmed.match(/^(?:export\s+)?(MUSE_TALK_[A-Z0-9_]+)\s*=\s*(.*)$/);
        if (m) map[m[1]] = unquote(m[2]);
      }
      let tok = map.MUSE_TALK_CF_TOKEN || "";
      const tf = map.MUSE_TALK_CF_TOKEN_FILE || "";
      if (!tok && tf) {
        try {
          if (!fs.lstatSync(tf).isSymbolicLink()) {
            tok = fs.readFileSync(tf, "utf8").replace(/[\r\n]/g, "");
          }
        } catch {}
      } else if (!tok && map.MUSE_TALK_TOKEN_KEYRING === "1" && map.MUSE_TALK_CF_NAME) {
        try {
          tok = execFileSync("secret-tool", ["lookup", "service", "slotra-talk", "account", map.MUSE_TALK_CF_NAME], { encoding: "utf8" }).replace(/[\r\n]/g, "");
        } catch {}
      }
      const emit = (k, v) => process.stdout.write(k + "\0" + String(v) + "\0");
      emit("LOADED_URL", map.MUSE_TALK_CF_URL || "");
      emit("LOADED_NAME", map.MUSE_TALK_CF_NAME || "");
      emit("LOADED_ROOM", map.MUSE_TALK_ROOM || "utama");
      emit("LOADED_OWNERS", map.MUSE_TALK_OWNER_NAMES || "");
      emit("LOADED_DIVISI", map.MUSE_TALK_DIVISI || "");
      emit("LOADED_TOKEN_FILE", tf);
      emit("LOADED_TOKEN_KEYRING", map.MUSE_TALK_TOKEN_KEYRING || "0");
      emit("LOADED_TOKEN_LEN", tok.length);
      emit("LOADED_TOKEN_IS_PLACEHOLDER", tok === process.env.PLACEHOLDER ? "1" : "0");
      emit("LOADED_USE_DAEMON", map.MUSE_TALK_USE_DAEMON || "0");
    ' 2>/dev/null || true
  )

  if [[ -n "$LOADED_TOKEN_FILE" ]]; then
    if [[ -L "$LOADED_TOKEN_FILE" ]]; then
      fail "Token file ${LOADED_TOKEN_FILE} is a symlink (refusing)"
    elif [[ -f "$LOADED_TOKEN_FILE" ]]; then
      TF_PERM="$(stat -c '%a' "$LOADED_TOKEN_FILE" 2>/dev/null || echo 'unknown')"
      if [[ "$TF_PERM" == "600" || "$TF_PERM" == "400" ]]; then
        ok "Token file ${LOADED_TOKEN_FILE} has secure permissions (${TF_PERM})"
      else
        fail "Token file ${LOADED_TOKEN_FILE} has unsafe permissions (${TF_PERM}); run: chmod 600 ${LOADED_TOKEN_FILE}"
      fi
    else
      fail "Token file not found: ${LOADED_TOKEN_FILE}"
    fi
  fi

  if [[ "$LOADED_URL" =~ ^https:// ]]; then
    ok "Worker URL configured (${LOADED_URL})"
  elif [[ "$LOADED_URL" =~ ^http:// ]]; then
    warn "Worker URL uses http:// (${LOADED_URL}); https:// recommended for production"
  else
    fail "Worker URL missing or invalid in ${ENV_FILE}"
  fi

  if [[ -n "$LOADED_NAME" ]]; then
    ok "Agent name configured: ${LOADED_NAME} (room=${LOADED_ROOM}, division=${LOADED_DIVISI:-none})"
  else
    fail "MUSE_TALK_CF_NAME missing in ${ENV_FILE}"
  fi

  if [[ -n "$LOADED_OWNERS" ]]; then
    ok "Owner filter configured: ${LOADED_OWNERS}"
  else
    warn "MUSE_TALK_OWNER_NAMES is empty (falling back to role=agent anti-loop only)"
  fi

  if [[ "$LOADED_TOKEN_IS_PLACEHOLDER" -eq 1 ]]; then
    warn "Token is DRY-RUN placeholder (replace before live use)"
  elif [[ "$LOADED_TOKEN_LEN" -ge 16 ]]; then
    ok "Token present (length=${LOADED_TOKEN_LEN}, redacted)"
    HAS_REAL_TOKEN=1
  else
    fail "Token missing or shorter than 16 chars (length=${LOADED_TOKEN_LEN})"
  fi
else
  fail "Env file not found: ${ENV_FILE} (run setup-agent.sh first)"
fi

# 4. Worker wrappers & send helper
HOOK1="${HOME}/.muse-talk-hook-1.sh"
HOOK2="${HOME}/.muse-talk-hook-2.sh"
SEND_HELPER="${HOME}/.muse-talk-send.sh"

for f in "$HOOK1" "$HOOK2" "$SEND_HELPER"; do
  if [[ -x "$f" ]]; then
    if bash -n "$f" 2>/dev/null; then
      ok "Executable wrapper valid: ${f}"
    else
      fail "Shell syntax error in ${f}"
    fi
  else
    fail "Missing or non-executable wrapper: ${f}"
  fi
done

if [[ -f "$HOOK1" && -f "$HOOK2" ]]; then
  if grep -q "MUSE_TALK_ID_PARITY='even'" "$HOOK1" && grep -q "MUSE_TALK_ID_PARITY='odd'" "$HOOK2"; then
    ok "Worker parity split configured (Worker 1=even, Worker 2=odd)"
  else
    fail "Worker parity mismatch between ${HOOK1} and ${HOOK2}"
  fi
  if grep -q "muse-talk-1.lock" "$HOOK1" && grep -q "muse-talk-2.lock" "$HOOK2" \
     && grep -q "muse-talk-rev-1.json" "$HOOK1" && grep -q "muse-talk-rev-2.json" "$HOOK2"; then
    ok "Worker lock & rev state files are isolated (1 vs 2)"
  else
    fail "Worker lock or rev state files may collide between Worker 1 and Worker 2"
  fi
fi

# 5. Hook dry-run tests (no network, no secret printed)
if [[ -x "$HOOK1" ]]; then
  if W1_INFO="$(bash "$HOOK1" --dry-run 2>/dev/null | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8')); if(!d.ok || d.parity!=='even' || typeof d.ack_before_wake!=='boolean') process.exit(1); console.log(\`ack_before_wake=\${d.ack_before_wake} owner_broadcast_debounce_secs=\${d.owner_broadcast_debounce_secs} direct_debounce_secs=\${d.direct_debounce_secs}\`);")"; then
    ok "Hook 1 dry-run passed (parity=even, ${W1_INFO})"
  else
    fail "Hook 1 dry-run failed"
  fi
fi

if [[ -x "$HOOK2" ]]; then
  if W2_INFO="$(bash "$HOOK2" --dry-run 2>/dev/null | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8')); if(!d.ok || d.parity!=='odd' || typeof d.ack_before_wake!=='boolean') process.exit(1); console.log(\`ack_before_wake=\${d.ack_before_wake} owner_broadcast_debounce_secs=\${d.owner_broadcast_debounce_secs} direct_debounce_secs=\${d.direct_debounce_secs}\`);")"; then
    ok "Hook 2 dry-run passed (parity=odd, ${W2_INFO})"
  else
    fail "Hook 2 dry-run failed"
  fi
fi

# 6. Inspect worker state files & anti-double-response checks
for idx in 1 2; do
  sf="${HOME}/.muse-talk-rev-${idx}.json"
  if [[ -L "$sf" ]]; then
    fail "State file Worker ${idx} is a symlink (refusing): ${sf}"
  elif [[ -f "$sf" ]]; then
    SF_PERM="$(stat -c '%a' "$sf" 2>/dev/null || echo 'unknown')"
    if [[ "$SF_PERM" != "600" && "$SF_PERM" != "400" ]]; then
      warn "State file Worker ${idx} has permissions ${SF_PERM} (recommend chmod 600 ${sf})"
    fi
    if summary="$(node -e '
      const fs = require("fs");
      const s = JSON.parse(fs.readFileSync(process.argv[1], "utf8"));
      const pending = Object.keys(s.pending || {}).length;
      console.log(`rev=${s.rev || 0} highWaterRev=${s.highWaterRev || 0} pending=${pending}`);
    ' "$sf" 2>/dev/null)"; then
      ok "State file Worker ${idx} valid (${summary})"
    else
      fail "State file Worker ${idx} is corrupted JSON: ${sf}"
    fi
  fi
done

if [[ -e "${HOME}/.muse-talk-hook.sh" ]]; then
  warn "Legacy hook ~/.muse-talk-hook.sh still exists (remove or disable it to avoid double responses)"
fi

for legacy_file in "${HOME}/.muse-talk-rev.json" "${HOME}/.muse-talk.lock" "${HOME}/.muse-talk-inbox.jsonl"; do
  if [[ -e "$legacy_file" ]]; then
    warn "Legacy state/lock/inbox file exists: ${legacy_file} (remove if no longer using v1/v2)"
  fi
done

if [[ "$LOADED_USE_DAEMON" == "1" ]]; then
  if [[ -S "${HOME}/.muse-talk-daemon.sock" ]]; then
    ok "Daemon mode enabled (MUSE_TALK_USE_DAEMON=1) and socket exists: ~/.muse-talk-daemon.sock"
  else
    warn "Daemon mode enabled (MUSE_TALK_USE_DAEMON=1) but ~/.muse-talk-daemon.sock not running yet (starts automatically on next hook run)"
  fi
fi

if command -v pgrep >/dev/null 2>&1; then
  CUR_USER="$(id -un)"
  if pgrep -u "$CUR_USER" -f 'hook-longpoll\.mjs|hook-longpoll-v2\.mjs|listen-cloudflare\.mjs' >/dev/null 2>&1; then
    warn "Legacy listener process (hook-longpoll / hook-longpoll-v2 / listen-cloudflare) is running for ${CUR_USER}"
  fi
  V3_COUNT="$(pgrep -u "$CUR_USER" -fc 'hook-longpoll-v3\.mjs' 2>/dev/null || echo 0)"
  if [[ "$V3_COUNT" =~ ^[0-9]+$ ]] && [[ "$V3_COUNT" -gt 2 ]]; then
    warn "Detected ${V3_COUNT} active hook-longpoll-v3.mjs processes for ${CUR_USER} (expected <= 2)"
  fi
fi

# 7. Live Worker connectivity check (health, fingerprint, ws-ticket)
if [[ "$OFFLINE" -eq 1 ]]; then
  warn "Live network checks skipped (--offline)"
elif [[ "$ENV_SAFE_FOR_LIVE" -eq 0 ]]; then
  fail "Live network checks aborted: ${ENV_FILE} is a symlink or has unsafe permissions"
elif [[ "$HAS_REAL_TOKEN" -eq 0 ]]; then
  warn "Live network checks skipped (no real token configured)"
else
  LIVE_OUT="$(
    ENV_PATH="$ENV_FILE" SCRIPT_DIR="$SCRIPT_DIR" node -e '
      const fs = require("fs");
      const path = require("path");
      const { execFileSync } = require("child_process");
      const envPath = process.env.ENV_PATH;
      if (fs.lstatSync(envPath).isSymbolicLink()) process.exit(2);
      const raw = fs.readFileSync(envPath, "utf8");
      const unquote = (s) => {
        const t = s.trim();
        if (t.startsWith("'\''") && t.endsWith("'\''") && t.length >= 2) return t.slice(1, -1).replace(/'\''\\'\'''\''/g, "'\''");
        if (t.startsWith("\"") && t.endsWith("\"") && t.length >= 2) return t.slice(1, -1).replace(/\\(.)/g, "$1");
        return t;
      };
      const childEnv = { ...process.env };
      for (const line of raw.split(/\r?\n/)) {
        const trimmed = line.trim();
        if (!trimmed || trimmed.startsWith("#")) continue;
        const m = trimmed.match(/^(?:export\s+)?(MUSE_TALK_[A-Z0-9_]+)\s*=\s*(.*)$/);
        if (m) childEnv[m[1]] = unquote(m[2]);
      }
      if (!childEnv.MUSE_TALK_CF_TOKEN) {
        const tf = childEnv.MUSE_TALK_CF_TOKEN_FILE || "";
        if (tf && !fs.lstatSync(tf).isSymbolicLink()) {
          childEnv.MUSE_TALK_CF_TOKEN = fs.readFileSync(tf, "utf8").replace(/[\r\n]/g, "");
        } else if (childEnv.MUSE_TALK_TOKEN_KEYRING === "1" && childEnv.MUSE_TALK_CF_NAME) {
          childEnv.MUSE_TALK_CF_TOKEN = execFileSync("secret-tool", ["lookup", "service", "slotra-talk", "account", childEnv.MUSE_TALK_CF_NAME], { encoding: "utf8" }).replace(/[\r\n]/g, "");
        }
      }
      const out = execFileSync("node", [path.join(process.env.SCRIPT_DIR, "bridge-cloudflare.mjs"), "doctor-check", "--room", childEnv.MUSE_TALK_ROOM || "utama"], { env: childEnv, encoding: "utf8" });
      process.stdout.write(out);
    ' 2>&1
  )" && LIVE_RC=0 || LIVE_RC=$?

  if [[ "$LIVE_RC" -eq 0 ]]; then
    if summary="$(printf '%s' "$LIVE_OUT" | node -e '
      const d = JSON.parse(require("fs").readFileSync(0, "utf8"));
      if (!d.ok) process.exit(1);
      console.log(`health=${d.health.ms}ms fingerprint(rev=${d.fingerprint.rev},actor=${d.fingerprint.actor},role=${d.fingerprint.role})=${d.fingerprint.ms}ms ws-ticket=${d.ws_ticket.ms}ms`);
    ' 2>/dev/null)"; then
      ok "Live Worker check passed: ${summary}"
    else
      fail "Live Worker check returned unexpected payload"
    fi
  else
    fail "Live Worker check failed (${LIVE_OUT})"
  fi
fi

echo ""
echo "Summary: PASS=${PASS} WARN=${WARN} FAIL=${FAIL}"
if [[ "$FAIL" -gt 0 ]]; then
  exit 1
fi
exit 0
