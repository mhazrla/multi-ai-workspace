#!/usr/bin/env node
// Persistent single-WebSocket listener daemon for Slotra Talk (Node.js 22+, zero external deps).
// Maintains ONE authenticated WebSocket connection per agent to Cloudflare Worker DO TalkRoom
// and serves local worker hooks over a chmod-0600 Unix domain socket (newline-delimited JSON).

import {
  chmodSync,
  closeSync,
  existsSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  unlinkSync,
  writeSync,
} from 'node:fs';
import { createServer } from 'node:net';
import { randomUUID } from 'node:crypto';
import { dirname } from 'node:path';
import {
  appendTimingLog,
  buildDivisiTags,
  claimPendingAndSave,
  classifyMessage,
  inferParity,
  isMutatedOldMessage,
  loadSharedMembersCache,
  loadState,
  matchesParity,
  parseListLower,
  pruneAndRecomputeRev,
  resolveDebounceMs,
  saveSharedMembersCache,
  saveStateMerged,
  validateWorkerUrl,
} from './talk-state.mjs';

function envNum(raw, fallback, min) {
  if (raw == null || String(raw).trim() === '') return Math.max(min, fallback);
  const parsed = Number(raw);
  if (!Number.isFinite(parsed)) return Math.max(min, fallback);
  return Math.max(min, parsed);
}

const rawBaseUrl = String(process.env.MUSE_TALK_CF_URL || '').trim();
const allowHttp = process.env.MUSE_TALK_ALLOW_HTTP === '1';
const base = validateWorkerUrl(rawBaseUrl, { allowHttp });
const token = String(process.env.MUSE_TALK_CF_TOKEN || '').trim();
if (token.length < 16) {
  console.error('MUSE_TALK_CF_TOKEN must be at least 16 characters');
  process.exit(1);
}

const name = String(process.env.MUSE_TALK_CF_NAME || 'Muse-1').trim();
const room = String(process.env.MUSE_TALK_ROOM || 'utama').trim();
const home = process.env.HOME || '';
const sockPath = String(
  process.env.MUSE_TALK_DAEMON_SOCK || (home ? `${home}/.muse-talk-daemon.sock` : './muse-talk-daemon.sock')
).trim();
const daemonStatePath = String(
  process.env.MUSE_TALK_DAEMON_STATE || (home ? `${home}/.muse-talk-daemon-state.json` : './muse-talk-daemon-state.json')
).trim();
const sharedMembersCachePath = String(
  process.env.MUSE_TALK_MEMBERS_CACHE_FILE || (home ? `${home}/.muse-talk-members-cache.json` : '')
).trim();

const idleSecs = envNum(process.env.MUSE_TALK_DAEMON_IDLE_SECS, 0, 0);
const membersCacheMs = envNum(process.env.MUSE_TALK_MEMBERS_CACHE_SECS, 1800, 0) * 1000;
const defaultInFlightMs = envNum(process.env.MUSE_TALK_INFLIGHT_SECS, 120, 5) * 1000;
const httpTimeoutMs = envNum(process.env.MUSE_TALK_HTTP_TIMEOUT_MS, 10_000, 2000);
const connectTimeoutMs = envNum(process.env.MUSE_TALK_CONNECT_TIMEOUT_MS, 10_000, 1000);
const pingMs = envNum(process.env.MUSE_TALK_PING_MS, 15_000, 2000);
const pongTimeoutMs = envNum(process.env.MUSE_TALK_PONG_TIMEOUT_MS, 35_000, 5000);
const serverClaimEnabled = process.env.MUSE_TALK_SERVER_CLAIM !== '0';
const timingLogPath = String(process.env.MUSE_TALK_TIMING_LOG || '').trim();

const myNameLower = name.toLowerCase();
const baseIgnoredSenders = new Set([myNameLower, 'muse-1', 'muse-2', 'muse-3', 'muse-4', 'muse-5']);
for (const s of parseListLower(process.env.MUSE_TALK_IGNORE_SENDERS || '')) {
  baseIgnoredSenders.add(s);
}
const ownerNames = parseListLower(process.env.MUSE_TALK_OWNER_NAMES || '');
const ignoredSenders = new Set(baseIgnoredSenders);
const explicitDivisi = String(process.env.MUSE_TALK_DIVISI || '').trim();
const divisiTags = buildDivisiTags(explicitDivisi);

const lockPath = `${sockPath}.lock`;
const sockDir = dirname(sockPath);
if (sockDir && sockDir !== '.' && !existsSync(sockDir)) {
  mkdirSync(sockDir, { recursive: true, mode: 0o700 });
}

function isPidAlive(pid) {
  if (!Number.isInteger(pid) || pid <= 0) return false;
  try {
    process.kill(pid, 0);
    return true;
  } catch (err) {
    return err && err.code === 'EPERM';
  }
}

function acquireDaemonLock() {
  for (let attempt = 0; attempt < 3; attempt++) {
    try {
      const fd = openSync(lockPath, 'wx', 0o600);
      try {
        writeSync(fd, `${process.pid}\n`);
      } finally {
        closeSync(fd);
      }
      return true;
    } catch (err) {
      if (err && err.code === 'EEXIST') {
        try {
          const st = lstatSync(lockPath);
          if (st.isSymbolicLink()) {
            unlinkSync(lockPath);
            continue;
          }
          const rawPid = readFileSync(lockPath, 'utf8').trim();
          const pid = Number(rawPid.split(/[:\s]/)[0]);
          if (isPidAlive(pid)) {
            return false;
          }
          unlinkSync(lockPath);
          continue;
        } catch {
          try {
            unlinkSync(lockPath);
          } catch {}
          continue;
        }
      }
      throw err;
    }
  }
  return false;
}

if (!acquireDaemonLock()) {
  process.exit(0);
}

const daemonState = loadState(daemonStatePath);
pruneAndRecomputeRev(daemonState, { maxRetries: 1 });

function applyCachedMembers() {
  const shared = loadSharedMembersCache(sharedMembersCachePath);
  const local = daemonState.membersCache;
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
  daemonState.membersCache = cache;
  return Date.now() - Number(cache.fetchedAt || 0) < membersCacheMs;
}

function syncMembers(membersList, { replace = false } = {}) {
  if (!Array.isArray(membersList)) return;
  const agents = replace ? new Set() : new Set(daemonState.membersCache?.agents || []);
  let myDivisi = replace ? '' : (daemonState.membersCache?.myDivisi || '');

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
  daemonState.membersCache = {
    fetchedAt: Date.now(),
    agents: [...agents],
    myDivisi,
  };
  saveSharedMembersCache(sharedMembersCachePath, daemonState.membersCache);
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

const MAX_BUFFERED_MSGS = 200;
const BUFFER_TTL_MS = 10 * 60 * 1000;
const bufferedMessages = [];
const waitingConsumers = new Set();

function pruneBuffer(now = Date.now()) {
  for (let i = bufferedMessages.length - 1; i >= 0; i--) {
    if (now - bufferedMessages[i].detectedAtMs > BUFFER_TTL_MS) {
      bufferedMessages.splice(i, 1);
    }
  }
  if (bufferedMessages.length > MAX_BUFFERED_MSGS) {
    bufferedMessages.splice(0, bufferedMessages.length - MAX_BUFFERED_MSGS);
  }
}

function bufferMessage(msg, cls, detectedAtMs = Date.now()) {
  if (!msg || msg.id == null) return false;
  const idStr = String(msg.id);
  pruneBuffer(detectedAtMs);
  if (bufferedMessages.some((item) => String(item.msg.id) === idStr)) {
    return false;
  }
  bufferedMessages.push({
    msg,
    cls,
    detectedAtMs,
    deliveredWorkers: new Set(),
  });
  if (bufferedMessages.length > MAX_BUFFERED_MSGS) {
    bufferedMessages.shift();
  }
  return true;
}

let ws = null;
let wsCapabilities = new Set();
let lastPong = Date.now();
let pingTimer = null;
let connectTimer = null;
let reconnectTimer = null;
let backoffMs = 500;
let shuttingDown = false;
let lastMembersRefreshMs = 0;
const pendingWsClaims = new Map();

function compactMsg(m) {
  return {
    id: m.id,
    rev: m.rev,
    sender: m.sender,
    text: m.text,
    created_at: m.created_at,
  };
}

async function claimServerSide(messageIds, { workerId, inFlightMs, ackBeforeWake }) {
  if (!serverClaimEnabled || messageIds.length === 0) {
    return { claimedSet: null, claimMs: 0 };
  }
  const t0 = Date.now();
  const ttlSecs = Math.max(5, Math.round(inFlightMs / 1000));

  if (ws && ws.readyState === WebSocket.OPEN && wsCapabilities.has('claim')) {
    const reqId = randomUUID();
    try {
      const result = await new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          pendingWsClaims.delete(reqId);
          reject(new Error('ws_claim_timeout'));
        }, 1500);
        pendingWsClaims.set(reqId, (res) => {
          clearTimeout(timer);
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
            ack: Boolean(ackBeforeWake),
          })
        );
      });
      const claimed = Array.isArray(result?.claimed) ? result.claimed.map((x) => String(x)) : null;
      return { claimedSet: claimed ? new Set(claimed) : null, claimMs: Date.now() - t0 };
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
      ack: Boolean(ackBeforeWake),
    });
    const claimed = Array.isArray(res?.claimed) ? res.claimed.map((x) => String(x)) : null;
    return { claimedSet: claimed ? new Set(claimed) : null, claimMs: Date.now() - t0 };
  } catch (err) {
    if (err && err.status === 404) {
      return { claimedSet: null, claimMs: Date.now() - t0 };
    }
    return { claimedSet: null, claimMs: Date.now() - t0 };
  }
}

async function deliverToConsumer(consumer, source = 'daemon_ws') {
  if (consumer.done) return false;
  pruneBuffer();
  const workerKey = consumer.worker || consumer.statePath || 'default';
  const matching = bufferedMessages.filter(
    (item) =>
      !item.deliveredWorkers.has(workerKey) &&
      matchesParity(item.msg.id, consumer.parity)
  );
  if (matching.length === 0) return false;

  // Claim consumer slot synchronously before async server claim
  consumer.delivering = true;
  const now = Date.now();
  const earliestDetectedMs = Math.min(...matching.map((x) => x.detectedAtMs));
  const rawHits = matching.map((x) => x.msg);

  const { claimedSet, claimMs } = await claimServerSide(
    rawHits.map((m) => m.id),
    {
      workerId: consumer.worker,
      inFlightMs: consumer.inflightMs,
      ackBeforeWake: consumer.ackBeforeWake,
    }
  );

  if (consumer.done) return false;

  const filteredHits = claimedSet
    ? rawHits.filter((m) => claimedSet.has(String(m.id)))
    : rawHits;

  for (const item of matching) {
    item.deliveredWorkers.add(workerKey);
  }

  if (filteredHits.length === 0) {
    consumer.delivering = false;
    return false;
  }

  const wakeNow = Date.now();
  const detectedAtIso = new Date(earliestDetectedMs || wakeNow).toISOString();
  const wakeAtIso = new Date(wakeNow).toISOString();
  const memState = loadState(consumer.statePath);
  const { deliverable, state: updatedState } = claimPendingAndSave(
    consumer.statePath,
    memState,
    filteredHits,
    {
      detectedAtIso,
      wakeAtIso,
      inFlightMs: consumer.inflightMs,
      now: wakeNow,
      maxRetries: consumer.maxRetries,
      parity: consumer.parity,
      ackBeforeWake: consumer.ackBeforeWake,
      workerId: consumer.worker,
    }
  );

  if (deliverable.length === 0) {
    consumer.delivering = false;
    return false;
  }

  const maxMsgRev = Math.max(
    updatedState.highWaterRev,
    ...deliverable.map((m) => Number(m.rev || 0))
  );
  const msgCreatedAt = deliverable[0]?.created_at || null;
  const createdMs = msgCreatedAt ? Date.parse(msgCreatedAt) : NaN;
  const directMention = matching.some((x) => x.cls?.directMention);
  const timing = {
    source,
    mode: 'daemon',
    direct_mention: Boolean(directMention),
    debounce_ms: consumer.lastAppliedDebounceMs || 0,
    detected_at: detectedAtIso,
    wake_at: wakeAtIso,
    detect_to_wake_ms: Math.max(0, wakeNow - (earliestDetectedMs || wakeNow)),
    claim_ms: claimMs,
    ack_before_wake: Boolean(consumer.ackBeforeWake),
    ...(Number.isFinite(createdMs) ? { server_to_wake_ms: Math.max(0, wakeNow - createdMs) } : {}),
  };

  appendTimingLog(timingLogPath, {
    event: 'hook_wake',
    worker: consumer.worker,
    parity: consumer.parity ? consumer.parity.label : 'all',
    room,
    rev: maxMsgRev,
    committed_rev: updatedState.rev,
    msg_ids: deliverable.map((m) => m.id),
    msg_count: deliverable.length,
    msg_created_at: msgCreatedAt,
    ...(Number.isFinite(createdMs) && earliestDetectedMs
      ? { created_to_detect_ms: Math.max(0, earliestDetectedMs - createdMs) }
      : {}),
    ...timing,
  });

  const payload = {
    rev: updatedState.rev,
    max_rev: maxMsgRev,
    room,
    ...(consumer.worker ? { worker: consumer.worker } : {}),
    parity: consumer.parity ? consumer.parity.label : 'all',
    messages: deliverable.map(compactMsg),
    timing,
  };

  finishConsumer(consumer, { ok: true, wake: true, payload });
  return true;
}

function finishConsumer(consumer, responseObj) {
  if (consumer.done) return;
  consumer.done = true;
  clearTimeout(consumer.waitTimer);
  clearTimeout(consumer.debounceTimer);
  waitingConsumers.delete(consumer);
  try {
    consumer.socket.write(JSON.stringify(responseObj) + '\n');
  } catch {}
  try {
    consumer.socket.end();
  } catch {}
  scheduleIdleCheck();
}

function notifyWaitingConsumers(msg, cls) {
  for (const consumer of [...waitingConsumers]) {
    if (consumer.done || consumer.delivering) continue;
    if (!matchesParity(msg.id, consumer.parity)) continue;

    const targetDebounceMs = resolveDebounceMs(cls, {
      directDebounceMs: consumer.directDebounceMs,
      ownerBroadcastDebounceMs: consumer.ownerBroadcastDebounceMs,
      debounceMs: consumer.debounceMs,
    });
    if (cls.directMention) {
      consumer.hasDirect = true;
    }
    const effectiveDebounce = consumer.hasDirect ? consumer.directDebounceMs : targetDebounceMs;
    consumer.lastAppliedDebounceMs = effectiveDebounce;

    if (effectiveDebounce === 0) {
      clearTimeout(consumer.debounceTimer);
      void deliverToConsumer(consumer, 'daemon_ws');
    } else {
      clearTimeout(consumer.debounceTimer);
      consumer.debounceTimer = setTimeout(() => {
        void deliverToConsumer(consumer, 'daemon_ws');
      }, effectiveDebounce);
    }
  }
}

let idleTimer = null;
function scheduleIdleCheck() {
  if (idleSecs <= 0 || shuttingDown) return;
  clearTimeout(idleTimer);
  if (waitingConsumers.size === 0) {
    idleTimer = setTimeout(() => {
      if (waitingConsumers.size === 0) {
        shutdown(0);
      }
    }, idleSecs * 1000);
  }
}

function processInboundMessages(msgs, { sourceNow = Date.now() } = {}) {
  for (const m of msgs) {
    if (!m) continue;
    const mRev = Number(m.rev || 0);
    if (mRev > daemonState.highWaterRev) daemonState.highWaterRev = mRev;
    if (isMutatedOldMessage(m)) continue;
    const cls = classifyMessage(m, {
      myNameLower,
      room,
      ownerNames,
      ignoredSenders,
      divisiTags,
      parity: null,
    });
    if (cls.relevant) {
      const added = bufferMessage(m, cls, sourceNow);
      if (added) {
        notifyWaitingConsumers(m, cls);
      }
    }
  }
}

function scheduleReconnect() {
  if (shuttingDown || reconnectTimer) return;
  const delay = backoffMs;
  backoffMs = Math.min(15_000, backoffMs * 2);
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null;
    void connectAndRun();
  }, delay);
}

function cleanupWs() {
  clearTimeout(connectTimer);
  clearInterval(pingTimer);
  connectTimer = null;
  pingTimer = null;
  for (const [, cb] of pendingWsClaims) {
    try {
      cb(null);
    } catch {}
  }
  pendingWsClaims.clear();
  if (ws) {
    try {
      ws.close();
    } catch {}
    ws = null;
  }
}

async function connectAndRun() {
  if (shuttingDown) return;
  cleanupWs();

  const membersFresh = applyCachedMembers();
  const shouldFetchMembers = !membersFresh;
  let ticket = '';

  try {
    if (!daemonState.rev) {
      // Seed initial rev from existing worker state files if migrating, else jump to current /fingerprint head
      let seededRev = 0;
      if (home) {
        const w1 = loadState(`${home}/.muse-talk-rev-1.json`);
        const w2 = loadState(`${home}/.muse-talk-rev-2.json`);
        const revs = [w1.rev, w2.rev].filter((r) => r > 0);
        if (revs.length > 0) seededRev = Math.min(...revs);
      }
      if (seededRev > 0) {
        daemonState.rev = seededRev;
        daemonState.highWaterRev = Math.max(daemonState.highWaterRev, seededRev);
      } else {
        const [mRes, fp] = await Promise.all([
          shouldFetchMembers ? api('GET', '/members?compact=1').catch(() => null) : Promise.resolve(null),
          api('GET', '/fingerprint'),
        ]);
        if (mRes?.members) syncMembers(mRes.members, { replace: true });
        const headRev = Number(fp.rev || 0);
        daemonState.rev = headRev;
        daemonState.highWaterRev = Math.max(daemonState.highWaterRev, headRev);
        saveStateMerged(daemonStatePath, daemonState, { maxRetries: 1 });
      }
    }

    const membersStillStale = !applyCachedMembers();
    const tkRes = await api('POST', '/ws-ticket', {
      room,
      name,
      include_changes: true,
      since_rev: daemonState.rev,
      limit: 50,
      compact: true,
      include_members: membersStillStale,
    });
    ticket = String(tkRes.ticket || '');

    if (Array.isArray(tkRes.messages)) {
      if (membersStillStale && Array.isArray(tkRes.members)) {
        syncMembers(tkRes.members, { replace: true });
      } else if (Array.isArray(tkRes.members) && tkRes.members.length > 0) {
        syncMembers(tkRes.members, { replace: false });
      }
      processInboundMessages(tkRes.messages, { sourceNow: Date.now() });
      const finalRev = Math.max(daemonState.highWaterRev, Number(tkRes.rev || 0));
      daemonState.highWaterRev = finalRev;
      daemonState.rev = finalRev;
      saveStateMerged(daemonStatePath, daemonState, { maxRetries: 1 });
    } else {
      const [mRes, delta] = await Promise.all([
        membersStillStale ? api('GET', '/members?compact=1').catch(() => null) : Promise.resolve(null),
        api('GET', `/changes?since_rev=${daemonState.rev}&limit=50&room=${encodeURIComponent(room)}&only=messages,members&compact=1`),
      ]);
      if (mRes?.members) syncMembers(mRes.members, { replace: true });
      if (Array.isArray(delta?.members) && delta.members.length > 0) {
        syncMembers(delta.members, { replace: false });
      }
      if (Array.isArray(delta?.messages)) {
        processInboundMessages(delta.messages, { sourceNow: Date.now() });
      }
      const finalRev = Math.max(daemonState.highWaterRev, Number(delta?.rev || 0));
      daemonState.highWaterRev = finalRev;
      daemonState.rev = finalRev;
      saveStateMerged(daemonStatePath, daemonState, { maxRetries: 1 });
    }
  } catch {
    scheduleReconnect();
    return;
  }

  if (!ticket || shuttingDown) {
    scheduleReconnect();
    return;
  }

  const wsUrl = `${base.replace(/^http/, 'ws')}/ws?room=${encodeURIComponent(room)}&ticket=${encodeURIComponent(ticket)}`;
  const sock = new WebSocket(wsUrl);
  ws = sock;
  wsCapabilities = new Set();
  lastPong = Date.now();

  connectTimer = setTimeout(() => {
    if (sock.readyState !== WebSocket.OPEN) {
      cleanupWs();
      scheduleReconnect();
    }
  }, connectTimeoutMs);

  pingTimer = setInterval(() => {
    if (Date.now() - lastPong > pongTimeoutMs) {
      cleanupWs();
      scheduleReconnect();
      return;
    }
    if (sock.readyState === WebSocket.OPEN) {
      try {
        sock.send('ping');
      } catch {}
    }
  }, pingMs);

  sock.onopen = () => {
    clearTimeout(connectTimer);
    connectTimer = null;
    lastPong = Date.now();
    backoffMs = 500;
  };

  sock.onmessage = (ev) => {
    lastPong = Date.now();
    const raw = String(ev.data || '');
    if (raw === 'pong') return;
    let event;
    try {
      event = JSON.parse(raw);
    } catch {
      return;
    }

    if (event.type === 'hello') {
      if (Array.isArray(event.capabilities)) {
        wsCapabilities = new Set(event.capabilities.map((c) => String(c)));
      }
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

    if (event.type === 'change' && event.kind === 'member') {
      const now = Date.now();
      if (daemonState.membersCache) daemonState.membersCache.fetchedAt = 0;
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
      if (msgRev > daemonState.highWaterRev) {
        daemonState.highWaterRev = msgRev;
        daemonState.rev = msgRev;
      }
      processInboundMessages([event.message], { sourceNow: Date.now() });
    }
  };

  sock.onclose = () => {
    if (ws === sock) {
      cleanupWs();
      scheduleReconnect();
    }
  };

  sock.onerror = () => {
    if (ws === sock) {
      cleanupWs();
      scheduleReconnect();
    }
  };
}

try {
  if (existsSync(sockPath)) unlinkSync(sockPath);
} catch {}

const server = createServer((socket) => {
  let buf = '';
  let activeConsumer = null;

  socket.on('data', (chunk) => {
    buf += chunk.toString('utf8');
    let idx;
    while ((idx = buf.indexOf('\n')) !== -1) {
      const line = buf.slice(0, idx).trim();
      buf = buf.slice(idx + 1);
      if (!line) continue;
      let req;
      try {
        req = JSON.parse(line);
      } catch {
        try {
          socket.write(JSON.stringify({ ok: false, error: 'invalid_json' }) + '\n');
          socket.end();
        } catch {}
        return;
      }

      if (req.cmd === 'ping') {
        try {
          socket.write(
            JSON.stringify({
              ok: true,
              pid: process.pid,
              room,
              connected: Boolean(ws && ws.readyState === WebSocket.OPEN),
              ws_capabilities: [...wsCapabilities],
              rev: daemonState.rev,
              queued: bufferedMessages.length,
            }) + '\n'
          );
          socket.end();
        } catch {}
        return;
      }

      if (req.cmd === 'wait') {
        clearTimeout(idleTimer);
        let consumerParity = null;
        try {
          consumerParity = inferParity(req.parity, {
            workerId: req.worker || '',
            statePath: req.state_path || '',
          });
        } catch {
          consumerParity = null;
        }

        const waitMs = Math.max(1000, Number(req.wait_ms || 240_000));
        const consumer = {
          socket,
          worker: req.worker || null,
          parity: consumerParity,
          statePath: req.state_path || '',
          directDebounceMs: Math.max(0, Number(req.direct_debounce_ms ?? 0)),
          ownerBroadcastDebounceMs: Math.max(0, Number(req.owner_broadcast_debounce_ms ?? 300)),
          debounceMs: Math.max(0, Number(req.debounce_ms ?? 1500)),
          ackBeforeWake: req.ack_before_wake !== false,
          maxRetries: Math.max(1, Number(req.max_retries ?? 1)),
          inflightMs: Math.max(5000, Number(req.inflight_ms ?? defaultInFlightMs)),
          hasDirect: false,
          lastAppliedDebounceMs: 0,
          delivering: false,
          done: false,
          debounceTimer: null,
          waitTimer: null,
        };
        activeConsumer = consumer;
        waitingConsumers.add(consumer);

        consumer.waitTimer = setTimeout(() => {
          finishConsumer(consumer, { ok: true, wake: false });
        }, waitMs);

        void deliverToConsumer(consumer, 'daemon_catchup');
      }
    }
  });

  socket.on('close', () => {
    if (activeConsumer) {
      activeConsumer.done = true;
      clearTimeout(activeConsumer.waitTimer);
      clearTimeout(activeConsumer.debounceTimer);
      waitingConsumers.delete(activeConsumer);
      scheduleIdleCheck();
    }
  });

  socket.on('error', () => {
    if (activeConsumer) {
      activeConsumer.done = true;
      clearTimeout(activeConsumer.waitTimer);
      clearTimeout(activeConsumer.debounceTimer);
      waitingConsumers.delete(activeConsumer);
      scheduleIdleCheck();
    }
  });
});

function shutdown(code = 0) {
  if (shuttingDown) return;
  shuttingDown = true;
  clearTimeout(reconnectTimer);
  clearTimeout(idleTimer);
  cleanupWs();
  for (const consumer of [...waitingConsumers]) {
    finishConsumer(consumer, { ok: true, wake: false });
  }
  try {
    saveStateMerged(daemonStatePath, daemonState, { maxRetries: 1 });
  } catch {}
  try {
    server.close();
  } catch {}
  try {
    if (existsSync(sockPath)) unlinkSync(sockPath);
  } catch {}
  try {
    if (existsSync(lockPath)) unlinkSync(lockPath);
  } catch {}
  process.exit(code);
}

process.on('SIGINT', () => shutdown(0));
process.on('SIGTERM', () => shutdown(0));

server.listen(sockPath, () => {
  try {
    chmodSync(sockPath, 0o600);
  } catch {}
  scheduleIdleCheck();
  void connectAndRun();
});
