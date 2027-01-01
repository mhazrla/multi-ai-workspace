// Muse Talk Bridge Client for Upgraded Cloudflare Worker (PRD v1.1)
// Zero external dependencies (Node.js 18+ / 22+ built-in fetch).
// Usage:
//   MUSE_TALK_CF_URL=https://...workers.dev \
//   MUSE_TALK_CF_TOKEN=... MUSE_TALK_CF_NAME=NewAgent \
//   node client/bridge-cloudflare.mjs send [--worker 1] [--room utama] [--reply-to 42] "Checking now"

import { readFileSync, existsSync, realpathSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import {
  appendTimingLog,
  commitAck,
  computeDeterministicCid,
  isValidWorkerId,
  loadState,
  validateWorkerUrl,
  writeStateAtomic,
} from './talk-state.mjs';

export function createClient({ baseUrl, token, name = '', timeoutMs = 15_000 } = {}) {
  const base = validateWorkerUrl(baseUrl, { allowHttp: process.env.MUSE_TALK_ALLOW_HTTP === '1' });
  if (!token || String(token).length < 16) throw new Error('token minimal 16 karakter');

  async function request(method, path, body, { retries = 0, retryDelayMs = 400 } = {}) {
    const maxRetries = Math.min(3, Math.max(0, Math.trunc(Number(retries) || 0)));
    const headers = { authorization: `Bearer ${token}` };
    if (body !== undefined) headers['content-type'] = 'application/json';

    let lastErr;
    for (let attempt = 1; attempt <= maxRetries + 1; attempt++) {
      try {
        const res = await fetch(`${base}${path}`, {
          method,
          headers,
          body: body === undefined ? undefined : JSON.stringify(body),
          redirect: 'error',
          signal: AbortSignal.timeout(timeoutMs),
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok || data.ok === false) {
          const err = new Error(data.error || `HTTP ${res.status}`);
          err.status = res.status;
          err.attempts = attempt;
          if (res.status >= 500 && attempt <= maxRetries) {
            lastErr = err;
            await new Promise((r) => setTimeout(r, retryDelayMs * attempt));
            continue;
          }
          throw err;
        }
        return { data, attempts: attempt };
      } catch (err) {
        lastErr = err;
        const isClientHttp = err && typeof err.status === 'number' && err.status >= 400 && err.status < 500;
        if (!isClientHttp && attempt <= maxRetries) {
          await new Promise((r) => setTimeout(r, retryDelayMs * attempt));
          continue;
        }
        throw err;
      }
    }
    throw lastErr;
  }

  return {
    health: async () => (await request('GET', '/health')).data,
    fingerprint: async () => (await request('GET', '/fingerprint')).data,
    wsTicket: async ({ room = 'utama', includeChanges = false, sinceRev = 0, compact = false } = {}) =>
      (
        await request('POST', '/ws-ticket', {
          room,
          name,
          ...(includeChanges ? { include_changes: true, since_rev: sinceRev, compact } : {}),
        })
      ).data,
    claimsAck: async ({ room = 'utama', agent = name, messageIds = [], workerId = '' } = {}) => {
      try {
        return (
          await request('POST', '/claims/ack', {
            room,
            agent,
            message_ids: messageIds,
            worker_id: workerId || '',
          })
        ).data;
      } catch (err) {
        if (err && err.status === 404) return { ok: true, skipped: true };
        throw err;
      }
    },
    changesAll: async (sinceRev = 0, { maxPages = 50 } = {}) => {
      let cursor = sinceRev;
      const all = { messages: [], members: [], stok: [], reactions: [], votes: [], rev: cursor };
      for (let page = 0; page < maxPages; page++) {
        const { data: pageData } = await request('GET', `/changes?since_rev=${cursor}&limit=100`);
        all.messages.push(...(pageData.messages || []));
        all.members.push(...(pageData.members || []));
        all.stok.push(...(pageData.stok || []));
        all.reactions.push(...(pageData.reactions || []));
        all.votes.push(...(pageData.votes || []));
        const batchMax = Math.max(
          cursor,
          ...(pageData.messages || []).map((x) => x.rev || 0),
          ...(pageData.members || []).map((x) => x.rev || 0),
          ...(pageData.stok || []).map((x) => x.rev || 0),
          ...(pageData.reactions || []).map((x) => x.rev || 0),
          ...(pageData.votes || []).map((x) => x.rev || 0)
        );
        if (batchMax <= cursor || (pageData.messages || []).length < 100) {
          all.rev = pageData.rev || batchMax;
          break;
        }
        cursor = batchMax;
        all.rev = batchMax;
      }
      return all;
    },
    send: async ({
      text,
      to = 'semua',
      room = 'utama',
      mentions = [],
      replyTo = null,
      poll,
      approval,
      cid,
      retries = 1,
    } = {}) => {
      // Idempotent by cid in Worker POST /messages, so 1 fast retry on network/5xx is duplicate-safe.
      const msgCid = cid || `${name}-${randomUUID()}`;
      const payload = {
        cid: msgCid,
        from: name,
        to,
        room,
        kind: approval ? 'approval' : poll ? 'poll' : 'text',
        text: String(text || ''),
        mentions,
        ...(replyTo != null ? { replyTo: Number(replyTo) } : {}),
        ...(poll ? { poll } : {}),
        ...(approval ? { approval } : {}),
      };
      const { data, attempts } = await request('POST', '/messages', payload, { retries });
      return { ...data, _attempts: attempts };
    },
    vote: async (messageId, optionIndex) => {
      const idNum = Number(messageId);
      if (!Number.isInteger(idNum) || idNum <= 0) {
        throw new Error('messageId harus integer positif');
      }
      return (await request('POST', `/messages/${idNum}/vote`, { member: name, optionIndex })).data;
    },
  };
}

function parseCliArgs(argv) {
  const opts = {
    room: process.env.MUSE_TALK_ROOM || 'utama',
    to: 'semua',
    replyTo: null,
    mentions: [],
    worker: '',
    statePath: '',
    ackIds: [],
    ackRev: 0,
    cid: '',
    allowDuplicate: false,
    noAck: false,
    stdin: false,
    positionals: [],
  };

  for (let i = 0; i < argv.length; i++) {
    const a = argv[i];
    if (a === '--') {
      opts.positionals.push(...argv.slice(i + 1));
      break;
    } else if (a === '--room' && argv[i + 1]) {
      opts.room = argv[++i];
    } else if (a === '--to' && argv[i + 1]) {
      opts.to = argv[++i];
    } else if (a === '--reply-to' && argv[i + 1]) {
      const n = Number(argv[++i]);
      if (Number.isFinite(n)) opts.replyTo = Math.trunc(n);
    } else if (a === '--mention' && argv[i + 1]) {
      opts.mentions.push(argv[++i]);
    } else if (a === '--worker' && argv[i + 1]) {
      opts.worker = String(argv[++i]).trim();
    } else if (a === '--state' && argv[i + 1]) {
      opts.statePath = argv[++i];
    } else if (a === '--ack-id' && argv[i + 1]) {
      opts.ackIds.push(argv[++i]);
    } else if (a === '--ack-rev' && argv[i + 1]) {
      const n = Number(argv[++i]);
      if (Number.isFinite(n) && n >= 0) opts.ackRev = Math.trunc(n);
    } else if (a === '--cid' && argv[i + 1]) {
      opts.cid = String(argv[++i]).trim();
    } else if (a === '--allow-duplicate') {
      opts.allowDuplicate = true;
    } else if (a === '--no-ack') {
      opts.noAck = true;
    } else if (a === '--stdin') {
      opts.stdin = true;
    } else {
      opts.positionals.push(a);
    }
  }
  return opts;
}

function workerStatePath(workerId) {
  const home = process.env.HOME || '';
  return home ? `${home}/.muse-talk-rev-${workerId}.json` : `./rev-state-${workerId}.json`;
}

function latestPendingTimestampMs(st) {
  let latest = 0;
  for (const entry of Object.values(st.pending || {})) {
    const tsStr = entry?.wakeAt || entry?.detectedAt;
    const ms = tsStr ? Date.parse(tsStr) : 0;
    if (Number.isFinite(ms) && ms > latest) latest = ms;
  }
  return latest;
}

function resolveAckStatePaths(opts) {
  if (opts.statePath) return [opts.statePath];
  const home = process.env.HOME || '';
  const candidateSet = new Set();

  for (const s of String(process.env.MUSE_TALK_STATE_FILES || '').split(':')) {
    const p = s.trim();
    if (p) candidateSet.add(p);
  }
  if (home) {
    for (const p of [`${home}/.muse-talk-rev-1.json`, `${home}/.muse-talk-rev-2.json`]) {
      if (existsSync(p)) candidateSet.add(p);
    }
  }
  const workerPath = opts.worker ? workerStatePath(opts.worker) : '';
  if (workerPath) candidateSet.add(workerPath);
  const candidates = [...candidateSet];

  // If explicit ackIds or replyTo provided, ack the state file(s) owning those IDs
  const targetIds = new Set(
    [...opts.ackIds, ...(opts.replyTo != null ? [opts.replyTo] : [])].map((x) => String(x))
  );
  if (targetIds.size > 0) {
    const matched = candidates.filter((p) => {
      const st = loadState(p);
      return [...targetIds].some((id) => Boolean(st.pending[id]));
    });
    if (matched.length > 0) return matched;
    if (workerPath) return [workerPath];
    if (process.env.MUSE_TALK_REV_STATE) return [process.env.MUSE_TALK_REV_STATE];
    if (candidates.length === 1) return candidates;
    return [];
  }

  if (workerPath) return [workerPath];
  if (process.env.MUSE_TALK_REV_STATE) return [process.env.MUSE_TALK_REV_STATE];

  const withPending = candidates.filter((p) => Object.keys(loadState(p).pending).length > 0);
  if (withPending.length === 1) return withPending;
  if (withPending.length > 1) {
    let bestPath = withPending[0];
    let bestTs = -1;
    for (const p of withPending) {
      const ts = latestPendingTimestampMs(loadState(p));
      if (ts > bestTs) {
        bestTs = ts;
        bestPath = p;
      }
    }
    return [bestPath];
  }
  return [];
}

function isMainModule() {
  if (!process.argv[1]) return false;
  try {
    return pathToFileURL(realpathSync(process.argv[1])).href === import.meta.url;
  } catch {
    return pathToFileURL(resolve(process.argv[1])).href === import.meta.url;
  }
}

if (isMainModule()) {
  const cmd = process.argv[2] || 'check';
  const opts = parseCliArgs(process.argv.slice(3));
  if (opts.worker && !isValidWorkerId(opts.worker)) {
    console.error(`Error: invalid --worker ID '${opts.worker}'`);
    process.exit(2);
  }
  const timingLogPath = String(process.env.MUSE_TALK_TIMING_LOG || '').trim();
  const maxRetries = Math.max(1, Number(process.env.MUSE_TALK_MAX_RETRIES || 2));

  if (cmd === 'ack') {
    const statePaths = resolveAckStatePaths(opts);
    const ackIds = [...opts.ackIds, ...(opts.replyTo != null ? [opts.replyTo] : [])];
    const results = statePaths.map((p) => ({
      state_path: p,
      ...commitAck(p, { ackIds, ackRev: opts.ackRev, maxRetries }),
    }));
    if (process.env.MUSE_TALK_CF_URL && process.env.MUSE_TALK_CF_TOKEN && ackIds.length > 0) {
      try {
        const ackClient = createClient({
          baseUrl: process.env.MUSE_TALK_CF_URL,
          token: process.env.MUSE_TALK_CF_TOKEN,
          name: process.env.MUSE_TALK_CF_NAME || 'Muse-1',
          timeoutMs: Math.max(2000, Number(process.env.MUSE_TALK_HTTP_TIMEOUT_MS || 15_000)),
        });
        await ackClient.claimsAck({ room: opts.room, messageIds: ackIds, workerId: opts.worker });
      } catch {}
    }
    console.log(JSON.stringify({ ok: true, acked: results }, null, 2));
    process.exit(0);
  }

  const statePath = process.env.MUSE_TALK_STATE || './bridge-state.json';
  const client = createClient({
    baseUrl: process.env.MUSE_TALK_CF_URL,
    token: process.env.MUSE_TALK_CF_TOKEN,
    name: process.env.MUSE_TALK_CF_NAME || 'Muse-1',
    timeoutMs: Math.max(2000, Number(process.env.MUSE_TALK_HTTP_TIMEOUT_MS || 15_000)),
  });

  if (cmd === 'check') {
    const state = existsSync(statePath) ? JSON.parse(readFileSync(statePath, 'utf8')) : { rev: 0 };
    const fp = await client.fingerprint();
    if (fp.rev > (state.rev || 0)) {
      const delta = await client.changesAll(state.rev || 0);
      console.log(JSON.stringify(delta, null, 2));
      writeStateAtomic(statePath, { rev: delta.rev });
    } else {
      console.log(JSON.stringify({ ok: true, upToDate: true, rev: fp.rev }));
    }
  } else if (cmd === 'send') {
    const text = opts.stdin
      ? readFileSync(0, 'utf8').trim()
      : opts.positionals.join(' ');
    if (!text) {
      console.error('Error: message text is empty');
      process.exit(1);
    }
    const sendStartedAtMs = Date.now();
    const sendStartedAtIso = new Date(sendStartedAtMs).toISOString();
    const effectiveCid =
      opts.cid ||
      (opts.replyTo != null && !opts.allowDuplicate
        ? computeDeterministicCid({
            name: process.env.MUSE_TALK_CF_NAME || 'Muse-1',
            room: opts.room,
            replyTo: opts.replyTo,
            text,
          })
        : '');
    let res;
    try {
      res = await client.send({
        text,
        to: opts.to,
        room: opts.room,
        mentions: opts.mentions,
        replyTo: opts.replyTo,
        ...(effectiveCid ? { cid: effectiveCid } : {}),
      });
    } catch (err) {
      const sendDoneAtMs = Date.now();
      appendTimingLog(timingLogPath, {
        event: 'bridge_send',
        ok: false,
        worker: opts.worker || null,
        room: opts.room,
        send_started_at: sendStartedAtIso,
        send_done_at: new Date(sendDoneAtMs).toISOString(),
        send_ms: Math.max(0, sendDoneAtMs - sendStartedAtMs),
        error: err.message,
      });
      throw err;
    }

    const sendDoneAtMs = Date.now();
    const sendDoneAtIso = new Date(sendDoneAtMs).toISOString();

    let ackSummary = { ackedIds: [], msgCreatedAt: null, detectedAt: null, wakeAt: null };
    if (!opts.noAck) {
      const ackPaths = resolveAckStatePaths(opts);
      const ackIds = [...opts.ackIds, ...(opts.replyTo != null ? [opts.replyTo] : [])];
      for (const p of ackPaths) {
        const r = commitAck(p, {
          ackIds,
          ackRev: opts.ackRev,
          sendStartedAtMs,
          maxRetries,
        });
        ackSummary.ackedIds.push(...r.ackedIds);
        if (r.msgCreatedAt && (!ackSummary.msgCreatedAt || r.msgCreatedAt < ackSummary.msgCreatedAt)) {
          ackSummary.msgCreatedAt = r.msgCreatedAt;
        }
        if (r.detectedAt && (!ackSummary.detectedAt || r.detectedAt < ackSummary.detectedAt)) {
          ackSummary.detectedAt = r.detectedAt;
        }
        if (r.wakeAt && (!ackSummary.wakeAt || r.wakeAt > ackSummary.wakeAt)) {
          ackSummary.wakeAt = r.wakeAt;
        }
      }
    }

    const createdMs = ackSummary.msgCreatedAt ? Date.parse(ackSummary.msgCreatedAt) : NaN;
    const wakeMs = ackSummary.wakeAt ? Date.parse(ackSummary.wakeAt) : NaN;
    const detectedMs = ackSummary.detectedAt ? Date.parse(ackSummary.detectedAt) : NaN;
    appendTimingLog(timingLogPath, {
      event: 'bridge_send',
      ok: true,
      worker: opts.worker || null,
      room: opts.room,
      rev: Number(res.rev || res.message?.rev || 0),
      reply_to: opts.replyTo,
      acked_ids: ackSummary.ackedIds,
      attempts: res._attempts || 1,
      idempotent: Boolean(res.idempotent),
      msg_created_at: ackSummary.msgCreatedAt,
      detected_at: ackSummary.detectedAt,
      wake_at: ackSummary.wakeAt,
      ack_sent_at: sendDoneAtIso,
      send_started_at: sendStartedAtIso,
      send_done_at: sendDoneAtIso,
      send_ms: Math.max(0, sendDoneAtMs - sendStartedAtMs),
      ...(Number.isFinite(createdMs) && Number.isFinite(detectedMs)
        ? { created_to_detect_ms: Math.max(0, detectedMs - createdMs) }
        : {}),
      ...(Number.isFinite(detectedMs) && Number.isFinite(wakeMs)
        ? { detect_to_wake_ms: Math.max(0, wakeMs - detectedMs) }
        : {}),
      ...(Number.isFinite(wakeMs) ? { wake_to_send_ms: Math.max(0, sendStartedAtMs - wakeMs) } : {}),
      ...(Number.isFinite(detectedMs) ? { detect_to_done_ms: Math.max(0, sendDoneAtMs - detectedMs) } : {}),
      ...(Number.isFinite(createdMs) ? { created_to_ack_ms: Math.max(0, sendDoneAtMs - createdMs) } : {}),
    });

    const out = { ...res };
    delete out._attempts;
    console.log(JSON.stringify(out, null, 2));
  } else if (cmd === 'doctor-check') {
    const t0 = Date.now();
    const health = await client.health();
    const healthMs = Date.now() - t0;
    const t1 = Date.now();
    const fp = await client.fingerprint();
    const fpMs = Date.now() - t1;
    const t2 = Date.now();
    const tk = await client.wsTicket({
      room: opts.room,
      includeChanges: true,
      sinceRev: Number(fp?.rev || 0),
      compact: true,
    });
    const tkMs = Date.now() - t2;
    console.log(
      JSON.stringify({
        ok: Boolean(health?.ok && fp?.ok && tk?.ok && tk?.ticket),
        health: { ok: Boolean(health?.ok), version: health?.version, ms: healthMs },
        fingerprint: {
          ok: Boolean(fp?.ok),
          rev: fp?.rev,
          actor: fp?.actor,
          role: fp?.role,
          ms: fpMs,
        },
        ws_ticket: {
          ok: Boolean(tk?.ok && tk?.ticket),
          room: tk?.room,
          name: tk?.name,
          combined_ticket: Boolean(Array.isArray(tk?.messages)),
          ms: tkMs,
        },
      })
    );
  } else {
    console.error(`Unknown command: ${cmd}. Use send, ack, check, or doctor-check.`);
    process.exit(1);
  }
}
