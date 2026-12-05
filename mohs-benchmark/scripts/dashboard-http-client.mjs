import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import assert from 'node:assert/strict';
import { performance, monitorEventLoopDelay } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';

function validate(family, data, expected) {
  assert.ok(data && typeof data === 'object', 'JSON object/array required');
  if (family === 'submit') assert.equal(typeof data.executionId, 'string', 'missing executionId');
  if (family === 'overview') {
    for (const state of ['ENQUEUED', 'RUNNING', 'RETRY_WAITING']) assert.equal(typeof data.executionCountsByStatus?.[state], 'number');
    assert.ok(data.throughput && data.recent);
  }
  if (['jobs', 'nodes', 'runners'].includes(family)) {
    assert.ok(Array.isArray(data));
    assert.ok(data.length > 0);
    if (family === 'jobs') assert.equal(data.length, 201);
  }
  if (family === 'detail') assert.equal(typeof data.executionId, 'string');
  if (family === 'browse' || family === 'cursor') {
    assert.equal(data.total, expected.total);
    assert.ok(Array.isArray(data.items));
    assert.equal(data.items.length, Math.min(8, expected.total));
    assert.equal(Object.values(data.countsByStatus).reduce((a, b) => a + b, 0), expected.total);
    const ids = data.items.map(item => item.executionId);
    assert.equal(new Set(ids).size, ids.length);
    assert.ok(ids.every(id => !expected.previous?.includes(id)), 'repeated page identity');
    assert.ok(ids.every((id, i) => i === 0 || (expected.order === 'ASC' ? ids[i - 1] < id : ids[i - 1] > id)));
    assert.equal(typeof data.asOf, 'string');
    assert.equal(typeof data.checkedAt, 'string');
    if (expected.total > 16) assert.equal(typeof data.nextCursor, 'string');
  }
}

async function request(base, agent, route, family, body, expected = {}, headers = {}, clientTimings = false) {
  const started = performance.now();
  const timing = clientTimings ? { startedMonotonicMs: started } : null;
  const mark = name => { if (timing) timing[name] = performance.now() - started; };
  return new Promise(resolve => {
    let ended = false;
    let status = 0;
    const result = (outcome, error, data, durationMs = performance.now() - started) => {
      if (ended) return;
      ended = true;
      clearTimeout(deadline);
      resolve({ status, outcome, error: error?.message ?? '', durationMs, data, ...(timing ? { timing } : {}) });
    };
    const req = http.request(new URL(route, base), {
      agent, method: body ? 'POST' : 'GET', headers: { ...headers, ...(body ? { 'Content-Type': 'application/json' } : {}) },
    }, response => {
      mark('responseHeadersMs');
      status = response.statusCode;
      response.setEncoding('utf8');
      let text = '';
      response.on('data', chunk => {
        text += chunk;
        if (text.length > 2_000_000) req.destroy(new Error('response exceeds fixture bound'));
      });
      response.on('error', error => result('TRANSPORT_ERROR', error));
      response.on('end', () => {
        const durationMs = performance.now() - started;
        if (timing) timing.responseEndMs = durationMs;
        try {
          assert.equal(status, body ? 202 : 200, `HTTP ${status}: ${text.slice(0, 160)}`);
          const data = JSON.parse(text);
          validate(family, data, expected);
          mark('validationEndMs');
          result('OK', null, data, durationMs);
        } catch (error) { mark('validationEndMs'); result('CHECK_FAILED', error, null, durationMs); }
      });
    });
    if (timing) {
      req.once('socket', socket => {
        mark('socketAssignedMs');
        timing.reusedSocket = req.reusedSocket;
        const address = () => { timing.localPort = socket.localPort; timing.remotePort = socket.remotePort; };
        if (socket.connecting) socket.once('connect', () => { mark('connectedMs'); address(); });
        else address();
      });
      req.once('finish', () => mark('requestFlushedMs'));
    }
    const deadline = setTimeout(() => req.destroy(new Error('absolute request deadline 5000ms')), 5000);
    req.on('error', error => result('TRANSPORT_ERROR', error));
    req.end(body ? JSON.stringify(body) : undefined);
  });
}

if (process.argv[2] === '--self-test') {
  const server = http.createServer((_req, res) => {
    res.writeHead(202, { 'Content-Type': 'application/json' });
    res.end('{"wrongField":"accepted"}');
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const agent = new http.Agent({ keepAlive: true });
  const bad = await request(`http://127.0.0.1:${server.address().port}`, agent, '/', 'submit', {}, {}, {}, true);
  assert.equal(bad.status, 202);
  assert.equal(bad.outcome, 'CHECK_FAILED');
  assert.match(bad.error, /executionId/);
  assert.ok(bad.timing.socketAssignedMs >= 0);
  assert.ok(bad.timing.requestFlushedMs <= bad.timing.responseHeadersMs);
  assert.ok(bad.timing.responseHeadersMs <= bad.timing.responseEndMs);
  assert.equal(bad.timing.responseEndMs, bad.durationMs);
  assert.ok(bad.timing.validationEndMs >= bad.timing.responseEndMs);
  assert.equal(bad.timing.remotePort, server.address().port);
  assert.throws(() => validate('browse', { total: 7, items: [], countsByStatus: {} }, { total: 8 }));
  agent.destroy();
  await new Promise(resolve => server.close(resolve));
  console.log(JSON.stringify({ selfTest: 'passed', invalidHttp202Rejected: true, invalidBrowseRejected: true, clientTimingOrderVerified: true, node: process.version }));
} else {
  await run(JSON.parse(fs.readFileSync(process.argv[2], 'utf8')));
}

async function run(config) {
  const { directory, base, phase, dashboard, warmSeconds, measureSeconds, anchor, detailId } = config;
  const boundaryTrace = config.boundaryTrace
    ? await (await import('./http-boundary-client.mjs')).startBoundaryClient(base) : null;
  const agent = new http.Agent({ keepAlive: true, maxSockets: 64, maxFreeSockets: 16 });
  const streamAgent = new http.Agent({ keepAlive: true, maxSockets: 4 });
  const rows = [];
  const frames = [];
  const streamErrors = [];
  const resources = [];
  const openStreams = new Map();
  let inFlight = 0;
  let maxInFlight = 0;
  let stopping = false;
  let requestSequence = 0;
  const totalMs = (warmSeconds + measureSeconds) * 1000;
  const start = performance.now() + 500;
  const startEpochMs = Date.now() + 500;
  fs.writeFileSync(path.join(directory, `${phase}-timing.json`), JSON.stringify({ ...config, startEpochMs, startMonotonicMs: start, node: process.version, pid: process.pid }, null, 2));
  const lag = monitorEventLoopDelay({ resolution: 10 });
  lag.enable();
  let cpu = process.cpuUsage();
  let sampleAt = performance.now();
  const sampler = setInterval(() => {
    const now = performance.now();
    const next = process.cpuUsage();
    resources.push({ offsetMs: now - start, epochMs: Date.now(), cpuFraction: (next.user - cpu.user + next.system - cpu.system) / ((now - sampleAt) * 1000),
      rss: process.memoryUsage().rss, heap: process.memoryUsage().heapUsed, eventLoopP99Ms: lag.percentile(99) / 1e6, inFlight });
    cpu = next; sampleAt = now; lag.reset();
  }, 1000);

  const send = async (plannedMs, route, family, options = {}) => {
    const actualMs = performance.now() - start;
    const requestId = `${phase}-${++requestSequence}`;
    const row = { requestId, phase, family, plannedMs, actualMs, latenessMs: Math.max(0, actualMs - plannedMs), warmup: plannedMs < warmSeconds * 1000,
      route, sequence: options.sequence ?? null, executionId: null, status: 0, durationMs: null, outcome: 'DROPPED', error: '' };
    if (inFlight >= 64 || row.latenessMs > 1000) {
      row.error = inFlight >= 64 ? 'generator in-flight bound' : 'start more than 1000ms late'; rows.push(row); return null;
    }
    inFlight++; maxInFlight = Math.max(maxInFlight, inFlight);
    try {
      const result = await request(base, agent, route, family, options.body, options.expected,
        { ...options.headers, 'X-Mohs-Lab-Request': requestId }, config.clientTimings === true);
      Object.assign(row, { ...result, data: undefined });
      if (family === 'submit' && result.data) row.executionId = result.data.executionId;
      rows.push(row);
      return result.outcome === 'OK' ? result.data : null;
    } finally { inFlight--; }
  };

  const schedule = async (intervalMs, offsetMs, action) => {
    const pending = [];
    for (let planned = offsetMs, ordinal = 0; planned < totalMs; planned += intervalMs, ordinal++) {
      await sleep(Math.max(0, start + planned - performance.now()));
      pending.push(action(planned, ordinal));
    }
    await Promise.all(pending);
  };

  function openStream(index, generation) {
    let expectedClose = false;
    let lastAsOf = -Infinity;
    let buffer = '';
    const connection = `${index}-${generation}`;
    const req = http.get(new URL('/api/mohs/v1/overview/stream?executionMode=invalidation', base),
      { agent: streamAgent, headers: { Accept: 'text/event-stream' } }, response => {
        if (response.statusCode !== 200) streamErrors.push({ connection, error: `HTTP ${response.statusCode}` });
        response.setEncoding('utf8');
        response.on('data', chunk => {
          buffer += chunk;
          for (;;) {
            const boundary = /\r?\n\r?\n/.exec(buffer);
            if (!boundary) break;
            const frame = buffer.slice(0, boundary.index);
            buffer = buffer.slice(boundary.index + boundary[0].length);
            if (!frame.trim() || frame.startsWith(':')) continue;
            const event = frame.split(/\r?\n/).find(line => line.startsWith('event:'))?.slice(6).trim();
            const raw = frame.split(/\r?\n/).filter(line => line.startsWith('data:')).map(line => line.slice(5).trimStart()).join('\n');
            try {
              const envelope = JSON.parse(raw);
              assert.ok(['overview', 'jobs', 'nodes', 'runners', 'executions'].includes(event));
              const asOf = Date.parse(envelope.asOf);
              assert.ok(Number.isFinite(asOf));
              assert.ok(asOf >= lastAsOf, 'SSE asOf regressed');
              lastAsOf = asOf;
              if (event === 'executions') assert.equal(envelope.data?.changed, true);
              else validate(event, envelope.data);
              frames.push({ connection, event, asOf: envelope.asOf, receivedMs: performance.now() - start,
                ageMs: Date.now() - Date.parse(envelope.asOf), bytes: Buffer.byteLength(raw) });
            } catch (error) { streamErrors.push({ connection, event, error: error.message, offsetMs: performance.now() - start }); }
          }
        });
        response.on('error', error => { if (!expectedClose && !stopping) streamErrors.push({ connection, error: error.message }); });
        response.on('end', () => { if (!expectedClose && !stopping) streamErrors.push({ connection, error: 'unexpected EOF' }); });
      });
    req.on('error', error => { if (!expectedClose && !stopping) streamErrors.push({ connection, error: error.message }); });
    openStreams.set(index, () => { expectedClose = true; req.destroy(); });
  }

  const activities = [schedule(200, 0, (planned, sequence) => send(planned, '/api/mohs/v1/jobs/http-worker/schedule', 'submit', {
    sequence, body: { payload: { phase, sequence }, priority: 'NORMAL' },
    headers: { 'Idempotency-Key': `${phase}-${sequence}`, 'X-Mohs-Actor': phase },
  }))];
  if (dashboard) {
    for (let tab = 0; tab < 2; tab++) {
      activities.push((async () => {
        await sleep(Math.max(0, start + tab * 250 - performance.now())); openStream(tab, 0);
        await sleep(Math.max(0, start + warmSeconds * 1000 + measureSeconds * 500 - performance.now()));
        openStreams.get(tab)?.(); openStream(tab, 1);
      })());
      activities.push(schedule(15_000, tab * 500, planned => Promise.all([
        send(planned, '/api/mohs/v1/overview?window=PT1H', 'overview'), send(planned, '/api/mohs/v1/jobs', 'jobs'),
        send(planned, '/api/mohs/v1/nodes', 'nodes'), send(planned, '/api/mohs/v1/runners', 'runners'),
      ])));
    }
    for (let tab = 0; tab < 4; tab++) {
      activities.push(schedule(2000, tab * 400, async (planned, ordinal) => {
        const window = [1, 6, 24][(ordinal + tab) % 3];
        const text = ['CONCILIACAO', 'not-present', '%_['][Math.floor((ordinal + tab) / 3) % 3];
        const total = text === 'not-present' ? 0 : ({ 1: 1250, 6: 5000, 24: 10000 })[window];
        const order = ordinal % 2 === 0 ? 'DESC' : 'ASC';
        const params = new URLSearchParams({ from: new Date(Date.parse(anchor) - window * 3600_000).toISOString(), to: anchor, q: text, order, size: '8' });
        const first = await send(planned, `/api/mohs/v1/executions/browse?${params}`, 'browse', { expected: { total, order } });
        if (first?.nextCursor && ordinal % 2 === 0) {
          params.set('cursor', first.nextCursor);
          await send(performance.now() - start, `/api/mohs/v1/executions/browse?${params}`, 'cursor',
            { expected: { total, order, previous: first.items.map(item => item.executionId) } });
        }
        if (ordinal % 3 === 0) await send(performance.now() - start, `/api/mohs/v1/executions/${detailId}`, 'detail');
      }));
    }
  }
  await Promise.all(activities);
  await sleep(Math.max(0, start + totalMs - performance.now()));
  stopping = true;
  for (const close of openStreams.values()) close();
  agent.destroy(); streamAgent.destroy(); clearInterval(sampler); lag.disable();
  const file = (name, value) => fs.writeFileSync(path.join(directory, `${phase}-${name}.json`), JSON.stringify(value, null, 2));
  if (boundaryTrace) file('boundary-client', await boundaryTrace.stop());
  file('requests', rows); file('frames', frames); file('resources', resources); file('stream-errors', streamErrors);
  const errors = rows.filter(row => row.outcome !== 'OK').length + streamErrors.length;
  const summary = { phase, dashboard, scheduledSubmissions: (warmSeconds + measureSeconds) * 5,
    submissions: rows.filter(row => row.family === 'submit').length, accepted: rows.filter(row => row.family === 'submit' && row.outcome === 'OK').length,
    requests: rows.length, errors, frames: frames.length, maxInFlight, startEpochMs, finishedEpochMs: Date.now(),
    clockDriftMs: Date.now() - startEpochMs - (performance.now() - start) };
  file('summary', summary);
  console.log(JSON.stringify(summary));
  if (errors) process.exitCode = 1;
}
