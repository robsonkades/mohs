import test from "node:test";
import assert from "node:assert/strict";
import { routeWaterfall } from "./route-waterfall.mjs";

const action = { start: 1000, end: 2000, durationMs: 1000, timeOrigin: 1_000_000 };
const resource = (name, startTime, responseEnd) => ({ name: `http://localhost/assets/${name}-hash.js`, startTime, responseEnd, responseStart: startTime + 100 });
const raw = (chartStart) => ({ timeOrigin: action.timeOrigin, entries: [], resources: [resource("OverviewPage", 1010, 1200), resource("ExecutionActivityChart", chartStart, 1850)] });

test("route decomposition distinguishes overlapping downloads from serial discovery on the same document clock", () => {
  const serial = routeWaterfall(action, raw(1210));
  assert.equal(serial.startGapMs, 200);
  assert.equal(serial.chartStartsBeforePageEnds, false);
  const parallel = routeWaterfall(action, raw(1015));
  assert.equal(parallel.startGapMs, 5);
  assert.equal(parallel.chartStartsBeforePageEnds, true);
  assert.equal(parallel.afterChartMs, 150);
  assert.equal(parallel.noEarlyImport, true);
});

test("route decomposition rejects other document clocks and missing or duplicate resources", () => {
  assert.throws(() => routeWaterfall(action, { ...raw(1015), timeOrigin: 0 }), /clocks differ/);
  assert.throws(() => routeWaterfall(action, { ...raw(1015), resources: [] }), /Expected one/);
  const duplicate = raw(1015); duplicate.resources.push(duplicate.resources[1]);
  assert.throws(() => routeWaterfall(action, duplicate), /Expected one/);
});

test("only unique valid overview readings from the current document before the input count", () => {
  const network = { currentLoaderId: "current", requests: [
    { id: "new", loaderId: "current", start: 10, wallTime: 1000 },
    { id: "old", loaderId: "old", start: 10, wallTime: 1000 },
  ], sseEvents: [
    { requestId: "new", timestamp: 10.1, asOf: "2026-11-22T00:00:00Z" },
    { requestId: "new", timestamp: 10.2, asOf: "2026-11-22T00:00:00Z" },
    { requestId: "new", timestamp: 10.3, asOf: "2026-11-22T00:00:02Z" },
    { requestId: "new", timestamp: 11.1, asOf: "2026-11-22T00:00:04Z" },
    { requestId: "old", timestamp: 10.4, asOf: "2026-11-22T00:00:06Z" },
    { requestId: "new", timestamp: 10.5, asOf: "invalid" },
  ] };
  assert.equal(routeWaterfall(action, raw(1015), network).overviewReadingsBeforeClick, 2);
});
