// Muse Talk — Upgraded Cloudflare Worker + D1 (PRD v1.1)
//
// Improvements over musetalk-complete prototype:
// 1. Monotonic `rev` + `GET /changes?since_rev=` delta sync (covers edits, pins, recalls, reactions, votes, approvals).
// 2. Per-member tokens (`MEMBER_TOKENS` JSON secret or `tokens` table) with roles: admin | member | agent.
//    ROOM_TOKEN remains supported as legacy admin token.
// 3. `/import` and `/export` + approval resolution restricted to `admin`.
// 4. `POST /messages/:id/vote` backed by `votes` table (no race-condition overwrite).
// 5. Request body size limit (500 KB max) returning HTTP 413.
// 6. Auto-updates `last_seen` when an authenticated member/agent polls `/fingerprint` or `/changes`.
// 7. `GET /ip` returns `cf-connecting-ip` for Fase 2 IP Check.

const MAX_BODY_BYTES = 512 * 1024; // 500 KiB limit

let cachedFcmAccessToken = { token: '', expiresAt: 0 };
let cachedMemberTokensRaw = '';
let cachedMemberTokensEntries = [];
const tokenAuthCache = new Map(); // token_hash -> { name, role, expiresAt }
const TOKEN_CACHE_TTL_MS = 60_000;
const TOKEN_CACHE_MAX = 500;
const lastSeenThrottle = new Map(); // actor.name -> last update timestamp ms
const LAST_SEEN_THROTTLE_MS = 30_000;

function base64UrlEncode(input) {
  const bytes = typeof input === 'string' ? new TextEncoder().encode(input) : new Uint8Array(input);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

async function importPkcs8PrivateKey(pem) {
  const clean = String(pem || '')
    .replace(/-----BEGIN PRIVATE KEY-----/g, '')
    .replace(/-----END PRIVATE KEY-----/g, '')
    .replace(/\s+/g, '');
  const bin = atob(clean);
  const bytes = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
  return crypto.subtle.importKey(
    'pkcs8',
    bytes.buffer,
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' },
    false,
    ['sign']
  );
}

async function getFcmAccessToken(sa) {
  const nowSec = Math.floor(Date.now() / 1000);
  if (cachedFcmAccessToken.token && cachedFcmAccessToken.expiresAt > nowSec + 60) {
    return cachedFcmAccessToken.token;
  }
  const header = base64UrlEncode(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const claim = base64UrlEncode(JSON.stringify({
    iss: sa.client_email,
    scope: 'https://www.googleapis.com/auth/firebase.messaging',
    aud: 'https://oauth2.googleapis.com/token',
    iat: nowSec,
    exp: nowSec + 3600,
  }));
  const signingInput = `${header}.${claim}`;
  const key = await importPkcs8PrivateKey(sa.private_key);
  const sig = await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(signingInput));
  const jwt = `${signingInput}.${base64UrlEncode(sig)}`;

  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'content-type': 'application/x-www-form-urlencoded' },
    body: `grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer&assertion=${encodeURIComponent(jwt)}`,
  });
  if (!res.ok) return '';
  const data = await res.json();
  if (!data.access_token) return '';
  cachedFcmAccessToken = {
    token: data.access_token,
    expiresAt: nowSec + Number(data.expires_in || 3500),
  };
  return cachedFcmAccessToken.token;
}

async function sendFcmPushForMessage(env, sender, room, text) {
  if (!env.FCM_SERVICE_ACCOUNT_JSON) return;
  let sa;
  try {
    sa = JSON.parse(env.FCM_SERVICE_ACCOUNT_JSON);
  } catch {
    return;
  }
  if (!sa?.project_id || !sa?.client_email || !sa?.private_key) return;

  const accessToken = await getFcmAccessToken(sa);
  if (!accessToken) return;

  const rows = await env.DB.prepare(
    'SELECT token FROM fcm_devices WHERE LOWER(member_name) != LOWER(?) LIMIT 50'
  )
    .bind(sender)
    .all();
  const tokens = (rows.results || []).map((r) => r.token).filter(Boolean);
  if (!tokens.length) return;

  const fcmEndpoint = `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`;
  const preview = String(text || '').slice(0, 180) || 'Pesan baru di Slotra Talk';

  await Promise.allSettled(
    tokens.map(async (deviceToken) => {
      const resp = await fetch(fcmEndpoint, {
        method: 'POST',
        headers: {
          authorization: `Bearer ${accessToken}`,
          'content-type': 'application/json',
        },
        body: JSON.stringify({
          message: {
            token: deviceToken,
            data: {
              sender: String(sender),
              room: String(room || 'utama'),
              text: preview,
            },
            android: {
              priority: 'HIGH',
            },
          },
        }),
      });
      if (resp.status === 404 || resp.status === 400) {
        const errBody = await resp.text().catch(() => '');
        if (resp.status === 404 || errBody.includes('UNREGISTERED')) {
          await env.DB.prepare('DELETE FROM fcm_devices WHERE token = ?').bind(deviceToken).run();
        }
      }
    })
  );
}

function json(data, status = 200, env = null) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'content-type': 'application/json; charset=utf-8',
      'access-control-allow-origin': env?.CORS_ORIGIN || '*',
      'access-control-allow-headers': 'authorization, content-type, x-room-token',
      'access-control-allow-methods': 'GET, POST, PUT, PATCH, DELETE, OPTIONS',
    },
  });
}

function isValidRoomId(room) {
  return /^[A-Za-z0-9_-]{1,32}$/.test(String(room || ''));
}

function parseBoundedInt(raw, fallback, min, max) {
  if (raw == null || String(raw).trim() === '') return fallback;
  const n = Number(raw);
  if (!Number.isFinite(n)) return fallback;
  return Math.min(max, Math.max(min, Math.trunc(n)));
}

function safeDecodeURIComponent(raw) {
  try {
    return decodeURIComponent(raw);
  } catch {
    return null;
  }
}

function nowIso() {
  return new Date().toISOString();
}

function safeEqual(a, b) {
  const enc = new TextEncoder();
  const ba = enc.encode(String(a));
  const bb = enc.encode(String(b));
  let diff = ba.length ^ bb.length;
  const len = Math.max(ba.length, bb.length);
  for (let i = 0; i < len; i++) {
    diff |= (ba[i] || 0) ^ (bb[i] || 0);
  }
  return diff === 0;
}

function requestToken(request) {
  const auth = request.headers.get('authorization') || '';
  if (auth.toLowerCase().startsWith('bearer ')) return auth.slice(7).trim();
  return (request.headers.get('x-room-token') || '').trim();
}

async function sha256Hex(text) {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text));
  return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, '0')).join('');
}

async function readBoundedJson(request) {
  const lenHeader = Number(request.headers.get('content-length') || 0);
  if (Number.isFinite(lenHeader) && lenHeader > MAX_BODY_BYTES) {
    return { tooLarge: true, body: {} };
  }
  let text = '';
  if (request.body && typeof request.body.getReader === 'function') {
    const reader = request.body.getReader();
    const chunks = [];
    let total = 0;
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) {
          total += value.byteLength;
          if (total > MAX_BODY_BYTES) {
            try { await reader.cancel(); } catch {}
            return { tooLarge: true, body: {} };
          }
          chunks.push(value);
        }
      }
    } finally {
      try { reader.releaseLock(); } catch {}
    }
    const merged = new Uint8Array(total);
    let offset = 0;
    for (const c of chunks) {
      merged.set(c, offset);
      offset += c.byteLength;
    }
    text = new TextDecoder().decode(merged);
  } else {
    text = await request.text();
    if (new TextEncoder().encode(text).length > MAX_BODY_BYTES) {
      return { tooLarge: true, body: {} };
    }
  }
  if (!text.trim()) return { tooLarge: false, body: {} };
  try {
    const parsed = JSON.parse(text);
    return { tooLarge: false, body: parsed && typeof parsed === 'object' ? parsed : {} };
  } catch {
    return { tooLarge: false, body: {} };
  }
}

function getMemberTokenEntries(raw) {
  if (!raw) return [];
  if (raw !== cachedMemberTokensRaw) {
    try {
      const map = JSON.parse(raw);
      cachedMemberTokensEntries = map && typeof map === 'object' ? Object.entries(map) : [];
    } catch {
      cachedMemberTokensEntries = [];
    }
    cachedMemberTokensRaw = raw;
  }
  return cachedMemberTokensEntries;
}

async function authenticate(request, env) {
  const token = requestToken(request);
  if (!token || token.length < 16) return null;

  // 1. Check MEMBER_TOKENS secret JSON: {"<token>": {"name": "Muse-1", "role": "agent"}}
  if (env.MEMBER_TOKENS) {
    for (const [k, info] of getMemberTokenEntries(env.MEMBER_TOKENS)) {
      if (safeEqual(token, k)) {
        return {
          name: String(info.name || 'Member'),
          role: String(info.role || 'member'),
        };
      }
    }
  }

  // 2. Check legacy ROOM_TOKEN in-memory before hitting D1
  if (env.ROOM_TOKEN && env.ROOM_TOKEN.length >= 16 && safeEqual(token, env.ROOM_TOKEN)) {
    return { name: 'Admin', role: 'admin', isLegacyRoomToken: true };
  }

  // 3. Check D1 `tokens` table by SHA-256 hash (with 60s isolate cache)
  const hash = await sha256Hex(token);
  const now = Date.now();
  const cached = tokenAuthCache.get(hash);
  if (cached) {
    if (cached.expiresAt > now) {
      return { name: cached.name, role: cached.role };
    }
    tokenAuthCache.delete(hash);
  }

  const row = await env.DB.prepare('SELECT member_name, role FROM tokens WHERE token_hash = ?')
    .bind(hash)
    .first();
  if (row) {
    const actor = { name: row.member_name, role: row.role || 'member' };
    if (tokenAuthCache.size >= TOKEN_CACHE_MAX) {
      const oldestKey = tokenAuthCache.keys().next().value;
      if (oldestKey !== undefined) tokenAuthCache.delete(oldestKey);
    }
    tokenAuthCache.set(hash, { ...actor, expiresAt: now + TOKEN_CACHE_TTL_MS });
    return actor;
  }

  return null;
}

async function nextRev(env) {
  const row = await env.DB.prepare(
    "INSERT INTO meta (key, value) VALUES ('rev_seq', '1') ON CONFLICT(key) DO UPDATE SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT) RETURNING value"
  ).first();
  if (row && row.value != null) return Number(row.value);
  await env.DB.prepare(
    "INSERT INTO meta (key, value) VALUES ('rev_seq', '1') ON CONFLICT(key) DO UPDATE SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT)"
  ).run();
  const fallback = await env.DB.prepare("SELECT value FROM meta WHERE key = 'rev_seq'").first();
  return Number(fallback?.value || 1);
}

async function touchLastSeen(env, actor) {
  if (!actor || actor.isLegacyRoomToken || !actor.name) return;
  const nowMs = Date.now();
  const prev = lastSeenThrottle.get(actor.name) || 0;
  if (nowMs - prev < LAST_SEEN_THROTTLE_MS) return;
  if (lastSeenThrottle.size >= 500 && !lastSeenThrottle.has(actor.name)) {
    const oldest = lastSeenThrottle.keys().next().value;
    if (oldest !== undefined) lastSeenThrottle.delete(oldest);
  }
  lastSeenThrottle.set(actor.name, nowMs);
  const now = nowIso();
  await env.DB.prepare(
    'UPDATE members SET last_seen = ?, updated_at = ? WHERE name = ?'
  )
    .bind(now, now, actor.name)
    .run();
}

function scheduleTouchLastSeen(env, ctx, actor) {
  const p = touchLastSeen(env, actor).catch(() => {});
  if (ctx && typeof ctx.waitUntil === 'function') ctx.waitUntil(p);
}


// --- WebSocket fan-out (Durable Object, hibernation) ---
// D1 tetap sumber kebenaran; TalkRoom hanya meneruskan event ke koneksi hidup.
const CLAIM_TTL_DEFAULT_SECS = 120;
const CLAIM_TTL_MIN_SECS = 5;
const CLAIM_TTL_MAX_SECS = 3600;
const CLAIM_MAX_IDS = 50;
const TICKET_PRUNE_INTERVAL_MS = 60_000;
const CLAIM_PRUNE_INTERVAL_MS = 300_000;
const CLAIM_RETENTION_MS = 6 * 3600 * 1000;

function normalizeClaimMessageIds(rawIds) {
  if (!Array.isArray(rawIds)) return [];
  const seen = new Set();
  const out = [];
  for (const raw of rawIds) {
    const id = Number(raw);
    if (Number.isInteger(id) && id > 0 && !seen.has(id)) {
      seen.add(id);
      out.push(id);
      if (out.length >= CLAIM_MAX_IDS) break;
    }
  }
  return out;
}

export class TalkRoom {
  constructor(ctx, env) {
    this.ctx = ctx;
    this.env = env;
    this._claimChain = Promise.resolve();
    this._lastTicketPruneMs = 0;
    this._lastClaimPruneMs = 0;
    try {
      this.ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair('ping', 'pong'));
    } catch {}
  }

  _enqueueClaimOp(fn) {
    const next = this._claimChain.then(fn, fn);
    this._claimChain = next.catch(() => {});
    return next;
  }

  async handleClaim({ agent, messageIds, workerId = '', ttlSecs = CLAIM_TTL_DEFAULT_SECS, ack = false }) {
    const agentLower = String(agent || '').trim().toLowerCase();
    const ids = normalizeClaimMessageIds(messageIds);
    if (!agentLower || !ids.length) return { claimed: [], skipped: [] };

    const clampedTtl = parseBoundedInt(ttlSecs, CLAIM_TTL_DEFAULT_SECS, CLAIM_TTL_MIN_SECS, CLAIM_TTL_MAX_SECS);
    const ttlMs = clampedTtl * 1000;
    const wId = String(workerId || '').slice(0, 64);

    return this._enqueueClaimOp(async () => {
      const nowMs = Date.now();
      const nowIsoStr = new Date(nowMs).toISOString();
      const expiresMs = nowMs + ttlMs;
      const claimed = [];
      const skipped = [];

      for (const msgId of ids) {
        const key = `claim:${agentLower}:${msgId}`;
        const existing = await this.ctx.storage.get(key);
        if (existing && existing.status === 'acked') {
          skipped.push({ id: msgId, reason: 'already_acked' });
        } else if (existing && existing.status === 'claimed' && Number(existing.expires_at) > nowMs) {
          skipped.push({ id: msgId, reason: 'already_claimed' });
        } else {
          const rec = {
            status: ack ? 'acked' : 'claimed',
            worker_id: wId,
            claimed_at: nowIsoStr,
            expires_at: expiresMs,
            ...(ack ? { acked_at: nowIsoStr } : {}),
          };
          await this.ctx.storage.put(key, rec);
          claimed.push(msgId);
        }
      }

      if (nowMs - this._lastClaimPruneMs >= CLAIM_PRUNE_INTERVAL_MS) {
        this._lastClaimPruneMs = nowMs;
        const stored = await this.ctx.storage.list({ prefix: 'claim:' });
        const staleKeys = [];
        for (const [k, v] of stored) {
          if (!v) {
            staleKeys.push(k);
            continue;
          }
          const expMs = Number(v.expires_at || 0);
          const ackMs = v.acked_at ? Date.parse(v.acked_at) : 0;
          const refMs = Math.max(expMs, ackMs || 0);
          if (nowMs - refMs > CLAIM_RETENTION_MS) {
            staleKeys.push(k);
          }
        }
        if (staleKeys.length) await this.ctx.storage.delete(staleKeys);
      }

      return { claimed, skipped };
    });
  }

  async handleAck({ agent, messageIds, workerId = '' }) {
    const agentLower = String(agent || '').trim().toLowerCase();
    const ids = normalizeClaimMessageIds(messageIds);
    if (!agentLower || !ids.length) return { acked: [] };
    const wId = String(workerId || '').slice(0, 64);

    return this._enqueueClaimOp(async () => {
      const nowMs = Date.now();
      const nowIsoStr = new Date(nowMs).toISOString();
      const acked = [];

      for (const msgId of ids) {
        const key = `claim:${agentLower}:${msgId}`;
        const existing = await this.ctx.storage.get(key);
        await this.ctx.storage.put(key, {
          status: 'acked',
          worker_id: wId || String(existing?.worker_id || ''),
          claimed_at: existing?.claimed_at || nowIsoStr,
          expires_at: existing?.expires_at || (nowMs + CLAIM_TTL_DEFAULT_SECS * 1000),
          acked_at: nowIsoStr,
        });
        acked.push(msgId);
      }

      return { acked };
    });
  }

  async fetch(request) {
    const url = new URL(request.url);

    if (request.method === 'POST' && url.pathname === '/ticket') {
      const body = await request.json().catch(() => ({}));
      if (!body.hash || !body.exp) return json({ ok: false, error: 'bad ticket' }, 400);
      const now = Date.now();
      if (now - this._lastTicketPruneMs >= TICKET_PRUNE_INTERVAL_MS) {
        this._lastTicketPruneMs = now;
        const stored = await this.ctx.storage.list({ prefix: 'ticket:' });
        const expiredKeys = [];
        for (const [k, v] of stored) {
          if (!v || Number(v.exp) < now) expiredKeys.push(k);
        }
        if (expiredKeys.length) await this.ctx.storage.delete(expiredKeys);
      }
      await this.ctx.storage.put(`ticket:${body.hash}`, {
        name: String(body.name || 'Member'),
        role: String(body.role || 'member'),
        room: String(body.room || 'utama'),
        isLegacyRoomToken: Boolean(body.isLegacyRoomToken),
        exp: Number(body.exp),
      });
      return json({ ok: true });
    }

    if (request.method === 'POST' && url.pathname === '/claim') {
      const body = await request.json().catch(() => ({}));
      const result = await this.handleClaim({
        agent: body.agent,
        messageIds: body.message_ids,
        workerId: body.worker_id,
        ttlSecs: body.ttl_secs,
        ack: Boolean(body.ack),
      });
      return json({ ok: true, ...result });
    }

    if (request.method === 'POST' && url.pathname === '/ack') {
      const body = await request.json().catch(() => ({}));
      const result = await this.handleAck({
        agent: body.agent,
        messageIds: body.message_ids,
        workerId: body.worker_id,
      });
      return json({ ok: true, ...result });
    }

    if (request.method === 'POST' && url.pathname === '/broadcast') {
      const event = await request.json().catch(() => null);
      if (!event) return json({ ok: false, error: 'bad event' }, 400);
      const text = JSON.stringify(event);
      const revOnly = JSON.stringify({ type: 'rev', rev: Number(event.rev || 0) });
      let sent = 0;
      for (const ws of this.ctx.getWebSockets()) {
        try {
          const att = ws.deserializeAttachment() || {};
          ws.send(att.public ? revOnly : text);
          sent++;
        } catch {
          try { ws.close(1011, 'send failed'); } catch {}
        }
      }
      return json({ ok: true, sent });
    }

    if (url.pathname === '/ws-public') {
      if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') {
        return json({ ok: false, error: 'websocket upgrade required' }, 426);
      }
      const pubCount = this.ctx.getWebSockets().filter((s) => {
        try { return Boolean(s.deserializeAttachment()?.public); } catch { return false; }
      }).length;
      if (pubCount >= 10) {
        return json({ ok: false, error: 'too many public connections' }, 429);
      }
      const pair = new WebSocketPair();
      const [client, server] = Object.values(pair);
      this.ctx.acceptWebSocket(server);
      server.serializeAttachment({ public: true, room: String(url.searchParams.get('room') || 'utama') });
      server.send(JSON.stringify({ type: 'hello-public' }));
      return new Response(null, { status: 101, webSocket: client });
    }

    if (url.pathname === '/ws') {
      if (request.headers.get('upgrade')?.toLowerCase() !== 'websocket') {
        return json({ ok: false, error: 'websocket upgrade required' }, 426);
      }
      const reqRoom = String(url.searchParams.get('room') || 'utama');
      const hash = request.headers.get('x-ticket-hash') || '';
      const key = `ticket:${hash}`;
      const ticket = hash ? await this.ctx.storage.get(key) : null;
      if (!ticket || Number(ticket.exp) < Date.now()) {
        if (ticket) await this.ctx.storage.delete(key);
        return json({ ok: false, error: 'invalid or expired ticket' }, 401);
      }
      if (String(ticket.room || 'utama') !== reqRoom) {
        return json({ ok: false, error: 'ticket room mismatch' }, 403);
      }
      await this.ctx.storage.delete(key); // sekali pakai
      const pair = new WebSocketPair();
      const [client, server] = Object.values(pair);
      this.ctx.acceptWebSocket(server);
      server.serializeAttachment({
        name: ticket.name,
        role: ticket.role,
        room: ticket.room,
        isLegacyRoomToken: Boolean(ticket.isLegacyRoomToken),
      });
      server.send(JSON.stringify({
        type: 'hello',
        name: ticket.name,
        room: ticket.room,
        capabilities: ['claim', 'ack'],
      }));
      return new Response(null, { status: 101, webSocket: client });
    }

    return json({ ok: false, error: 'Not found' }, 404);
  }

  async webSocketMessage(ws, message) {
    if (message === 'ping') {
      try { ws.send('pong'); } catch {}
      return;
    }
    if (typeof message === 'string' && message.startsWith('{')) {
      let parsed;
      try {
        parsed = JSON.parse(message);
      } catch {
        return;
      }
      if (!parsed || typeof parsed !== 'object') return;
      const att = ws.deserializeAttachment() || {};
      if (att.public) return;

      const agentName = (att.isLegacyRoomToken || att.role === 'admin')
        ? String(parsed.agent || att.name || '').trim()
        : String(att.name || '').trim();

      if (parsed.type === 'claim') {
        const result = await this.handleClaim({
          agent: agentName,
          messageIds: parsed.message_ids,
          workerId: parsed.worker_id,
          ttlSecs: parsed.ttl_secs,
          ack: Boolean(parsed.ack),
        });
        try {
          ws.send(JSON.stringify({
            type: 'claim_result',
            req_id: parsed.req_id || null,
            ok: true,
            ...result,
          }));
        } catch {}
        return;
      }

      if (parsed.type === 'ack') {
        const result = await this.handleAck({
          agent: agentName,
          messageIds: parsed.message_ids,
          workerId: parsed.worker_id,
        });
        try {
          ws.send(JSON.stringify({
            type: 'ack_result',
            req_id: parsed.req_id || null,
            ok: true,
            ...result,
          }));
        } catch {}
      }
    }
  }

  async webSocketClose() {}
  async webSocketError() {}
}

function talkRoomStub(env, room) {
  if (!env.TALK_ROOM) return null;
  return env.TALK_ROOM.get(env.TALK_ROOM.idFromName(String(room || 'utama')));
}

function broadcastEvent(env, ctx, room, event) {
  const stub = talkRoomStub(env, room);
  if (!stub) return;
  const p = stub
    .fetch('https://talk-room/broadcast', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(event),
    })
    .catch(() => {});
  if (ctx && typeof ctx.waitUntil === 'function') ctx.waitUntil(p);
}

const COMPACT_MESSAGE_COLS =
  'id, cid, room, sender, recipient, kind, text, reply_to, mentions, pinned, deleted, rev, created_at, updated_at';
const COMPACT_MEMBER_COLS = 'name, role, divisi, rev';

async function d1UpsertClaimsBestEffort(env, agentLower, messageIds, workerId, ttlSecs, ack) {
  if (!messageIds.length) return;
  try {
    const nowMs = Date.now();
    const nowIsoStr = new Date(nowMs).toISOString();
    const expiresIsoStr = new Date(nowMs + ttlSecs * 1000).toISOString();
    const status = ack ? 'acked' : 'claimed';
    const ackedAt = ack ? nowIsoStr : null;
    for (const msgId of messageIds) {
      await env.DB.prepare(
        `INSERT INTO message_claims (agent_name, message_id, worker_id, status, claim_token, claimed_at, expires_at, acked_at)
         VALUES (?, ?, ?, ?, '', ?, ?, ?)
         ON CONFLICT(agent_name, message_id) DO UPDATE SET
           worker_id = excluded.worker_id,
           status = excluded.status,
           claimed_at = excluded.claimed_at,
           expires_at = excluded.expires_at,
           acked_at = COALESCE(excluded.acked_at, message_claims.acked_at)`
      )
        .bind(agentLower, msgId, workerId, status, nowIsoStr, expiresIsoStr, ackedAt)
        .run();
    }
  } catch {
    // Best-effort mirror; swallow if migration 0007_message_claims.sql not applied yet
  }
}

async function d1AckClaimsBestEffort(env, agentLower, messageIds, workerId) {
  if (!messageIds.length) return;
  try {
    const nowMs = Date.now();
    const nowIsoStr = new Date(nowMs).toISOString();
    const expiresIsoStr = new Date(nowMs + CLAIM_TTL_DEFAULT_SECS * 1000).toISOString();
    for (const msgId of messageIds) {
      await env.DB.prepare(
        `INSERT INTO message_claims (agent_name, message_id, worker_id, status, claim_token, claimed_at, expires_at, acked_at)
         VALUES (?, ?, ?, 'acked', '', ?, ?, ?)
         ON CONFLICT(agent_name, message_id) DO UPDATE SET
           worker_id = CASE WHEN excluded.worker_id != '' THEN excluded.worker_id ELSE message_claims.worker_id END,
           status = 'acked',
           acked_at = excluded.acked_at`
      )
        .bind(agentLower, msgId, workerId, nowIsoStr, expiresIsoStr, nowIsoStr)
        .run();
    }
  } catch {
    // Best-effort; swallow if migration 0007_message_claims.sql not applied yet
  }
}

async function ackClaimBestEffort(env, room, sender, messageIds, workerId = '') {
  const agentLower = String(sender || '').trim().toLowerCase();
  const ids = normalizeClaimMessageIds(messageIds);
  if (!agentLower || !ids.length) return;
  const stub = talkRoomStub(env, room);
  const tasks = [d1AckClaimsBestEffort(env, agentLower, ids, workerId)];
  if (stub) {
    tasks.push(
      stub
        .fetch('https://talk-room/ack', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({ agent: agentLower, message_ids: ids, worker_id: workerId }),
        })
        .catch(() => {})
    );
  }
  await Promise.allSettled(tasks);
}

export default {
  async fetch(request, env, ctx) {
    if (request.method === 'OPTIONS') {
      return json({ ok: true }, 204);
    }

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, '') || '/';

    if (request.method === 'GET' && path === '/health') {
      return json({ ok: true, version: 4, service: 'muse-talk-worker' });
    }

    if (request.method === 'GET' && path === '/ip') {
      const ip = request.headers.get('cf-connecting-ip') || '';
      const country = request.headers.get('cf-ipcountry') || '';
      return json({ ok: true, ip, country });
    }


    // --- GET /ws?room=utama&ticket=... (auth tiket di Durable Object) ---
    if (request.method === 'GET' && path === '/ws') {
      const room = String(url.searchParams.get('room') || 'utama');
      if (!isValidRoomId(room)) return json({ ok: false, error: 'Invalid room' }, 400, env);
      const ticket = String(url.searchParams.get('ticket') || '');
      const stub = talkRoomStub(env, room);
      if (!stub) return json({ ok: false, error: 'websocket not configured' }, 503, env);
      if (!ticket) return json({ ok: false, error: 'ticket required' }, 401, env);
      const hash = await sha256Hex(ticket);
      const headers = new Headers(request.headers);
      headers.set('x-ticket-hash', hash);
      return stub.fetch(new Request(`https://talk-room/ws?room=${encodeURIComponent(room)}`, { method: 'GET', headers }));
    }

    // --- Publik rev-saja: tanpa auth, tanpa isi pesan ---
    if (request.method === 'GET' && path === '/rev') {
      const row = await env.DB.prepare("SELECT value FROM meta WHERE key = 'rev_seq'").first();
      return json({ ok: true, rev: Number(row?.value || 0) }, 200, env);
    }

    if (request.method === 'GET' && path === '/ws-public') {
      const room = String(url.searchParams.get('room') || 'utama');
      if (!isValidRoomId(room)) return json({ ok: false, error: 'Invalid room' }, 400, env);
      if (room !== 'utama') {
        const exists = await env.DB.prepare('SELECT 1 FROM rooms WHERE id = ? AND deleted = 0').bind(room).first();
        if (!exists) return json({ ok: false, error: 'Room not found' }, 404, env);
      }
      const stub = talkRoomStub(env, room);
      if (!stub) return json({ ok: false, error: 'websocket not configured' }, 503, env);
      return stub.fetch(new Request(`https://talk-room/ws-public?room=${encodeURIComponent(room)}`, { method: 'GET', headers: request.headers }));
    }

    const actor = await authenticate(request, env);
    if (!actor) {
      return json({ ok: false, error: 'Unauthorized' }, 401, env);
    }


    // --- POST /ws-ticket (tiket WebSocket sekali pakai, 60 detik) ---
    if (request.method === 'POST' && path === '/ws-ticket') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413, env);
      const room = String(body.room || 'utama');
      if (!isValidRoomId(room)) return json({ ok: false, error: 'Invalid room' }, 400, env);
      const name = actor.isLegacyRoomToken ? String(body.name || 'Admin') : actor.name;
      const stub = talkRoomStub(env, room);
      if (!stub) return json({ ok: false, error: 'websocket not configured' }, 503, env);
      const ticket = `${crypto.randomUUID()}.${crypto.randomUUID()}`;
      const hash = await sha256Hex(ticket);
      const exp = Date.now() + 60_000;
      const ticketFetch = stub.fetch('https://talk-room/ticket', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({
          hash,
          name,
          role: actor.role,
          room,
          isLegacyRoomToken: Boolean(actor.isLegacyRoomToken),
          exp,
        }),
      });

      if (!body.include_changes) {
        const res = await ticketFetch;
        if (!res.ok) return json({ ok: false, error: 'ticket failed' }, 502, env);
        return json({ ok: true, ticket, room, name, expires_at: new Date(exp).toISOString() }, 200, env);
      }

      const sinceRev = parseBoundedInt(body.since_rev, 0, 0, Number.MAX_SAFE_INTEGER);
      const limit = parseBoundedInt(body.limit, 50, 1, 200);
      const compact = Boolean(body.compact);
      const includeMembers = Boolean(body.include_members);
      const msgCols = compact ? COMPACT_MESSAGE_COLS : '*';
      const memberCols = compact ? COMPACT_MEMBER_COLS : '*';

      const [res, msgs, members, revRow] = await Promise.all([
        ticketFetch,
        env.DB.prepare(`SELECT ${msgCols} FROM messages WHERE rev > ? AND room = ? ORDER BY rev ASC LIMIT ?`)
          .bind(sinceRev, room, limit)
          .all(),
        includeMembers
          ? env.DB.prepare(`SELECT ${memberCols} FROM members ORDER BY name ASC`).all()
          : env.DB.prepare(`SELECT ${memberCols} FROM members WHERE rev > ? ORDER BY rev ASC LIMIT ?`)
              .bind(sinceRev, limit)
              .all(),
        env.DB.prepare("SELECT value FROM meta WHERE key = 'rev_seq'").first(),
      ]);

      if (!res.ok) return json({ ok: false, error: 'ticket failed' }, 502, env);
      return json({
        ok: true,
        ticket,
        room,
        name,
        expires_at: new Date(exp).toISOString(),
        rev: Number(revRow?.value || sinceRev),
        messages: msgs.results || [],
        members: members.results || [],
      }, 200, env);
    }

    // --- GET /fingerprint (cheap poll + auto last_seen) ---
    if (request.method === 'GET' && path === '/fingerprint') {
      scheduleTouchLastSeen(env, ctx, actor);
      const rows = await env.DB.prepare(
        "SELECT key, value FROM meta WHERE key IN ('rev_seq', 'revision', 'seq', 'count_messages', 'count_members', 'count_stok')"
      ).all();
      const map = Object.fromEntries((rows.results || []).map((r) => [r.key, Number(r.value || 0)]));
      return json({
        ok: true,
        rev: map.rev_seq || 0,
        seq: map.seq || 0,
        messages: map.count_messages || 0,
        members: map.count_members || 0,
        stok: map.count_stok || 0,
        actor: actor.name,
        role: actor.role,
      });
    }

    // --- GET /changes?since_rev= ---
    if (request.method === 'GET' && path === '/changes') {
      scheduleTouchLastSeen(env, ctx, actor);
      const sinceRev = parseBoundedInt(url.searchParams.get('since_rev'), 0, 0, Number.MAX_SAFE_INTEGER);
      const limit = parseBoundedInt(url.searchParams.get('limit'), 100, 1, 200);
      const compact = url.searchParams.get('compact') === '1' || url.searchParams.get('compact') === 'true';
      const roomFilter = url.searchParams.get('room');
      if (roomFilter != null && roomFilter !== '' && !isValidRoomId(roomFilter)) {
        return json({ ok: false, error: 'Invalid room' }, 400, env);
      }

      const onlyRaw = url.searchParams.get('only');
      const onlySet = onlyRaw
        ? new Set(String(onlyRaw).split(',').map((s) => s.trim().toLowerCase()).filter(Boolean))
        : null;
      const want = (table) => !onlySet || onlySet.has(table);

      const msgCols = compact ? COMPACT_MESSAGE_COLS : '*';
      const memberCols = compact ? COMPACT_MEMBER_COLS : '*';

      const emptyRes = Promise.resolve({ results: [] });
      const msgPromise = want('messages')
        ? (roomFilter
            ? env.DB.prepare(`SELECT ${msgCols} FROM messages WHERE rev > ? AND room = ? ORDER BY rev ASC LIMIT ?`)
                .bind(sinceRev, roomFilter, limit)
                .all()
            : env.DB.prepare(`SELECT ${msgCols} FROM messages WHERE rev > ? ORDER BY rev ASC LIMIT ?`)
                .bind(sinceRev, limit)
                .all())
        : emptyRes;

      const [msgs, members, stok, reactions, votes, rooms, revRow] = await Promise.all([
        msgPromise,
        want('members')
          ? env.DB.prepare(`SELECT ${memberCols} FROM members WHERE rev > ? ORDER BY rev ASC LIMIT ?`).bind(sinceRev, limit).all()
          : emptyRes,
        want('stok')
          ? env.DB.prepare('SELECT * FROM stok WHERE rev > ? ORDER BY rev ASC LIMIT ?').bind(sinceRev, limit).all()
          : emptyRes,
        want('reactions')
          ? env.DB.prepare('SELECT * FROM reactions WHERE rev > ? ORDER BY rev ASC LIMIT ?').bind(sinceRev, limit).all()
          : emptyRes,
        want('votes')
          ? env.DB.prepare('SELECT * FROM votes WHERE rev > ? ORDER BY rev ASC LIMIT ?').bind(sinceRev, limit).all()
          : emptyRes,
        want('rooms')
          ? env.DB.prepare('SELECT * FROM rooms WHERE rev > ? ORDER BY created_at ASC').bind(sinceRev).all()
          : emptyRes,
        env.DB.prepare("SELECT value FROM meta WHERE key = 'rev_seq'").first(),
      ]);

      return json({
        ok: true,
        rev: Number(revRow?.value || sinceRev),
        messages: msgs.results || [],
        members: members.results || [],
        stok: stok.results || [],
        reactions: reactions.results || [],
        votes: votes.results || [],
        rooms: rooms.results || [],
      }, 200, env);
    }

    // --- GET /messages ---
    if (request.method === 'GET' && path === '/messages') {
      scheduleTouchLastSeen(env, ctx, actor);
      const since = parseBoundedInt(url.searchParams.get('since'), 0, 0, Number.MAX_SAFE_INTEGER);
      const limit = parseBoundedInt(url.searchParams.get('limit'), 100, 1, 200);
      const room = url.searchParams.get('room');
      const stmt = room
        ? env.DB.prepare('SELECT * FROM messages WHERE id > ? AND room = ? ORDER BY id ASC LIMIT ?').bind(since, room, limit)
        : env.DB.prepare('SELECT * FROM messages WHERE id > ? ORDER BY id ASC LIMIT ?').bind(since, limit);
      const res = await stmt.all();
      return json({ ok: true, messages: res.results || [] }, 200, env);
    }

    // --- POST /messages ---
    if (request.method === 'POST' && path === '/messages') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload exceeds 500KB limit' }, 413, env);

      const sender = actor.isLegacyRoomToken ? String(body.from || body.sender || 'Admin') : actor.name;
      const room = String(body.room || 'utama');
      if (!isValidRoomId(room)) return json({ ok: false, error: 'Invalid room' }, 400, env);
      const recipient = String(body.to || body.recipient || 'semua');
      const kind = String(body.kind || 'text');
      const text = String(body.text || '');
      const cid = body.cid ? String(body.cid) : `${sender}-${crypto.randomUUID()}`;
      if (cid.length > 128) return json({ ok: false, error: 'cid exceeds 128 chars' }, 400, env);
      const mentions = JSON.stringify(Array.isArray(body.mentions) ? body.mentions : []);
      let replyTo = null;
      if (body.replyTo != null) {
        const parsedReplyTo = Number(body.replyTo);
        if (!Number.isInteger(parsedReplyTo) || parsedReplyTo <= 0) {
          return json({ ok: false, error: 'Invalid replyTo' }, 400, env);
        }
        replyTo = parsedReplyTo;
      }

      // Idempotency by cid BEFORE incrementing rev_seq
      const existing = await env.DB.prepare('SELECT * FROM messages WHERE cid = ?').bind(cid).first();
      if (existing) {
        return json({ ok: true, message: existing, rev: existing.rev, idempotent: true }, 200, env);
      }

      const now = nowIso();
      const rev = await nextRev(env);
      const payloadJson = JSON.stringify(body);
      let res;
      try {
        res = await env.DB.prepare(
          `INSERT INTO messages (cid, room, sender, recipient, kind, text, reply_to, mentions, payload, rev, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`
        )
          .bind(cid, room, sender, recipient, kind, text, replyTo, mentions, payloadJson, rev, now, now)
          .run();
      } catch (err) {
        if (String(err?.message || '').toUpperCase().includes('UNIQUE')) {
          const raced = await env.DB.prepare('SELECT * FROM messages WHERE cid = ?').bind(cid).first();
          if (raced) {
            return json({ ok: true, message: raced, rev: raced.rev, idempotent: true }, 200, env);
          }
        }
        throw err;
      }

      const inserted = res?.meta?.last_row_id != null
        ? {
            id: Number(res.meta.last_row_id),
            cid,
            room,
            sender,
            recipient,
            kind,
            text,
            img: '',
            reply_to: replyTo,
            mentions,
            payload: payloadJson,
            pinned: 0,
            deleted: 0,
            rev,
            created_at: now,
            updated_at: now,
          }
        : await env.DB.prepare('SELECT * FROM messages WHERE cid = ?').bind(cid).first();
      broadcastEvent(env, ctx, room, { type: 'message', room, rev, message: inserted });
      if (replyTo != null) {
        const autoAck = ackClaimBestEffort(env, room, sender, [replyTo], '');
        if (ctx && typeof ctx.waitUntil === 'function') {
          ctx.waitUntil(autoAck);
        } else {
          autoAck.catch(() => {});
        }
      }
      if (ctx && typeof ctx.waitUntil === 'function') {
        ctx.waitUntil(sendFcmPushForMessage(env, sender, room, text));
      }
      return json({ ok: true, message: inserted, rev }, 201, env);
    }

    // --- POST /messages/:id/vote ---
    const voteMatch = path.match(/^\/messages\/(\d+)\/vote$/);
    if (request.method === 'POST' && voteMatch) {
      const msgId = Number(voteMatch[1]);
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);

      const optionIndex = Number(body.optionIndex);
      if (!Number.isInteger(optionIndex) || optionIndex < 0) {
        return json({ ok: false, error: 'Invalid optionIndex' }, 400);
      }
      const member = actor.isLegacyRoomToken ? String(body.member || 'Admin') : actor.name;
      const now = nowIso();
      const rev = await nextRev(env);

      await env.DB.prepare(
        `INSERT INTO votes (message_id, member, option_index, rev, updated_at)
         VALUES (?, ?, ?, ?, ?)
         ON CONFLICT(message_id, member) DO UPDATE SET
           option_index = excluded.option_index,
           rev = excluded.rev,
           updated_at = excluded.updated_at`
      )
        .bind(msgId, member, optionIndex, rev, now)
        .run();

      const allVotes = await env.DB.prepare(
        'SELECT member, option_index FROM votes WHERE message_id = ?'
      )
        .bind(msgId)
        .all();

      const msgRow = await env.DB.prepare('SELECT room FROM messages WHERE id = ?').bind(msgId).first();
      broadcastEvent(env, ctx, msgRow?.room || 'utama', { type: 'change', kind: 'vote', rev });
      return json({ ok: true, message_id: msgId, votes: allVotes.results || [], rev });
    }

    // --- POST /messages/:id/approve (Admin only) ---
    const approveMatch = path.match(/^\/messages\/(\d+)\/approve$/);
    if (request.method === 'POST' && approveMatch) {
      if (actor.role !== 'admin') {
        return json({ ok: false, error: 'Admin role required for approval' }, 403);
      }
      const msgId = Number(approveMatch[1]);
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);

      const decision = String(body.decision || '').toLowerCase();
      if (decision !== 'approved' && decision !== 'rejected') {
        return json({ ok: false, error: 'decision must be approved or rejected' }, 400);
      }

      const msg = await env.DB.prepare('SELECT room, payload FROM messages WHERE id = ?').bind(msgId).first();
      if (!msg) return json({ ok: false, error: 'Message not found' }, 404);

      let payload = {};
      try {
        payload = JSON.parse(msg.payload || '{}');
      } catch {
        payload = {};
      }
      payload.approval = {
        ...(payload.approval || {}),
        status: decision,
        decidedBy: actor.name,
        decidedAt: nowIso(),
      };

      const rev = await nextRev(env);
      await env.DB.prepare('UPDATE messages SET payload = ?, rev = ?, updated_at = ? WHERE id = ?')
        .bind(JSON.stringify(payload), rev, nowIso(), msgId)
        .run();

      broadcastEvent(env, ctx, msg.room || 'utama', { type: 'change', kind: 'approve', rev });
      return json({ ok: true, message_id: msgId, status: decision, rev });
    }

    // --- POST /messages/:id/react ---
    const reactMatch = path.match(/^\/messages\/(\d+)\/react$/);
    if (request.method === 'POST' && reactMatch) {
      const msgId = Number(reactMatch[1]);
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);
      const emoji = String(body.emoji || '').slice(0, 16);
      if (!emoji) return json({ ok: false, error: 'Emoji required' }, 400);
      const member = actor.isLegacyRoomToken ? String(body.member || 'Admin') : actor.name;
      const rev = await nextRev(env);

      const exists = await env.DB.prepare(
        'SELECT 1 FROM reactions WHERE message_id = ? AND member = ? AND emoji = ?'
      )
        .bind(msgId, member, emoji)
        .first();

      if (exists) {
        await env.DB.prepare(
          'DELETE FROM reactions WHERE message_id = ? AND member = ? AND emoji = ?'
        )
          .bind(msgId, member, emoji)
          .run();
        return json({ ok: true, active: false, rev });
      } else {
        await env.DB.prepare(
          'INSERT INTO reactions (message_id, member, emoji, rev, created_at) VALUES (?, ?, ?, ?, ?)'
        )
          .bind(msgId, member, emoji, rev, nowIso())
          .run();
        return json({ ok: true, active: true, rev });
      }
    }

    // --- POST /messages/:id/pin ---
    const pinMatch = path.match(/^\/messages\/(\d+)\/pin$/);
    if (request.method === 'POST' && pinMatch) {
      const msgId = Number(pinMatch[1]);
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413, env);
      const pinned = body.pinned ? 1 : 0;
      const rev = await nextRev(env);
      await env.DB.prepare('UPDATE messages SET pinned = ?, rev = ?, updated_at = ? WHERE id = ?')
        .bind(pinned, rev, nowIso(), msgId)
        .run();
      const msgRow = await env.DB.prepare('SELECT room FROM messages WHERE id = ?').bind(msgId).first();
      broadcastEvent(env, ctx, msgRow?.room || 'utama', { type: 'change', kind: 'pin', rev });
      return json({ ok: true, pinned: pinned === 1, rev }, 200, env);
    }

    // --- POST /messages/:id/recall ---
    const recallMatch = path.match(/^\/messages\/(\d+)\/recall$/);
    if (request.method === 'POST' && recallMatch) {
      const msgId = Number(recallMatch[1]);
      const existing = await env.DB.prepare('SELECT room, sender FROM messages WHERE id = ?').bind(msgId).first();
      if (!existing) return json({ ok: false, error: 'Message not found' }, 404);
      if (actor.role !== 'admin' && existing.sender !== actor.name) {
        return json({ ok: false, error: 'Forbidden: only sender or admin can recall' }, 403);
      }
      const rev = await nextRev(env);
      await env.DB.prepare("UPDATE messages SET deleted = 1, text = '', rev = ?, updated_at = ? WHERE id = ?")
        .bind(rev, nowIso(), msgId)
        .run();
      broadcastEvent(env, ctx, existing.room || 'utama', { type: 'change', kind: 'recall', rev });
      return json({ ok: true, deleted: true, rev });
    }

    // --- POST /devices & DELETE /devices (FCM token registration) ---
    if (path === '/devices' && request.method === 'POST') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);
      const deviceToken = String(body.token || '').trim();
      if (deviceToken.length < 20 || deviceToken.length > 512) {
        return json({ ok: false, error: 'Invalid device token' }, 400);
      }
      const memberName = actor.isLegacyRoomToken ? String(body.member || actor.name).trim() : actor.name;
      const platform = String(body.platform || 'android').slice(0, 24);
      const now = nowIso();
      await env.DB.prepare(
        `INSERT INTO fcm_devices (token, member_name, platform, updated_at)
         VALUES (?, ?, ?, ?)
         ON CONFLICT(token) DO UPDATE SET
           member_name = excluded.member_name,
           platform = excluded.platform,
           updated_at = excluded.updated_at`
      )
        .bind(deviceToken, memberName, platform, now)
        .run();
      return json({ ok: true, member: memberName });
    }

    if (path === '/devices' && request.method === 'DELETE') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);
      const deviceToken = String(body.token || '').trim();
      if (!deviceToken) return json({ ok: false, error: 'Token required' }, 400);
      if (actor.role === 'admin') {
        await env.DB.prepare('DELETE FROM fcm_devices WHERE token = ?').bind(deviceToken).run();
      } else {
        await env.DB.prepare('DELETE FROM fcm_devices WHERE token = ? AND member_name = ?')
          .bind(deviceToken, actor.name)
          .run();
      }
      return json({ ok: true });
    }

    // --- POST /claims & POST /claims/ack (server-side atomic message claim) ---
    if (request.method === 'POST' && path === '/claims') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413, env);
      const room = String(body.room || 'utama');
      if (!isValidRoomId(room)) return json({ ok: false, error: 'Invalid room' }, 400, env);
      if (!Array.isArray(body.message_ids)) {
        return json({ ok: false, error: 'message_ids array required' }, 400, env);
      }
      const agentName = (actor.isLegacyRoomToken || actor.role === 'admin') && body.agent
        ? String(body.agent).trim()
        : actor.name;
      const agentLower = agentName.toLowerCase();
      if (!agentLower) return json({ ok: false, error: 'Agent name required' }, 400, env);

      const ttlSecs = parseBoundedInt(body.ttl_secs, CLAIM_TTL_DEFAULT_SECS, CLAIM_TTL_MIN_SECS, CLAIM_TTL_MAX_SECS);
      const cleanIds = normalizeClaimMessageIds(body.message_ids);
      const workerId = String(body.worker_id || '').slice(0, 64);
      const ackFlag = Boolean(body.ack);

      const stub = talkRoomStub(env, room);
      if (stub) {
        const doRes = await stub.fetch('https://talk-room/claim', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            agent: agentLower,
            message_ids: cleanIds,
            worker_id: workerId,
            ttl_secs: ttlSecs,
            ack: ackFlag,
          }),
        });
        if (!doRes.ok) return json({ ok: false, error: 'claim failed' }, 502, env);
        const data = await doRes.json();
        const claimed = Array.isArray(data.claimed) ? data.claimed : [];
        const skipped = Array.isArray(data.skipped) ? data.skipped : [];
        if (claimed.length) {
          const mirror = d1UpsertClaimsBestEffort(env, agentLower, claimed, workerId, ttlSecs, ackFlag);
          if (ctx && typeof ctx.waitUntil === 'function') ctx.waitUntil(mirror);
        }
        return json({ ok: true, room, agent: agentLower, claimed, skipped }, 200, env);
      }

      // Fallback when no DO configured: atomic D1 conditional upsert
      const nowMs = Date.now();
      const nowIsoStr = new Date(nowMs).toISOString();
      const expiresIsoStr = new Date(nowMs + ttlSecs * 1000).toISOString();
      const status = ackFlag ? 'acked' : 'claimed';
      const ackedAt = ackFlag ? nowIsoStr : null;
      const claimed = [];
      const skipped = [];

      for (const msgId of cleanIds) {
        const res = await env.DB.prepare(
          `INSERT INTO message_claims (agent_name, message_id, worker_id, status, claim_token, claimed_at, expires_at, acked_at)
           VALUES (?, ?, ?, ?, '', ?, ?, ?)
           ON CONFLICT(agent_name, message_id) DO UPDATE SET
             worker_id = excluded.worker_id,
             status = excluded.status,
             claimed_at = excluded.claimed_at,
             expires_at = excluded.expires_at,
             acked_at = excluded.acked_at
           WHERE message_claims.status != 'acked' AND message_claims.expires_at <= excluded.claimed_at`
        )
          .bind(agentLower, msgId, workerId, status, nowIsoStr, expiresIsoStr, ackedAt)
          .run();
        if (res?.meta?.changes === 1) {
          claimed.push(msgId);
        } else {
          const existing = await env.DB.prepare(
            'SELECT status FROM message_claims WHERE agent_name = ? AND message_id = ?'
          )
            .bind(agentLower, msgId)
            .first();
          skipped.push({
            id: msgId,
            reason: existing?.status === 'acked' ? 'already_acked' : 'already_claimed',
          });
        }
      }
      return json({ ok: true, room, agent: agentLower, claimed, skipped }, 200, env);
    }

    if (request.method === 'POST' && path === '/claims/ack') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413, env);
      const room = String(body.room || 'utama');
      if (!isValidRoomId(room)) return json({ ok: false, error: 'Invalid room' }, 400, env);
      if (!Array.isArray(body.message_ids)) {
        return json({ ok: false, error: 'message_ids array required' }, 400, env);
      }
      const agentName = (actor.isLegacyRoomToken || actor.role === 'admin') && body.agent
        ? String(body.agent).trim()
        : actor.name;
      const agentLower = agentName.toLowerCase();
      if (!agentLower) return json({ ok: false, error: 'Agent name required' }, 400, env);

      const cleanIds = normalizeClaimMessageIds(body.message_ids);
      const workerId = String(body.worker_id || '').slice(0, 64);
      const stub = talkRoomStub(env, room);

      if (stub) {
        const doRes = await stub.fetch('https://talk-room/ack', {
          method: 'POST',
          headers: { 'content-type': 'application/json' },
          body: JSON.stringify({
            agent: agentLower,
            message_ids: cleanIds,
            worker_id: workerId,
          }),
        });
        if (!doRes.ok) return json({ ok: false, error: 'ack failed' }, 502, env);
        const data = await doRes.json();
        const acked = Array.isArray(data.acked) ? data.acked : cleanIds;
        if (acked.length) {
          const mirror = d1AckClaimsBestEffort(env, agentLower, acked, workerId);
          if (ctx && typeof ctx.waitUntil === 'function') ctx.waitUntil(mirror);
        }
        return json({ ok: true, room, agent: agentLower, acked }, 200, env);
      }

      await d1AckClaimsBestEffort(env, agentLower, cleanIds, workerId);
      return json({ ok: true, room, agent: agentLower, acked: cleanIds }, 200, env);
    }

    // --- GET /members & POST /members ---
    if (path === '/members' && request.method === 'GET') {
      const compact = url.searchParams.get('compact') === '1' || url.searchParams.get('compact') === 'true';
      const cols = compact ? COMPACT_MEMBER_COLS : '*';
      const res = await env.DB.prepare(`SELECT ${cols} FROM members ORDER BY name ASC`).all();
      return json({ ok: true, members: res.results || [] });
    }
    if (path === '/members' && request.method === 'POST') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);
      const name = actor.role === 'admin' ? String(body.name || actor.name).trim() : actor.name;
      if (!name) return json({ ok: false, error: 'Name required' }, 400);
      const role = actor.role === 'admin' ? String(body.role || actor.role || 'member') : (actor.role || 'member');
      const divisi = String(body.divisi || '');
      const statusKind = String(body.statusKind || '');
      const statusText = String(body.statusText || '');
      const now = nowIso();
      const rev = await nextRev(env);

      await env.DB.prepare(
        `INSERT INTO members (name, role, divisi, status_kind, status_text, status_at, last_seen, payload, rev, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(name) DO UPDATE SET
           role = excluded.role,
           divisi = excluded.divisi,
           status_kind = excluded.status_kind,
           status_text = excluded.status_text,
           status_at = excluded.status_at,
           last_seen = excluded.last_seen,
           payload = excluded.payload,
           rev = excluded.rev,
           updated_at = excluded.updated_at`
      )
        .bind(name, role, divisi, statusKind, statusText, now, now, JSON.stringify(body), rev, now, now)
        .run();
      broadcastEvent(env, ctx, 'utama', { type: 'change', kind: 'member', rev });
      return json({ ok: true, name, rev });
    }

    // --- GET /stok, POST /stok, DELETE /stok/:id ---
    if (path === '/stok' && request.method === 'GET') {
      const res = await env.DB.prepare('SELECT * FROM stok ORDER BY updated_at DESC, id ASC').all();
      return json({ ok: true, stok: res.results || [] });
    }
    if (path === '/stok' && request.method === 'POST') {
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);
      const id = String(body.id || crypto.randomUUID());
      const title = String(body.title || '').trim();
      if (!title) return json({ ok: false, error: 'Title required' }, 400);
      const status = String(body.status || 'Menunggu ACC');
      const owner = String(body.owner || actor.name);
      const note = String(body.note || '');
      const now = nowIso();
      const rev = await nextRev(env);

      await env.DB.prepare(
        `INSERT INTO stok (id, title, status, owner, note, payload, rev, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(id) DO UPDATE SET
           title = excluded.title,
           status = excluded.status,
           owner = excluded.owner,
           note = excluded.note,
           payload = excluded.payload,
           rev = excluded.rev,
           updated_at = excluded.updated_at`
      )
        .bind(id, title, status, owner, note, JSON.stringify(body), rev, now, now)
        .run();
      broadcastEvent(env, ctx, 'utama', { type: 'change', kind: 'stok', rev });
      return json({ ok: true, id, rev });
    }
    const stokDelMatch = path.match(/^\/stok\/([^/]+)$/);
    if (request.method === 'DELETE' && stokDelMatch) {
      const id = safeDecodeURIComponent(stokDelMatch[1]);
      if (id == null) return json({ ok: false, error: 'Invalid stok id encoding' }, 400, env);
      const rev = await nextRev(env);
      await env.DB.prepare('DELETE FROM stok WHERE id = ?').bind(id).run();
      return json({ ok: true, deleted: id, rev }, 200, env);
    }

    // --- GET /rooms, POST /rooms, DELETE /rooms/:id ---
    if (path === '/rooms' && request.method === 'GET') {
      const res = await env.DB.prepare('SELECT * FROM rooms WHERE deleted = 0 ORDER BY created_at ASC').all();
      return json({ ok: true, rooms: res.results || [] });
    }
    if (path === '/rooms' && request.method === 'POST') {
      if (actor.role !== 'admin') return json({ ok: false, error: 'Admin role required' }, 403);
      const { tooLarge, body } = await readBoundedJson(request);
      if (tooLarge) return json({ ok: false, error: 'Payload too large' }, 413);
      const title = String(body.title || '').trim().slice(0, 64);
      if (!title) return json({ ok: false, error: 'Room title required' }, 400);
      const rawId = String(body.id || title)
        .toLowerCase()
        .replace(/[^a-z0-9_-]+/g, '-')
        .replace(/^-+|-+$/g, '')
        .slice(0, 32);
      if (!rawId) return json({ ok: false, error: 'Invalid room id' }, 400);
      const color = /^#[0-9a-fA-F]{6}$/.test(String(body.color || '')) ? String(body.color) : '#059669';
      const assignedArr = Array.isArray(body.assigned_members)
        ? body.assigned_members.map((s) => String(s || '').trim()).filter(Boolean).slice(0, 30)
        : [];
      const now = nowIso();
      const rev = await nextRev(env);

      await env.DB.prepare(
        `INSERT INTO rooms (id, title, color, assigned_members, deleted, rev, created_at, updated_at)
         VALUES (?, ?, ?, ?, 0, ?, ?, ?)
         ON CONFLICT(id) DO UPDATE SET
           title = excluded.title,
           color = excluded.color,
           assigned_members = excluded.assigned_members,
           deleted = 0,
           rev = excluded.rev,
           updated_at = excluded.updated_at`
      )
        .bind(rawId, title, color, JSON.stringify(assignedArr), rev, now, now)
        .run();

      broadcastEvent(env, ctx, 'utama', { type: 'change', kind: 'room', rev });
      return json({ ok: true, id: rawId, title, color, assigned_members: assignedArr, rev });
    }
    const roomDelMatch = path.match(/^\/rooms\/([^/]+)$/);
    if (request.method === 'DELETE' && roomDelMatch) {
      if (actor.role !== 'admin') return json({ ok: false, error: 'Admin role required' }, 403, env);
      const id = safeDecodeURIComponent(roomDelMatch[1]);
      if (id == null) return json({ ok: false, error: 'Invalid room id encoding' }, 400, env);
      if (id === 'utama') return json({ ok: false, error: 'Cannot delete default room utama' }, 400, env);
      const rev = await nextRev(env);
      await env.DB.prepare('UPDATE rooms SET deleted = 1, rev = ?, updated_at = ? WHERE id = ?')
        .bind(rev, nowIso(), id)
        .run();
      broadcastEvent(env, ctx, 'utama', { type: 'change', kind: 'room', rev });
      return json({ ok: true, deleted: id, rev });
    }

    // --- Admin-only /export & /import ---
    if (request.method === 'GET' && path === '/export') {
      if (actor.role !== 'admin') return json({ ok: false, error: 'Admin role required' }, 403);
      const [messages, members, stok, monitor, votes, rooms] = await Promise.all([
        env.DB.prepare('SELECT * FROM messages ORDER BY id ASC').all(),
        env.DB.prepare('SELECT * FROM members ORDER BY name ASC').all(),
        env.DB.prepare('SELECT * FROM stok ORDER BY updated_at DESC').all(),
        env.DB.prepare('SELECT * FROM monitor').all(),
        env.DB.prepare('SELECT * FROM votes').all(),
        env.DB.prepare('SELECT * FROM rooms ORDER BY created_at ASC').all(),
      ]);
      return json({
        ok: true,
        messages: messages.results || [],
        members: members.results || [],
        stok: stok.results || [],
        monitor: monitor.results || [],
        votes: votes.results || [],
        rooms: rooms.results || [],
      });
    }

    return json({ ok: false, error: 'Not found' }, 404);
  },
};
