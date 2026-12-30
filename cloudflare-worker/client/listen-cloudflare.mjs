// Muse Talk WebSocket listener (zero dependencies, Node 22+ global WebSocket).
// Menjaga koneksi ke /ws, menyaring pesan Owner yang relevan, menulisnya ke
// inbox JSONL lokal. Agent dibangunkan terpisah (hook) saat inbox terisi.
//
// Env:
//   MUSE_TALK_CF_URL    https://...workers.dev
//   MUSE_TALK_CF_TOKEN  token ruangan/member
//   MUSE_TALK_CF_NAME   Muse-1
//   MUSE_TALK_ROOM      utama (default)
//   MUSE_TALK_ROOMS     daftar room dipisah koma, atau 'auto' untuk ikut semua room yang di-assign ke agen ini
//   MUSE_TALK_INBOX     path inbox JSONL (default ./muse-talk-inbox.jsonl)
//   MUSE_TALK_LISTEN_STATE  path state rev listener (default ./listen-state.json)
//   MUSE_TALK_HEARTBEAT path heartbeat JSON (opsional)
//   MUSE_TALK_OWNER_NAMES daftar nama pengirim Owner/Admin dipisah koma (default Owner,Admin)
//   MUSE_TALK_DIVISI    tag/divisi agen ini (opsional, otomatis sinkron dari /members jika kosong)

import { appendFileSync, existsSync, readFileSync, writeFileSync } from 'node:fs';

const base = String(process.env.MUSE_TALK_CF_URL || '').replace(/\/+$/, '');
const token = process.env.MUSE_TALK_CF_TOKEN || '';
const name = process.env.MUSE_TALK_CF_NAME || 'Muse-1';
const room = process.env.MUSE_TALK_ROOM || 'utama';
const roomsEnv = String(process.env.MUSE_TALK_ROOMS || '').trim();
const inboxPath = process.env.MUSE_TALK_INBOX || './muse-talk-inbox.jsonl';
const statePath = process.env.MUSE_TALK_LISTEN_STATE || './listen-state.json';
const heartbeatPath = process.env.MUSE_TALK_HEARTBEAT || '';
const ownerNames = new Set(
  String(process.env.MUSE_TALK_OWNER_NAMES || 'Owner,Admin')
    .split(',')
    .map((s) => s.trim().toLowerCase())
    .filter(Boolean)
);
const myNameLower = name.trim().toLowerCase();
const explicitDivisi = String(process.env.MUSE_TALK_DIVISI || '').trim();
let myDivisiRaw = explicitDivisi;

function getMyDivisiTags() {
  const tags = new Set();
  for (const part of String(myDivisiRaw || '').split(',')) {
    const trimmed = part.trim().toLowerCase();
    if (!trimmed) continue;
    tags.add(trimmed);
    tags.add(trimmed.replace(/\s+/g, '-'));
  }
  return tags;
}

function syncMyDivisi(membersList) {
  if (explicitDivisi || !Array.isArray(membersList)) return;
  const me = membersList.find((m) => String(m?.name || '').trim().toLowerCase() === myNameLower);
  if (me && typeof me.divisi === 'string') {
    const next = me.divisi.trim();
    if (next !== myDivisiRaw) {
      myDivisiRaw = next;
      log('divisi aktif:', myDivisiRaw || '(kosong)');
    }
  }
}

if (!base || token.length < 16) {
  console.error('MUSE_TALK_CF_URL / MUSE_TALK_CF_TOKEN wajib diisi');
  process.exit(2);
}

function log(...args) {
  console.log(new Date().toISOString(), ...args);
}

function readState() {
  try {
    if (existsSync(statePath)) return JSON.parse(readFileSync(statePath, 'utf8'));
  } catch {}
  return null;
}

function writeState(rev) {
  writeFileSync(statePath, JSON.stringify({ rev, updated_at: new Date().toISOString() }));
}

function heartbeat(status) {
  if (!heartbeatPath) return;
  try {
    writeFileSync(
      heartbeatPath,
      JSON.stringify({ status, name, room, at: new Date().toISOString() })
    );
  } catch {}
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

let lastRev = readState()?.rev ?? null;
const seenIds = new Set();

function relevant(msg, targetRoom) {
  if (!msg) return false;
  const senderLower = String(msg.sender || '').trim().toLowerCase();
  if (!senderLower || senderLower === myNameLower || !ownerNames.has(senderLower)) return false;
  if (msg.room && msg.room !== targetRoom) return false;

  const recipientLower = String(msg.recipient || 'semua').trim().toLowerCase();
  const divisiTags = getMyDivisiTags();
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

  const text = String(msg.text || '');
  for (const match of text.matchAll(/@([A-Za-z0-9._-]+)/g)) {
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

function handleMessage(msg, targetRoom) {
  if (!msg) return;
  const rev = Number(msg.rev || 0);
  if (rev && lastRev !== null && rev <= lastRev) return;
  if (msg.id != null) {
    if (seenIds.has(msg.id)) return;
    seenIds.add(msg.id);
    if (seenIds.size > 500) {
      let drop = 250;
      for (const id of seenIds) {
        seenIds.delete(id);
        if (--drop <= 0) break;
      }
    }
  }
  if (rev && (lastRev === null || rev > lastRev)) {
    lastRev = rev;
    writeState(rev);
  }
  if (!relevant(msg, targetRoom)) return;
  appendFileSync(
    inboxPath,
    JSON.stringify({ rev, message: msg, received_at: new Date().toISOString() }) + '\n'
  );
  log('inbox', targetRoom, msg.id, String(msg.text || '').slice(0, 80));
  heartbeat('message');
}

async function catchUp(targetRoom) {
  if (lastRev === null) {
    const fp = await api('GET', '/fingerprint');
    lastRev = Number(fp.rev || 0);
    writeState(lastRev);
    log('state awal rev', lastRev);
    return;
  }
  const delta = await api('GET', `/changes?since_rev=${lastRev}&limit=100`);
  if (Array.isArray(delta.members) && delta.members.length > 0) {
    syncMyDivisi(delta.members);
  }
  for (const msg of delta.messages || []) {
    handleMessage(msg, msg.room || targetRoom);
  }
  if (Number(delta.rev || 0) > lastRev) {
    lastRev = Number(delta.rev);
    writeState(lastRev);
  }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function resolveRooms() {
  const mode = (roomsEnv || room).trim();
  if (mode.toLowerCase() === 'auto') {
    try {
      const res = await api('GET', '/rooms');
      const matched = (res.rooms || [])
        .filter((r) => {
          let assigned = [];
          try {
            assigned = Array.isArray(r.assigned_members)
              ? r.assigned_members
              : JSON.parse(r.assigned_members || '[]');
          } catch {}
          if (!Array.isArray(assigned) || assigned.length === 0) return true;
          return assigned.some((m) => String(m || '').trim().toLowerCase() === myNameLower);
        })
        .map((r) => r.id)
        .filter(Boolean);
      if (matched.length > 0) return matched;
    } catch (err) {
      log('gagal fetch /rooms, fallback ke utama:', err.message);
    }
    return ['utama'];
  }
  const list = mode
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);
  return list.length > 0 ? Array.from(new Set(list)) : ['utama'];
}

async function connectOnce(targetRoom) {
  await catchUp(targetRoom);
  const { ticket } = await api('POST', '/ws-ticket', { room: targetRoom, name });
  const wsUrl = `${base.replace(/^http/, 'ws')}/ws?room=${encodeURIComponent(targetRoom)}&ticket=${encodeURIComponent(ticket)}`;
  const ws = new WebSocket(wsUrl);

  await new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('ws connect timeout')), 15_000);
    ws.addEventListener('open', () => {
      clearTimeout(timer);
      resolve();
    });
    ws.addEventListener('error', () => {
      clearTimeout(timer);
      reject(new Error('ws connect error'));
    });
  });

  log('terhubung sebagai', name, 'room', targetRoom, 'rev', lastRev);
  heartbeat('connected');

  let lastPong = Date.now();
  const pingTimer = setInterval(() => {
    if (Date.now() - lastPong > 75_000) {
      log('pong timeout, reconnect', targetRoom);
      try { ws.close(); } catch {}
      return;
    }
    try { ws.send('ping'); } catch {}
    heartbeat('connected');
  }, 30_000);

  try {
    await new Promise((resolve) => {
      ws.addEventListener('message', (ev) => {
        const text = String(ev.data || '');
        if (text === 'pong') {
          lastPong = Date.now();
          return;
        }
        let event;
        try {
          event = JSON.parse(text);
        } catch {
          return;
        }
        if (event.type === 'message') handleMessage(event.message, targetRoom);
        else if (event.type === 'hello') log('hello', event.name, event.room);
      });
      ws.addEventListener('close', () => resolve());
      ws.addEventListener('error', () => resolve());
    });
  } finally {
    clearInterval(pingTimer);
    heartbeat('disconnected');
  }
}

async function watchRoom(targetRoom) {
  let backoff = 1_000;
  for (;;) {
    try {
      await connectOnce(targetRoom);
      backoff = 1_000;
      log('koneksi tertutup, reconnect', targetRoom);
    } catch (err) {
      log('error', targetRoom, err.message, `retry ${Math.round(backoff / 1000)}s`);
      heartbeat('error');
    }
    await sleep(backoff);
    backoff = Math.min(backoff * 2, 30_000);
  }
}

if (!explicitDivisi) {
  try {
    const mRes = await api('GET', '/members');
    syncMyDivisi(mRes.members);
  } catch {}
}

const roomsToWatch = await resolveRooms();
log('memantau rooms:', roomsToWatch.join(', '));
await Promise.all(roomsToWatch.map((r) => watchRoom(r)));
