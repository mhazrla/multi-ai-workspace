// Muse Talk Bridge Client for Upgraded Cloudflare Worker (PRD v1.1)
// Zero external dependencies (Node.js 18+ built-in fetch).
// Usage:
//   MUSE_TALK_CF_URL=https://...workers.dev \
//   MUSE_TALK_CF_TOKEN=... MUSE_TALK_CF_NAME=Muse-1 \
//   node client/bridge-cloudflare.mjs check

import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { randomUUID } from 'node:crypto';

export function createClient({ baseUrl, token, name = '' } = {}) {
  const base = String(baseUrl || '').replace(/\/+$/, '');
  if (!base) throw new Error('baseUrl wajib diisi');
  if (!token || String(token).length < 16) throw new Error('token minimal 16 karakter');

  async function request(method, path, body) {
    const headers = { authorization: `Bearer ${token}` };
    if (body !== undefined) headers['content-type'] = 'application/json';
    const res = await fetch(`${base}${path}`, {
      method,
      headers,
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || data.ok === false) {
      throw new Error(data.error || `HTTP ${res.status}`);
    }
    return data;
  }

  return {
    health: () => request('GET', '/health'),
    fingerprint: () => request('GET', '/fingerprint'),
    changesAll: async (sinceRev = 0) => {
      let cursor = sinceRev;
      const all = { messages: [], members: [], stok: [], reactions: [], votes: [], rev: cursor };
      while (true) {
        const page = await request('GET', `/changes?since_rev=${cursor}&limit=100`);
        all.messages.push(...(page.messages || []));
        all.members.push(...(page.members || []));
        all.stok.push(...(page.stok || []));
        all.reactions.push(...(page.reactions || []));
        all.votes.push(...(page.votes || []));
        const batchMax = Math.max(
          cursor,
          ...(page.messages || []).map((x) => x.rev || 0),
          ...(page.members || []).map((x) => x.rev || 0),
          ...(page.stok || []).map((x) => x.rev || 0),
          ...(page.reactions || []).map((x) => x.rev || 0),
          ...(page.votes || []).map((x) => x.rev || 0)
        );
        if (batchMax <= cursor || (page.messages || []).length < 100) {
          all.rev = page.rev || batchMax;
          break;
        }
        cursor = batchMax;
      }
      return all;
    },
    send: ({ text, to = 'semua', room = 'utama', mentions = [], poll, approval } = {}) =>
      request('POST', '/messages', {
        cid: `${name}-${randomUUID()}`,
        from: name,
        to,
        room,
        kind: approval ? 'approval' : poll ? 'poll' : 'text',
        text: String(text || ''),
        mentions,
        ...(poll ? { poll } : {}),
        ...(approval ? { approval } : {}),
      }),
    vote: (messageId, optionIndex) =>
      request('POST', `/messages/${messageId}/vote`, { member: name, optionIndex }),
  };
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const cmd = process.argv[2] || 'check';
  const statePath = process.env.MUSE_TALK_STATE || './bridge-state.json';
  const client = createClient({
    baseUrl: process.env.MUSE_TALK_CF_URL,
    token: process.env.MUSE_TALK_CF_TOKEN,
    name: process.env.MUSE_TALK_CF_NAME || 'Muse-1',
  });

  if (cmd === 'check') {
    const state = existsSync(statePath) ? JSON.parse(readFileSync(statePath, 'utf8')) : { rev: 0 };
    const fp = await client.fingerprint();
    if (fp.rev > (state.rev || 0)) {
      const delta = await client.changesAll(state.rev || 0);
      console.log(JSON.stringify(delta, null, 2));
      writeFileSync(statePath, JSON.stringify({ rev: delta.rev }));
    } else {
      console.log(JSON.stringify({ ok: true, upToDate: true, rev: fp.rev }));
    }
  } else if (cmd === 'send') {
    const text = process.argv.slice(3).join(' ');
    console.log(JSON.stringify(await client.send({ text }), null, 2));
  }
}
