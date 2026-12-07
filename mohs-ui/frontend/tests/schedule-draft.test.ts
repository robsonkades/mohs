import assert from "node:assert/strict";
import {test} from "node:test";
import {
    acknowledgeScheduleDraft,
    createScheduleDraft,
    hasScheduleConflict,
    prepareScheduleSubmission
} from "../src/lib/scheduleDraft.ts";
import type {ScheduleView} from "../src/types/api.ts";

const cron: ScheduleView = { type: "CRON", expression: "0 */5 * * * *", zone: "UTC" };
const interval: ScheduleView = { type: "INTERVAL", interval: "PT1M", afterFinish: false };

test("a remote change blocks submission without erasing a local schedule draft", () => {
  const initial = createScheduleDraft(cron, "America/Sao_Paulo");
  const draft = { ...initial, fields: { ...initial.fields, expression: "0 */10 * * * *" } };
  assert.equal(hasScheduleConflict(draft, { ...cron }), false);
  for (const remote of [
    { ...cron, expression: "0 */15 * * * *" },
    { ...cron, zone: "Europe/London" },
    interval,
    { type: "ON_DEMAND" },
  ] satisfies ScheduleView[]) {
    assert.equal(hasScheduleConflict(draft, remote), true);
    assert.equal(prepareScheduleSubmission(draft, remote), null);
    assert.equal(acknowledgeScheduleDraft(draft, remote), draft);
    assert.equal(draft.fields.expression, "0 */10 * * * *");
    assert.deepEqual(draft.base, cron);
  }
});

test("explicit reload adopts each schedule shape and restores valid submission", () => {
  for (const remote of [cron, interval, { type: "ON_DEMAND" }] satisfies ScheduleView[]) {
    const reloaded = createScheduleDraft(remote, "America/Sao_Paulo");
    assert.equal(hasScheduleConflict(reloaded, remote), false);
    assert.equal(reloaded.submitted, null);
    assert.equal(reloaded.fields.type, remote.type);
    assert.equal(reloaded.fields.zone, remote.type === "CRON" ? remote.zone : "America/Sao_Paulo");
    assert.equal(reloaded.fields.expression, remote.type === "CRON" ? remote.expression : "");
    assert.equal(reloaded.fields.seconds, remote.type === "INTERVAL" ? "60" : "");
    assert.equal(reloaded.fields.afterFinish, false);
    assert.deepEqual(prepareScheduleSubmission(reloaded, remote)?.schedule,
      remote.type === "INTERVAL" ? { ...remote, interval: "PT60S" } : remote);
  }
});

test("equivalent server duration strings do not conflict, but fixed delay changes do", () => {
  const draft = createScheduleDraft(interval, "UTC");
  assert.equal(hasScheduleConflict(draft, { ...interval, interval: "PT60S" }), false);
  assert.equal(hasScheduleConflict(draft, { ...interval, afterFinish: true }), true);
  assert.equal(hasScheduleConflict(draft, { ...interval, interval: "PT1M0.000001S" }), true);
});

test("our confirmed submission advances the base and retains subsequent local edits", () => {
  const initial = createScheduleDraft(cron, "UTC");
  const edited = { ...initial, fields: { ...initial.fields, type: "INTERVAL" as const, seconds: "90", afterFinish: true } };
  const submitted = prepareScheduleSubmission(edited, cron)!;
  assert.deepEqual(submitted.schedule, { type: "INTERVAL", interval: "PT90S", afterFinish: true });
  const confirmed: ScheduleView = { type: "INTERVAL", interval: "PT1M30S", afterFinish: true };
  const withMoreEdits = { ...submitted.draft, fields: { ...submitted.draft.fields, seconds: "120" } };
  assert.equal(hasScheduleConflict(withMoreEdits, confirmed), false);
  const acknowledged = acknowledgeScheduleDraft(withMoreEdits, confirmed);
  assert.deepEqual(acknowledged.base, confirmed);
  assert.equal(acknowledged.submitted, null);
  assert.equal(acknowledged.fields.seconds, "120");
  assert.equal(hasScheduleConflict(acknowledged, cron), true);
  assert.deepEqual(prepareScheduleSubmission(acknowledged, confirmed)?.schedule,
    { type: "INTERVAL", interval: "PT120S", afterFinish: true });
});

test("an unrelated remote value cannot be mistaken for confirmation of an in-flight submission", () => {
  const initial = createScheduleDraft(interval, "UTC");
  const submitted = prepareScheduleSubmission({ ...initial, fields: { ...initial.fields, seconds: "120" } }, interval)!;
  const remote: ScheduleView = { type: "INTERVAL", interval: "PT3M", afterFinish: false };
  assert.equal(acknowledgeScheduleDraft(submitted.draft, remote), submitted.draft);
  assert.equal(hasScheduleConflict(submitted.draft, remote), true);
  assert.equal(prepareScheduleSubmission(submitted.draft, remote), null);
  const reloaded = createScheduleDraft(remote, "UTC");
  assert.equal(reloaded.fields.seconds, "180");
  assert.deepEqual(prepareScheduleSubmission(reloaded, remote)?.schedule,
    { type: "INTERVAL", interval: "PT180S", afterFinish: false });
});

test("subsecond intervals and both interval modes retain their API payload precision", () => {
  for (const afterFinish of [false, true]) {
    const current: ScheduleView = { type: "INTERVAL", interval: "PT0.000001S", afterFinish };
    const draft = createScheduleDraft(current, "UTC");
    assert.equal(draft.fields.seconds, "0.000001");
    assert.equal(draft.fields.afterFinish, afterFinish);
    assert.deepEqual(prepareScheduleSubmission(draft, current)?.schedule, current);
  }
});
