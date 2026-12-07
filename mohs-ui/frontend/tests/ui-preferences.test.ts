import assert from "node:assert/strict";
import {test} from "node:test";
import {
    preferenceKey,
    type PreferenceStorage,
    readPreference,
    readSidebarOpen,
    resolveColumnVisibility,
    sanitizeColumnVisibility,
    writePreference,
} from "../src/lib/uiPreferences.ts";

test("column migration preserves implicit legacy visibility, new defaults and explicit restoration", () => {
  const ids = ["paused", "schedule", "runner", "rateLimit"];
  const defaults = { runner: false, rateLimit: false };
  assert.deepEqual(resolveColumnVisibility(undefined, undefined, ids, defaults), defaults);
  assert.deepEqual(resolveColumnVisibility(undefined, { schedule: false }, ids, defaults), { paused: true, schedule: false, runner: true, rateLimit: true });
  assert.deepEqual(resolveColumnVisibility({ ...defaults, schedule: true }, { schedule: false }, ids, defaults), { ...defaults, schedule: true });
  assert.deepEqual(resolveColumnVisibility(defaults, {}, ids, defaults), defaults);
  assert.deepEqual(resolveColumnVisibility([], "corrupt", ids, defaults), defaults);
  assert.deepEqual(resolveColumnVisibility({ jobKey: false, runner: "false" }, undefined, ids, defaults), defaults);
});

function memoryStorage(): PreferenceStorage {
  const values = new Map<string, string>();
  return {
    getItem: (key) => values.get(key) ?? null,
    setItem: (key, value) => { values.set(key, value); },
  };
}

test("preferences tolerate absent, corrupt, blocked and unavailable browser storage", () => {
  const storage = memoryStorage();
  assert.equal(readPreference("missing", storage), undefined);
  storage.setItem("corrupt", "{invalid");
  assert.equal(readPreference("corrupt", storage), undefined);
  const blocked: PreferenceStorage = {
    getItem() { throw new Error("Storage is blocked"); },
    setItem() { throw new Error("Storage quota exceeded"); },
  };
  assert.equal(readPreference("anything", blocked), undefined);
  assert.equal(writePreference("anything", false, blocked), false);
  assert.equal(readPreference("anything", null), false);
  assert.equal(writePreference("anything", false, null), false);
  // Node has no window/document: importing and calling the browser defaults is safe.
  assert.equal(readPreference("not-written"), undefined);
  assert.equal(writePreference("anything", false), false);
  assert.equal(readPreference("anything"), false);
  assert.equal(readSidebarOpen("/custom/api", true), true);
});

test("jobs, executions and different API mounts retain independent preferences", () => {
  const storage = memoryStorage();
  const jobs = preferenceKey("/api/mohs/v1", "columns:jobs");
  const executions = preferenceKey("/api/mohs/v1", "columns:executions");
  const otherJobs = preferenceKey("/other/api", "columns:jobs");
  assert.equal(writePreference(jobs, { runner: false }, storage), true);
  assert.equal(writePreference(executions, { duration: false }, storage), true);
  assert.equal(writePreference(otherJobs, { schedule: false }, storage), true);
  assert.deepEqual(readPreference(jobs, storage), { runner: false });
  assert.deepEqual(readPreference(executions, storage), { duration: false });
  assert.deepEqual(readPreference(otherJobs, storage), { schedule: false });
  assert.notEqual(preferenceKey("/a:b", "c"), preferenceKey("/a", "b:c"));
});

test("column preferences cannot hide identity columns or introduce stale and invalid values", () => {
  const persisted = JSON.parse('{"jobKey":false,"runner":false,"schedule":true,"removedColumn":false,"paused":"false","nextFireAt":0,"__proto__":{"polluted":true}}');
  assert.deepEqual(sanitizeColumnVisibility(persisted, ["runner", "schedule", "paused", "nextFireAt"]), {
    runner: false,
    schedule: true,
  });
  assert.equal(Object.hasOwn(sanitizeColumnVisibility(persisted, ["runner"]), "jobKey"), false);
  for (const invalid of [null, undefined, "false", false, [], 42]) {
    assert.deepEqual(sanitizeColumnVisibility(invalid, ["runner"]), {});
  }
  assert.deepEqual(sanitizeColumnVisibility(Object.create({ runner: false }), ["runner"]), {});
  assert.deepEqual(sanitizeColumnVisibility(JSON.parse('{"constructor":false,"__proto__":false,"prototype":false}'), ["constructor", "__proto__", "prototype"]), {});
});

test("sidebar restores booleans, prefers scoped storage and safely recovers the legacy default mount", () => {
  const storage = memoryStorage();
  const scope = "/api/mohs/v1";
  const key = preferenceKey(scope, "sidebar-open");
  assert.equal(readSidebarOpen(scope, true, storage, "other=value; sidebar_state=false"), false);
  assert.equal(readSidebarOpen(scope, false, storage, "sidebar_state=true; other=value"), true);
  writePreference(key, true, storage);
  assert.equal(readSidebarOpen(scope, false, storage, "sidebar_state=false"), true);
  writePreference(key, false, storage);
  assert.equal(readSidebarOpen(scope, true, storage, "sidebar_state=true"), false);
  for (const invalid of ["false", 0, null, {}, []]) {
    writePreference(key, invalid, storage);
    assert.equal(readSidebarOpen(scope, true, storage, "sidebar_state=corrupt"), true);
  }
  assert.equal(readSidebarOpen("/other/api", true, storage, "sidebar_state=false"), true);
  writePreference(preferenceKey("/other/api", "sidebar-open"), false, storage);
  assert.equal(readSidebarOpen("/other/api", true, storage, ""), false);
});

test("blocked storage accessors and unserializable values remain optional", () => {
  const previousWindow = Object.getOwnPropertyDescriptor(globalThis, "window");
  Object.defineProperty(globalThis, "window", {
    configurable: true,
    value: { get localStorage() { throw new Error("SecurityError"); } },
  });
  try {
    assert.equal(readPreference("blocked"), undefined);
    assert.equal(writePreference("blocked", true), false);
    assert.equal(readPreference("blocked"), true);
  } finally {
    if (previousWindow) Object.defineProperty(globalThis, "window", previousWindow);
    else Reflect.deleteProperty(globalThis, "window");
  }
  const circular: { self?: unknown } = {};
  circular.self = circular;
  assert.equal(writePreference("circular", circular, memoryStorage()), false);
  assert.equal(writePreference("undefined", undefined, memoryStorage()), false);
});

test("failed writes survive remounts and override stale stored views until storage recovers", () => {
  const key = preferenceKey("/quota/api", "saved-views:jobs");
  const durable = memoryStorage();
  const oldViews = [{ id: "old", name: "Old view" }];
  durable.setItem(key, JSON.stringify(oldViews));
  let quotaExceeded = true;
  const storage: PreferenceStorage = {
    getItem: (name) => durable.getItem(name),
    setItem(name, value) {
      if (quotaExceeded) throw new Error("QuotaExceededError");
      durable.setItem(name, value);
    },
  };

  const nextViews = [{ id: "new", name: "New view" }];
  assert.equal(writePreference(key, nextViews, storage), false);
  nextViews[0]!.name = "Unsaved edit";
  // A freshly mounted component reads the new snapshot, not stale localStorage.
  assert.deepEqual(readPreference(key, storage), [{ id: "new", name: "New view" }]);
  assert.deepEqual(JSON.parse(durable.getItem(key)!), oldViews);

  assert.equal(writePreference(key, [], storage), false);
  assert.deepEqual(readPreference(key, storage), []);
  assert.deepEqual(readPreference(key, null), []);

  quotaExceeded = false;
  assert.equal(writePreference(key, [], storage), true);
  assert.deepEqual(JSON.parse(durable.getItem(key)!), []);
  // A successful write clears the fallback, allowing future storage changes in.
  const externalViews = [{ id: "external", name: "Another tab" }];
  durable.setItem(key, JSON.stringify(externalViews));
  assert.deepEqual(readPreference(key, storage), externalViews);
});

test("session-only preferences isolate API scopes and jobs from executions", () => {
  const jobs = preferenceKey("/session/api", "saved-views:jobs");
  const executions = preferenceKey("/session/api", "saved-views:executions");
  const otherJobs = preferenceKey("/other-session/api", "saved-views:jobs");
  assert.equal(writePreference(jobs, [{ id: "job-view" }], null), false);
  assert.equal(writePreference(executions, [{ id: "execution-view" }], null), false);
  assert.equal(writePreference(otherJobs, [{ id: "other-job-view" }], null), false);
  assert.equal(writePreference(jobs, [], null), false);
  const blocked: PreferenceStorage = {
    getItem() { throw new Error("SecurityError"); },
    setItem() { throw new Error("SecurityError"); },
  };
  assert.deepEqual(readPreference(jobs, blocked), []);
  assert.deepEqual(readPreference(executions, blocked), [{ id: "execution-view" }]);
  assert.deepEqual(readPreference(otherJobs, blocked), [{ id: "other-job-view" }]);
});
