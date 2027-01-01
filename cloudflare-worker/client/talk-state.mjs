// Shared state, parity, message classification, and privacy-safe timing helpers
// for Slotra Talk client scripts (Node.js 22+, zero external dependencies).
//
// Design guarantees:
// - Never logs or persists tokens or message content in timing logs.
// - Atomic state writes (write temp + rename, chmod 0600) with disk-merge so
//   concurrent hook-longpoll-v3 and bridge-cloudflare acks never clobber each other.
// - Committed `rev` never advances past unacknowledged pending messages.

import {
  appendFileSync,
  chmodSync,
  closeSync,
  existsSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  renameSync,
  statSync,
  unlinkSync,
  writeFileSync,
  writeSync,
} from 'node:fs';
import { dirname, join } from 'node:path';
import { createHash, randomBytes } from 'node:crypto';

const MAX_ACKED_IDS = 300;
const MAX_WAKE_META = 100;
const ACKED_TTL_MS = 6 * 60 * 60 * 1000; // 6 hours
const LOCK_STALE_MS = 5000;
const LOCK_TIMEOUT_MS = 2000;
const SLEEP_BUF = new Int32Array(new SharedArrayBuffer(4));

export function parseListLower(raw) {
  const out = new Set();
  for (const part of String(raw || '').split(',')) {
    const v = part.trim().toLowerCase();
    if (v) out.add(v);
  }
  return out;
}

export function buildDivisiTags(raw) {
  const tags = new Set();
  for (const part of String(raw || '').split(',')) {
    const t = part.trim().toLowerCase();
    if (!t) continue;
    tags.add(t);
    tags.add(t.replace(/\s+/g, '-'));
  }
  return tags;
}

/**
 * Parse parity filter spec:
 * - "" / "all" / "none" -> null (accept all IDs)
 * - "even" / "0" -> { mod: 2, rem: 0, label: "even" }
 * - "odd"  / "1" -> { mod: 2, rem: 1, label: "odd" }
 * - "<mod>:<rem>" (e.g. "2:0", "3:1") -> { mod, rem, label: "<mod>:<rem>" }
 */
export function parseParity(raw) {
  const norm = String(raw ?? '').trim().toLowerCase();
  if (!norm || norm === 'all' || norm === 'none') return null;
  if (norm === 'even' || norm === '0') return { mod: 2, rem: 0, label: 'even' };
  if (norm === 'odd' || norm === '1') return { mod: 2, rem: 1, label: 'odd' };
  const match = norm.match(/^(\d+):(\d+)$/);
  if (match) {
    const mod = Number(match[1]);
    const rem = Number(match[2]);
    if (mod >= 2 && rem >= 0 && rem < mod) {
      return { mod, rem, label: `${mod}:${rem}` };
    }
  }
  throw new Error(`Invalid MUSE_TALK_ID_PARITY: "${raw}" (use all, even, odd, or mod:rem)`);
}

/**
 * Infer parity filter from explicit env/flag, or fall back to workerId / statePath.
 * - Explicit 'all' or 'none' -> null (override)
 * - Explicit non-empty -> parseParity(rawParity)
 * - Empty/unset -> worker '1' / *rev-1.json -> even; worker '2' / *rev-2.json -> odd; else null
 */
export function inferParity(rawParity, { workerId = '', statePath = '' } = {}) {
  const norm = String(rawParity ?? '').trim().toLowerCase();
  if (norm === 'all' || norm === 'none') return null;
  if (norm !== '') return parseParity(rawParity);
  const w = String(workerId || '').trim();
  const s = String(statePath || '');
  if (w === '1' || /rev-1\.json$/i.test(s)) return parseParity('even');
  if (w === '2' || /rev-2\.json$/i.test(s)) return parseParity('odd');
  return null;
}

export function matchesParity(msgId, parity) {
  if (!parity) return true;
  if (msgId == null) return false;
  const s = String(msgId).trim();
  if (!s) return false;
  const num = Number(s);
  if (Number.isFinite(num)) {
    const idInt = Math.trunc(num);
    return ((idInt % parity.mod) + parity.mod) % parity.mod === parity.rem;
  }
  // Deterministic FNV-1a 32-bit unsigned hash for non-numeric IDs
  let hash = 0x811c9dc5;
  for (let i = 0; i < s.length; i++) {
    hash ^= s.charCodeAt(i);
    hash = Math.imul(hash, 0x01000193);
  }
  return (hash >>> 0) % parity.mod === parity.rem;
}

const LOOPBACK_HOSTS = new Set(['localhost', '127.0.0.1', '::1', '[::1]']);

export function validateWorkerUrl(rawUrl, { allowHttp = false } = {}) {
  const trimmed = String(rawUrl || '').trim();
  if (!trimmed) throw new Error('Worker URL is empty');
  const u = new URL(trimmed);
  if (u.username || u.password) {
    throw new Error('Worker URL must not contain embedded credentials');
  }
  if (u.protocol === 'https:') {
    // always allowed
  } else if (u.protocol === 'http:') {
    const host = u.hostname.toLowerCase();
    if (!allowHttp && !LOOPBACK_HOSTS.has(host)) {
      throw new Error(`Insecure http:// Worker URL rejected for non-loopback host: ${host}`);
    }
  } else {
    throw new Error(`Unsupported Worker URL protocol: ${u.protocol}`);
  }
  return `${u.origin}${u.pathname}`.replace(/\/+$/, '');
}

export function isValidWorkerId(raw) {
  return /^[A-Za-z0-9_-]{1,16}$/.test(String(raw || '').trim());
}

export function isMutatedOldMessage(msg) {
  return Boolean(
    msg &&
      msg.created_at &&
      msg.updated_at &&
      String(msg.updated_at).trim() !== String(msg.created_at).trim()
  );
}

export function extractMentions(msg) {
  const mentioned = new Set();
  try {
    const parsed = Array.isArray(msg?.mentions) ? msg.mentions : JSON.parse(msg?.mentions || '[]');
    if (Array.isArray(parsed)) {
      for (const m of parsed) {
        const norm = String(m || '').replace(/^@/, '').trim().toLowerCase();
        if (norm) mentioned.add(norm);
      }
    }
  } catch {}

  for (const match of String(msg?.text || '').matchAll(/@([A-Za-z0-9._-]+)/g)) {
    const norm = String(match[1] || '').trim().toLowerCase();
    if (norm) mentioned.add(norm);
  }
  return mentioned;
}

/**
 * Classify whether a message is relevant to this agent and whether it is a
 * direct mention with substantive content (eligible for fast direct debounce).
 */
export function classifyMessage(
  msg,
  { myNameLower, room, ownerNames, ignoredSenders, divisiTags, parity }
) {
  if (!msg || Number(msg.deleted || 0) === 1) {
    return { relevant: false, directMention: false, reason: 'deleted', isOwner: false, isBareMention: false };
  }

  const senderLower = String(msg.sender || '').trim().toLowerCase();
  if (!senderLower || ignoredSenders.has(senderLower)) {
    return { relevant: false, directMention: false, reason: 'ignored_sender', isOwner: false, isBareMention: false };
  }

  if (ownerNames && ownerNames.size > 0 && !ownerNames.has(senderLower)) {
    return { relevant: false, directMention: false, reason: 'non_owner', isOwner: false, isBareMention: false };
  }

  const isOwner = ownerNames && ownerNames.size > 0 ? ownerNames.has(senderLower) : true;

  if (msg.room && room && msg.room !== room) {
    return { relevant: false, directMention: false, reason: 'other_room', isOwner, isBareMention: false };
  }

  if (!matchesParity(msg.id, parity)) {
    return { relevant: false, directMention: false, reason: 'other_parity', isOwner, isBareMention: false };
  }

  const textWithoutMentions = String(msg.text || '')
    .replace(/@[A-Za-z0-9._-]+/g, ' ')
    .trim();
  const hasBodyContent = textWithoutMentions.length > 0;

  const myNameHyphen = myNameLower.includes(' ') ? myNameLower.replace(/\s+/g, '-') : myNameLower;
  const isMyName = (val) => val === myNameLower || val === myNameHyphen;

  const recipientLower = String(msg.recipient || 'semua').trim().toLowerCase();
  if (recipientLower && recipientLower !== 'semua' && recipientLower !== 'all') {
    if (isMyName(recipientLower)) {
      return {
        relevant: true,
        directMention: hasBodyContent,
        reason: 'direct_recipient',
        isOwner,
        isBareMention: !hasBodyContent,
      };
    }
    if (divisiTags && divisiTags.has(recipientLower)) {
      return {
        relevant: true,
        directMention: false,
        reason: 'divisi_recipient',
        isOwner,
        isBareMention: !hasBodyContent,
      };
    }
    return { relevant: false, directMention: false, reason: 'other_recipient', isOwner, isBareMention: false };
  }

  const mentioned = extractMentions(msg);
  if (mentioned.size > 0) {
    if (mentioned.has(myNameLower) || (myNameHyphen !== myNameLower && mentioned.has(myNameHyphen))) {
      return {
        relevant: true,
        directMention: hasBodyContent,
        reason: 'direct_mention',
        isOwner,
        isBareMention: !hasBodyContent,
      };
    }
    if (mentioned.has('semua') || mentioned.has('all')) {
      return { relevant: true, directMention: false, reason: 'broadcast_mention', isOwner, isBareMention: false };
    }
    if (divisiTags) {
      for (const tag of divisiTags) {
        if (mentioned.has(tag)) {
          return {
            relevant: true,
            directMention: false,
            reason: 'divisi_mention',
            isOwner,
            isBareMention: !hasBodyContent,
          };
        }
      }
    }
    return { relevant: false, directMention: false, reason: 'other_mention', isOwner, isBareMention: false };
  }

  return { relevant: true, directMention: false, reason: 'room_broadcast', isOwner, isBareMention: false };
}

export function resolveDebounceMs(
  cls,
  { directDebounceMs = 0, ownerBroadcastDebounceMs = 300, debounceMs = 1500 } = {}
) {
  if (cls?.directMention) return directDebounceMs;
  if (cls?.isOwner && !cls?.isBareMention) return ownerBroadcastDebounceMs;
  return debounceMs;
}

export function emptyState() {
  return {
    rev: 0,
    highWaterRev: 0,
    pending: {},
    ackedIds: {},
    wakeMeta: {},
    membersCache: null,
  };
}

export function normalizeState(raw) {
  const base = emptyState();
  if (!raw || typeof raw !== 'object') return base;
  base.rev = Math.max(0, Number(raw.rev || 0));
  base.highWaterRev = Math.max(base.rev, Number(raw.highWaterRev || 0));

  // Backward-compat: migrate legacy `inFlight: { id: expMs }` into `pending`
  if (raw.inFlight && typeof raw.inFlight === 'object' && !raw.pending) {
    for (const [id, exp] of Object.entries(raw.inFlight)) {
      const expMs = Number(exp || 0);
      if (expMs > 0) {
        base.pending[String(id)] = {
          rev: base.rev,
          inflightUntil: expMs,
          attempts: 1,
          detectedAt: null,
          wakeAt: null,
          msgCreatedAt: null,
        };
      }
    }
  }

  if (raw.pending && typeof raw.pending === 'object') {
    for (const [id, entry] of Object.entries(raw.pending)) {
      if (!entry || typeof entry !== 'object') continue;
      base.pending[String(id)] = {
        rev: Math.max(0, Number(entry.rev || 0)),
        inflightUntil: Number(entry.inflightUntil || 0),
        attempts: Math.max(1, Number(entry.attempts || 1)),
        detectedAt: entry.detectedAt || null,
        wakeAt: entry.wakeAt || null,
        msgCreatedAt: entry.msgCreatedAt || null,
      };
    }
  }

  if (raw.ackedIds && typeof raw.ackedIds === 'object') {
    for (const [id, ts] of Object.entries(raw.ackedIds)) {
      const n = Number(ts || 0);
      if (n > 0) base.ackedIds[String(id)] = n;
    }
  }

  if (raw.wakeMeta && typeof raw.wakeMeta === 'object') {
    for (const [id, entry] of Object.entries(raw.wakeMeta)) {
      if (!entry || typeof entry !== 'object') continue;
      base.wakeMeta[String(id)] = {
        rev: Math.max(0, Number(entry.rev || 0)),
        msgCreatedAt: entry.msgCreatedAt || null,
        detectedAt: entry.detectedAt || null,
        wakeAt: entry.wakeAt || null,
        worker: entry.worker || null,
      };
    }
  }

  if (raw.membersCache && typeof raw.membersCache === 'object') {
    base.membersCache = {
      fetchedAt: Number(raw.membersCache.fetchedAt || 0),
      agents: Array.isArray(raw.membersCache.agents)
        ? raw.membersCache.agents.map((a) => String(a || '').trim().toLowerCase()).filter(Boolean)
        : [],
      myDivisi: typeof raw.membersCache.myDivisi === 'string' ? raw.membersCache.myDivisi : '',
    };
  }

  return base;
}

export function loadState(statePath) {
  try {
    if (!statePath || !existsSync(statePath)) return emptyState();
    const parsed = JSON.parse(readFileSync(statePath, 'utf8'));
    return normalizeState(parsed);
  } catch {
    return emptyState();
  }
}

export function pruneAndRecomputeRev(state, { now = Date.now(), maxRetries = 2 } = {}) {
  // 1. Remove pending items already acked
  for (const id of Object.keys(state.pending)) {
    if (state.ackedIds[id]) {
      delete state.pending[id];
    }
  }

  // 2. Settle pending items that exceeded maxRetries and expired their in-flight window
  for (const [id, entry] of Object.entries(state.pending)) {
    if (entry.inflightUntil <= now && entry.attempts >= maxRetries) {
      state.ackedIds[id] = now;
      delete state.pending[id];
    }
  }

  // 3. Prune old ackedIds
  const entries = Object.entries(state.ackedIds).filter(([, ts]) => now - Number(ts) <= ACKED_TTL_MS);
  entries.sort((a, b) => Number(b[1]) - Number(a[1]));
  state.ackedIds = Object.fromEntries(entries.slice(0, MAX_ACKED_IDS));

  // 3b. Prune wakeMeta ring buffer (max 100 entries within 6h TTL)
  const wakeEntries = Object.entries(state.wakeMeta || {})
    .map(([id, entry]) => {
      const tsStr = entry?.wakeAt || entry?.detectedAt || '';
      const ts = tsStr ? Date.parse(tsStr) : NaN;
      return { id, entry, ts: Number.isFinite(ts) ? ts : 0 };
    })
    .filter((item) => item.ts === 0 || now - item.ts <= ACKED_TTL_MS);
  wakeEntries.sort((a, b) => b.ts - a.ts);
  state.wakeMeta = Object.fromEntries(
    wakeEntries.slice(0, MAX_WAKE_META).map((item) => [item.id, item.entry])
  );

  // 4. Recompute safe committed rev (NEVER advance past any unacked pending message)
  const pendingRevs = Object.values(state.pending)
    .map((p) => Number(p.rev || 0))
    .filter((r) => r > 0);

  if (pendingRevs.length === 0) {
    state.rev = Math.max(state.rev, state.highWaterRev);
  } else {
    const minPendingRev = Math.min(...pendingRevs);
    const maxSafeRev = Math.max(0, minPendingRev - 1);
    if (state.rev > maxSafeRev) {
      state.rev = maxSafeRev;
    }
  }

  return state;
}

function isSymlink(filePath) {
  try {
    return lstatSync(filePath).isSymbolicLink();
  } catch {
    return false;
  }
}

export function assertNotSymlink(filePath) {
  if (!filePath) return;
  try {
    const st = lstatSync(filePath);
    if (st.isSymbolicLink()) {
      throw new Error(`Refusing symlink path: ${filePath}`);
    }
  } catch (err) {
    if (err && err.code === 'ENOENT') return;
    throw err;
  }
}

export function writeStateAtomic(statePath, state) {
  if (!statePath) return;
  assertNotSymlink(statePath);
  const dir = dirname(statePath);
  if (dir && dir !== '.' && !existsSync(dir)) {
    mkdirSync(dir, { recursive: true, mode: 0o700 });
  }
  const tmpPath = `${statePath}.${process.pid}.${randomBytes(4).toString('hex')}.tmp`;
  try {
    writeFileSync(tmpPath, JSON.stringify(state) + '\n', { mode: 0o600, flag: 'wx' });
    try {
      chmodSync(tmpPath, 0o600);
    } catch {}
    renameSync(tmpPath, statePath);
  } catch (err) {
    try {
      unlinkSync(tmpPath);
    } catch {}
    throw err;
  }
}

export function withStateLock(statePath, fn) {
  if (!statePath) return fn();
  const dir = dirname(statePath);
  if (dir && dir !== '.' && !existsSync(dir)) {
    mkdirSync(dir, { recursive: true, mode: 0o700 });
  }
  const lockPath = `${statePath}.lock`;
  const start = Date.now();
  let acquired = false;

  while (!acquired) {
    try {
      const fd = openSync(lockPath, 'wx', 0o600);
      try {
        writeSync(fd, `${process.pid}:${Date.now()}\n`);
      } finally {
        closeSync(fd);
      }
      acquired = true;
    } catch (err) {
      if (err && err.code === 'EEXIST') {
        try {
          const st = lstatSync(lockPath);
          if (st.isSymbolicLink() || Date.now() - st.mtimeMs > LOCK_STALE_MS) {
            unlinkSync(lockPath);
            continue;
          }
        } catch {}
        if (Date.now() - start >= LOCK_TIMEOUT_MS) {
          throw new Error(`Timed out acquiring state lock: ${lockPath}`);
        }
        const delayMs = 5 + Math.floor(Math.random() * 21);
        Atomics.wait(SLEEP_BUF, 0, 0, delayMs);
        continue;
      }
      throw err;
    }
  }

  try {
    return fn();
  } finally {
    try {
      unlinkSync(lockPath);
    } catch {}
  }
}

function mergeStates(disk, memState) {
  const merged = emptyState();

  merged.highWaterRev = Math.max(
    memState.highWaterRev || 0,
    disk.highWaterRev || 0,
    memState.rev || 0,
    disk.rev || 0
  );
  merged.ackedIds = { ...disk.ackedIds, ...memState.ackedIds };
  for (const [id, ts] of Object.entries(disk.ackedIds)) {
    merged.ackedIds[id] = Math.max(Number(merged.ackedIds[id] || 0), Number(ts || 0));
  }

  // Merge pending: keep entries from both unless already acked
  merged.pending = { ...disk.pending };
  for (const [id, entry] of Object.entries(memState.pending || {})) {
    if (merged.ackedIds[id]) continue;
    const prev = merged.pending[id];
    if (!prev || entry.attempts >= prev.attempts || entry.inflightUntil >= prev.inflightUntil) {
      merged.pending[id] = entry;
    }
  }
  for (const id of Object.keys(merged.pending)) {
    if (merged.ackedIds[id]) delete merged.pending[id];
  }

  // Start rev from max of mem and disk, then clamp safely below min pending rev
  merged.rev = Math.max(memState.rev || 0, disk.rev || 0);

  // Merge wakeMeta
  merged.wakeMeta = { ...(disk.wakeMeta || {}) };
  for (const [id, entry] of Object.entries(memState.wakeMeta || {})) {
    const prev = merged.wakeMeta[id];
    const entryTs = Date.parse(entry?.wakeAt || entry?.detectedAt || '') || 0;
    const prevTs = Date.parse(prev?.wakeAt || prev?.detectedAt || '') || 0;
    if (!prev || entryTs >= prevTs) {
      merged.wakeMeta[id] = entry;
    }
  }

  if (memState.membersCache && (!disk.membersCache || memState.membersCache.fetchedAt >= disk.membersCache.fetchedAt)) {
    merged.membersCache = memState.membersCache;
  } else {
    merged.membersCache = disk.membersCache;
  }

  return merged;
}

function syncMemState(memState, merged) {
  memState.rev = merged.rev;
  memState.highWaterRev = merged.highWaterRev;
  memState.pending = merged.pending;
  memState.ackedIds = merged.ackedIds;
  memState.wakeMeta = merged.wakeMeta;
  memState.membersCache = merged.membersCache;
}

/**
 * Merge in-memory state with latest on-disk state so concurrent `commitAck`
 * calls from bridge-cloudflare.mjs are never lost when hook writes state.
 */
export function saveStateMerged(statePath, memState, { now = Date.now(), maxRetries = 2 } = {}) {
  return withStateLock(statePath, () => {
    const disk = loadState(statePath);
    const merged = mergeStates(disk, memState);
    pruneAndRecomputeRev(merged, { now, maxRetries });
    writeStateAtomic(statePath, merged);
    syncMemState(memState, merged);
    return merged;
  });
}

/**
 * Atomically claim deliverable messages against fresh on-disk state before waking.
 * Prevents duplicate wakes across overlapping hook runs or already-acked messages.
 */
export function claimPendingAndSave(
  statePath,
  memState,
  hits,
  {
    detectedAtIso,
    wakeAtIso,
    inFlightMs = 120_000,
    now = Date.now(),
    maxRetries = 2,
    parity = null,
    ackBeforeWake = false,
    workerId = null,
  } = {}
) {
  return withStateLock(statePath, () => {
    const disk = loadState(statePath);
    const merged = mergeStates(disk, memState);
    const prevRev = merged.rev;
    pruneAndRecomputeRev(merged, { now, maxRetries });
    // Do not advance rev past prevRev before claiming deliverable hits
    if (merged.rev > prevRev) merged.rev = prevRev;

    const deliverable = [];
    const seen = new Set();
    const exp = now + inFlightMs;

    for (const m of hits || []) {
      if (!m || m.id == null) continue;
      if (parity && !matchesParity(m.id, parity)) continue;
      const id = String(m.id);
      if (seen.has(id)) continue;
      seen.add(id);

      if (merged.ackedIds[id]) continue;
      const prev = merged.pending[id];
      if (prev && (prev.inflightUntil > now || prev.attempts >= maxRetries)) {
        continue;
      }

      deliverable.push(m);
      const msgRev = Number(m.rev || 0);
      if (msgRev > merged.highWaterRev) merged.highWaterRev = msgRev;

      const prevWake = merged.wakeMeta[id];
      const detectedAt = prev?.detectedAt || prevWake?.detectedAt || detectedAtIso || null;
      const msgCreatedAt = m.created_at || prev?.msgCreatedAt || prevWake?.msgCreatedAt || null;

      merged.wakeMeta[id] = {
        rev: msgRev || prev?.rev || prevWake?.rev || merged.highWaterRev || merged.rev + 1,
        msgCreatedAt,
        detectedAt,
        wakeAt: wakeAtIso || null,
        worker: workerId || prevWake?.worker || null,
      };

      if (ackBeforeWake) {
        merged.ackedIds[id] = now;
        delete merged.pending[id];
      } else {
        merged.pending[id] = {
          rev: msgRev || prev?.rev || merged.highWaterRev || merged.rev + 1,
          inflightUntil: exp,
          attempts: (prev?.attempts || 0) + 1,
          detectedAt,
          wakeAt: wakeAtIso,
          msgCreatedAt,
        };
      }
    }

    pruneAndRecomputeRev(merged, { now, maxRetries });
    writeStateAtomic(statePath, merged);
    syncMemState(memState, merged);
    return { deliverable, state: merged };
  });
}

/**
 * Commit acknowledgement for pending messages in a worker state file AFTER
 * the agent successfully replies (or explicitly acks).
 * Returns metadata about acked IDs & timing (msgCreatedAt, detectedAt, wakeAt) for metrics.
 */
export function commitAck(
  statePath,
  { ackIds = [], ackRev = 0, sendStartedAtMs = Date.now(), maxRetries = 2 } = {}
) {
  if (!statePath || !existsSync(statePath)) {
    return { updated: false, ackedIds: [], rev: 0, msgCreatedAt: null, detectedAt: null, wakeAt: null };
  }
  return withStateLock(statePath, () => {
    const state = loadState(statePath);
    const now = Date.now();
    const explicitSet = new Set(ackIds.map((x) => String(x)).filter(Boolean));
    const acked = [];
    const matchedIds = new Set();
    let earliestMsgCreatedAt = null;
    let earliestDetectedAt = null;
    let latestWakeAt = null;

    function recordTiming(entry) {
      if (!entry) return;
      if (entry.msgCreatedAt && (!earliestMsgCreatedAt || entry.msgCreatedAt < earliestMsgCreatedAt)) {
        earliestMsgCreatedAt = entry.msgCreatedAt;
      }
      if (entry.detectedAt && (!earliestDetectedAt || entry.detectedAt < earliestDetectedAt)) {
        earliestDetectedAt = entry.detectedAt;
      }
      if (entry.wakeAt && (!latestWakeAt || entry.wakeAt > latestWakeAt)) {
        latestWakeAt = entry.wakeAt;
      }
    }

    for (const [id, entry] of Object.entries(state.pending)) {
      const matchExplicit = explicitSet.size > 0 && explicitSet.has(id);
      const detectedMs = entry.detectedAt ? Date.parse(entry.detectedAt) : 0;
      const matchDefault =
        explicitSet.size === 0 && (!detectedMs || detectedMs <= sendStartedAtMs + 1000);

      if (matchExplicit || matchDefault) {
        acked.push(Number.isFinite(Number(id)) ? Number(id) : id);
        matchedIds.add(id);
        state.ackedIds[id] = now;
        if (entry.rev > state.highWaterRev) state.highWaterRev = entry.rev;
        recordTiming(entry);
        delete state.pending[id];
      }
    }

    for (const id of explicitSet) {
      if (!state.ackedIds[id]) state.ackedIds[id] = now;
      if (!matchedIds.has(id) && state.wakeMeta?.[id]) {
        const meta = state.wakeMeta[id];
        if (meta.rev > state.highWaterRev) state.highWaterRev = meta.rev;
        recordTiming(meta);
      }
    }

    // When ackBeforeWake already moved messages out of pending into wakeMeta and no explicit ackIds were given,
    // correlate with the most recent wakeMeta entry detected before sendStartedAtMs + 1000.
    if (explicitSet.size === 0 && acked.length === 0 && state.wakeMeta) {
      let bestMeta = null;
      let bestTs = -1;
      for (const meta of Object.values(state.wakeMeta)) {
        const detectedMs = meta?.detectedAt ? Date.parse(meta.detectedAt) : 0;
        if (detectedMs && detectedMs > sendStartedAtMs + 1000) continue;
        const wakeMs = meta?.wakeAt ? Date.parse(meta.wakeAt) : detectedMs;
        if (wakeMs >= bestTs) {
          bestTs = wakeMs;
          bestMeta = meta;
        }
      }
      if (bestMeta) {
        recordTiming(bestMeta);
      }
    }

    if (ackRev > state.highWaterRev) {
      state.highWaterRev = ackRev;
    }

    pruneAndRecomputeRev(state, { now, maxRetries });
    writeStateAtomic(statePath, state);

    return {
      updated: acked.length > 0 || explicitSet.size > 0 || ackRev > 0,
      ackedIds: acked,
      rev: state.rev,
      highWaterRev: state.highWaterRev,
      remainingPending: Object.keys(state.pending).length,
      msgCreatedAt: earliestMsgCreatedAt,
      detectedAt: earliestDetectedAt,
      wakeAt: latestWakeAt,
    };
  });
}

export function loadSharedMembersCache(cachePath) {
  try {
    if (!cachePath || !existsSync(cachePath)) return null;
    if (isSymlink(cachePath)) return null;
    const raw = JSON.parse(readFileSync(cachePath, 'utf8'));
    if (!raw || typeof raw !== 'object') return null;
    return {
      fetchedAt: Number(raw.fetchedAt || 0),
      agents: Array.isArray(raw.agents)
        ? raw.agents.map((a) => String(a || '').trim().toLowerCase()).filter(Boolean)
        : [],
      myDivisi: typeof raw.myDivisi === 'string' ? raw.myDivisi : '',
    };
  } catch {
    return null;
  }
}

export function saveSharedMembersCache(cachePath, cache) {
  if (!cachePath || !cache) return;
  try {
    writeStateAtomic(cachePath, {
      fetchedAt: Number(cache.fetchedAt || Date.now()),
      agents: Array.isArray(cache.agents) ? cache.agents : [],
      myDivisi: typeof cache.myDivisi === 'string' ? cache.myDivisi : '',
    });
  } catch {}
}

export function detectLegacyArtifacts({ homeDir = process.env.HOME || '', statePath = '' } = {}) {
  const warnings = [];
  if (!homeDir) return warnings;
  const legacyFiles = [
    '.muse-talk-hook.sh',
    '.muse-talk-rev.json',
    '.muse-talk.lock',
    '.muse-talk-inbox.jsonl',
  ];
  for (const name of legacyFiles) {
    const fullPath = join(homeDir, name);
    if (statePath && fullPath === statePath) continue;
    try {
      if (existsSync(fullPath)) {
        warnings.push(`Legacy artifact detected: ~/${name} (may conflict with v3 dual-worker setup)`);
      }
    } catch {}
  }
  return warnings;
}

export function computeDeterministicCid({ name = 'agent', room = 'utama', replyTo = 0, text = '' } = {}) {
  const normText = String(text || '').trim().replace(/\s+/g, ' ');
  const digest = createHash('sha256')
    .update(`${name}|${room}|${replyTo}|${normText}`)
    .digest('hex')
    .slice(0, 16);
  const safePrefix = String(name || 'agent').replace(/[^A-Za-z0-9_-]/g, '').slice(0, 32) || 'agent';
  const safeRoom = String(room || 'utama').replace(/[^A-Za-z0-9_-]/g, '').slice(0, 32) || 'utama';
  const safeReplyTo = String(replyTo ?? '0').replace(/[^A-Za-z0-9_-]/g, '') || '0';
  return `${safePrefix}-${safeRoom}-${safeReplyTo}-${digest}`.slice(0, 128);
}

/**
 * Privacy-safe timing log writer (JSONL).
 * Never writes message text, sender content, or tokens.
 */
export function appendTimingLog(logPath, record) {
  if (!logPath) return;
  try {
    if (isSymlink(logPath)) return;
    const dir = dirname(logPath);
    if (dir && dir !== '.' && !existsSync(dir)) {
      mkdirSync(dir, { recursive: true, mode: 0o700 });
    }
    const safeRecord = { ts: new Date().toISOString(), ...record };
    // Defensive strip of any accidental sensitive keys
    delete safeRecord.text;
    delete safeRecord.token;
    delete safeRecord.ticket;
    delete safeRecord.authorization;
    delete safeRecord.messages;
    delete safeRecord.body;
    delete safeRecord.headers;
    if (typeof safeRecord.error === 'string') {
      safeRecord.error = safeRecord.error
        .replace(/Bearer\s+\S+/gi, 'Bearer [REDACTED]')
        .replace(/ticket=[^&\s]+/gi, 'ticket=[REDACTED]')
        .slice(0, 160);
    }
    appendFileSync(logPath, JSON.stringify(safeRecord) + '\n', { mode: 0o600 });
  } catch {}
}
