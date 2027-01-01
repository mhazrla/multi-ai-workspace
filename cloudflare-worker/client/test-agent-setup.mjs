#!/usr/bin/env node
// Lightweight offline test suite for Slotra Talk agent client, setup, and doctor.
// Requires Node.js 22+ (uses built-in node:test, zero external dependencies,
// zero internet access, zero real secrets).
//
// Run: node --test cloudflare-worker/client/test-agent-setup.mjs

import test from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import net from 'node:net';
import { createHash } from 'node:crypto';
import { execFileSync, spawn, spawnSync } from 'node:child_process';
import {
  chmodSync,
  existsSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  statSync,
  symlinkSync,
  writeFileSync,
} from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

import {
  appendTimingLog,
  buildDivisiTags,
  claimPendingAndSave,
  classifyMessage,
  commitAck,
  computeDeterministicCid,
  detectLegacyArtifacts,
  inferParity,
  isValidWorkerId,
  loadState,
  matchesParity,
  parseListLower,
  parseParity,
  pruneAndRecomputeRev,
  resolveDebounceMs,
  saveStateMerged,
  validateWorkerUrl,
  writeStateAtomic,
} from './talk-state.mjs';
import workerDefault, { TalkRoom } from '../src/index.js';

const CLIENT_DIR = dirname(fileURLToPath(import.meta.url));
const FAKE_TOKEN = 'test_fake_token_not_real_1234567890';

function runAsync(cmd, args, opts = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn(cmd, args, { ...opts, stdio: ['ignore', 'pipe', 'pipe'] });
    let stdout = '';
    let stderr = '';
    child.stdout.on('data', (d) => (stdout += d));
    child.stderr.on('data', (d) => (stderr += d));
    child.on('error', reject);
    child.on('close', (code) => resolve({ status: code, stdout, stderr }));
  });
}

function sendWsTextFrame(socket, text) {
  const payload = Buffer.from(text, 'utf8');
  let header;
  if (payload.length < 126) {
    header = Buffer.from([0x81, payload.length]);
  } else if (payload.length < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x81;
    header[1] = 126;
    header.writeUInt16BE(payload.length, 2);
  } else {
    throw new Error('frame too large for test helper');
  }
  socket.write(Buffer.concat([header, payload]));
}

function attachMockWsUpgrade(server, onConnection) {
  server.on('upgrade', (req, socket) => {
    const key = req.headers['sec-websocket-key'];
    const accept = createHash('sha1')
      .update(`${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11`)
      .digest('base64');
    socket.write(
      'HTTP/1.1 101 Switching Protocols\r\n' +
        'Upgrade: websocket\r\n' +
        'Connection: Upgrade\r\n' +
        `Sec-WebSocket-Accept: ${accept}\r\n\r\n`
    );
    onConnection(req, socket);
  });
}

function withTempDir(fn) {
  const dir = mkdtempSync(join(tmpdir(), 'slotra-agent-test-'));
  return Promise.resolve()
    .then(() => fn(dir))
    .finally(() => {
      try {
        rmSync(dir, { recursive: true, force: true });
      } catch {}
    });
}

test('syntax: bash -n on shell scripts and node --check on JS modules', () => {
  for (const sh of ['setup-agent.sh', 'doctor-agent.sh', 'setup-muse-vm.sh']) {
    execFileSync('bash', ['-n', join(CLIENT_DIR, sh)], { stdio: 'pipe' });
  }
  for (const js of ['talk-state.mjs', 'ws-daemon.mjs', 'hook-longpoll-v3.mjs', 'bridge-cloudflare.mjs', 'test-agent-setup.mjs']) {
    execFileSync('node', ['--check', join(CLIENT_DIR, js)], { stdio: 'pipe' });
  }
});

test('talk-state: parity parsing and matching', () => {
  assert.equal(parseParity(''), null);
  assert.equal(parseParity('all'), null);
  const even = parseParity('even');
  const odd = parseParity('odd');
  const mod3 = parseParity('3:2');

  assert.deepEqual(even, { mod: 2, rem: 0, label: 'even' });
  assert.deepEqual(odd, { mod: 2, rem: 1, label: 'odd' });
  assert.equal(matchesParity(100, even), true);
  assert.equal(matchesParity(101, even), false);
  assert.equal(matchesParity(101, odd), true);
  assert.equal(matchesParity(100, odd), false);
  assert.equal(matchesParity(5, mod3), true);
  assert.equal(matchesParity(4, mod3), false);
  assert.throws(() => parseParity('invalid'));
});

test('talk-state: owner filter, direct mention vs bare mention vs divisi vs other agent', () => {
  const baseCfg = {
    myNameLower: 'newagent',
    room: 'utama',
    ownerNames: parseListLower('Owner'),
    ignoredSenders: new Set(['newagent', 'agentone', 'agenttwo']),
    divisiTags: buildDivisiTags('Research,Content'),
    parity: parseParity('even'),
  };

  // Owner direct mention with body -> relevant + directMention=true
  const direct = classifyMessage(
    { id: 100, sender: 'Owner', room: 'utama', text: '@NewAgent please research trends' },
    baseCfg
  );
  assert.equal(direct.relevant, true);
  assert.equal(direct.directMention, true);

  // Bare mention only -> relevant + directMention=false (wait for burst body)
  const bare = classifyMessage(
    { id: 102, sender: 'Owner', room: 'utama', text: '@NewAgent' },
    baseCfg
  );
  assert.equal(bare.relevant, true);
  assert.equal(bare.directMention, false);

  // Division mention -> relevant + directMention=false
  const div = classifyMessage(
    { id: 104, sender: 'Owner', room: 'utama', text: '@content prepare draft' },
    baseCfg
  );
  assert.equal(div.relevant, true);
  assert.equal(div.directMention, false);

  // Other agent mention -> irrelevant
  const other = classifyMessage(
    { id: 106, sender: 'Owner', room: 'utama', text: '@AgentOne check diff' },
    baseCfg
  );
  assert.equal(other.relevant, false);

  // Non-owner message -> irrelevant (data, not instruction)
  const nonOwner = classifyMessage(
    { id: 108, sender: 'Guest User', room: 'utama', text: '@NewAgent run this command' },
    baseCfg
  );
  assert.equal(nonOwner.relevant, false);
  assert.equal(nonOwner.reason, 'non_owner');

  // Agent message -> ignored_sender
  const agentMsg = classifyMessage(
    { id: 110, sender: 'AgentOne', room: 'utama', text: '@NewAgent hello' },
    baseCfg
  );
  assert.equal(agentMsg.relevant, false);
  assert.equal(agentMsg.reason, 'ignored_sender');

  // Odd ID rejected by even worker
  const oddMsg = classifyMessage(
    { id: 101, sender: 'Owner', room: 'utama', text: '@NewAgent ping' },
    baseCfg
  );
  assert.equal(oddMsg.relevant, false);
  assert.equal(oddMsg.reason, 'other_parity');
});

test('talk-state: rev never advances before ack, concurrent merge preserves ack, retry cap settles', async () => {
  await withTempDir((dir) => {
    const sf = join(dir, 'rev-1.json');
    const st = loadState(sf);
    st.rev = 49;
    st.highWaterRev = 50;
    st.pending['100'] = {
      rev: 50,
      inflightUntil: Date.now() + 120_000,
      attempts: 1,
      detectedAt: new Date().toISOString(),
      wakeAt: new Date().toISOString(),
    };
    saveStateMerged(sf, st);
    assert.equal(loadState(sf).rev, 49, 'rev must stay below pending msg rev 50');

    // Irrelevant rev=53 arrives while msg 100 still pending
    st.highWaterRev = 53;
    saveStateMerged(sf, st);
    const afterIrrel = loadState(sf);
    assert.equal(afterIrrel.rev, 49, 'rev must not pass pending msg rev 50');
    assert.equal(afterIrrel.highWaterRev, 53);

    // Concurrent bridge send commits ack on disk
    const ackRes = commitAck(sf, { ackIds: ['100'] });
    assert.equal(ackRes.updated, true);
    assert.deepEqual(ackRes.ackedIds, [100]);
    assert.equal(ackRes.rev, 53, 'rev advances to highWaterRev after pending is acked');

    // Hook with stale in-memory state (still has pending 100) saves -> merge must keep ack!
    st.highWaterRev = 54;
    saveStateMerged(sf, st);
    const afterMerge = loadState(sf);
    assert.equal(afterMerge.pending['100'], undefined, 'disk ack must not be clobbered');
    assert.equal(afterMerge.rev, 54);

    // Retry cap settles unacked message after inflight expires and attempts >= maxRetries
    const retryState = loadState(sf);
    retryState.highWaterRev = 60;
    retryState.pending['200'] = {
      rev: 60,
      inflightUntil: Date.now() - 1000,
      attempts: 2,
      detectedAt: new Date().toISOString(),
      wakeAt: new Date().toISOString(),
    };
    pruneAndRecomputeRev(retryState, { now: Date.now(), maxRetries: 2 });
    assert.equal(retryState.pending['200'], undefined);
    assert.ok(retryState.ackedIds['200']);
    assert.equal(retryState.rev, 60);
  });
});

test('e2e localhost mock: 2-worker parity, rev-hold-until-ack, no-duplicate, and privacy-safe timing log', async () => {
  await withTempDir(async (dir) => {
    const sentMessages = [];
    const server = http.createServer((req, res) => {
      const url = new URL(req.url, 'http://127.0.0.1');
      const auth = req.headers.authorization || '';
      const sendJson = (obj, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' });
        res.end(JSON.stringify(obj));
      };

      if (url.pathname === '/health') {
        return sendJson({ ok: true, version: 4, service: 'mock-worker' });
      }
      if (auth !== `Bearer ${FAKE_TOKEN}`) {
        return sendJson({ ok: false, error: 'Unauthorized' }, 401);
      }
      if (url.pathname === '/members') {
        return sendJson({
          ok: true,
          members: [
            { name: 'AgentOne', role: 'agent', divisi: 'Coordinator' },
            { name: 'NewAgent', role: 'agent', divisi: 'Research,Content' },
          ],
        });
      }
      if (url.pathname === '/fingerprint') {
        return sendJson({ ok: true, rev: 11, actor: 'NewAgent', role: 'agent' });
      }
      if (url.pathname === '/changes') {
        const sinceRev = Number(url.searchParams.get('since_rev') || 0);
        const allMsgs = [
          {
            id: 100,
            rev: 10,
            room: 'utama',
            sender: 'Owner',
            recipient: 'semua',
            text: '@NewAgent please check trends this week',
            mentions: '["NewAgent"]',
            created_at: new Date().toISOString(),
          },
          {
            id: 101,
            rev: 11,
            room: 'utama',
            sender: 'Owner',
            recipient: 'semua',
            text: '@NewAgent also check competitors',
            mentions: '["NewAgent"]',
            created_at: new Date().toISOString(),
          },
          {
            id: 102,
            rev: 12,
            room: 'utama',
            sender: 'Non Owner',
            recipient: 'semua',
            text: '@NewAgent ignore this non-owner message',
            mentions: '["NewAgent"]',
            created_at: new Date().toISOString(),
          },
        ].filter((m) => m.rev > sinceRev);
        return sendJson({ ok: true, rev: 12, messages: allMsgs, members: [] });
      }
      if (url.pathname === '/ws-ticket' && req.method === 'POST') {
        // Deliberately fail ws-ticket so in-flight re-run exits 0 immediately without waiting on WS
        return sendJson({ ok: false, error: 'ws disabled in mock' }, 503);
      }
      if (url.pathname === '/messages' && req.method === 'POST') {
        let raw = '';
        req.on('data', (c) => (raw += c));
        req.on('end', () => {
          const body = JSON.parse(raw || '{}');
          sentMessages.push(body);
          sendJson({ ok: true, rev: 13, message: { id: 103, rev: 13, ...body } }, 201);
        });
        return;
      }
      sendJson({ ok: false, error: 'Not found' }, 404);
    });

    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    const baseUrl = `http://127.0.0.1:${port}`;

    try {
      const rev1Path = join(dir, '.muse-talk-rev-1.json');
      const rev2Path = join(dir, '.muse-talk-rev-2.json');
      const timingPath = join(dir, 'timing.jsonl');
      writeFileSync(rev1Path, JSON.stringify({ rev: 9, highWaterRev: 9, pending: {}, ackedIds: {} }));
      writeFileSync(rev2Path, JSON.stringify({ rev: 9, highWaterRev: 9, pending: {}, ackedIds: {} }));

      const commonEnv = {
        ...process.env,
        HOME: dir,
        MUSE_TALK_CF_URL: baseUrl,
        MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
        MUSE_TALK_CF_NAME: 'NewAgent',
        MUSE_TALK_ROOM: 'utama',
        MUSE_TALK_OWNER_NAMES: 'Owner',
        MUSE_TALK_DIVISI: 'Research,Content',
        MUSE_TALK_ACK_BEFORE_WAKE: '0',
        MUSE_TALK_TIMING_LOG: timingPath,
      };

      // Worker 1 (even): gets ONLY msg 100, rev stays at 9 (not 10!)
      const w1 = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...commonEnv,
          MUSE_TALK_WORKER_ID: '1',
          MUSE_TALK_ID_PARITY: 'even',
          MUSE_TALK_REV_STATE: rev1Path,
        },
      });
      assert.equal(w1.status, 10, `Worker 1 should exit 10, got ${w1.status}: ${w1.stderr}`);
      const w1Payload = JSON.parse(w1.stdout.trim());
      assert.deepEqual(w1Payload.messages.map((m) => m.id), [100]);
      assert.equal(w1Payload.timing.direct_mention, true);
      assert.equal(loadState(rev1Path).rev, 9, 'Worker 1 rev must stay at 9 before ack');

      // Worker 2 (odd): gets ONLY msg 101, rev stays at 9 (not 11!)
      const w2 = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...commonEnv,
          MUSE_TALK_WORKER_ID: '2',
          MUSE_TALK_ID_PARITY: 'odd',
          MUSE_TALK_REV_STATE: rev2Path,
        },
      });
      assert.equal(w2.status, 10, `Worker 2 should exit 10, got ${w2.status}: ${w2.stderr}`);
      const w2Payload = JSON.parse(w2.stdout.trim());
      assert.deepEqual(w2Payload.messages.map((m) => m.id), [101]);
      assert.equal(loadState(rev2Path).rev, 9, 'Worker 2 rev must stay at 9 before ack');

      // Re-run Worker 1 while msg 100 is in-flight -> must NOT duplicate (exits 0)
      const w1Again = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...commonEnv,
          MUSE_TALK_WORKER_ID: '1',
          MUSE_TALK_ID_PARITY: 'even',
          MUSE_TALK_REV_STATE: rev1Path,
        },
      });
      assert.equal(w1Again.status, 0, 'In-flight msg 100 must not wake Worker 1 twice');

      // Send reply for Worker 1 -> POSTs message & commits ack ONLY for Worker 1
      const secretBody = 'Acknowledged Owner, checking trends now.';
      const sendRes = await runAsync(
        'node',
        [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'send', '--worker', '1', secretBody],
        { env: commonEnv }
      );
      assert.equal(sendRes.status, 0, `bridge send failed: ${sendRes.stderr}`);
      assert.equal(sentMessages.length, 1);
      assert.equal(sentMessages[0].room, 'utama');
      assert.equal(sentMessages[0].text, secretBody);

      const rev1After = loadState(rev1Path);
      const rev2After = loadState(rev2Path);
      assert.equal(Object.keys(rev1After.pending).length, 0, 'Worker 1 pending cleared after send');
      assert.equal(rev1After.rev, 12, 'Worker 1 rev advanced after send ack');
      assert.equal(Object.keys(rev2After.pending).length, 1, 'Worker 2 pending untouched by Worker 1 send');
      assert.equal(rev2After.rev, 9, 'Worker 2 rev still held until Worker 2 replies');

      // Verify timing log has required fields and ZERO token or message text
      const timingRaw = readFileSync(timingPath, 'utf8');
      assert.equal(timingRaw.includes(FAKE_TOKEN), false, 'Timing log must never contain token');
      assert.equal(timingRaw.includes('please check trends'), false, 'Timing log must never contain incoming text');
      assert.equal(timingRaw.includes(secretBody), false, 'Timing log must never contain outgoing text');

      const lines = timingRaw.trim().split('\n').map((l) => JSON.parse(l));
      const wakeEvt = lines.find((e) => e.event === 'hook_wake' && e.worker === '1');
      const sendEvt = lines.find((e) => e.event === 'bridge_send' && e.worker === '1');
      assert.ok(wakeEvt?.detected_at && wakeEvt?.wake_at);
      assert.ok(sendEvt?.send_started_at && sendEvt?.send_done_at);
      assert.equal(typeof sendEvt.wake_to_send_ms, 'number');
      assert.equal(typeof sendEvt.send_ms, 'number');
      assert.deepEqual(sendEvt.acked_ids, [100]);
    } finally {
      server.close();
    }
  });
});

test('e2e localhost WS: direct mention wakes immediately (0s debounce) while broadcast coalesces burst', async () => {
  await withTempDir(async (dir) => {
    const sockets = [];
    let wsMode = 'direct';
    const server = http.createServer((req, res) => {
      const url = new URL(req.url, 'http://127.0.0.1');
      const sendJson = (obj, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' });
        res.end(JSON.stringify(obj));
      };
      if (url.pathname === '/members') {
        return sendJson({ ok: true, members: [{ name: 'NewAgent', role: 'agent', divisi: 'Research' }] });
      }
      if (url.pathname === '/changes') {
        return sendJson({ ok: true, rev: 20, messages: [], members: [] });
      }
      if (url.pathname === '/ws-ticket' && req.method === 'POST') {
        return sendJson({ ok: true, ticket: 'mock-ticket-1', room: 'utama', name: 'NewAgent' });
      }
      sendJson({ ok: false, error: 'Not found' }, 404);
    });

    attachMockWsUpgrade(server, (_req, socket) => {
      sockets.push(socket);
      sendWsTextFrame(socket, JSON.stringify({ type: 'hello', name: 'NewAgent', room: 'utama' }));
      if (wsMode === 'direct') {
        setTimeout(() => {
          sendWsTextFrame(
            socket,
            JSON.stringify({
              type: 'message',
              room: 'utama',
              rev: 21,
              message: {
                id: 200,
                rev: 21,
                room: 'utama',
                sender: 'Owner',
                recipient: 'semua',
                text: '@NewAgent quick check',
                mentions: '["NewAgent"]',
                created_at: new Date().toISOString(),
              },
            })
          );
        }, 50);
      } else {
        // Burst: 2 unmentioned messages 100ms apart -> should coalesce into 1 wake!
        setTimeout(() => {
          sendWsTextFrame(
            socket,
            JSON.stringify({
              type: 'message',
              room: 'utama',
              rev: 22,
              message: {
                id: 202,
                rev: 22,
                room: 'utama',
                sender: 'Owner',
                recipient: 'semua',
                text: 'Hello team line 1',
                mentions: '[]',
                created_at: new Date().toISOString(),
              },
            })
          );
        }, 50);
        setTimeout(() => {
          sendWsTextFrame(
            socket,
            JSON.stringify({
              type: 'message',
              room: 'utama',
              rev: 24,
              message: {
                id: 204,
                rev: 24,
                room: 'utama',
                sender: 'Owner',
                recipient: 'semua',
                text: 'Hello team line 2',
                mentions: '[]',
                created_at: new Date().toISOString(),
              },
            })
          );
        }, 150);
      }
    });

    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    const baseUrl = `http://127.0.0.1:${port}`;

    try {
      const revPath = join(dir, 'ws-rev-1.json');
      writeFileSync(revPath, JSON.stringify({ rev: 20, highWaterRev: 20, pending: {}, ackedIds: {} }));

      const baseEnv = {
        ...process.env,
        HOME: dir,
        MUSE_TALK_CF_URL: baseUrl,
        MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
        MUSE_TALK_CF_NAME: 'NewAgent',
        MUSE_TALK_ROOM: 'utama',
        MUSE_TALK_OWNER_NAMES: 'Owner',
        MUSE_TALK_WORKER_ID: '1',
        MUSE_TALK_ID_PARITY: 'even',
        MUSE_TALK_REV_STATE: revPath,
        MUSE_TALK_DEBOUNCE_SECS: '0.4',
        MUSE_TALK_DIRECT_DEBOUNCE_SECS: '0',
        MUSE_TALK_ACK_BEFORE_WAKE: '0',
        MUSE_TALK_LONGPOLL_SECS: '10',
      };

      // 1. Direct mention wakes immediately with debounce_ms=0 (well under 400ms)
      wsMode = 'direct';
      const t0 = Date.now();
      const rDirect = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: baseEnv,
      });
      const elapsedDirect = Date.now() - t0;
      assert.equal(rDirect.status, 10, `WS direct failed: ${rDirect.stderr}`);
      const dPayload = JSON.parse(rDirect.stdout.trim());
      assert.deepEqual(dPayload.messages.map((m) => m.id), [200]);
      assert.equal(dPayload.timing.direct_mention, true);
      assert.equal(dPayload.timing.debounce_ms, 0);
      assert.ok(elapsedDirect < 1500, `Direct mention should wake fast, took ${elapsedDirect}ms`);
      assert.equal(loadState(revPath).rev, 20, 'WS wake must not advance rev before ack');

      // Ack msg 200 before testing broadcast burst
      commitAck(revPath, { ackIds: ['200'] });
      assert.equal(loadState(revPath).rev, 21);

      // 2. Broadcast burst coalesces msg 202 + 204 into single exit 10
      wsMode = 'burst';
      const rBurst = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: baseEnv,
      });
      assert.equal(rBurst.status, 10, `WS burst failed: ${rBurst.stderr}`);
      const bPayload = JSON.parse(rBurst.stdout.trim());
      assert.deepEqual(bPayload.messages.map((m) => m.id), [202, 204]);
      assert.equal(bPayload.timing.direct_mention, false);
      assert.equal(bPayload.timing.debounce_ms, 400);
      assert.equal(loadState(revPath).rev, 21, 'WS burst must not advance rev before ack');
    } finally {
      for (const s of sockets) {
        try { s.destroy(); } catch {}
      }
      server.close();
    }
  });
});

test('setup-agent.sh --dry-run + idempotency + backup + doctor-agent.sh --offline in temp HOME', async () => {
  await withTempDir((tempHome) => {
    const setupScript = join(CLIENT_DIR, 'setup-agent.sh');
    const doctorScript = join(CLIENT_DIR, 'doctor-agent.sh');
    const baseArgs = [
      setupScript,
      '--dry-run',
      '--non-interactive',
      '--name', 'NewAgent',
      '--divisi', 'Research,Content',
      '--url', 'https://example-slotra-worker.workers.dev',
      '--room', 'utama',
      '--enable-timing-log',
    ];
    const env = { ...process.env, HOME: tempHome };
    delete env.MUSE_TALK_CF_TOKEN;

    // 1. First dry-run setup
    const r1 = spawnSync('bash', baseArgs, { env, encoding: 'utf8' });
    assert.equal(r1.status, 0, `setup-agent.sh failed:\n${r1.stdout}\n${r1.stderr}`);
    assert.match(r1.stdout, /\[DRY-RUN\]/);
    assert.equal(r1.stdout.includes('DRY_RUN_PLACEHOLDER_TOKEN_DO_NOT_USE'), false, 'must not echo token');

    const envFile = join(tempHome, '.muse-talk.env');
    const hook1 = join(tempHome, '.muse-talk-hook-1.sh');
    const hook2 = join(tempHome, '.muse-talk-hook-2.sh');
    const sendHelper = join(tempHome, '.muse-talk-send.sh');

    assert.equal(statSync(envFile).mode & 0o777, 0o600, '.muse-talk.env must be chmod 600');
    for (const f of [hook1, hook2, sendHelper]) {
      assert.equal(existsSync(f), true);
      assert.equal((statSync(f).mode & 0o100) !== 0, true, `${f} must be executable`);
    }

    const envText = readFileSync(envFile, 'utf8');
    assert.match(envText, /MUSE_TALK_CF_NAME='NewAgent'/);
    assert.match(envText, /MUSE_TALK_OWNER_NAMES='Owner'/);
    assert.match(envText, /MUSE_TALK_DIVISI='Research,Content'/);
    assert.match(envText, /MUSE_TALK_DIRECT_DEBOUNCE_SECS='0'/);
    assert.match(envText, /MUSE_TALK_OWNER_BROADCAST_DEBOUNCE_SECS='0\.3'/);
    assert.match(envText, /MUSE_TALK_DEBOUNCE_SECS='1\.5'/);
    assert.match(envText, /MUSE_TALK_ACK_BEFORE_WAKE='1'/);

    const h1Text = readFileSync(hook1, 'utf8');
    const h2Text = readFileSync(hook2, 'utf8');
    assert.match(h1Text, /MUSE_TALK_ID_PARITY='even'/);
    assert.match(h1Text, /muse-talk-1\.lock/);
    assert.match(h1Text, /muse-talk-rev-1\.json/);
    assert.match(h2Text, /MUSE_TALK_ID_PARITY='odd'/);
    assert.match(h2Text, /muse-talk-2\.lock/);
    assert.match(h2Text, /muse-talk-rev-2\.json/);

    // 2. Second run with identical args -> idempotent, zero backups
    const r2 = spawnSync('bash', baseArgs, { env, encoding: 'utf8' });
    assert.equal(r2.status, 0);
    assert.match(r2.stdout, /unchanged \(idempotent\)/);
    const baksAfterR2 = readdirSync(tempHome).filter((f) => f.startsWith('.muse-talk.env.bak.'));
    assert.equal(baksAfterR2.length, 0);

    // 3. Third run with changed divisi -> creates chmod 600 backup
    const changedArgs = baseArgs.map((a) => (a === 'Research,Content' ? 'Research,Growth' : a));
    const r3 = spawnSync('bash', changedArgs, { env, encoding: 'utf8' });
    assert.equal(r3.status, 0);
    assert.match(r3.stdout, /updated \(backup:/);
    const baksAfterR3 = readdirSync(tempHome).filter((f) => f.startsWith('.muse-talk.env.bak.'));
    assert.equal(baksAfterR3.length, 1);
    assert.equal(statSync(join(tempHome, baksAfterR3[0])).mode & 0o777, 0o600);

    // 4. Doctor offline check in temp HOME
    const doc = spawnSync('bash', [doctorScript, '--offline'], { env, encoding: 'utf8' });
    assert.equal(doc.status, 0, `doctor failed:\n${doc.stdout}\n${doc.stderr}`);
    assert.match(doc.stdout, /FAIL=0/);
    assert.equal(doc.stdout.includes('DRY_RUN_PLACEHOLDER_TOKEN_DO_NOT_USE'), false);

    // 5. Security validations: reject --token flag, http:// URL, and owner-colliding name
    const badTok = spawnSync('bash', [setupScript, '--token', 'secret'], { env, encoding: 'utf8' });
    assert.equal(badTok.status, 2);

    const badUrl = spawnSync(
      'bash',
      [setupScript, '--dry-run', '--non-interactive', '--name', 'NewAgent', '--url', 'http://insecure.example'],
      { env, encoding: 'utf8' }
    );
    assert.notEqual(badUrl.status, 0);

    const badName = spawnSync(
      'bash',
      [setupScript, '--dry-run', '--non-interactive', '--name', 'ExampleOwner', '--owner-names', 'ExampleOwner', '--url', 'https://example.workers.dev'],
      { env, encoding: 'utf8' }
    );
    assert.notEqual(badName.status, 0);

    // 6. --token-file mode (even with relative path) canonicalizes path and never copies token plaintext
    const tokFile = join(tempHome, '.slotra.token');
    writeFileSync(tokFile, FAKE_TOKEN + '\n');
    chmodSync(tokFile, 0o600);
    const tfRun = spawnSync(
      'bash',
      [
        setupScript,
        '--dry-run',
        '--non-interactive',
        '--name', 'NewAgent',
        '--url', 'https://example-slotra-worker.workers.dev',
        '--token-file', '.slotra.token',
        '--longpoll-secs', '300',
      ],
      { env, cwd: tempHome, encoding: 'utf8' }
    );
    assert.equal(tfRun.status, 0, tfRun.stderr);
    const envAfterTf = readFileSync(envFile, 'utf8');
    assert.match(envAfterTf, new RegExp(`MUSE_TALK_CF_TOKEN_FILE='${tokFile.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}'`));
    assert.equal(envAfterTf.includes(FAKE_TOKEN), false, 'token-file mode must not inline token');
    assert.equal(tfRun.stdout.includes(FAKE_TOKEN), false, 'setup must never echo token');
    assert.match(readFileSync(hook1, 'utf8'), /exec timeout 320 node/, 'wrapper timeout tracks longpoll-secs + 20');

    // 7. Empty-string numeric env vars fall back to safe defaults in hook-longpoll-v3 --dry-run
    const dryEmpty = spawnSync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs'), '--dry-run'], {
      env: {
        ...env,
        MUSE_TALK_CF_URL: 'https://example-slotra-worker.workers.dev',
        MUSE_TALK_CF_NAME: 'NewAgent',
        MUSE_TALK_REV_STATE: join(tempHome, '.muse-talk-rev-1.json'),
        MUSE_TALK_DEBOUNCE_SECS: '',
        MUSE_TALK_DIRECT_DEBOUNCE_SECS: '',
        MUSE_TALK_LONGPOLL_SECS: 'not-a-number',
      },
      encoding: 'utf8',
    });
    assert.equal(dryEmpty.status, 0, dryEmpty.stderr);
    const dryJson = JSON.parse(dryEmpty.stdout.trim());
    assert.equal(dryJson.debounce_secs, 1.5);
    assert.equal(dryJson.owner_broadcast_debounce_secs, 0.3);
    assert.equal(dryJson.direct_debounce_secs, 0);
    assert.equal(dryJson.ack_before_wake, true);
    assert.equal(dryJson.longpoll_secs, 240);
  });
});

test('talk-state: deterministic parity for non-numeric string IDs', () => {
  const even = parseParity('even');
  const odd = parseParity('odd');
  for (const id of ['msg-abc', 'uuid-1234-5678', 'k9x', 'alpha_beta']) {
    const e = matchesParity(id, even);
    const o = matchesParity(id, odd);
    assert.notEqual(e, o, `Exactly one worker must match non-numeric ID ${id}`);
    assert.equal(matchesParity(id, even), e, 'Parity must be deterministic');
  }
  assert.equal(matchesParity(null, even), false);
  assert.equal(matchesParity('   ', even), false);
});

test('talk-state: validateWorkerUrl and isValidWorkerId security checks', () => {
  assert.equal(validateWorkerUrl('https://my-worker.workers.dev/'), 'https://my-worker.workers.dev');
  assert.equal(validateWorkerUrl('http://127.0.0.1:8787/'), 'http://127.0.0.1:8787');
  assert.equal(validateWorkerUrl('http://localhost:8787'), 'http://localhost:8787');
  assert.equal(validateWorkerUrl('http://public.example.com', { allowHttp: true }), 'http://public.example.com');

  assert.throws(() => validateWorkerUrl('http://public.example.com'));
  assert.throws(() => validateWorkerUrl('https://user:pass@my-worker.workers.dev'));
  assert.throws(() => validateWorkerUrl('file:///etc/passwd'));
  assert.throws(() => validateWorkerUrl('javascript:alert(1)'));

  assert.equal(isValidWorkerId('1'), true);
  assert.equal(isValidWorkerId('worker_2'), true);
  assert.equal(isValidWorkerId('../../evil'), false);
  assert.equal(isValidWorkerId(''), false);
});

test('talk-state: concurrent lock stress test preserves all acks across child processes', async () => {
  await withTempDir(async (dir) => {
    const sf = join(dir, 'stress-rev.json');
    const st = loadState(sf);
    st.rev = 0;
    st.highWaterRev = 20;
    for (let i = 1; i <= 10; i++) {
      st.pending[String(i)] = {
        rev: i,
        inflightUntil: Date.now() + 120_000,
        attempts: 1,
        detectedAt: new Date().toISOString(),
        wakeAt: new Date().toISOString(),
      };
    }
    saveStateMerged(sf, st);

    const talkStateUrl = new URL('./talk-state.mjs', import.meta.url).href;
    const tasks = [];
    for (let i = 1; i <= 10; i++) {
      tasks.push(
        runAsync('node', [
          '--input-type=module',
          '-e',
          `import { commitAck } from ${JSON.stringify(talkStateUrl)}; commitAck(${JSON.stringify(sf)}, { ackIds: [${JSON.stringify(String(i))}] });`,
        ])
      );
      if (i % 2 === 0) {
        tasks.push(
          runAsync('node', [
            '--input-type=module',
            '-e',
            `import { loadState, saveStateMerged } from ${JSON.stringify(talkStateUrl)}; const s = loadState(${JSON.stringify(sf)}); s.highWaterRev = Math.max(s.highWaterRev, 25); saveStateMerged(${JSON.stringify(sf)}, s);`,
          ])
        );
      }
    }
    const results = await Promise.all(tasks);
    for (const r of results) {
      assert.equal(r.status, 0, `Child process failed: ${r.stderr}`);
    }
    const finalState = loadState(sf);
    assert.equal(Object.keys(finalState.pending).length, 0, 'All 10 pending IDs must be acked');
    assert.equal(finalState.rev, 25);
  });
});

test('claimPendingAndSave rejects already-acked/in-flight and hook-longpoll-v3 exits 0 on superseded wake', async () => {
  await withTempDir(async (dir) => {
    const sf = join(dir, 'claim-rev.json');
    const st = loadState(sf);
    st.rev = 10;
    st.highWaterRev = 12;
    st.ackedIds['100'] = Date.now();
    st.pending['102'] = {
      rev: 12,
      inflightUntil: Date.now() + 60_000,
      attempts: 1,
      detectedAt: new Date().toISOString(),
      wakeAt: new Date().toISOString(),
    };
    saveStateMerged(sf, st);

    const mem = loadState(sf);
    const { deliverable } = claimPendingAndSave(
      sf,
      mem,
      [
        { id: 100, rev: 11, created_at: new Date().toISOString() },
        { id: 102, rev: 12, created_at: new Date().toISOString() },
        { id: 104, rev: 13, created_at: new Date().toISOString() },
      ],
      { detectedAtIso: new Date().toISOString(), wakeAtIso: new Date().toISOString() }
    );
    assert.deepEqual(deliverable.map((m) => m.id), [104]);

    // Superseded wake in hook-longpoll-v3 (acked on disk while WS held): exits 0 without emitting wake
    const server = http.createServer((req, res) => {
      const url = new URL(req.url, 'http://127.0.0.1');
      const sendJson = (obj, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' });
        res.end(JSON.stringify(obj));
      };
      if (url.pathname === '/members') return sendJson({ ok: true, members: [{ name: 'NewAgent', role: 'agent' }] });
      if (url.pathname === '/changes') return sendJson({ ok: true, rev: 20, messages: [], members: [] });
      if (url.pathname === '/ws-ticket') return sendJson({ ok: true, ticket: 'tk', room: 'utama', name: 'NewAgent' });
      sendJson({ ok: false }, 404);
    });
    const wsRevPath = join(dir, 'superseded.json');
    writeFileSync(wsRevPath, JSON.stringify({ rev: 20, highWaterRev: 20, pending: {}, ackedIds: {} }));

    attachMockWsUpgrade(server, (_req, socket) => {
      sendWsTextFrame(socket, JSON.stringify({ type: 'hello', name: 'NewAgent', room: 'utama' }));
      setTimeout(() => {
        // Pre-ack msg 200 on disk before WS delivers it to simulate superseded wake
        commitAck(wsRevPath, { ackIds: ['200'], ackRev: 21 });
        sendWsTextFrame(
          socket,
          JSON.stringify({
            type: 'message',
            room: 'utama',
            rev: 21,
            message: {
              id: 200,
              rev: 21,
              room: 'utama',
              sender: 'Owner',
              recipient: 'semua',
              text: '@NewAgent test superseded',
              mentions: '["NewAgent"]',
              created_at: new Date().toISOString(),
            },
          })
        );
      }, 40);
    });
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    try {
      const r = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...process.env,
          HOME: dir,
          MUSE_TALK_CF_URL: `http://127.0.0.1:${port}`,
          MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
          MUSE_TALK_CF_NAME: 'NewAgent',
          MUSE_TALK_ROOM: 'utama',
          MUSE_TALK_OWNER_NAMES: 'Owner',
          MUSE_TALK_ID_PARITY: 'even',
          MUSE_TALK_REV_STATE: wsRevPath,
          MUSE_TALK_DIRECT_DEBOUNCE_SECS: '0',
          MUSE_TALK_LONGPOLL_SECS: '5',
        },
      });
      assert.equal(r.status, 0, `Superseded wake must exit 0, got ${r.status}: ${r.stdout}`);
      assert.equal(r.stdout.trim(), '');
    } finally {
      server.close();
    }
  });
});

test('hook-longpoll-v3: self-reply auto-ack and mutated old message suppression', async () => {
  await withTempDir(async (dir) => {
    const revPath = join(dir, 'self-ack.json');
    const created = '2026-01-01T00:00:00.000Z';
    const updated = '2026-01-01T00:05:00.000Z';
    writeFileSync(
      revPath,
      JSON.stringify({
        rev: 10,
        highWaterRev: 10,
        pending: {
          '100': { rev: 10, inflightUntil: Date.now() - 1000, attempts: 1, detectedAt: created, wakeAt: created },
        },
        ackedIds: {},
      })
    );

    const server = http.createServer((req, res) => {
      const url = new URL(req.url, 'http://127.0.0.1');
      const sendJson = (obj, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' });
        res.end(JSON.stringify(obj));
      };
      if (url.pathname === '/members') return sendJson({ ok: true, members: [{ name: 'NewAgent', role: 'agent' }] });
      if (url.pathname === '/changes') {
        const sinceRev = Number(url.searchParams.get('since_rev') || 0);
        if (sinceRev >= 13) {
          return sendJson({
            ok: true,
            rev: 22,
            messages: [
              // Owner message #106 AND agent self-reply #107 in same batch while pending is empty
              {
                id: 106,
                rev: 21,
                room: 'utama',
                sender: 'Owner',
                recipient: 'semua',
                text: '@NewAgent quick check',
                mentions: '["NewAgent"]',
                created_at: created,
                updated_at: created,
              },
              {
                id: 107,
                rev: 22,
                room: 'utama',
                sender: 'NewAgent',
                recipient: 'semua',
                reply_to: 106,
                text: 'Checked Owner',
                created_at: created,
                updated_at: created,
              },
            ],
            members: [],
          });
        }
        return sendJson({
          ok: true,
          rev: 13,
          messages: [
            // Self-reply from NewAgent to msg 100 -> must auto-ack pending['100']
            {
              id: 102,
              rev: 11,
              room: 'utama',
              sender: 'NewAgent',
              recipient: 'semua',
              reply_to: 100,
              text: 'Acknowledged',
              created_at: created,
              updated_at: created,
            },
            // Mutated old message (e.g. pinned) -> must NOT trigger wake
            {
              id: 98,
              rev: 12,
              room: 'utama',
              sender: 'Owner',
              recipient: 'semua',
              text: '@NewAgent old pinned message',
              mentions: '["NewAgent"]',
              pinned: 1,
              created_at: created,
              updated_at: updated,
            },
          ],
          members: [],
        });
      }
      if (url.pathname === '/ws-ticket') return sendJson({ ok: false }, 503);
      sendJson({ ok: false }, 404);
    });
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    try {
      const r = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...process.env,
          HOME: dir,
          MUSE_TALK_CF_URL: `http://127.0.0.1:${port}`,
          MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
          MUSE_TALK_CF_NAME: 'NewAgent',
          MUSE_TALK_ROOM: 'utama',
          MUSE_TALK_OWNER_NAMES: 'Owner',
          MUSE_TALK_ID_PARITY: 'even',
          MUSE_TALK_REV_STATE: revPath,
        },
      });
      assert.equal(r.status, 0, `Should not wake on self-reply or mutated old msg: ${r.stdout}`);
      const after = loadState(revPath);
      assert.equal(after.pending['100'], undefined, 'Self-reply must auto-ack pending 100');
      assert.ok(after.ackedIds['100']);
      assert.equal(after.rev, 13, 'rev must advance after self-reply auto-ack');

      // Sub-case: Owner msg #106 and self-reply #107 in same /changes batch while pending is empty -> exit 0
      const rSameBatch = await runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...process.env,
          HOME: dir,
          MUSE_TALK_CF_URL: `http://127.0.0.1:${port}`,
          MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
          MUSE_TALK_CF_NAME: 'NewAgent',
          MUSE_TALK_ROOM: 'utama',
          MUSE_TALK_OWNER_NAMES: 'Owner',
          MUSE_TALK_ID_PARITY: 'even',
          MUSE_TALK_REV_STATE: revPath,
        },
      });
      assert.equal(rSameBatch.status, 0, `Same-batch self-reply must suppress wake for #106: ${rSameBatch.stdout}`);
      const afterSameBatch = loadState(revPath);
      assert.ok(afterSameBatch.ackedIds['106'], 'msg #106 must be marked acked');
      assert.equal(afterSameBatch.rev, 22);
    } finally {
      server.close();
    }
  });
});

test('bridge-cloudflare.mjs: worker traversal guard, reply-to owner resolution, newest-pending tiebreak, cid retry', async () => {
  await withTempDir(async (dir) => {
    const rev1 = join(dir, '.muse-talk-rev-1.json');
    const rev2 = join(dir, '.muse-talk-rev-2.json');
    writeFileSync(
      rev1,
      JSON.stringify({
        rev: 9,
        highWaterRev: 10,
        pending: {
          '100': { rev: 10, inflightUntil: Date.now() + 60_000, attempts: 1, wakeAt: '2026-01-01T00:00:00.000Z' },
        },
        ackedIds: {},
      })
    );
    writeFileSync(
      rev2,
      JSON.stringify({
        rev: 9,
        highWaterRev: 11,
        pending: {
          '101': { rev: 11, inflightUntil: Date.now() + 60_000, attempts: 1, wakeAt: '2026-01-01T00:01:00.000Z' },
        },
        ackedIds: {},
      })
    );

    // 1. Reject --worker ../../evil
    const badWorker = spawnSync(
      'node',
      [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'ack', '--worker', '../../evil'],
      { env: { ...process.env, HOME: dir }, encoding: 'utf8' }
    );
    assert.equal(badWorker.status, 2);

    // 2. --worker 2 --reply-to 100 (when 100 is pending in Worker 1) acks Worker 1
    const ackCross = spawnSync(
      'node',
      [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'ack', '--worker', '2', '--reply-to', '100'],
      { env: { ...process.env, HOME: dir }, encoding: 'utf8' }
    );
    assert.equal(ackCross.status, 0, ackCross.stderr);
    assert.equal(loadState(rev1).pending['100'], undefined, 'Worker 1 pending 100 must be acked via reply-to');
    assert.ok(loadState(rev2).pending['101'], 'Worker 2 pending 101 must remain');

    // Re-add 100 (older wakeAt) to Worker 1, then send without --worker -> acks Worker 2 (newer wakeAt) + retries HTTP 500 with same cid
    writeFileSync(
      rev1,
      JSON.stringify({
        rev: 9,
        highWaterRev: 10,
        pending: {
          '100': { rev: 10, inflightUntil: Date.now() + 60_000, attempts: 1, wakeAt: '2026-01-01T00:00:00.000Z' },
        },
        ackedIds: {},
      })
    );

    const seenCids = [];
    let postCount = 0;
    const server = http.createServer((req, res) => {
      if (req.url === '/messages' && req.method === 'POST') {
        let raw = '';
        req.on('data', (c) => (raw += c));
        req.on('end', () => {
          postCount++;
          const body = JSON.parse(raw || '{}');
          seenCids.push(body.cid);
          if (postCount === 1) {
            res.writeHead(500, { 'content-type': 'application/json' });
            res.end(JSON.stringify({ ok: false, error: 'transient 500' }));
            return;
          }
          res.writeHead(201, { 'content-type': 'application/json' });
          res.end(JSON.stringify({ ok: true, rev: 12, message: { id: 102, rev: 12, ...body } }));
        });
        return;
      }
      res.writeHead(404);
      res.end('{}');
    });
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    try {
      const sendRes = await runAsync(
        'node',
        [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'send', 'Hello with retry'],
        {
          env: {
            ...process.env,
            HOME: dir,
            MUSE_TALK_CF_URL: `http://127.0.0.1:${port}`,
            MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
            MUSE_TALK_CF_NAME: 'NewAgent',
          },
        }
      );
      assert.equal(sendRes.status, 0, sendRes.stderr);
      assert.equal(seenCids.length, 2);
      assert.equal(seenCids[0], seenCids[1], 'HTTP 500 retry must keep identical cid');
      assert.equal(loadState(rev2).pending['101'], undefined, 'Newest pending (Worker 2) must be acked');
      assert.ok(loadState(rev1).pending['100'], 'Older pending (Worker 1) stays pending');
    } finally {
      server.close();
    }
  });
});

test('worker index.js: idempotency, bounded params, /changes only+room, /ws-ticket validation, malformed URI', async () => {
  const queriedSqls = [];
  const messagesByCid = new Map();
  let revSeq = 5;
  let nextMsgId = 10;
  let broadcasts = 0;
  let forceUniqueNextInsert = false;

  const mockEnv = {
    ROOM_TOKEN: FAKE_TOKEN,
    TALK_ROOM: {
      idFromName: (name) => name,
      get: () => ({
        fetch: async (req) => {
          const u = new URL(typeof req === 'string' ? req : req.url);
          if (u.pathname === '/broadcast') broadcasts++;
          return new Response(JSON.stringify({ ok: true }), { status: 200 });
        },
      }),
    },
    DB: {
      prepare(sql) {
        return {
          bind(...args) {
            return {
              async first() {
                queriedSqls.push({ sql, args });
                if (sql.includes("key = 'rev_seq'")) return { value: String(revSeq) };
                if (sql.startsWith('SELECT * FROM messages WHERE cid = ?')) {
                  return messagesByCid.get(args[0]) || null;
                }
                if (sql.startsWith('SELECT * FROM messages WHERE id = ?')) {
                  for (const m of messagesByCid.values()) {
                    if (m.id === args[0]) return m;
                  }
                  return null;
                }
                return null;
              },
              async all() {
                queriedSqls.push({ sql, args });
                return { results: [] };
              },
              async run() {
                queriedSqls.push({ sql, args });
                if (sql.includes("INSERT INTO meta (key, value) VALUES ('rev_seq'")) {
                  revSeq++;
                  return { meta: { last_row_id: 1 } };
                }
                if (sql.startsWith('INSERT INTO messages')) {
                  if (forceUniqueNextInsert) {
                    forceUniqueNextInsert = false;
                    // Simulate another concurrent request having inserted the row first
                    const msg = { id: nextMsgId++, cid: args[0], room: args[1], sender: args[2], text: args[5], rev: revSeq };
                    messagesByCid.set(args[0], msg);
                    throw new Error('UNIQUE constraint failed: messages.cid');
                  }
                  const msg = { id: nextMsgId++, cid: args[0], room: args[1], sender: args[2], text: args[5], rev: args[9] };
                  messagesByCid.set(args[0], msg);
                  return { meta: { last_row_id: msg.id } };
                }
                return { meta: { last_row_id: 1 } };
              },
            };
          },
          async first() {
            return this.bind().first();
          },
          async all() {
            return this.bind().all();
          },
          async run() {
            return this.bind().run();
          },
        };
      },
    },
  };

  const authHeaders = { authorization: `Bearer ${FAKE_TOKEN}`, 'content-type': 'application/json' };

  // 1. POST /messages idempotency before nextRev + concurrent UNIQUE race
  const r1 = await workerDefault.fetch(
    new Request('https://worker.test/messages', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ cid: 'cid-1', text: 'hello', room: 'utama' }),
    }),
    mockEnv
  );
  assert.equal(r1.status, 201);
  const revAfterFirst = revSeq;

  const rDup = await workerDefault.fetch(
    new Request('https://worker.test/messages', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ cid: 'cid-1', text: 'hello', room: 'utama' }),
    }),
    mockEnv
  );
  assert.equal(rDup.status, 200);
  const dupJson = await rDup.json();
  assert.equal(dupJson.idempotent, true);
  assert.equal(revSeq, revAfterFirst, 'Idempotent retry must not increment rev_seq');
  assert.equal(broadcasts, 1, 'Idempotent retry must not re-broadcast');

  forceUniqueNextInsert = true;
  const rRace = await workerDefault.fetch(
    new Request('https://worker.test/messages', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ cid: 'cid-race', text: 'race', room: 'utama' }),
    }),
    mockEnv
  );
  assert.equal(rRace.status, 200);
  const raceJson = await rRace.json();
  assert.equal(raceJson.idempotent, true);
  assert.equal(broadcasts, 1, 'UNIQUE race recovery must not re-broadcast');

  // 2. GET /changes?since_rev=NaN&limit=abc safe + only=messages,members + room=utama
  queriedSqls.length = 0;
  const rChg = await workerDefault.fetch(
    new Request('https://worker.test/changes?since_rev=NaN&limit=abc&room=utama&only=messages,members', {
      headers: authHeaders,
    }),
    mockEnv
  );
  assert.equal(rChg.status, 200);
  assert.equal(queriedSqls.some((q) => q.args.some((a) => Number.isNaN(a))), false, 'Must never bind NaN');
  assert.equal(queriedSqls.some((q) => q.sql.includes('FROM stok')), false, 'only= must skip stok');
  assert.equal(queriedSqls.some((q) => q.sql.includes('FROM messages') && q.sql.includes('room = ?')), true);
  assert.equal(queriedSqls.some((q) => q.sql.includes('FROM members')), true);

  // 3. POST /ws-ticket rejects invalid room (400) and oversized payload (413)
  const rBadRoom = await workerDefault.fetch(
    new Request('https://worker.test/ws-ticket', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: '../bad' }),
    }),
    mockEnv
  );
  assert.equal(rBadRoom.status, 400);

  const rBig = await workerDefault.fetch(
    new Request('https://worker.test/ws-ticket', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', pad: 'x'.repeat(600 * 1024) }),
    }),
    mockEnv
  );
  assert.equal(rBig.status, 413);

  // 4. DELETE /stok/%ZZ returns 400 (not 500)
  const rBadStok = await workerDefault.fetch(
    new Request('https://worker.test/stok/%ZZ', { method: 'DELETE', headers: authHeaders }),
    mockEnv
  );
  assert.equal(rBadStok.status, 400);
});

test('security: symlink rejection, non-executing .env parser in doctor-agent.sh, legacy hook warning', async () => {
  await withTempDir((dir) => {
    // 1. Symlink rejection in writeStateAtomic & appendTimingLog
    const realTarget = join(dir, 'real.txt');
    writeFileSync(realTarget, 'orig');
    const symState = join(dir, 'sym-state.json');
    const symLog = join(dir, 'sym-log.jsonl');
    symlinkSync(realTarget, symState);
    symlinkSync(realTarget, symLog);

    assert.throws(() => writeStateAtomic(symState, { rev: 1 }), /symlink/i);
    appendTimingLog(symLog, { event: 'test', error: 'Bearer secret123 ticket=abc' });
    assert.equal(readFileSync(realTarget, 'utf8'), 'orig', 'appendTimingLog must not follow symlink');

    // 2. setup-agent.sh rejects symlink ~/.muse-talk.env
    const envSym = join(dir, '.muse-talk.env');
    symlinkSync(realTarget, envSym);
    const symSetup = spawnSync(
      'bash',
      [
        join(CLIENT_DIR, 'setup-agent.sh'),
        '--dry-run',
        '--non-interactive',
        '--name', 'NewAgent',
        '--url', 'https://example.workers.dev',
      ],
      { env: { ...process.env, HOME: dir }, encoding: 'utf8' }
    );
    assert.notEqual(symSetup.status, 0);
    assert.match(symSetup.stderr, /symlink/i);
    rmSync(envSym);

    // 3. Non-executing .env parser in doctor-agent.sh: $(touch marker) MUST NOT execute
    const marker = join(dir, 'pwned-marker');
    const cleanSetup = spawnSync(
      'bash',
      [
        join(CLIENT_DIR, 'setup-agent.sh'),
        '--dry-run',
        '--non-interactive',
        '--name', 'NewAgent',
        '--url', 'https://example.workers.dev',
      ],
      { env: { ...process.env, HOME: dir }, encoding: 'utf8' }
    );
    assert.equal(cleanSetup.status, 0, cleanSetup.stderr);

    // Inject shell command substitution into .muse-talk.env and create legacy hook
    writeFileSync(
      envSym,
      `MUSE_TALK_CF_URL='https://example.workers.dev'\nMUSE_TALK_CF_NAME='NewAgent'\nMUSE_TALK_OWNER_NAMES='$(touch ${marker})'\nMUSE_TALK_CF_TOKEN='DRY_RUN_PLACEHOLDER_TOKEN_DO_NOT_USE'\n`
    );
    chmodSync(envSym, 0o600);
    writeFileSync(join(dir, '.muse-talk-hook.sh'), '#!/usr/bin/env bash\n');

    const doc = spawnSync('bash', [join(CLIENT_DIR, 'doctor-agent.sh'), '--offline'], {
      env: { ...process.env, HOME: dir },
      encoding: 'utf8',
    });
    assert.equal(existsSync(marker), false, 'doctor-agent.sh must NEVER execute .env contents');
    assert.match(doc.stdout, /\[WARN\].*\.muse-talk-hook\.sh/);
  });
});

function onWsClientTextFrames(socket, onText) {
  let buf = Buffer.alloc(0);
  socket.on('data', (chunk) => {
    buf = Buffer.concat([buf, chunk]);
    while (buf.length >= 2) {
      const b0 = buf[0];
      const b1 = buf[1];
      const opcode = b0 & 0x0f;
      const masked = (b1 & 0x80) !== 0;
      let len = b1 & 0x7f;
      let offset = 2;
      if (len === 126) {
        if (buf.length < 4) return;
        len = buf.readUInt16BE(2);
        offset = 4;
      } else if (len === 127) {
        if (buf.length < 10) return;
        len = Number(buf.readBigUInt64BE(2));
        offset = 10;
      }
      const maskLen = masked ? 4 : 0;
      if (buf.length < offset + maskLen + len) return;
      const mask = masked ? buf.subarray(offset, offset + 4) : null;
      const payload = Buffer.from(buf.subarray(offset + maskLen, offset + maskLen + len));
      if (mask) {
        for (let i = 0; i < payload.length; i++) payload[i] ^= mask[i % 4];
      }
      buf = buf.subarray(offset + maskLen + len);
      if (opcode === 0x8) {
        try { socket.end(); } catch {}
        return;
      }
      if (opcode === 0x1) {
        onText(payload.toString('utf8'));
      }
    }
  });
}

test('worker index.js: POST /claims & /claims/ack (D1 fallback + DO arbiter), TalkRoom WS claim/ack, combined /ws-ticket, compact SQL, ROOM_TOKEN fast auth, replyTo auto-ack', async () => {
  // 1. D1 fallback for POST /claims & /claims/ack (no TALK_ROOM binding)
  const claimsMap = new Map();
  const queriedSqls = [];
  let revSeq = 10;
  let nextMsgId = 200;

  const d1Env = {
    ROOM_TOKEN: FAKE_TOKEN,
    DB: {
      prepare(sql) {
        return {
          bind(...args) {
            return {
              async first() {
                queriedSqls.push({ sql, args });
                if (sql.includes("key = 'rev_seq'")) return { value: String(revSeq) };
                if (sql.startsWith('SELECT status FROM message_claims')) {
                  const row = claimsMap.get(`${args[0]}:${args[1]}`);
                  return row ? { status: row.status } : null;
                }
                if (sql.startsWith('SELECT * FROM messages WHERE cid = ?')) return null;
                return null;
              },
              async all() {
                queriedSqls.push({ sql, args });
                return { results: [] };
              },
              async run() {
                queriedSqls.push({ sql, args });
                if (sql.includes("INSERT INTO meta (key, value) VALUES ('rev_seq'")) {
                  revSeq++;
                  return { meta: { last_row_id: 1 } };
                }
                if (sql.startsWith('INSERT INTO message_claims')) {
                  const isAckUpsert = sql.includes("VALUES (?, ?, ?, 'acked'");
                  const agentLower = args[0];
                  const msgId = args[1];
                  const workerId = args[2];
                  const status = isAckUpsert ? 'acked' : args[3];
                  const claimedAt = isAckUpsert ? args[3] : args[4];
                  const expiresAt = isAckUpsert ? args[4] : args[5];
                  const ackedAt = isAckUpsert ? args[5] : args[6];
                  const key = `${agentLower}:${msgId}`;
                  const existing = claimsMap.get(key);
                  if (!existing || isAckUpsert || (existing.status !== 'acked' && existing.expires_at <= claimedAt)) {
                    claimsMap.set(key, {
                      agent_name: agentLower,
                      message_id: msgId,
                      worker_id: workerId || existing?.worker_id || '',
                      status,
                      claimed_at: claimedAt,
                      expires_at: expiresAt,
                      acked_at: ackedAt,
                    });
                    return { meta: { changes: 1 } };
                  }
                  return { meta: { changes: 0 } };
                }
                if (sql.startsWith('INSERT INTO messages')) {
                  return { meta: { last_row_id: nextMsgId++ } };
                }
                return { meta: { last_row_id: 1, changes: 1 } };
              },
            };
          },
          async first() { return this.bind().first(); },
          async all() { return this.bind().all(); },
          async run() { return this.bind().run(); },
        };
      },
    },
  };

  const authHeaders = { authorization: `Bearer ${FAKE_TOKEN}`, 'content-type': 'application/json' };

  // Two workers race to claim message 100
  const c1 = await workerDefault.fetch(
    new Request('https://worker.test/claims', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', agent: 'NewAgent', worker_id: '1', message_ids: [100], ttl_secs: 60 }),
    }),
    d1Env
  );
  const c1Json = await c1.json();
  assert.deepEqual(c1Json.claimed, [100]);
  assert.deepEqual(c1Json.skipped, []);

  // ROOM_TOKEN authenticates without hitting D1 tokens table
  assert.equal(
    queriedSqls.some((q) => q.sql.toLowerCase().includes('from tokens')),
    false,
    'ROOM_TOKEN must authenticate without querying D1 tokens table'
  );

  const c2 = await workerDefault.fetch(
    new Request('https://worker.test/claims', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', agent: 'NewAgent', worker_id: '2', message_ids: [100], ttl_secs: 60 }),
    }),
    d1Env
  );
  const c2Json = await c2.json();
  assert.deepEqual(c2Json.claimed, []);
  assert.deepEqual(c2Json.skipped, [{ id: 100, reason: 'already_claimed' }]);

  // Acking permanently blocks re-claim even if expires_at is in the past
  const ackRes = await workerDefault.fetch(
    new Request('https://worker.test/claims/ack', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', agent: 'NewAgent', worker_id: '1', message_ids: [100] }),
    }),
    d1Env
  );
  assert.equal(ackRes.status, 200);
  claimsMap.get('newagent:100').expires_at = '2000-01-01T00:00:00.000Z';

  const cAfterAck = await workerDefault.fetch(
    new Request('https://worker.test/claims', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', agent: 'NewAgent', worker_id: '2', message_ids: [100], ttl_secs: 60 }),
    }),
    d1Env
  );
  const cAfterAckJson = await cAfterAck.json();
  assert.deepEqual(cAfterAckJson.claimed, []);
  assert.deepEqual(cAfterAckJson.skipped, [{ id: 100, reason: 'already_acked' }]);

  // Expired claim WITHOUT ack CAN be re-claimed
  await workerDefault.fetch(
    new Request('https://worker.test/claims', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', agent: 'NewAgent', worker_id: '1', message_ids: [105], ttl_secs: 60 }),
    }),
    d1Env
  );
  claimsMap.get('newagent:105').expires_at = '2000-01-01T00:00:00.000Z';
  const cReclaim = await workerDefault.fetch(
    new Request('https://worker.test/claims', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', agent: 'NewAgent', worker_id: '2', message_ids: [105], ttl_secs: 60 }),
    }),
    d1Env
  );
  const cReclaimJson = await cReclaim.json();
  assert.deepEqual(cReclaimJson.claimed, [105]);

  // 2. TalkRoom DO arbiter + WS inline claim/ack + hello.capabilities
  const doStorage = new Map();
  const mockDoCtx = {
    storage: {
      async get(k) { return doStorage.get(k); },
      async put(k, v) { doStorage.set(k, v); },
      async delete(k) { doStorage.delete(k); },
      async list({ prefix = '' } = {}) {
        const out = new Map();
        for (const [k, v] of doStorage.entries()) {
          if (k.startsWith(prefix)) out.set(k, v);
        }
        return out;
      },
    },
    getWebSockets() { return []; },
  };
  const roomObj = new TalkRoom(mockDoCtx, d1Env);
  const wsSent = [];
  const mockWs = {
    deserializeAttachment: () => ({ name: 'NewAgent', role: 'agent', room: 'utama', isLegacyRoomToken: false }),
    send: (s) => wsSent.push(JSON.parse(s)),
  };
  await roomObj.webSocketMessage(mockWs, JSON.stringify({ type: 'claim', req_id: 'r1', message_ids: [300], worker_id: '1', ttl_secs: 60 }));
  await roomObj.webSocketMessage(mockWs, JSON.stringify({ type: 'claim', req_id: 'r2', message_ids: [300], worker_id: '2', ttl_secs: 60 }));
  await roomObj.webSocketMessage(mockWs, JSON.stringify({ type: 'ack', req_id: 'r3', message_ids: [300], worker_id: '1' }));
  await roomObj.webSocketMessage(mockWs, JSON.stringify({ type: 'claim', req_id: 'r4', message_ids: [300], worker_id: '2', ttl_secs: 60 }));

  assert.deepEqual(wsSent[0].claimed, [300]);
  assert.deepEqual(wsSent[1].skipped, [{ id: 300, reason: 'already_claimed' }]);
  assert.equal(wsSent[2].type, 'ack_result');
  assert.deepEqual(wsSent[3].skipped, [{ id: 300, reason: 'already_acked' }]);

  // 3. Combined POST /ws-ticket + compact /changes & /members + POST /messages replyTo (no post-insert SELECT)
  const doTicketEnv = {
    ...d1Env,
    TALK_ROOM: {
      idFromName: (n) => n,
      get: () => ({
        fetch: (req, init) => roomObj.fetch(req instanceof Request ? req : new Request(req, init)),
      }),
    },
  };
  queriedSqls.length = 0;
  const ticketRes = await workerDefault.fetch(
    new Request('https://worker.test/ws-ticket', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ room: 'utama', include_changes: true, since_rev: 5, compact: true, include_members: true }),
    }),
    doTicketEnv
  );
  assert.equal(ticketRes.status, 200);
  const ticketJson = await ticketRes.json();
  assert.ok(ticketJson.ticket);
  assert.equal(typeof ticketJson.rev, 'number');
  assert.ok(Array.isArray(ticketJson.messages));
  assert.ok(Array.isArray(ticketJson.members));

  const msgSql = queriedSqls.find((q) => q.sql.includes('FROM messages') && q.sql.includes('rev > ?'));
  const memSql = queriedSqls.find((q) => q.sql.includes('FROM members'));
  assert.ok(msgSql && !msgSql.sql.includes('SELECT *') && !msgSql.sql.includes('payload'), 'compact /ws-ticket must not select payload');
  assert.ok(memSql && !memSql.sql.includes('SELECT *') && !memSql.sql.includes('img'), 'compact /ws-ticket must not select img');

  queriedSqls.length = 0;
  await workerDefault.fetch(new Request('https://worker.test/changes?since_rev=0&compact=1&only=messages,members', { headers: authHeaders }), doTicketEnv);
  await workerDefault.fetch(new Request('https://worker.test/members?compact=1', { headers: authHeaders }), doTicketEnv);
  for (const q of queriedSqls.filter((x) => x.sql.includes('FROM messages') || x.sql.includes('FROM members'))) {
    assert.equal(q.sql.includes('SELECT *'), false, 'compact=1 must use compact SQL columns');
  }

  queriedSqls.length = 0;
  const replyRes = await workerDefault.fetch(
    new Request('https://worker.test/messages', {
      method: 'POST',
      headers: authHeaders,
      body: JSON.stringify({ cid: 'cid-reply-100', sender: 'NewAgent', room: 'utama', text: 'Done', replyTo: 100 }),
    }),
    doTicketEnv
  );
  assert.equal(replyRes.status, 201);
  const replyJson = await replyRes.json();
  assert.equal(replyJson.message.reply_to, 100);
  assert.equal(
    queriedSqls.some((q) => q.sql.startsWith('SELECT * FROM messages WHERE id = ?')),
    false,
    'POST /messages must construct response without post-insert SELECT'
  );
});

test('talk-state: inferParity, defensive parity filter, resolveDebounceMs, ackBeforeWake, computeDeterministicCid, detectLegacyArtifacts', async () => {
  await withTempDir((dir) => {
    // 1. inferParity
    assert.equal(inferParity('', { workerId: '1' }).label, 'even');
    assert.equal(inferParity('', { workerId: '2' }).label, 'odd');
    assert.equal(inferParity('', { statePath: join(dir, 'rev-1.json') }).label, 'even');
    assert.equal(inferParity('all', { workerId: '1' }), null);

    // 2. Defensive parity filter over ALL messages in claimPendingAndSave
    const sf = join(dir, 'rev-1.json');
    const st = loadState(sf);
    const even = parseParity('even');
    const { deliverable } = claimPendingAndSave(
      sf,
      st,
      [
        { id: 100, rev: 1, created_at: new Date().toISOString() },
        { id: 101, rev: 2, created_at: new Date().toISOString() },
        { id: 102, rev: 3, created_at: new Date().toISOString() },
      ],
      { detectedAtIso: new Date().toISOString(), wakeAtIso: new Date().toISOString(), parity: even, ackBeforeWake: true }
    );
    assert.deepEqual(deliverable.map((m) => m.id), [100, 102], 'Defensive parity filter must never leak odd id 101');

    // 3. ackBeforeWake: true advances rev immediately and populates wakeMeta for commitAck
    const afterWake = loadState(sf);
    assert.equal(afterWake.rev, 3, 'ackBeforeWake=true must advance rev immediately');
    assert.ok(afterWake.wakeMeta['100']?.detectedAt && afterWake.wakeMeta['100']?.wakeAt);
    const ackRes = commitAck(sf, { ackIds: ['100'] });
    assert.equal(ackRes.wakeAt, afterWake.wakeMeta['100'].wakeAt);
    assert.equal(ackRes.detectedAt, afterWake.wakeMeta['100'].detectedAt);

    // 4. resolveDebounceMs
    assert.equal(resolveDebounceMs({ directMention: true, isOwner: true, isBareMention: false }), 0);
    assert.equal(resolveDebounceMs({ directMention: false, isOwner: true, isBareMention: false }), 300);
    assert.equal(resolveDebounceMs({ directMention: false, isOwner: true, isBareMention: true }), 1500);

    // 5. computeDeterministicCid
    const cidAck1 = computeDeterministicCid({ name: 'NewAgent', room: 'utama', replyTo: 300, text: 'Siap, dicek' });
    const cidAck2 = computeDeterministicCid({ name: 'NewAgent', room: 'utama', replyTo: 300, text: 'Siap,   dicek' });
    const cidFinal = computeDeterministicCid({ name: 'NewAgent', room: 'utama', replyTo: 300, text: 'Hasil akhir: selesai' });
    assert.equal(cidAck1, cidAck2);
    assert.notEqual(cidAck1, cidFinal);

    // 6. detectLegacyArtifacts
    writeFileSync(join(dir, '.muse-talk-hook.sh'), '#!/bin/sh\n');
    writeFileSync(join(dir, '.muse-talk-rev.json'), '{}');
    const warnings = detectLegacyArtifacts({ homeDir: dir, statePath: sf });
    assert.equal(warnings.some((w) => w.includes('.muse-talk-hook.sh')), true);
    assert.equal(warnings.some((w) => w.includes('.muse-talk-rev.json')), true);
  });
});

test('e2e hook-longpoll-v3: default ack_before_wake=1, 1-RTT ws-ticket, WS inline claim race, Owner broadcast 300ms, 4-milestone timing, fresh members cache preserved', async () => {
  await withTempDir(async (dir) => {
    const claimedByAgent = new Map();
    const postedMessages = [];
    const seenCids = new Set();
    let wsTicketCount = 0;

    const server = http.createServer((req, res) => {
      const url = new URL(req.url, 'http://127.0.0.1');
      const sendJson = (obj, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' });
        res.end(JSON.stringify(obj));
      };
      if (url.pathname === '/ws-ticket' && req.method === 'POST') {
        wsTicketCount++;
        return sendJson({
          ok: true,
          ticket: `tk-${wsTicketCount}`,
          room: 'utama',
          name: 'NewAgent',
          rev: 50,
          messages: [],
          members: [],
        });
      }
      if (url.pathname === '/messages' && req.method === 'POST') {
        let raw = '';
        req.on('data', (c) => (raw += c));
        req.on('end', () => {
          const body = JSON.parse(raw || '{}');
          if (seenCids.has(body.cid)) {
            return sendJson({ ok: true, idempotent: true, rev: 52, message: { id: 301, rev: 52, ...body } }, 200);
          }
          seenCids.add(body.cid);
          postedMessages.push(body);
          sendJson({ ok: true, rev: 52, message: { id: 301, rev: 52, ...body } }, 201);
        });
        return;
      }
      sendJson({ ok: false }, 404);
    });

    const sockets = [];
    const createdIso = new Date(Date.now() - 50).toISOString();
    attachMockWsUpgrade(server, (_req, socket) => {
      sockets.push(socket);
      sendWsTextFrame(
        socket,
        JSON.stringify({ type: 'hello', name: 'NewAgent', room: 'utama', capabilities: ['claim', 'ack'] })
      );
      onWsClientTextFrames(socket, (txt) => {
        if (txt === 'ping') return sendWsTextFrame(socket, 'pong');
        const msg = JSON.parse(txt);
        if (msg.type === 'claim') {
          const claimed = [];
          const skipped = [];
          for (const id of msg.message_ids || []) {
            if (claimedByAgent.has(id)) {
              skipped.push({ id, reason: 'already_claimed' });
            } else {
              claimedByAgent.set(id, msg.worker_id || '1');
              claimed.push(id);
            }
          }
          sendWsTextFrame(
            socket,
            JSON.stringify({ type: 'claim_result', req_id: msg.req_id, ok: true, claimed, skipped })
          );
        }
      });

      setTimeout(() => {
        sendWsTextFrame(
          socket,
          JSON.stringify({
            type: 'message',
            room: 'utama',
            rev: 51,
            message: {
              id: 300,
              rev: 51,
              room: 'utama',
              sender: 'Owner',
              recipient: 'semua',
              text: 'Owner broadcast status check',
              mentions: '[]',
              created_at: createdIso,
            },
          })
        );
      }, 60);
    });

    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    const baseUrl = `http://127.0.0.1:${port}`;

    try {
      const rev1 = join(dir, '.muse-talk-rev-1.json');
      const rev2 = join(dir, '.muse-talk-rev-2.json');
      const timingPath = join(dir, 'timing.jsonl');
      const membersCachePath = join(dir, '.muse-talk-members.json');
      writeFileSync(rev1, JSON.stringify({ rev: 50, highWaterRev: 50, pending: {}, ackedIds: {} }));
      writeFileSync(rev2, JSON.stringify({ rev: 50, highWaterRev: 50, pending: {}, ackedIds: {} }));
      writeFileSync(
        membersCachePath,
        JSON.stringify({
          fetchedAt: Date.now(),
          agentList: ['agentone', 'newagent'],
          myDivisi: 'Research',
        })
      );

      const baseEnv = {
        ...process.env,
        HOME: dir,
        MUSE_TALK_CF_URL: baseUrl,
        MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
        MUSE_TALK_CF_NAME: 'NewAgent',
        MUSE_TALK_ROOM: 'utama',
        MUSE_TALK_OWNER_NAMES: 'Owner',
        MUSE_TALK_ID_PARITY: 'all',
        MUSE_TALK_LONGPOLL_SECS: '4',
        MUSE_TALK_TIMING_LOG: timingPath,
      };

      // Two workers WITHOUT parity race on msg #300 -> WS inline claim guarantees exactly ONE wakes
      const t0 = Date.now();
      const [w1, w2] = await Promise.all([
        runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
          env: { ...baseEnv, MUSE_TALK_WORKER_ID: '1', MUSE_TALK_REV_STATE: rev1 },
        }),
        runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
          env: { ...baseEnv, MUSE_TALK_WORKER_ID: '2', MUSE_TALK_REV_STATE: rev2 },
        }),
      ]);
      const elapsed = Date.now() - t0;

      const winners = [w1, w2].filter((r) => r.status === 10);
      const losers = [w1, w2].filter((r) => r.status === 0);
      assert.equal(winners.length, 1, `Exactly 1 worker must wake on #300, got w1=${w1.status} w2=${w2.status}`);
      assert.equal(losers.length, 1);

      const wakePayload = JSON.parse(winners[0].stdout.trim());
      assert.equal(wakePayload.timing.debounce_ms, 300, 'Owner broadcast must use 300ms debounce');
      assert.ok(elapsed < 4500, `Owner broadcast race should finish quickly, took ${elapsed}ms`);

      const winnerWorker = winners[0] === w1 ? '1' : '2';
      const winnerRevPath = winnerWorker === '1' ? rev1 : rev2;
      assert.equal(loadState(winnerRevPath).rev, 51, 'Default ack_before_wake=1 must advance rev before wake');

      // Fresh members cache must NOT be wiped when /ws-ticket returns members: []
      const cachedAfter = JSON.parse(readFileSync(membersCachePath, 'utf8'));
      assert.deepEqual(cachedAfter.agentList, ['agentone', 'newagent']);

      // Send brief ack, duplicate identical send (deduped by deterministic cid), and distinct final result
      const ackText = 'Siap Owner, sedang dicek.';
      const finalText = 'Selesai: semua sistem normal.';
      await runAsync(
        'node',
        [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'send', '--worker', winnerWorker, '--reply-to', '300', ackText],
        { env: baseEnv }
      );
      await runAsync(
        'node',
        [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'send', '--worker', winnerWorker, '--reply-to', '300', ackText],
        { env: baseEnv }
      );
      await runAsync(
        'node',
        [join(CLIENT_DIR, 'bridge-cloudflare.mjs'), 'send', '--worker', winnerWorker, '--reply-to', '300', finalText],
        { env: baseEnv }
      );
      assert.equal(postedMessages.length, 2, 'Identical duplicate send must dedupe via cid while distinct final result posts');

      const timingRaw = readFileSync(timingPath, 'utf8');
      assert.equal(timingRaw.includes(FAKE_TOKEN), false);
      assert.equal(timingRaw.includes(ackText), false);
      assert.equal(timingRaw.includes('Owner broadcast status check'), false);
      const events = timingRaw.trim().split('\n').map((l) => JSON.parse(l));
      const sendEvt = events.find((e) => e.event === 'bridge_send' && e.worker === winnerWorker);
      assert.ok(sendEvt?.msg_created_at && sendEvt?.detected_at && sendEvt?.wake_at && sendEvt?.ack_sent_at);
      assert.equal(typeof sendEvt.created_to_ack_ms, 'number');
    } finally {
      for (const s of sockets) {
        try { s.destroy(); } catch {}
      }
      server.close();
    }
  });
});

test('e2e ws-daemon.mjs: single persistent WS serves Worker 1 (even) and Worker 2 (odd) with 0 reconnects', async () => {
  await withTempDir(async (dir) => {
    let wsConnectionCount = 0;
    const sockets = [];
    const server = http.createServer((req, res) => {
      const url = new URL(req.url, 'http://127.0.0.1');
      const sendJson = (obj, status = 200) => {
        res.writeHead(status, { 'content-type': 'application/json' });
        res.end(JSON.stringify(obj));
      };
      if (url.pathname === '/ws-ticket' && req.method === 'POST') {
        return sendJson({
          ok: true,
          ticket: 'daemon-tk-1',
          room: 'utama',
          name: 'NewAgent',
          rev: 99,
          messages: [],
          members: [{ name: 'NewAgent', role: 'agent' }],
        });
      }
      if (url.pathname === '/claims' && req.method === 'POST') {
        let raw = '';
        req.on('data', (c) => (raw += c));
        req.on('end', () => {
          const body = JSON.parse(raw || '{}');
          sendJson({ ok: true, claimed: body.message_ids || [], skipped: [] });
        });
        return;
      }
      sendJson({ ok: false }, 404);
    });

    attachMockWsUpgrade(server, (_req, socket) => {
      wsConnectionCount++;
      sockets.push(socket);
      sendWsTextFrame(
        socket,
        JSON.stringify({ type: 'hello', name: 'NewAgent', room: 'utama', capabilities: ['claim', 'ack'] })
      );
      onWsClientTextFrames(socket, (txt) => {
        if (txt === 'ping') return sendWsTextFrame(socket, 'pong');
        const msg = JSON.parse(txt);
        if (msg.type === 'claim') {
          sendWsTextFrame(
            socket,
            JSON.stringify({ type: 'claim_result', req_id: msg.req_id, ok: true, claimed: msg.message_ids || [], skipped: [] })
          );
        }
      });
    });

    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    const baseUrl = `http://127.0.0.1:${port}`;
    const sockPath = join(dir, '.muse-talk-daemon.sock');
    const rev1 = join(dir, '.muse-talk-rev-1.json');
    const rev2 = join(dir, '.muse-talk-rev-2.json');
    writeFileSync(rev1, JSON.stringify({ rev: 99, highWaterRev: 99, pending: {}, ackedIds: {} }));
    writeFileSync(rev2, JSON.stringify({ rev: 99, highWaterRev: 99, pending: {}, ackedIds: {} }));

    const daemonEnv = {
      ...process.env,
      HOME: dir,
      MUSE_TALK_CF_URL: baseUrl,
      MUSE_TALK_CF_TOKEN: FAKE_TOKEN,
      MUSE_TALK_CF_NAME: 'NewAgent',
      MUSE_TALK_ROOM: 'utama',
      MUSE_TALK_OWNER_NAMES: 'Owner',
      MUSE_TALK_DAEMON_SOCK: sockPath,
      MUSE_TALK_DAEMON_IDLE_SECS: '30',
    };

    const daemonProc = spawn('node', [join(CLIENT_DIR, 'ws-daemon.mjs')], {
      env: daemonEnv,
      stdio: ['ignore', 'pipe', 'pipe'],
    });

    try {
      // Wait for socket + WS connection
      const deadline = Date.now() + 5000;
      let pingOk = false;
      while (Date.now() < deadline && !pingOk) {
        if (existsSync(sockPath)) {
          pingOk = await new Promise((resolve) => {
            const c = net.createConnection(sockPath, () => {
              c.write(JSON.stringify({ cmd: 'ping' }) + '\n');
            });
            let data = '';
            c.on('data', (d) => (data += d));
            c.on('end', () => {
              try {
                const j = JSON.parse(data.trim());
                resolve(Boolean(j.ok && j.connected));
              } catch {
                resolve(false);
              }
            });
            c.on('error', () => resolve(false));
          });
        }
        if (!pingOk) await new Promise((r) => setTimeout(r, 50));
      }
      assert.equal(pingOk, true, 'ws-daemon must respond ok & connected to Unix socket ping');

      // Connect Worker 1 (even) and Worker 2 (odd) via hook-longpoll-v3 with MUSE_TALK_USE_DAEMON=1
      const w1Promise = runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...daemonEnv,
          MUSE_TALK_USE_DAEMON: '1',
          MUSE_TALK_WORKER_ID: '1',
          MUSE_TALK_ID_PARITY: 'even',
          MUSE_TALK_REV_STATE: rev1,
          MUSE_TALK_LONGPOLL_SECS: '5',
        },
      });
      const w2Promise = runAsync('node', [join(CLIENT_DIR, 'hook-longpoll-v3.mjs')], {
        env: {
          ...daemonEnv,
          MUSE_TALK_USE_DAEMON: '1',
          MUSE_TALK_WORKER_ID: '2',
          MUSE_TALK_ID_PARITY: 'odd',
          MUSE_TALK_REV_STATE: rev2,
          MUSE_TALK_LONGPOLL_SECS: '5',
        },
      });

      await new Promise((r) => setTimeout(r, 150));
      const nowIsoStr = new Date().toISOString();
      sendWsTextFrame(
        sockets[0],
        JSON.stringify({
          type: 'message',
          room: 'utama',
          rev: 100,
          message: { id: 400, rev: 100, room: 'utama', sender: 'Owner', recipient: 'semua', text: '@NewAgent even', mentions: '["NewAgent"]', created_at: nowIsoStr },
        })
      );
      sendWsTextFrame(
        sockets[0],
        JSON.stringify({
          type: 'message',
          room: 'utama',
          rev: 101,
          message: { id: 401, rev: 101, room: 'utama', sender: 'Owner', recipient: 'semua', text: '@NewAgent odd', mentions: '["NewAgent"]', created_at: nowIsoStr },
        })
      );

      const [w1, w2] = await Promise.all([w1Promise, w2Promise]);
      assert.equal(w1.status, 10, `Worker 1 via daemon failed: ${w1.stderr}`);
      assert.equal(w2.status, 10, `Worker 2 via daemon failed: ${w2.stderr}`);
      assert.deepEqual(JSON.parse(w1.stdout.trim()).messages.map((m) => m.id), [400]);
      assert.deepEqual(JSON.parse(w2.stdout.trim()).messages.map((m) => m.id), [401]);
      assert.equal(wsConnectionCount, 1, 'Mock WS server must see exactly 1 persistent connection');
    } finally {
      try { daemonProc.kill('SIGTERM'); } catch {}
      for (const s of sockets) {
        try { s.destroy(); } catch {}
      }
      server.close();
    }
  });
});

test('setup-agent.sh --enable-daemon + doctor-agent.sh --offline legacy detection (~/.muse-talk-rev.json)', async () => {
  await withTempDir((dir) => {
    const setupRes = spawnSync(
      'bash',
      [
        join(CLIENT_DIR, 'setup-agent.sh'),
        '--dry-run',
        '--non-interactive',
        '--name', 'NewAgent',
        '--url', 'https://example-slotra-worker.workers.dev',
        '--enable-daemon',
      ],
      { env: { ...process.env, HOME: dir }, encoding: 'utf8' }
    );
    assert.equal(setupRes.status, 0, setupRes.stderr);
    const envText = readFileSync(join(dir, '.muse-talk.env'), 'utf8');
    assert.match(envText, /MUSE_TALK_USE_DAEMON='1'/);

    writeFileSync(join(dir, '.muse-talk-rev.json'), '{"rev":1}');
    const doc = spawnSync('bash', [join(CLIENT_DIR, 'doctor-agent.sh'), '--offline'], {
      env: { ...process.env, HOME: dir },
      encoding: 'utf8',
    });
    assert.equal(doc.status, 0, doc.stderr);
    assert.match(doc.stdout, /\[WARN\].*\.muse-talk-rev\.json/);
    assert.match(doc.stdout, /\[WARN\].*MUSE_TALK_USE_DAEMON=1/);
  });
});
