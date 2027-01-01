#!/usr/bin/env node
// Hook long-poll v3: authenticated /ws + owner/anti-loop filter + worker parity
// + safe rev state (never advances before ack/reply) + direct-mention fast path + optional timing log.
//
// Exit 10 + JSON { rev, max_rev, room, worker, parity, messages, timing } when relevant messages arrive.
// Exit 0 on timeout / disconnect / no relevant messages / --dry-run.
//
// Env:
//   MUSE_TALK_CF_URL               https://...workers.dev
//   MUSE_TALK_CF_TOKEN             room/member token (never log)
//   MUSE_TALK_CF_NAME              unique agent name (e.g. AgentOne / AgentTwo / NewAgent)
//   MUSE_TALK_ROOM                 utama (default)
//   MUSE_TALK_REV_STATE            per-worker rev state path (e.g. ~/.muse-talk-rev-1.json)
//   MUSE_TALK_WORKER_ID            optional worker label (e.g. 1 / 2)
//   MUSE_TALK_ID_PARITY            message ID parity filter: all (default) | even | odd | mod:rem
//   MUSE_TALK_OWNER_NAMES          comma-separated Owner names (e.g. "Owner"); non-owner messages are ignored
//   MUSE_TALK_IGNORE_SENDERS       comma-separated ignored senders (auto-includes role=agent from /members)
//   MUSE_TALK_DIVISI               optional comma-separated tags/divisions (e.g. Research,Content)
//   MUSE_TALK_LONGPOLL_SECS        wait duration in seconds (default 240)
//   MUSE_TALK_INFLIGHT_SECS        in-flight dedupe TTL per message.id in seconds (default 120)
//   MUSE_TALK_DEBOUNCE_SECS        burst debounce for non-direct messages in seconds (default 3)
//   MUSE_TALK_DIRECT_DEBOUNCE_SECS debounce for direct @AgentName mentions with body in seconds (default 0)
//   MUSE_TALK_MAX_RETRIES          max retry attempts for unacked pending messages (default 2)
//   MUSE_TALK_MEMBERS_CACHE_SECS   /members cache TTL in state file in seconds (default 300)
//   MUSE_TALK_TIMING_LOG           optional JSONL latency metrics log path (no message text or token)

import { accessSync, constants } from 'node:fs';
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { createConnection } from 'node:net';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  appendTimingLog,
  buildDivisiTags,
  claimPendingAndSave,
  classifyMessage,
  commitAck,
  detectLegacyArtifacts,
  inferParity,
  isMutatedOldMessage,
  loadSharedMembersCache,
  loadState,
  parseListLower,
  pruneAndRecomputeRev,
  resolveDebounceMs,
  saveSharedMembersCache,
  saveStateMerged,
  validateWorkerUrl,
} from './talk-state.mjs';

const args = new Set(process.argv.slice(2));
const dryRun = args.has('--dry-run');

const rawBaseUrl = String(process.env.MUSE_TALK_CF_URL || '').trim();
const allowHttp = process.env.MUSE_TALK_ALLOW_HTTP === '1';
let base = '';
let urlValid = false;
try {
  base = validateWorkerUrl(rawBaseUrl, { allowHttp });
  urlValid = true;
} catch {
  base = '';
  urlValid = false;
}
const token = String(process.env.MUSE_TALK_CF_TOKEN || '').trim();
const name = String(process.env.MUSE_TALK_CF_NAME || 'Muse-1').trim();
const room = String(process.env.MUSE_TALK_ROOM || 'utama').trim();
const statePath = process.env.MUSE_TALK_REV_STATE || 'rev-state.json';
const workerId = String(process.env.MUSE_TALK_WORKER_ID || '').trim() || null;
const timingLogPath = String(process.env.MUSE_TALK_TIMING_LOG || '').trim();

function envNum(raw, fallback, min) {
  if (raw == null || String(raw).trim() === '') return Math.max(min, fallback);
  const parsed = Number(raw);
  if (!Number.isFinite(parsed)) return Math.max(min, fallback);
  return Math.max(min, parsed);
}

const waitSecs = envNum(process.env.MUSE_TALK_LONGPOLL_SECS, 240, 1);
const jitterDisabled = process.env.MUSE_TALK_LONGPOLL_JITTER_SECS === '0';
const effectiveWaitSecs =
  !jitterDisabled && waitSecs >= 60 && workerId === '2' ? Math.max(30, waitSecs - 15) : waitSecs;
const inFlightMs = envNum(process.env.MUSE_TALK_INFLIGHT_SECS, 120, 5) * 1000;
const ackBeforeWake = process.env.MUSE_TALK_ACK_BEFORE_WAKE !== '0';
const serverClaimEnabled = process.env.MUSE_TALK_SERVER_CLAIM !== '0';
const useDaemon = process.env.MUSE_TALK_USE_DAEMON === '1';
const daemonAutostart = process.env.MUSE_TALK_DAEMON_AUTOSTART !== '0';
const homeDir = process.env.HOME || '';
const daemonSock = String(
  process.env.MUSE_TALK_DAEMON_SOCK || (homeDir ? `${homeDir}/.muse-talk-daemon.sock` : '')
).trim();
const sharedMembersCachePath = String(
  process.env.MUSE_TALK_MEMBERS_CACHE_FILE || (homeDir ? `${homeDir}/.muse-talk-members-cache.json` : '')
).trim();

const rawDebounceEnv = process.env.MUSE_TALK_DEBOUNCE_SECS;
const rawOwnerBroadcastEnv = process.env.MUSE_TALK_OWNER_BROADCAST_DEBOUNCE_SECS;
const debounceMs = envNum(rawDebounceEnv, 1.5, 0) * 1000;
const directDebounceMs = envNum(process.env.MUSE_TALK_DIRECT_DEBOUNCE_SECS, 0, 0) * 1000;
let ownerBroadcastDebounceSecs = 0.3;
if (rawOwnerBroadcastEnv != null && String(rawOwnerBroadcastEnv).trim() !== '') {
  ownerBroadcastDebounceSecs = envNum(rawOwnerBroadcastEnv, 0.3, 0);
} else if (
  rawDebounceEnv != null &&
  String(rawDebounceEnv).trim() !== '' &&
  Number.isFinite(Number(rawDebounceEnv)) &&
  Number(rawDebounceEnv) < 1
) {
  ownerBroadcastDebounceSecs = envNum(rawDebounceEnv, 0.3, 0);
}
const ownerBroadcastDebounceMs = ownerBroadcastDebounceSecs * 1000;

const maxRetries = Math.trunc(envNum(process.env.MUSE_TALK_MAX_RETRIES, ackBeforeWake ? 1 : 2, 1));
const membersCacheMs = envNum(process.env.MUSE_TALK_MEMBERS_CACHE_SECS, 1800, 0) * 1000;
const connectTimeoutMs = envNum(process.env.MUSE_TALK_CONNECT_TIMEOUT_MS, 10_000, 1000);
const pingMs = envNum(process.env.MUSE_TALK_PING_MS, 15_000, 2000);
const pongTimeoutMs = envNum(process.env.MUSE_TALK_PONG_TIMEOUT_MS, 35_000, 5000);
const httpTimeoutMs = envNum(process.env.MUSE_TALK_HTTP_TIMEOUT_MS, 10_000, 2000);

let parity = null;
try {
  parity = inferParity(process.env.MUSE_TALK_ID_PARITY, { workerId, statePath });
} catch (err) {
  console.error(err.message);
  process.exit(dryRun ? 2 : 0);
}

const legacyWarnings = detectLegacyArtifacts({ homeDir, statePath });

const myNameLower = name.toLowerCase();
const baseIgnoredSenders = new Set([myNameLower, 'muse-1', 'muse-2', 'muse-3', 'muse-4', 'muse-5']);
for (const s of parseListLower(process.env.MUSE_TALK_IGNORE_SENDERS || '')) {
  baseIgnoredSenders.add(s);
}
const ownerNames = parseListLower(process.env.MUSE_TALK_OWNER_NAMES || '');
const ignoredSenders = new Set(baseIgnoredSenders);

const explicitDivisi = String(process.env.MUSE_TALK_DIVISI || '').trim();
const divisiTags = buildDivisiTags(explicitDivisi);

if (dryRun) {
  let stateDirWritable = false;
  try {
    const dir = dirname(statePath);
    accessSync(dir || '.', constants.W_OK);
    stateDirWritable = true;
  } catch {
    stateDirWritable = false;
  }
  const summary = {
    ok: Boolean(urlValid && base && name && stateDirWritable),
    dry_run: true,
    url_valid: urlValid,
    agent: name,
    room,
    worker: workerId,
    parity: parity ? parity.label : 'all',
    owner_filter_enabled: ownerNames.size > 0,
    owner_filter_count: ownerNames.size,
    divisi_count: divisiTags.size,
    debounce_secs: debounceMs / 1000,
    owner_broadcast_debounce_secs: ownerBroadcastDebounceMs / 1000,
    direct_debounce_secs: directDebounceMs / 1000,
    longpoll_secs: effectiveWaitSecs,
    inflight_secs: inFlightMs / 1000,
    ack_before_wake: ackBeforeWake,
    use_daemon: useDaemon,
    state_path: statePath,
    state_dir_writable: stateDirWritable,
    has_token: token.length >= 16,
    timing_log_enabled: Boolean(timingLogPath),
    legacy_warnings: legacyWarnings,
  };
  console.log(JSON.stringify(summary));
  process.exit(summary.ok ? 0 : 1);
}

if (!urlValid || !base || token.length < 16) process.exit(0);

if (legacyWarnings.length > 0) {
  appendTimingLog(timingLogPath, {
    event: 'legacy_warning',
    worker: workerId,
    warnings: legacyWarnings,
  });
}

async function tryDaemonMode() {
  if (!useDaemon || !daemonSock) return false;

  const connectOnce = () =>
    new Promise((resolve, reject) => {
      const sock = createConnection(daemonSock);
      sock.once('connect', () => resolve(sock));
      sock.once('error', (err) => {
        sock.destroy();
        reject(err);
      });
    });

  let sock = null;
  try {
    sock = await connectOnce();
  } catch {
    if (!daemonAutostart) return false;
    try {
      const daemonScript = join(dirname(fileURLToPath(import.meta.url)), 'ws-daemon.mjs');
      const child = spawn(process.execPath, [daemonScript], {
        detached: true,
        stdio: 'ignore',
        env: process.env,
      });
      child.unref();
    } catch {
      return false;
    }

    const deadline = Date.now() + 2500;
    while (Date.now() < deadline) {
      await new Promise((r) => setTimeout(r, 100));
      try {
        sock = await connectOnce();
        break;
      } catch {}
    }
  }

  if (!sock) return false;

  return new Promise((resolve) => {
    let settled = false;
    let buf = '';
    const timeout = setTimeout(() => {
      if (settled) return;
      settled = true;
      sock.destroy();
      resolve(false);
    }, (effectiveWaitSecs + 10) * 1000);

    sock.on('data', (chunk) => {
      buf += chunk.toString('utf8');
      const idx = buf.indexOf('\n');
      if (idx === -1) return;
      const line = buf.slice(0, idx).trim();
      clearTimeout(timeout);
      if (settled) return;
      settled = true;
      sock.end();
      try {
        const res = JSON.parse(line);
        if (res?.ok && res.wake && res.payload) {
          console.log(JSON.stringify(res.payload));
          process.exit(10);
        }
        if (res?.ok && res.wake === false) {
          process.exit(0);
        }
      } catch {}
      resolve(false);
    });

    sock.on('error', () => {
      clearTimeout(timeout);
      if (settled) return;
      settled = true;
      resolve(false);
    });

    sock.on('close', () => {
      clearTimeout(timeout);
      if (settled) return;
      settled = true;
      resolve(false);
    });

    sock.write(
      JSON.stringify({
        cmd: 'wait',
        worker: workerId,
        parity: process.env.MUSE_TALK_ID_PARITY || '',
        state_path: statePath,
        wait_ms: effectiveWaitSecs * 1000,
        direct_debounce_ms: directDebounceMs,
        owner_broadcast_debounce_ms: ownerBroadcastDebounceMs,
        debounce_ms: debounceMs,
        ack_before_wake: ackBeforeWake,
        max_retries: maxRetries,
        inflight_ms: inFlightMs,
      }) + '\n'
    );
  });
}

if (useDaemon) {
  await tryDaemonMode();
}

const state = loadState(statePath);
pruneAndRecomputeRev(state, { maxRetries });

function applyCachedMembers() {
  const shared = loadSharedMembersCache(sharedMembersCachePath);
  const local = state.membersCache;
  const cache =
    shared && (!local || Number(shared.fetchedAt || 0) >= Number(local.fetchedAt || 0))
      ? shared
      : local;
  if (!cache) return false;
  for (const a of cache.agents || []) {
    if (a) ignoredSenders.add(a);
  }
  if (!explicitDivisi && cache.myDivisi) {
    for (const t of buildDivisiTags(cache.myDivisi)) divisiTags.add(t);
  }
  state.membersCache = cache;
  return Date.now() - Number(cache.fetchedAt || 0) < membersCacheMs;
}

function syncMembers(membersList, { replace = false } = {}) {
  if (!Array.isArray(membersList)) return;
  const agents = replace ? new Set() : new Set(state.membersCache?.agents || []);
  let myDivisi = replace ? '' : (state.membersCache?.myDivisi || '');

  if (replace) {
    ignoredSenders.clear();
    for (const s of baseIgnoredSenders) ignoredSenders.add(s);
  }

  for (const m of membersList) {
    const mName = String(m?.name || '').trim().toLowerCase();
    if (!mName) continue;
    if (String(m?.role || '').trim().toLowerCase() === 'agent' || mName === myNameLower) {
      ignoredSenders.add(mName);
      agents.add(mName);
    }
    if (mName === myNameLower && typeof m?.divisi === 'string') {
      myDivisi = m.divisi.trim();
      if (!explicitDivisi && myDivisi) {
        for (const t of buildDivisiTags(myDivisi)) divisiTags.add(t);
      }
    }
  }
  state.membersCache = {
    fetchedAt: Date.now(),
    agents: [...agents],
    myDivisi,
  };
  saveSharedMembersCache(sharedMembersCachePath, state.membersCache);
}

function maybeAutoAckSelfReply(msg, { now = Date.now(), commitDisk = false } = {}) {
  if (!msg) return false;
  const senderLower = String(msg.sender || '').trim().toLowerCase();
  if (senderLower !== myNameLower) return false;
  if (msg.room && room && msg.room !== room) return false;

  const replyId = msg.reply_to != null ? String(msg.reply_to).trim() : '';
  if (replyId) {
    const hasMemPending = Boolean(state.pending[replyId]);
    state.ackedIds[replyId] = now;
    if (hasMemPending) {
      delete state.pending[replyId];
    }
    if (commitDisk) {
      const disk = hasMemPending ? null : loadState(statePath);
      if (hasMemPending || disk?.pending?.[replyId]) {
        commitAck(statePath, { ackIds: [replyId], maxRetries });
        return true;
      }
    }
    return true;
  }

  // When ackBeforeWake is false and reply_to was omitted, auto-ack pending messages detected before this self-message.
  if (!ackBeforeWake) {
    const msgCreatedMs = msg.created_at ? Date.parse(msg.created_at) : now;
    const ackIds = [];
    for (const [id, entry] of Object.entries(state.pending)) {
      const detectedMs = entry.detectedAt ? Date.parse(entry.detectedAt) : 0;
      if (!detectedMs || detectedMs <= msgCreatedMs + 1000) {
        ackIds.push(id);
        state.ackedIds[id] = now;
        delete state.pending[id];
      }
    }
    if (commitDisk) {
      commitAck(statePath, { sendStartedAtMs: msgCreatedMs, maxRetries });
    }
    return ackIds.length > 0;
  }

  return false;
}

function isAcked(msg) {
  if (!msg || msg.id == null) return false;
  return Boolean(state.ackedIds[String(msg.id)]);
}

function isInFlight(msg, now = Date.now()) {
  if (!msg || msg.id == null) return false;
  const entry = state.pending[String(msg.id)];
  if (!entry) return false;
  return Number(entry.inflightUntil || 0) > now;
}

function canDeliver(msg, now = Date.now()) {
  if (!msg || msg.id == null) return false;
  if (isAcked(msg)) return false;
  if (isInFlight(msg, now)) return false;
  const entry = state.pending[String(msg.id)];
  if (entry && entry.attempts >= maxRetries) return false;
  return true;
}

async function api(method, path, body) {
  const res = await fetch(`${base}${path}`, {
    method,
    headers: {
      authorization: `Bearer ${token}`,
      ...(body !== undefined ? { 'content-type': 'application/json' } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    redirect: 'error',
    signal: AbortSignal.timeout(httpTimeoutMs),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || data.ok === false) {
    const err = new Error(data.error || `HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  return data;
}

function evaluateMessage(msg) {
  return classifyMessage(msg, {
    myNameLower,
    room,
    ownerNames,
    ignoredSenders,
    divisiTags,
    parity,
  });
}

function compactMsg(m) {
  return {
    id: m.id,
    rev: m.rev,
    sender: m.sender,
    text: m.text,
    created_at: m.created_at,
  };
}

const wsCapabilities = new Set();
const pendingWsClaims = new Map();
let startupSyncMs = 0;

async function claimServerBeforeWake(hits, ws) {
  if (!serverClaimEnabled || !hits || hits.length === 0) {
    return { filteredHits: hits, claimMs: 0 };
  }
  const messageIds = hits.map((m) => m.id).filter((id) => id != null);
  if (messageIds.length === 0) return { filteredHits: hits, claimMs: 0 };

  const t0 = Date.now();
  const ttlSecs = Math.max(5, Math.round(inFlightMs / 1000));

  if (ws && ws.readyState === WebSocket.OPEN && wsCapabilities.has('claim')) {
    const reqId = randomUUID();
    try {
      const result = await new Promise((resolve, reject) => {
        const t = setTimeout(() => {
          pendingWsClaims.delete(reqId);
          reject(new Error('ws_claim_timeout'));
        }, 1500);
        pendingWsClaims.set(reqId, (res) => {
          clearTimeout(t);
          resolve(res);
        });
        ws.send(
          JSON.stringify({
            type: 'claim',
            req_id: reqId,
            agent: name,
            message_ids: messageIds,
            worker_id: workerId || '',
            ttl_secs: ttlSecs,
            ack: ackBeforeWake,
          })
        );
      });
      const claimed = Array.isArray(result?.claimed) ? new Set(result.claimed.map((x) => String(x))) : null;
      return {
        filteredHits: claimed ? hits.filter((m) => claimed.has(String(m.id))) : hits,
        claimMs: Date.now() - t0,
      };
    } catch {
      // Fall through to HTTP POST /claims on WS claim timeout/error
    }
  }

  try {
    const res = await api('POST', '/claims', {
      room,
      agent: name,
      message_ids: messageIds,
      worker_id: workerId || '',
      ttl_secs: ttlSecs,
      ack: ackBeforeWake,
    });
    const claimed = Array.isArray(res?.claimed) ? new Set(res.claimed.map((x) => String(x))) : null;
    return {
      filteredHits: claimed ? hits.filter((m) => claimed.has(String(m.id))) : hits,
      claimMs: Date.now() - t0,
    };
  } catch (err) {
    if (err && err.status === 404) {
      return { filteredHits: hits, claimMs: Date.now() - t0 };
    }
    return { filteredHits: hits, claimMs: Date.now() - t0 };
  }
}

async function emitWakeAndExit(hits, { source, detectedAtMs, directMention, appliedDebounceMs, ws }) {
  const { filteredHits, claimMs } = await claimServerBeforeWake(hits, ws);
  if (filteredHits.length === 0) {
    if (source === 'catchup' || !ws) {
      return false;
    }
    try {
      ws.close();
    } catch {}
    process.exit(0);
  }

  const now = Date.now();
  const detectedAtIso = new Date(detectedAtMs || now).toISOString();
  const wakeAtIso = new Date(now).toISOString();

  // Atomically claim deliverable messages against fresh on-disk state before waking
  const { deliverable } = claimPendingAndSave(statePath, state, filteredHits, {
    detectedAtIso,
    wakeAtIso,
    inFlightMs,
    now,
    maxRetries,
    parity,
    ackBeforeWake,
    workerId,
  });

  if (deliverable.length === 0) {
    if (source === 'catchup' || !ws) {
      return false;
    }
    try {
      ws.close();
    } catch {}
    process.exit(0);
  }

  const maxMsgRev = Math.max(
    state.highWaterRev,
    ...deliverable.map((m) => Number(m.rev || 0))
  );

  const msgCreatedAt = deliverable[0]?.created_at || null;
  const createdMs = msgCreatedAt ? Date.parse(msgCreatedAt) : NaN;
  const timing = {
    source,
    mode: 'direct',
    direct_mention: Boolean(directMention),
    debounce_ms: appliedDebounceMs,
    detected_at: detectedAtIso,
    wake_at: wakeAtIso,
    detect_to_wake_ms: Math.max(0, now - (detectedAtMs || now)),
    claim_ms: claimMs,
    startup_sync_ms: startupSyncMs,
    ack_before_wake: ackBeforeWake,
    ...(Number.isFinite(createdMs) ? { server_to_wake_ms: Math.max(0, now - createdMs) } : {}),
    ...(Number.isFinite(createdMs) && detectedAtMs
      ? { created_to_detect_ms: Math.max(0, detectedAtMs - createdMs) }
      : {}),
  };

  appendTimingLog(timingLogPath, {
    event: 'hook_wake',
    worker: workerId,
    parity: parity ? parity.label : 'all',
    room,
    rev: maxMsgRev,
    committed_rev: state.rev,
    msg_ids: deliverable.map((m) => m.id),
    msg_count: deliverable.length,
    msg_created_at: msgCreatedAt,
    ...timing,
  });

  const payload = {
    rev: state.rev,
    max_rev: maxMsgRev,
    room,
    ...(workerId ? { worker: workerId } : {}),
    parity: parity ? parity.label : 'all',
    messages: deliverable.map(compactMsg),
    timing,
  };

  console.log(JSON.stringify(payload));
  if (ws) {
    try {
      ws.close();
    } catch {}
  }
  process.exit(10);
}

// 0 + 1. 1-RTT combined init + parallel fallback before opening WebSocket
const membersFresh = applyCachedMembers();
const shouldFetchMembers = !membersFresh;
const CATCHUP_LIMIT = 50;
const MAX_CATCHUP_PAGES = 5;
let prefetchedTicket = null;
const startupSyncStart = Date.now();

try {
  if (!state.rev && Object.keys(state.pending).length === 0) {
    const membersPromise = shouldFetchMembers
      ? api('GET', '/members?compact=1').catch(() => null)
      : Promise.resolve(null);
    const [mRes, fp] = await Promise.all([membersPromise, api('GET', '/fingerprint')]);
    if (mRes?.members) syncMembers(mRes.members, { replace: true });
    state.highWaterRev = Math.max(state.highWaterRev, Number(fp.rev || 0));
    state.rev = state.highWaterRev;
    saveStateMerged(statePath, state, { maxRetries });
    startupSyncMs = Date.now() - startupSyncStart;
  } else {
    let cursor = state.rev;
    const hits = [];
    const seenIds = new Set();
    let hasDirect = false;

    let tkInit = null;
    try {
      tkInit = await api('POST', '/ws-ticket', {
        room,
        name,
        include_changes: true,
        since_rev: cursor,
        limit: CATCHUP_LIMIT,
        compact: true,
        include_members: shouldFetchMembers,
      });
      prefetchedTicket = tkInit.ticket || null;
    } catch {
      tkInit = null;
    }

    const processMsgs = (msgs, deltaRev) => {
      const now = Date.now();
      let batchMaxMsgRev = cursor;
      for (const m of msgs) {
        const mRev = Number(m?.rev || 0);
        if (mRev > batchMaxMsgRev) batchMaxMsgRev = mRev;

        maybeAutoAckSelfReply(m, { now, commitDisk: false });
        if (isMutatedOldMessage(m)) continue;

        const idKey = m?.id != null ? String(m.id) : '';
        if (!idKey || seenIds.has(idKey)) continue;
        seenIds.add(idKey);

        const cls = evaluateMessage(m);
        if (cls.relevant && canDeliver(m, now)) {
          hits.push(m);
          if (cls.directMention) hasDirect = true;
        }
      }
      if (msgs.length >= CATCHUP_LIMIT) {
        if (batchMaxMsgRev > state.highWaterRev) state.highWaterRev = batchMaxMsgRev;
        return { more: hits.length === 0 && batchMaxMsgRev > cursor, nextCursor: batchMaxMsgRev };
      }
      const finalRev = Math.max(batchMaxMsgRev, Number(deltaRev || 0));
      if (finalRev > state.highWaterRev) state.highWaterRev = finalRev;
      return { more: false, nextCursor: batchMaxMsgRev };
    };

    if (tkInit && Array.isArray(tkInit.messages)) {
      if (shouldFetchMembers && Array.isArray(tkInit.members)) {
        syncMembers(tkInit.members, { replace: true });
      } else if (Array.isArray(tkInit.members) && tkInit.members.length > 0) {
        syncMembers(tkInit.members, { replace: false });
      }
      let step = processMsgs(tkInit.messages, tkInit.rev);
      for (let page = 1; page < MAX_CATCHUP_PAGES && step.more; page++) {
        cursor = step.nextCursor;
        const delta = await api(
          'GET',
          `/changes?since_rev=${cursor}&limit=${CATCHUP_LIMIT}&room=${encodeURIComponent(room)}&only=messages,members&compact=1`
        );
        if (Array.isArray(delta.members) && delta.members.length > 0) {
          syncMembers(delta.members, { replace: false });
        }
        step = processMsgs(Array.isArray(delta.messages) ? delta.messages : [], delta.rev);
      }
    } else {
      const membersPromise = shouldFetchMembers
        ? api('GET', '/members?compact=1').catch(() => null)
        : Promise.resolve(null);
      let firstPage = true;
      for (let page = 0; page < MAX_CATCHUP_PAGES; page++) {
        const changesPath = `/changes?since_rev=${cursor}&limit=${CATCHUP_LIMIT}&room=${encodeURIComponent(room)}&only=messages,members&compact=1`;
        const [mRes, delta] = await Promise.all([
          firstPage ? membersPromise : Promise.resolve(null),
          api('GET', changesPath),
        ]);
        firstPage = false;

        if (mRes?.members) syncMembers(mRes.members, { replace: true });
        if (Array.isArray(delta.members) && delta.members.length > 0) {
          syncMembers(delta.members, { replace: false });
        }

        const step = processMsgs(Array.isArray(delta.messages) ? delta.messages : [], delta.rev);
        if (!step.more) break;
        cursor = step.nextCursor;
      }
    }

    startupSyncMs = Date.now() - startupSyncStart;
    const now = Date.now();
    if (hits.length > 0) {
      const woke = await emitWakeAndExit(hits, {
        source: 'catchup',
        detectedAtMs: now,
        directMention: hasDirect,
        appliedDebounceMs: 0,
        ws: null,
      });
      if (!woke) {
        saveStateMerged(statePath, state, { now, maxRetries });
      }
    } else {
      // No pending hits to deliver; safe to advance committed rev if no other pending items
      saveStateMerged(statePath, state, { now, maxRetries });
    }
  }
} catch {
  process.exit(0);
}

// 2. Buka WebSocket terautentikasi via one-time ticket (reuse prefetchedTicket if available)
let ticket = prefetchedTicket;
if (!ticket) {
  try {
    const res = await api('POST', '/ws-ticket', { room, name });
    ticket = res.ticket;
  } catch {
    process.exit(0);
  }
}

const wsUrl = `${base.replace(/^http/, 'ws')}/ws?room=${encodeURIComponent(room)}&ticket=${encodeURIComponent(ticket)}`;
const ws = new WebSocket(wsUrl);
let done = false;
let lastPong = Date.now();
const pendingHits = [];
let firstDetectedAtMs = 0;
let batchHasDirectMention = false;
let lastAppliedDebounceMs = 0;
let debounceTimer = null;
let irrelevantFlushTimer = null;
let dirtyIrrelevant = false;
let lastMembersRefreshMs = 0;

function flushIrrelevantState() {
  if (!dirtyIrrelevant) return;
  dirtyIrrelevant = false;
  clearTimeout(irrelevantFlushTimer);
  irrelevantFlushTimer = null;
  if (pendingHits.length === 0 && Object.keys(state.pending).length === 0) {
    saveStateMerged(statePath, state, { now: Date.now(), maxRetries });
  }
}

function scheduleIrrelevantFlush() {
  dirtyIrrelevant = true;
  if (irrelevantFlushTimer) return;
  irrelevantFlushTimer = setTimeout(() => {
    irrelevantFlushTimer = null;
    flushIrrelevantState();
  }, 1500);
}

function finishZero() {
  if (done) return;
  done = true;
  clearTimeout(connectTimer);
  clearTimeout(timer);
  clearTimeout(debounceTimer);
  clearTimeout(irrelevantFlushTimer);
  clearInterval(ping);
  try {
    flushIrrelevantState();
  } catch {}
  try {
    ws.close();
  } catch {}
  process.exit(0);
}

function flushOrExit() {
  if (done) return;
  if (pendingHits.length > 0) {
    done = true;
    clearTimeout(connectTimer);
    clearTimeout(timer);
    clearTimeout(debounceTimer);
    clearTimeout(irrelevantFlushTimer);
    clearInterval(ping);
    void emitWakeAndExit(pendingHits, {
      source: 'ws',
      detectedAtMs: firstDetectedAtMs || Date.now(),
      directMention: batchHasDirectMention,
      appliedDebounceMs: lastAppliedDebounceMs,
      ws,
    });
    return;
  }
  finishZero();
}

const connectTimer = setTimeout(() => flushOrExit(), connectTimeoutMs);
const timer = setTimeout(() => flushOrExit(), effectiveWaitSecs * 1000);
const ping = setInterval(() => {
  if (Date.now() - lastPong > pongTimeoutMs) {
    flushOrExit();
    return;
  }
  if (ws.readyState === WebSocket.OPEN) {
    try {
      ws.send('ping');
    } catch {}
  }
}, pingMs);

ws.onopen = () => {
  clearTimeout(connectTimer);
  lastPong = Date.now();
};

ws.onmessage = (ev) => {
  lastPong = Date.now();
  const raw = String(ev.data || '');
  if (raw === 'pong') return;
  let event;
  try {
    event = JSON.parse(raw);
  } catch {
    return;
  }
  if (event.type === 'claim_result' && event.req_id) {
    const cb = pendingWsClaims.get(event.req_id);
    if (cb) {
      pendingWsClaims.delete(event.req_id);
      cb(event);
    }
    return;
  }
  if (done) return;
  if (event.type === 'hello') {
    if (Array.isArray(event.capabilities)) {
      for (const c of event.capabilities) wsCapabilities.add(String(c));
    }
    return;
  }
  if (event.type === 'change' && event.kind === 'member') {
    const now = Date.now();
    if (state.membersCache) state.membersCache.fetchedAt = 0;
    if (now - lastMembersRefreshMs >= 10_000) {
      lastMembersRefreshMs = now;
      api('GET', '/members?compact=1')
        .then((res) => {
          if (res?.members) syncMembers(res.members, { replace: true });
        })
        .catch(() => {});
    }
    return;
  }
  if (event.type === 'message' && event.message) {
    const msgRev = Number(event.rev || event.message.rev || 0);
    if (msgRev > state.highWaterRev) {
      state.highWaterRev = msgRev;
    }

    const now = Date.now();
    maybeAutoAckSelfReply(event.message, { now, commitDisk: true });

    const cls = evaluateMessage(event.message);
    if (!cls.relevant || !canDeliver(event.message, now)) {
      // Irrelevant message: safe to advance committed rev ONLY if nothing is pending
      if (pendingHits.length === 0 && Object.keys(state.pending).length === 0) {
        scheduleIrrelevantFlush();
      }
      return;
    }

    if (!pendingHits.some((m) => m.id === event.message.id)) {
      if (pendingHits.length === 0) firstDetectedAtMs = now;
      pendingHits.push(event.message);
    }
    if (cls.directMention) {
      batchHasDirectMention = true;
    }

    const targetDebounceMs = batchHasDirectMention
      ? directDebounceMs
      : resolveDebounceMs(cls, {
          directDebounceMs,
          ownerBroadcastDebounceMs,
          debounceMs,
        });
    lastAppliedDebounceMs = targetDebounceMs;

    if (targetDebounceMs === 0) {
      flushOrExit();
      return;
    }
    clearTimeout(debounceTimer);
    debounceTimer = setTimeout(() => flushOrExit(), targetDebounceMs);
  }
};

function rejectPendingWsClaims() {
  for (const [, cb] of pendingWsClaims) {
    try {
      cb(null);
    } catch {}
  }
  pendingWsClaims.clear();
}

ws.onclose = () => {
  rejectPendingWsClaims();
  flushOrExit();
};
ws.onerror = () => {
  rejectPendingWsClaims();
  flushOrExit();
};
