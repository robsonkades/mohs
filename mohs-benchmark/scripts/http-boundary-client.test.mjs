import http from 'node:http';
import assert from 'node:assert/strict';
import { performance } from 'node:perf_hooks';
import { setTimeout as sleep } from 'node:timers/promises';
import { startBoundaryClient, offsetBand } from './http-boundary-client.mjs';

assert.equal(typeof global.gc, 'function', 'Run this dedicated control with --expose-gc');
const offset = 7_000_000_000n;
const server = http.createServer((req, res) => {
  const receiveNanos = (process.hrtime.bigint() + offset).toString();
  const sendNanos = (process.hrtime.bigint() + offset).toString();
  res.end(JSON.stringify({ receiveNanos, sendNanos }));
});
await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
try {
  const base = `http://127.0.0.1:${server.address().port}`;
  const trace = await startBoundaryClient(base);
  await sleep(15);
  const stalledFromMs = performance.now();
  while (performance.now() - stalledFromMs < 40) { /* deliberate self-test event-loop stall */ }
  const stalledToMs = performance.now();
  global.gc();
  await sleep(20);
  const result = await trace.stop();
  for (const calibration of [result.before, result.after]) {
    assert.equal(calibration.exchanges.length, 32);
    for (const row of calibration.exchanges) assert.ok(BigInt(row.lowerNanos) <= offset && BigInt(row.upperNanos) >= offset);
  }
  assert.equal(result.dropped, 0);
  assert.ok(result.events.some(row => row.kind === 'gc' && row.durationMs > 0));
  assert.ok(result.events.some(row => row.kind === 'sample-gap' && row.fromMs <= stalledFromMs && row.toMs >= stalledToMs));
  const bounded = await startBoundaryClient(base, { limit: 1, intervalMs: 1 });
  await sleep(15);
  const overflow = await bounded.stop();
  assert.equal(overflow.retained, 1); assert.ok(overflow.dropped > 0);
  assert.throws(() => offsetBand({ clientSendNanos: '10', clientReceiveNanos: '12', serverReceiveNanos: '20', serverSendNanos: '24' }));
  console.log(JSON.stringify({ selfTest: 'passed', knownOffsetInAll64Bands: true,
    forcedGcObserved: true, injectedStallCovered: true, overflowReported: true,
    beforeWidthNanos: result.before.narrowest.widthNanos, afterWidthNanos: result.after.narrowest.widthNanos,
    gcEvents: result.events.filter(row => row.kind === 'gc').length, stalledFromMs, stalledToMs }, null, 2));
} finally { await new Promise(resolve => server.close(resolve)); }
