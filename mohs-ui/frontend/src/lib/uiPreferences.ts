export interface PreferenceStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}

export type TablePreferenceKey = "jobs" | "executions";
export type ColumnVisibility = Record<string, boolean>;

// Keep failed writes for the lifetime of this page, including empty collections.
// Serialized snapshots prevent a caller from mutating a saved value by reference.
const sessionPreferences = new Map<string, string>();

/** The API scope keeps dashboards mounted on the same origin independent. */
export function preferenceKey(scope: string, name: string): string {
  return `mohs:ui:v1:${encodeURIComponent(scope)}:${name}`;
}

function browserStorage(): PreferenceStorage | null {
  try {
    return typeof window === "undefined" ? null : window.localStorage;
  } catch {
    return null;
  }
}

/** Treat browser preferences as optional, untrusted input. */
export function readPreference(key: string, storage: PreferenceStorage | null = browserStorage()): unknown {
  try {
    const value = sessionPreferences.get(key) ?? storage?.getItem(key);
    return value == null ? undefined : JSON.parse(value) as unknown;
  } catch {
    return undefined;
  }
}

export function writePreference(key: string, value: unknown, storage: PreferenceStorage | null = browserStorage()): boolean {
  try {
    const serialized = JSON.stringify(value);
    if (serialized === undefined) return false;
    sessionPreferences.set(key, serialized);
    if (!storage) return false;
    storage.setItem(key, serialized);
    sessionPreferences.delete(key);
    return true;
  } catch {
    return false;
  }
}

function browserCookie(): string {
  try {
    return typeof document === "undefined" ? "" : document.cookie;
  } catch {
    return "";
  }
}

export function readSidebarOpen(
  scope: string,
  defaultOpen: boolean,
  storage: PreferenceStorage | null = browserStorage(),
  legacyCookie: string = browserCookie(),
): boolean {
  const saved = readPreference(preferenceKey(scope, "sidebar-open"), storage);
  if (typeof saved === "boolean") return saved;

  // Earlier versions only wrote this unscoped cookie. Restrict compatibility to
  // the original API mount so it cannot leak into another application's sidebar.
  if (scope === "/api/mohs/v1") {
    const legacyValue = legacyCookie.split(";").map((part) => part.trim()).find((part) => part.startsWith("sidebar_state="))?.slice("sidebar_state=".length);
    if (legacyValue === "true" || legacyValue === "false") return legacyValue === "true";
  }
  return defaultOpen;
}

/** Only eligible leaf columns can be hidden; identity columns never enter this map. */
export function sanitizeColumnVisibility(value: unknown, hideableColumnIds: readonly string[]): ColumnVisibility {
  if (!value || typeof value !== "object" || Array.isArray(value)) return {};
  const candidate = value as Record<string, unknown>;
  const entries = hideableColumnIds.flatMap((id) => {
    if (id === "__proto__" || id === "constructor" || id === "prototype") return [];
    return Object.hasOwn(candidate, id) && typeof candidate[id] === "boolean" ? [[id, candidate[id]] as const] : [];
  });
  return Object.fromEntries(entries);
}

/** Version 1 omitted visible columns. Preserve that meaning when moving to new defaults. */
export function resolveColumnVisibility(saved: unknown, legacy: unknown, ids: readonly string[], defaults: ColumnVisibility): ColumnVisibility {
  const valid = (value: unknown) => value !== null && typeof value === "object" && !Array.isArray(value);
  const base = sanitizeColumnVisibility(defaults, ids);
  if (valid(saved)) return { ...base, ...sanitizeColumnVisibility(saved, ids) };
  if (valid(legacy)) {
    const old = sanitizeColumnVisibility(legacy, ids);
    return Object.fromEntries(ids.filter((id) => !["__proto__", "constructor", "prototype"].includes(id)).map((id) => [id, old[id] ?? true]));
  }
  return base;
}
