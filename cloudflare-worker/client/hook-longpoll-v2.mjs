#!/usr/bin/env node
// Hook long-poll v2: TANPA auth/token. Hanya dengar nomor rev publik.
// Exit 10 + JSON {rev} bila rev naik dari state; exit 0 bila timeout/close.
// Env: MUSE_TALK_CF_URL, MUSE_TALK_ROOM, MUSE_TALK_REV_STATE, MUSE_TALK_LONGPOLL_SECS
import { readFileSync, writeFileSync } from 'node:fs';

const base = (process.env.MUSE_TALK_CF_URL || '').replace(/\/+$/, '');
const room = process.env.MUSE_TALK_ROOM || 'utama';
const statePath = process.env.MUSE_TALK_REV_STATE || 'rev-state.json';
const waitSecs = Number(process.env.MUSE_TALK_LONGPOLL_SECS || 240);
if (!base) process.exit(0);

let lastRev = 0;
try { lastRev = Number(JSON.parse(readFileSync(statePath, 'utf8')).rev || 0); } catch {}
const save = (rev) => { try { writeFileSync(statePath, JSON.stringify({ rev })); } catch {} };

async function currentRev() {
  const r = await fetch(`${base}/rev`);
  const j = await r.json();
  return Number(j.rev || 0);
}

const rev0 = await currentRev().catch(() => null);
if (rev0 === null) process.exit(0);
if (!lastRev) { save(rev0); lastRev = rev0; }
if (rev0 > lastRev) { save(rev0); console.log(JSON.stringify({ rev: rev0 })); process.exit(10); }

const wsUrl = base.replace(/^http/, 'ws') + `/ws-public?room=${encodeURIComponent(room)}`;
const ws = new WebSocket(wsUrl);
let done = false;
const finish = (code, rev) => {
  if (done) return; done = true;
  if (code === 10) { save(rev); console.log(JSON.stringify({ rev })); }
  try { ws.close(); } catch {}
  process.exit(code);
};
const timer = setTimeout(() => finish(0), waitSecs * 1000);
const ping = setInterval(() => { try { ws.send('ping'); } catch {} }, 30000);
ws.onmessage = (ev) => {
  try {
    const m = JSON.parse(String(ev.data));
    if (m.type === 'rev' && Number(m.rev) > lastRev) { clearTimeout(timer); clearInterval(ping); finish(10, Number(m.rev)); }
  } catch {}
};
ws.onclose = () => { clearTimeout(timer); clearInterval(ping); finish(0); };
ws.onerror = () => { clearTimeout(timer); clearInterval(ping); finish(0); };
