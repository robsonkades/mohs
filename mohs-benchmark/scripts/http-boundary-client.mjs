import http from 'node:http';
import assert from 'node:assert/strict';
import { performance, PerformanceObserver } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';

const anchor = () => {
  const performanceBeforeMs = performance.now();
  const hrNanos = process.hrtime.bigint().toString();
  return { performanceBeforeMs, hrNanos, performanceAfterMs: performance.now() };
};

export function offsetBand(exchange) {
  const lower = BigInt(exchange.serverSendNanos) - BigInt(exchange.clientReceiveNanos);
  const upper = BigInt(exchange.serverReceiveNanos) - BigInt(exchange.clientSendNanos);
  assert.ok(upper >= lower, 'clock exchange violates causal ordering');
  return { lowerNanos: lower.toString(), upperNanos: upper.toString(), widthNanos: (upper - lower).toString() };
}

export async function calibrate(base, count = 32) {
  const agent = new http.Agent({ keepAlive: true, maxSockets: 1 });
  const exchanges = [];
  try {
    for (let ordinal = 0; ordinal < count; ordinal++) {
      const exchange = await new Promise((resolve, reject) => {
        const clientSendNanos = process.hrtime.bigint().toString();
        const req = http.get(new URL('/_mohs-lab/clock', base), { agent }, response => {
          let data = ''; response.setEncoding('utf8');
          response.on('data', chunk => { data += chunk; });
          response.on('error', error => { clearTimeout(deadline); reject(error); });
          response.on('end', () => {
            const clientReceiveNanos = process.hrtime.bigint().toString();
            clearTimeout(deadline);
            try {
              assert.equal(response.statusCode, 200);
              const server = JSON.parse(data);
              assert.match(server.receiveNanos, /^-?\d+$/); assert.match(server.sendNanos, /^-?\d+$/);
              assert.ok(BigInt(server.sendNanos) >= BigInt(server.receiveNanos));
              resolve({ ordinal, clientSendNanos, clientReceiveNanos,
                serverReceiveNanos: server.receiveNanos, serverSendNanos: server.sendNanos });
            } catch (error) { reject(error); }
          });
        });
        const deadline = setTimeout(() => req.destroy(new Error('clock calibration timeout')), 5000);
        req.on('error', error => { clearTimeout(deadline); reject(error); });
      });
      exchanges.push({ ...exchange, ...offsetBand(exchange) });
    }
  } finally { agent.destroy(); }
  const narrowest = exchanges.reduce((best, row) => BigInt(row.widthNanos) < BigInt(best.widthNanos) ? row : best);
  return { exchanges, narrowest, assumption: 'Offset band uses causal send/receive ordering; no network symmetry assumption' };
}

export async function startBoundaryClient(base, { limit = 400_000, intervalMs = 5 } = {}) {
  assert.ok(Number.isInteger(limit) && limit > 0);
  const events = [], anchors = [anchor()];
  let attempted = 0;
  const add = event => { if (++attempted <= limit) events.push(event); };
  const collectGc = entries => { for (const entry of entries) add({ kind: 'gc', startMs: entry.startTime,
    durationMs: entry.duration, gcKind: entry.detail.kind, flags: entry.detail.flags }); };
  const observer = new PerformanceObserver(list => collectGc(list.getEntries()));
  observer.observe({ entryTypes: ['gc'] });
  let previous = performance.now();
  const sampler = setInterval(() => {
    const now = performance.now();
    add({ kind: 'sample-gap', fromMs: previous, toMs: now, durationMs: now - previous }); previous = now;
  }, intervalMs);
  let before;
  try { before = await calibrate(base); anchors.push(anchor()); }
  catch (error) { clearInterval(sampler); observer.disconnect(); throw error; }
  return {
    async stop() {
      try {
        anchors.push(anchor());
        const after = await calibrate(base); anchors.push(anchor());
        await sleep(0);
        collectGc(observer.takeRecords());
        return { pid: process.pid, node: process.version, intervalMs, limit, attempted,
          retained: events.length, dropped: Math.max(0, attempted - limit), anchors, before, after, events,
          limitations: ['Sample gaps include timer coalescing and OS scheduling; they do not identify a cause',
            'GC intervals do not identify unrelated synchronous JavaScript callbacks',
            'Start/end clock bands do not prove a fixed offset throughout a long run'] };
      } finally { clearInterval(sampler); observer.disconnect(); }
    },
  };
}
