import test from "node:test";
import assert from "node:assert/strict";
import { clsSessionMaximum, distribution, performanceSummary, retainedGrowth, thresholdFlags } from "./metrics.mjs";

test("CLS excludes input shifts and takes the largest session, not lifetime sum", () => {
  const entries = [
    { startTime: 100, value: 0.04 }, { startTime: 900, value: 0.05 },
    { startTime: 950, value: 0.9, hadRecentInput: true },
    { startTime: 1900, value: 0.02 }, { startTime: 2100, value: 0.03 },
  ];
  assert.equal(clsSessionMaximum(entries), 0.09);
  assert.equal(clsSessionMaximum(Array.from({ length: 8 }, (_, i) => ({ startTime: i * 900, value: 0.01 }))), 0.060000000000000005);
});

test("unsupported or missing timing observations cannot pass as zero", () => {
  const summary = performanceSummary({ supported: [], entries: [], dropped: 0 });
  assert.equal(summary.cls, null);
  assert.equal(summary.lcpMs, null);
  assert.equal(summary.blockingMs, null);
  assert.equal(thresholdFlags("missing", summary, { cls: 0.1, lcpMs: 2500, blockingMs: 200 }).length, 3);
});

test("blocking time subtracts the first 50 ms of each task and keeps failures", () => {
  const summary = performanceSummary({ supported: ["longtask"], dropped: 3,
    entries: [{ entryType: "longtask", duration: 65 }, { entryType: "longtask", duration: 150 }] });
  assert.equal(summary.blockingMs, 115);
  assert.equal(summary.dropped, 3);
  assert.equal(thresholdFlags("test", summary, { blockingMs: 100 }).length, 1);
  assert.deepEqual(distribution([10, 30, 20, 80]), { n: 4, min: 10, median: 25, max: 80 });
});

test("settled growth reports retained objects without equating natural heap with a leak", () => {
  const base = { heap: 10 * 1024 * 1024, elements: 500, listeners: 200, documents: 1 };
  assert.equal(retainedGrowth(base, { ...base, heap: 14 * 1024 * 1024, elements: 540 }).flags.length, 0);
  assert.deepEqual(retainedGrowth(base, { ...base, documents: 2 }).flags.map((flag) => flag.metric), ["documents"]);
});
