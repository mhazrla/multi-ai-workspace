#!/usr/bin/env node
// Hook long-poll v3: pakai /ws terautentikasi + filter anti-loop + payload pesan langsung di stdout.
// Exit 10 + JSON { rev, room, messages } bila ada pesan Owner relevan (agent cukup langsung `send`).
// Exit 0 bila timeout / putus / tidak ada pesan relevan.
//
// Env:
//   MUSE_TALK_CF_URL       https://...workers.dev
//   MUSE_TALK_CF_TOKEN     token ruangan/member (jangan pernah di-log)
//   MUSE_TALK_CF_NAME      Bimo / Dono / Cahyo
//   MUSE_TALK_ROOM         utama (default)
//   MUSE_TALK_REV_STATE    path state rev (default rev-state.json)
//   MUSE_TALK_LONGPOLL_SECS  durasi tunggu detik (default 240)
//   MUSE_TALK_IGNORE_SENDERS  daftar nama pengirim yang diabaikan (opsional, otomatis ditambah role=agent dari /members)
//   MUSE_TALK_DIVISI       tag/divisi opsional dipisah koma (mis. Konten,Teknis)
//   MUSE_TALK_INFLIGHT_SECS  TTL dedupe per message.id dalam detik (default 120)
//   MUSE_TALK_DEBOUNCE_SECS  jeda gabung pesan beruntun dalam detik (default 3)

import { readFileSync, writeFileSync } from 'node:fs';

const base = String(process.env.MUSE_TALK_CF_URL || '').replace(/\/+$/, '');
const token = String(process.env.MUSE_TALK_CF_TOKEN || '').trim();
const name = String(process.env.MUSE_TALK_CF_NAME || 'Muse-1').trim();
const room = String(process.env.MUSE_TALK_ROOM || 'utama').trim();
const statePath = process.env.MUSE_TALK_REV_STATE || 'rev-state.json';
const waitSecs = Math.max(10, Number(process.env.MUSE_TALK_LONGPOLL_SECS || 240));
const inFlightMs = Math.max(15, Number(process.env.MUSE_TALK_INFLIGHT_SECS || 120)) * 1000;
const debounceMs = Math.max(0, Number(process.env.MUSE_TALK_DEBOUNCE_SECS ?? 3)) * 1000;

if (!base || token.length < 16) process.exit(0);

const myNameLower = name.toLowerCase();
const ignoredSenders = new Set([myNameLower, 'muse-1', 'muse-2', 'muse-3', 'muse-4', 'muse-5']);
for (const s of String(process.env.MUSE_TALK_IGNORE_SENDERS || '').split(',')) {
  const n = s.trim().toLowerCase();
  if (n) ignoredSenders.add(n);
}

const explicitDivisi = String(process.env.MUSE_TALK_DIVISI || '').trim();
const divisiTags = new Set();
function addDivisiTags(raw) {
  for (const part of String(raw || '').split(',')) {
    const t = part.trim().toLowerCase();
    if (!t) continue;
    divisiTags.add(t);
    divisiTags.add(t.replace(/\s+/g, '-'));
  }
}
addDivisiTags(explicitDivisi);

function syncMembers(membersList) {
  if (!Array.isArray(membersList)) return;
  for (const m of membersList) {
    const mName = String(m?.name || '').trim().toLowerCase();
    if (!mName) continue;
    if (String(m?.role || '').trim().toLowerCase() === 'agent' || mName === myNameLower) {
      ignoredSenders.add(mName);
    }
    if (mName === myNameLower && !explicitDivisi && typeof m?.divisi === 'string') {
      addDivisiTags(m.divisi);
    }
  }
}

let lastRev = 0;
let inFlight = {};
try {
  const parsed = JSON.parse(readFileSync(statePath, 'utf8'));
  lastRev = Number(parsed?.rev || 0);
  if (parsed?.inFlight && typeof parsed.inFlight === 'object') {
    inFlight = parsed.inFlight;
  }
} catch {}

function pruneInFlight() {
  const now = Date.now();
  for (const [k, exp] of Object.entries(inFlight)) {
    if (Number(exp) <= now) delete inFlight[k];
  }
}

function saveRev(rev = lastRev) {
  pruneInFlight();
  try {
    writeFileSync(statePath, JSON.stringify({ rev, inFlight }));
  } catch {}
}

function isInFlight(msg) {
  if (!msg || msg.id == null) return false;
  return Number(inFlight[String(msg.id)] || 0) > Date.now();
}

function markInFlight(msgs) {
  const exp = Date.now() + inFlightMs;
  for (const m of msgs) {
    if (m && m.id != null) inFlight[String(m.id)] = exp;
  }
}

async function api(method, path, body) {
  const res = await fetch(`${base}${path}`, {
    method,
    headers: {
      authorization: `Bearer ${token}`,
      ...(body !== undefined ? { 'content-type': 'application/json' } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || data.ok === false) throw new Error(data.error || `HTTP ${res.status}`);
  return data;
}

function isRelevant(msg) {
  if (!msg || Number(msg.deleted || 0) === 1) return false;
  const senderLower = String(msg.sender || '').trim().toLowerCase();
  if (!senderLower || ignoredSenders.has(senderLower)) return false;
  if (msg.room && msg.room !== room) return false;

  const recipientLower = String(msg.recipient || 'semua').trim().toLowerCase();
  if (recipientLower && recipientLower !== 'semua' && recipientLower !== 'all') {
    return recipientLower === myNameLower || divisiTags.has(recipientLower);
  }

  const mentioned = new Set();
  try {
    const parsed = Array.isArray(msg.mentions) ? msg.mentions : JSON.parse(msg.mentions || '[]');
    if (Array.isArray(parsed)) {
      for (const m of parsed) {
        const norm = String(m || '').replace(/^@/, '').trim().toLowerCase();
        if (norm) mentioned.add(norm);
      }
    }
  } catch {}

  for (const match of String(msg.text || '').matchAll(/@([A-Za-z0-9._-]+)/g)) {
    const norm = String(match[1] || '').trim().toLowerCase();
    if (norm) mentioned.add(norm);
  }

  if (mentioned.size > 0) {
    if (mentioned.has(myNameLower) || mentioned.has('semua') || mentioned.has('all')) return true;
    for (const tag of divisiTags) {
      if (mentioned.has(tag)) return true;
    }
    return false;
  }
  return true;
}

function compactMsg(m) {
  return {
    id: m.id,
    sender: m.sender,
    text: m.text,
    created_at: m.created_at,
  };
}

// 0. Sinkron daftar agent & divisi dari /members (anti-loop otomatis, bebas nama Owner)
try {
  const mRes = await api('GET', '/members');
  syncMembers(mRes.members);
} catch {}

// 1. Catch-up awal sebelum buka WebSocket
try {
  if (!lastRev) {
    const fp = await api('GET', '/fingerprint');
    lastRev = Number(fp.rev || 0);
    saveRev(lastRev);
  } else {
    const delta = await api('GET', `/changes?since_rev=${lastRev}&limit=50`);
    if (Array.isArray(delta.members) && delta.members.length > 0) {
      syncMembers(delta.members);
    }
    const nextRev = Number(delta.rev || lastRev);
    if (nextRev > lastRev) {
      lastRev = nextRev;
      saveRev(lastRev);
    }
    const hits = (delta.messages || []).filter((m) => isRelevant(m) && !isInFlight(m));
    if (hits.length > 0) {
      markInFlight(hits);
      saveRev(lastRev);
      console.log(JSON.stringify({ rev: lastRev, room, messages: hits.map(compactMsg) }));
      process.exit(10);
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
let debounceTimer = null;

function finish(code, payload) {
  if (done) return;
  done = true;
  clearTimeout(connectTimer);
  clearTimeout(timer);
  clearTimeout(debounceTimer);
  clearInterval(ping);
  if (code === 10 && payload) {
    console.log(JSON.stringify(payload));
  }
  try {
    ws.close();
  } catch {}
  process.exit(code);
}

function flushOrExit() {
  if (pendingHits.length > 0) {
    finish(10, { rev: lastRev, room, messages: pendingHits.map(compactMsg) });
  } else {
    finish(0);
  }
}

const connectTimer = setTimeout(() => flushOrExit(), 10_000);
const timer = setTimeout(() => flushOrExit(), waitSecs * 1000);
const ping = setInterval(() => {
  if (Date.now() - lastPong > 35_000) {
    flushOrExit();
    return;
  }
  try {
    ws.send('ping');
  } catch {}
}, 15_000);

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
  if (event.type === 'message' && event.message) {
    const msgRev = Number(event.rev || event.message.rev || 0);
    if (msgRev > lastRev) {
      lastRev = msgRev;
      saveRev(lastRev);
    }
    if (isRelevant(event.message) && !isInFlight(event.message)) {
      markInFlight([event.message]);
      saveRev(lastRev);
      if (!pendingHits.some((m) => m.id === event.message.id)) {
        pendingHits.push(event.message);
      }
      if (debounceMs === 0) {
        flushOrExit();
        return;
      }
      clearTimeout(debounceTimer);
      debounceTimer = setTimeout(() => flushOrExit(), debounceMs);
    }
  }
};

ws.onclose = () => flushOrExit();
ws.onerror = () => flushOrExit();
