import { validateExecutionsSearch, type ExecutionsSearch } from "./executionSearch.ts";

export type ViewScope = "jobs" | "executions";
export type ViewFilters = {
  jobs: { search?: string; paused?: "true" | "false" };
  executions: Pick<ExecutionsSearch, "jobKey" | "status" | "window" | "from" | "to" | "q" | "order">;
};
export interface SavedView<S extends ViewScope = ViewScope> {
  id: string;
  name: string;
  filters: ViewFilters[S];
}
export const MAX_SAVED_VIEWS = 8;
export const MAX_VIEW_NAME = 48;

/** Saved filters also work on private HTTP deployments, where randomUUID is unavailable. */
export function newSavedViewId(source: { randomUUID?: () => string; getRandomValues: (bytes: Uint8Array<ArrayBuffer>) => Uint8Array<ArrayBuffer> } = crypto): string {
  if (typeof source.randomUUID === "function") return source.randomUUID();
  return Array.from(source.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, "0")).join("");
}

function record(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** Persist only list filters. Drawer IDs, pagination and arbitrary URL properties never survive. */
export function viewFilters<S extends ViewScope>(scope: S, value: unknown): ViewFilters[S] | null {
  if (!record(value)) return null;
  if (scope === "jobs") {
    if (value.paused !== undefined && value.paused !== "true" && value.paused !== "false") return null;
    if (value.search !== undefined && (typeof value.search !== "string" || value.search.length > 2048)) return null;
    const filters: ViewFilters["jobs"] = {};
    const search = typeof value.search === "string" ? value.search.trim() : "";
    if (search) filters.search = search;
    if (value.paused === "true" || value.paused === "false") filters.paused = value.paused;
    return filters as ViewFilters[S];
  }
  for (const key of ["jobKey", "status", "window", "from", "to", "q", "order"] as const) {
    if (value[key] !== undefined && (typeof value[key] !== "string" || value[key].length > 2048)) return null;
  }
  if (value.order !== undefined && value.order !== "ASC" && value.order !== "DESC") return null;
  if (typeof value.q === "string" && value.q.length > 200) return null;
  const parsed = validateExecutionsSearch({ jobKey: value.jobKey, status: value.status, window: value.window, from: value.from, to: value.to, q: value.q, order: value.order });
  if (parsed.filterWarning) return null;
  const filters: ViewFilters["executions"] = {};
  if (parsed.q) filters.q = parsed.q;
  if (parsed.order === "ASC") filters.order = parsed.order;
  if (parsed.jobKey) filters.jobKey = parsed.jobKey;
  if (parsed.status) filters.status = parsed.status;
  if (parsed.from) filters.from = parsed.from;
  if (parsed.to) filters.to = parsed.to;
  if (!parsed.from && !parsed.to) filters.window = parsed.window ?? "1h";
  return filters as ViewFilters[S];
}

export function sameViewFilters<S extends ViewScope>(scope: S, a: unknown, b: unknown): boolean {
  const first = viewFilters(scope, a);
  const second = viewFilters(scope, b);
  return first !== null && second !== null && JSON.stringify(first) === JSON.stringify(second);
}

/** Browser storage is untrusted and may belong to an older UI version. */
export function decodeSavedViews<S extends ViewScope>(scope: S, value: unknown): SavedView<S>[] {
  if (!Array.isArray(value)) return [];
  const views: SavedView<S>[] = [];
  for (const entry of value) {
    if (views.length >= MAX_SAVED_VIEWS) break;
    if (!record(entry) || typeof entry.id !== "string" || !/^[\w-]{1,64}$/.test(entry.id)
      || typeof entry.name !== "string" || !entry.name.trim() || entry.name.trim().length > MAX_VIEW_NAME) continue;
    const name = entry.name.trim();
    const filters = viewFilters(scope, entry.filters);
    if (filters === null || views.some((view) => view.id === entry.id || view.name.toLowerCase() === name.toLowerCase())) continue;
    views.push({ id: entry.id, name, filters });
  }
  return views;
}

export const QUICK_VIEWS = {
  jobs: [
    { name: "Jobs ativos", filters: { paused: "false" } },
    { name: "Jobs pausados", filters: { paused: "true" } },
  ],
  executions: [
    { name: "Falhas · últimas 24 horas", filters: { status: "FAILED", window: "24h" } },
    { name: "Em execução", filters: { status: "RUNNING", window: "all" } },
    { name: "Aguardando nova tentativa", filters: { status: "RETRY_WAITING", window: "all" } },
  ],
} satisfies { [S in ViewScope]: Array<{ name: string; filters: ViewFilters[S] }> };
