import test from "node:test";
import assert from "node:assert/strict";
import { heapUsedBytes, quantiles } from "./asset-probe.mjs";

test("request quantiles use nearest rank on the complete sample, including its tail", () => {
  const sample = Array.from({ length: 100 }, (_, index) => 100 - index);
  assert.deepEqual(quantiles(sample), { n: 100, min: 1, p50: 50, p95: 95, p99: 99, max: 100 });
  assert.equal(sample[0], 100);
  assert.deepEqual(quantiles([200, 10, 20]), { n: 3, min: 10, p50: 20, p95: 200, p99: 200, max: 200 });
  assert.deepEqual(quantiles([]), { n: 0, min: null, p50: null, p95: null, p99: null, max: null });
});

test("heap checkpoint reads the observed JDK 25 reserved/committed format and refuses missing data", () => {
  const observed = "5564:\ngarbage-first heap   total reserved 524288K, committed 131072K, used 25585K [0x00000000e0000000, 0x0000000100000000)\n region size 1024K, 1 young (1024K), 0 survivors (0K)\n";
  assert.equal(heapUsedBytes(observed), 25585 * 1024);
  assert.throws(() => heapUsedBytes("5564:\nattach unavailable"), /Unrecognized heap checkpoint/);
});
