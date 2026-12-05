import assert from "node:assert/strict";
import { test } from "node:test";
import { relativeTime } from "../src/lib/format.ts";
import { createRelativeTimeClock } from "../src/lib/relativeTimeClock.ts";

function clockHarness(initiallyVisible = true) {
  let now = Date.UTC(2026, 10, 15, 12);
  let visible = initiallyVisible;
  const timers = new Set<() => void>();
  const visibilityListeners = new Set<() => void>();
  const clock = createRelativeTimeClock({
    now: () => now,
    isVisible: () => visible,
    everySecond: (callback) => { timers.add(callback); return () => timers.delete(callback); },
    onVisibilityChange: (callback) => { visibilityListeners.add(callback); return () => visibilityListeners.delete(callback); },
  });
  return {
    clock, timers, visibilityListeners,
    now: () => now,
    advance(milliseconds: number) { now += milliseconds; timers.forEach((callback) => callback()); },
    show(next: boolean) { visible = next; visibilityListeners.forEach((callback) => callback()); },
  };
}

test("relative labels age without data updates and share one timer across consumers", (context) => {
  const harness = clockHarness();
  context.mock.method(Date, "now", harness.now);
  const scheduledAt = new Date(harness.now() - 1000).toISOString();
  let label = relativeTime(scheduledAt);
  let secondConsumerTicks = 0;
  const unsubscribe = harness.clock.subscribe(() => { label = relativeTime(scheduledAt); });
  const unsubscribeSecond = harness.clock.subscribe(() => { secondConsumerTicks++; });
  assert.equal(label, "há 1 segundo");
  assert.equal(harness.timers.size, 1);
  assert.equal(harness.visibilityListeners.size, 1);

  harness.advance(60_000);
  assert.equal(label, "há 1 minuto");
  assert.equal(secondConsumerTicks, 1);
  unsubscribe();
  assert.equal(harness.timers.size, 1);
  unsubscribeSecond();
  assert.equal(harness.timers.size, 0);
  assert.equal(harness.visibilityListeners.size, 0);
});

test("hidden tabs stop the shared timer and refresh immediately on return", () => {
  const harness = clockHarness(false);
  let ticks = 0;
  const unsubscribe = harness.clock.subscribe(() => { ticks++; });
  assert.equal(harness.timers.size, 0);
  harness.advance(60_000);
  assert.equal(ticks, 0);
  harness.show(true);
  assert.equal(ticks, 1);
  assert.equal(harness.clock.getSnapshot(), Math.floor(harness.now() / 1000));
  assert.equal(harness.timers.size, 1);
  harness.show(true);
  assert.equal(harness.timers.size, 1);
  assert.equal(ticks, 1);

  harness.show(false);
  assert.equal(harness.timers.size, 0);
  harness.advance(3_600_000);
  assert.equal(ticks, 1);
  harness.show(true);
  assert.equal(ticks, 2);
  assert.equal(harness.clock.getSnapshot(), Math.floor(harness.now() / 1000));
  unsubscribe();
  assert.equal(harness.timers.size, 0);
});
