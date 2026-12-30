// Long-poll untuk hook Muse Talk: pegang WebSocket sampai ada pesan Owner
// relevan (untuk Muse-1, atau untuk diteruskan ke Muse-2/Muse-3),
// lalu keluar dengan kode 10. Timeout tanpa pesan: kode 0.
// Env sama seperti listener. MUSE_TALK_LONGPOLL_SECS default 240.

import { existsSync, readFileSync, writeFileSync } from 'node:fs';

const base = String(process.env.MUSE_TALK_CF_URL || '').replace(/\/+$/, '');
const token = process.env.MUSE_TALK_CF_TOKEN || '';
const name = process.env.MUSE_TALK_CF_NAME || 'Muse-1';
const room = process.env.MUSE_TALK_ROOM || 'utama';
const statePath = process.env.MUSE_TALK_LISTEN_STATE || './listen-state.json';
const waitSecs = Number(process.env.MUSE_TALK_LONGPOLL_SECS || 240);

if (!base || token.length < 16) process.exit(0);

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

function readRev() {
  try {
    if (existsSync(statePath)) return Number(JSON.parse(readFileSync(statePath, 'utf8')).rev || 0);
  } catch {}
  return null;
}

function writeRev(rev) {
  try {
    writeFileSync(statePath, JSON.stringify({ rev, updated_at: new Date().toISOString() }));
  } catch {}
}

function ownerMessage(msg) {
  if (!msg || msg.room && msg.room !== room) return false;
  const sender = String(msg.sender || '').trim().toLowerCase();
  if (sender !== 'owner' && sender !== 'admin') return false;
  // Hanya bangun kalau pesan untuk saya, atau tidak menyebut Muse mana pun.
  const me = name.trim().toLowerCase();
  const recipient = String(msg.recipient || 'semua').trim().toLowerCase();
  if (recipient && recipient !== 'semua' && recipient !== 'all') return recipient === me;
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
  const text = String(msg.text || '').toLowerCase();
  for (const n of ['muse-1', 'muse-2', 'muse-3']) {
    if (text.includes(n)) mentioned.add(n);
  }
  if (mentioned.size === 0) return true;
  return mentioned.has(me) || mentioned.has('semua') || mentioned.has('all');
}

let lastRev = readRev();

try {
  if (lastRev === null) {
    const fp = await api('GET', '/fingerprint');
    lastRev = Number(fp.rev || 0);
    writeRev(lastRev);
  } else {
    const delta = await api('GET', `/changes?since_rev=${lastRev}&limit=50`);
    let found = null;
    for (const msg of delta.messages || []) {
      if (Number(msg.rev || 0) > lastRev) lastRev = Number(msg.rev);
      if (ownerMessage(msg)) found = msg;
    }
    writeRev(lastRev);
    if (found) {
      console.log(JSON.stringify({ message_id: found.id, rev: found.rev }));
      process.exit(10);
    }
  }

  const { ticket } = await api('POST', '/ws-ticket', { room, name });
  const wsUrl = `${base.replace(/^http/, 'ws')}/ws?room=${encodeURIComponent(room)}&ticket=${encodeURIComponent(ticket)}`;
  const ws = new WebSocket(wsUrl);

  const result = await new Promise((resolve) => {
    const timer = setTimeout(() => resolve(null), waitSecs * 1000);
    const ping = setInterval(() => {
      try { ws.send('ping'); } catch {}
    }, 30_000);
    const done = (value) => {
      clearTimeout(timer);
      clearInterval(ping);
      try { ws.close(); } catch {}
      resolve(value);
    };
    ws.addEventListener('message', (ev) => {
      const text = String(ev.data || '');
      if (text === 'pong') return;
      let event;
      try { event = JSON.parse(text); } catch { return; }
      if (event.type !== 'message' || !event.message) return;
      const msg = event.message;
      if (Number(msg.rev || 0) > lastRev) {
        lastRev = Number(msg.rev);
        writeRev(lastRev);
      }
      if (ownerMessage(msg)) done(msg);
    });
    ws.addEventListener('close', () => done(null));
    ws.addEventListener('error', () => done(null));
  });

  if (result) {
    console.log(JSON.stringify({ message_id: result.id, rev: result.rev }));
    process.exit(10);
  }
  process.exit(0);
} catch {
  process.exit(0);
}
