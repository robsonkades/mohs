import assert from "node:assert/strict";
import {test} from "node:test";
import {
    decodeSavedViews,
    MAX_SAVED_VIEWS,
    newSavedViewId,
    sameViewFilters,
    viewFilters
} from "../src/lib/savedViews.ts";

test("saving a view also creates a valid ID without the secure-context randomUUID API", () => {
  const id = newSavedViewId({ getRandomValues(bytes) { bytes.fill(10); return bytes; } });
  assert.equal(id, "0a".repeat(16));
  assert.equal(decodeSavedViews("jobs", [{ id, name: "HTTP deployment", filters: {} }]).length, 1);
});

test("saved views persist only list filters, never drawer selection or arbitrary properties", () => {
  assert.deepEqual(viewFilters("jobs", { search: " invoice ", paused: "true", jobKey: "private-drawer", extra: "ignored" }), { search: "invoice", paused: "true" });
  assert.deepEqual(viewFilters("executions", { status: "FAILED", window: "24h", jobKey: "invoice", executionId: "private-drawer", cursor: "secret" }), { jobKey: "invoice", status: "FAILED", window: "24h" });
  assert.ok(sameViewFilters("jobs", { paused: "false", search: "x", jobKey: "drawer" }, { search: "x", paused: "false" }));
  assert.ok(sameViewFilters("executions", {}, { window: "1h" }));
});

test("saved ranges preserve absolute instants and invalid filters do not silently broaden a saved view", () => {
  const range = { from: "2026-11-15T10:15:00-03:00", to: "2026-11-15T11:45:00-03:00" };
  assert.deepEqual(viewFilters("executions", { ...range, window: "24h" }), range);
  for (const invalid of [{ status: "DESTROYED" }, { window: "constructor" }, { from: "yesterday" }, { from: range.to, to: range.from }, { from: "2026-11-15T10:15:00" }, { jobKey: {} }]) {
    assert.equal(viewFilters("executions", invalid), null);
  }
  assert.equal(viewFilters("jobs", { paused: true }), null);
  assert.equal(viewFilters("jobs", []), null);
});

test("corrupt or oversized saved preferences are bounded, sanitized and deduplicated", () => {
  assert.deepEqual(decodeSavedViews("jobs", "not an array"), []);
  const entries = [null, { id: "invalid", name: "", filters: {} }, { id: "first", name: " Paused ", filters: { paused: "true", jobKey: "drawer" } },
    { id: "first", name: "Duplicate ID", filters: {} }, { id: "other", name: "paused", filters: {} },
    ...Array.from({ length: 20 }, (_, index) => ({ id: `id-${index}`, name: `View ${index}`, filters: { search: `${index}` } }))];
  const decoded = decodeSavedViews("jobs", entries);
  assert.equal(decoded.length, MAX_SAVED_VIEWS);
  assert.deepEqual(decoded[0], { id: "first", name: "Paused", filters: { paused: "true" } });
  assert.equal(new Set(decoded.map((view) => view.id)).size, MAX_SAVED_VIEWS);
  assert.deepEqual(decodeSavedViews("jobs", JSON.parse(JSON.stringify(decoded))), decoded);
});
