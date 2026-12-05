import test from "node:test";
import assert from "node:assert/strict";
import { attemptDuration, durationLabel, executionAttempt } from "../src/lib/executionView.ts";
import type { ExecutionSummaryResponse } from "../src/types/api.ts";

const startedAt = "2026-11-17T10:00:00.000123Z";
const finishedAt = "2026-11-17T10:00:00.000323Z";
const execution: ExecutionSummaryResponse = {
  executionId: "execution", jobKey: "job", state: "FAILED", scheduledAt: startedAt, firedAt: null, actor: "test",
  lastStartedAttempt: { number: 1, startedAt },
  context: { jobName: "Job", activeAttemptNumber: null, nextAttemptAt: null, finishedAt,
    lastFinishedAttempt: { number: 1, finishedAt, outcome: "FAILED" }, attemptStartRecorded: true,
    startedRunner: "cpu", startedNodeId: "node" },
};

test("duration retains microseconds and rejects missing, invalid or backwards clocks", () => {
  assert.equal(attemptDuration(startedAt, finishedAt), 0.2);
  assert.equal(durationLabel(0.2), "0,2 ms");
  assert.equal(durationLabel(1567), "1,57 s");
  assert.equal(durationLabel(61_500), "1 min 1 s");
  for (const year of [1969, 2026, 2500, 9999]) {
    const start = `${year}-01-01T00:00:00.000001Z`;
    const finish = `${year}-01-01T00:00:00.000002Z`;
    assert.equal(attemptDuration(start, finish), 0.001);
  }
  assert.equal(attemptDuration(null, finishedAt), null);
  assert.equal(attemptDuration("invalid", finishedAt), null);
  assert.equal(attemptDuration(finishedAt, startedAt), null);
  assert.equal(attemptDuration("2026-11-17T07:00:00-03:00", "2026-11-17T10:00:01Z"), 1000);
});

test("completed attempt uses only its durably matched admission", () => {
  assert.deepEqual(executionAttempt(execution), { number: 1, startedAt, finishedAt, outcome: "FAILED", runner: "cpu", nodeId: "node", duration: 0.2 });
  const unmatched = executionAttempt({ ...execution, context: { ...execution.context!, attemptStartRecorded: false } });
  assert.equal(unmatched.startedAt, null);
  assert.equal(unmatched.duration, null);
  assert.equal(unmatched.runner, null);
  assert.equal(unmatched.finishedAt, finishedAt);
});

test("queued retry never borrows its previous runner, timing or duration", () => {
  for (const state of ["ENQUEUED", "RETRY_WAITING", "RUNNING"] as const) {
    const view = executionAttempt({ ...execution, state, context: { ...execution.context!, activeAttemptNumber: 2, attemptStartRecorded: false } });
    assert.deepEqual(view, { number: 2, startedAt: null, finishedAt: null, outcome: null, runner: null, nodeId: null, duration: null });
  }
});

test("running retry has its own admission and no previous completion time", () => {
  const view = executionAttempt({ ...execution, state: "RUNNING", lastStartedAttempt: { number: 2, startedAt },
    context: { ...execution.context!, activeAttemptNumber: 2, startedRunner: "io" } });
  assert.equal(view.startedAt, startedAt);
  assert.equal(view.runner, "io");
  assert.equal(view.duration, null);
  assert.equal(view.finishedAt, null);
});

test("legacy responses and inconsistent attempt numbers remain unknown", () => {
  assert.equal(executionAttempt({ ...execution, context: undefined }).startedAt, null);
  assert.equal(executionAttempt({ ...execution, context: { ...execution.context!, activeAttemptNumber: 2 } }).startedAt, null);
  const legacy = executionAttempt({ ...execution, lastStartedAttempt: null });
  assert.equal(legacy.startedAt, null);
  assert.equal(legacy.duration, null);
  assert.equal(legacy.runner, null);
});
