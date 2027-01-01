#!/usr/bin/env node
// Hook long-poll v3: pakai /ws terautentikasi + filter owner/anti-loop + paritas worker
// + state rev aman (tidak maju sebelum ack/balas) + direct-mention fast path + timing log opsional.
//
// Exit 10 + JSON { rev, max_rev, room, worker, parity, messages, timing } bila ada pesan relevan.
// Exit 0 bila timeout / putus / tidak ada pesan relevan / --dry-run.
//
// Env:
//   MUSE_TALK_CF_URL               https://...workers.dev
//   MUSE_TALK_CF_TOKEN             token ruangan/member (jangan pernah di-log)
//   MUSE_TALK_CF_NAME              nama agent unik (mis. Bimo / Dono / Cahyo / Laras)
//   MUSE_TALK_ROOM                 utama (default)
//   MUSE_TALK_REV_STATE            path state rev per worker (mis. ~/.muse-talk-rev-1.json)
//   MUSE_TALK_WORKER_ID            label worker opsional (mis. 1 / 2)
//   MUSE_TALK_ID_PARITY            filter paritas id pesan: all (default) | even | odd | mod:rem
//   MUSE_TALK_OWNER_NAMES          daftar nama Owner dipisah koma (mis. "Bos Hilmy"); pesan non-owner diabaikan
//   MUSE_TALK_IGNORE_SENDERS       daftar nama pengirim yang diabaikan (otomatis ditambah role=agent dari /members)
//   MUSE_TALK_DIVISI               tag/divisi opsional dipisah koma (mis. RnD,Social Media)
//   MUSE_TALK_LONGPOLL_SECS        durasi tunggu detik (default 240)
//   MUSE_TALK_INFLIGHT_SECS        TTL dedupe per message.id dalam detik (default 120)
//   MUSE_TALK_DEBOUNCE_SECS        jeda gabung pesan beruntun non-mention-langsung dalam detik (default 3)
//   MUSE_TALK_DIRECT_DEBOUNCE_SECS jeda untuk mention langsung @AgentName dengan isi (default 0)
//   MUSE_TALK_MAX_RETRIES          maksimal percobaan kirim ulang jika pesan pending tak kunjung di-ack (default 2)
//   MUSE_TALK_MEMBERS_CACHE_SECS   TTL cache /members di state file dalam detik (default 300)
//   MUSE_TALK_TIMING_LOG           path file JSONL opsional untuk log metrik latensi (tanpa isi pesan/token)

import { accessSync, constants } from 'node:fs';
import { dirname } from 'node:path';
import {
  appendTimingLog,
  buildDivisiTags,
  claimPendingAndSave,
  classifyMessage,
  commitAck,
  isMutatedOldMessage,
  loadState,
  parseListLower,
  parseParity,
  pruneAndRecomputeRev,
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
const inFlightMs = envNum(process.env.MUSE_TALK_INFLIGHT_SECS, 120, 5) * 1000;
const debounceMs = envNum(process.env.MUSE_TALK_DEBOUNCE_SECS, 3, 0) * 1000;
const directDebounceMs = envNum(process.env.MUSE_TALK_DIRECT_DEBOUNCE_SECS, 0, 0) * 1000;
const maxRetries = Math.trunc(envNum(process.env.MUSE_TALK_MAX_RETRIES, 2, 1));
const membersCacheMs = envNum(process.env.MUSE_TALK_MEMBERS_CACHE_SECS, 300, 0) * 1000;
const connectTimeoutMs = envNum(process.env.MUSE_TALK_CONNECT_TIMEOUT_MS, 10_000, 1000);
const pingMs = envNum(process.env.MUSE_TALK_PING_MS, 15_000, 2000);
const pongTimeoutMs = envNum(process.env.MUSE_TALK_PONG_TIMEOUT_MS, 35_000, 5000);
const httpTimeoutMs = envNum(process.env.MUSE_TALK_HTTP_TIMEOUT_MS, 10_000, 2000);

let parity = null;
try {
  parity = parseParity(process.env.MUSE_TALK_ID_PARITY || '');
} catch (err) {
  console.error(err.message);
  process.exit(dryRun ? 2 : 0);
}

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
    direct_debounce_secs: directDebounceMs / 1000,
    longpoll_secs: waitSecs,
    inflight_secs: inFlightMs / 1000,
    state_path: statePath,
    state_dir_writable: stateDirWritable,
    has_token: token.length >= 16,
    timing_log_enabled: Boolean(timingLogPath),
  };
  console.log(JSON.stringify(summary));
  process.exit(summary.ok ? 0 : 1);
}

if (!urlValid || !base || token.length < 16) process.exit(0);

const state = loadState(statePath);
pruneAndRecomputeRev(state, { maxRetries });

function applyCachedMembers() {
  const cache = state.membersCache;
  if (!cache) return false;
  for (const a of cache.agents || []) {
    if (a) ignoredSenders.add(a);
  }
  if (!explicitDivisi && cache.myDivisi) {
    for (const t of buildDivisiTags(cache.myDivisi)) divisiTags.add(t);
  }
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
}

function maybeAutoAckSelfReply(msg, { now = Date.now(), commitDisk = false } = {}) {
  if (!msg || msg.reply_to == null) return false;
  const senderLower = String(msg.sender || '').trim().toLowerCase();
  if (senderLower !== myNameLower) return false;
  const replyId = String(msg.reply_to).trim();
  if (!replyId) return false;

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
  if (!res.ok || data.ok === false) throw new Error(data.error || `HTTP ${res.status}`);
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

function emitWakeAndExit(hits, { source, detectedAtMs, directMention, appliedDebounceMs, ws }) {
  const now = Date.now();
  const detectedAtIso = new Date(detectedAtMs || now).toISOString();
  const wakeAtIso = new Date(now).toISOString();

  // Atomically claim deliverable messages against fresh on-disk state before waking
  const { deliverable } = claimPendingAndSave(statePath, state, hits, {
    detectedAtIso,
    wakeAtIso,
    inFlightMs,
    now,
    maxRetries,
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
    direct_mention: Boolean(directMention),
    debounce_ms: appliedDebounceMs,
    detected_at: detectedAtIso,
    wake_at: wakeAtIso,
    detect_to_wake_ms: Math.max(0, now - (detectedAtMs || now)),
    ...(Number.isFinite(createdMs) ? { server_to_wake_ms: Math.max(0, now - createdMs) } : {}),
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

// 0 + 1. Parallel members sync (only if cache stale) + initial catch-up before opening WebSocket
const membersFresh = applyCachedMembers();
const shouldFetchMembers = !membersFresh;
const CATCHUP_LIMIT = 50;
const MAX_CATCHUP_PAGES = 5;

try {
  const membersPromise = shouldFetchMembers
    ? api('GET', '/members').catch(() => null)
    : Promise.resolve(null);

  if (!state.rev && Object.keys(state.pending).length === 0) {
    const [mRes, fp] = await Promise.all([membersPromise, api('GET', '/fingerprint')]);
    if (mRes?.members) syncMembers(mRes.members, { replace: true });
    state.highWaterRev = Math.max(state.highWaterRev, Number(fp.rev || 0));
    state.rev = state.highWaterRev;
    saveStateMerged(statePath, state, { maxRetries });
  } else {
    let cursor = state.rev;
    const hits = [];
    const seenIds = new Set();
    let hasDirect = false;
    let firstPage = true;

    for (let page = 0; page < MAX_CATCHUP_PAGES; page++) {
      const changesPath = `/changes?since_rev=${cursor}&limit=${CATCHUP_LIMIT}&room=${encodeURIComponent(room)}&only=messages,members`;
      const [mRes, delta] = await Promise.all([
        firstPage ? membersPromise : Promise.resolve(null),
        api('GET', changesPath),
      ]);
      firstPage = false;

      if (mRes?.members) syncMembers(mRes.members, { replace: true });
      if (Array.isArray(delta.members) && delta.members.length > 0) {
        syncMembers(delta.members, { replace: false });
      }

      const now = Date.now();
      const msgs = Array.isArray(delta.messages) ? delta.messages : [];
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
        if (hits.length === 0 && batchMaxMsgRev > cursor) {
          cursor = batchMaxMsgRev;
          continue;
        }
        break;
      } else {
        const finalRev = Math.max(batchMaxMsgRev, Number(delta.rev || 0));
        if (finalRev > state.highWaterRev) state.highWaterRev = finalRev;
        break;
      }
    }

    const now = Date.now();
    if (hits.length > 0) {
      const woke = emitWakeAndExit(hits, {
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

// 2. Buka WebSocket terautentikasi via one-time ticket
let ticket;
try {
  const res = await api('POST', '/ws-ticket', { room, name });
  ticket = res.ticket;
} catch {
  process.exit(0);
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
    emitWakeAndExit(pendingHits, {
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
const timer = setTimeout(() => flushOrExit(), waitSecs * 1000);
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
  if (done) return;
  lastPong = Date.now();
  const raw = String(ev.data || '');
  if (raw === 'pong') return;
  let event;
  try {
    event = JSON.parse(raw);
  } catch {
    return;
  }
  if (event.type === 'change' && event.kind === 'member') {
    const now = Date.now();
    if (state.membersCache) state.membersCache.fetchedAt = 0;
    if (now - lastMembersRefreshMs >= 10_000) {
      lastMembersRefreshMs = now;
      api('GET', '/members')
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

    const targetDebounceMs = batchHasDirectMention ? directDebounceMs : debounceMs;
    lastAppliedDebounceMs = targetDebounceMs;

    if (targetDebounceMs === 0) {
      flushOrExit();
      return;
    }
    clearTimeout(debounceTimer);
    debounceTimer = setTimeout(() => flushOrExit(), targetDebounceMs);
  }
};

ws.onclose = () => flushOrExit();
ws.onerror = () => flushOrExit();
