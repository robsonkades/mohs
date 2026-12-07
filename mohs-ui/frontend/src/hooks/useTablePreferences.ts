import {useCallback, useEffect, useMemo, useState} from "react";
import {runtimeConfig} from "../lib/runtimeConfig";
import {
    type ColumnVisibility,
    preferenceKey,
    readPreference,
    resolveColumnVisibility,
    sanitizeColumnVisibility,
    type TablePreferenceKey,
    writePreference,
} from "../lib/uiPreferences";

type VisibilityUpdater = ColumnVisibility | ((previous: ColumnVisibility) => ColumnVisibility);
type PreferenceState = { key: string | undefined; ready: boolean; visibility: unknown };
const NO_DEFAULTS: ColumnVisibility = {};

export function useTablePreferences(preferencesKey: TablePreferenceKey | undefined, hideableColumnIds: readonly string[], defaults: ColumnVisibility = NO_DEFAULTS) {
  // Execution v2 omitted visible legacy columns. Its empty map must not adopt newly hidden defaults.
  const version = preferencesKey === "executions" ? 3 : 2;
  const key = preferencesKey ? preferenceKey(runtimeConfig.apiBase, `columns:${preferencesKey}:v${version}`) : undefined;
  const originalKey = preferencesKey ? preferenceKey(runtimeConfig.apiBase, `columns:${preferencesKey}`) : undefined;
  const legacyKey = preferencesKey === "executions" ? preferenceKey(runtimeConfig.apiBase, "columns:executions:v2") : originalKey;
  const [state, setState] = useState<PreferenceState>({ key, ready: false, visibility: {} });

  // Read after mounting: server rendering and the first hydration render agree.
  useEffect(() => {
    const legacy = (legacyKey ? readPreference(legacyKey) : undefined) ?? (originalKey ? readPreference(originalKey) : undefined);
    setState({ key, ready: true, visibility: resolveColumnVisibility(key ? readPreference(key) : undefined, legacy, hideableColumnIds, defaults) });
  }, [key, legacyKey, originalKey, hideableColumnIds, defaults]);

  const columnVisibility = useMemo(
    () => ({ ...sanitizeColumnVisibility(defaults, hideableColumnIds), ...sanitizeColumnVisibility(state.key === key ? state.visibility : {}, hideableColumnIds) }),
    [state.key, state.visibility, key, hideableColumnIds, defaults],
  );

  useEffect(() => {
    if (key && state.key === key && state.ready) writePreference(key, columnVisibility);
  }, [key, state.key, state.ready, columnVisibility]);

  const onColumnVisibilityChange = useCallback((updater: VisibilityUpdater) => {
    setState((current) => {
      const previous = { ...sanitizeColumnVisibility(defaults, hideableColumnIds), ...sanitizeColumnVisibility(current.key === key ? current.visibility : {}, hideableColumnIds) };
      const next = typeof updater === "function" ? updater(previous) : updater;
      return { key, ready: true, visibility: sanitizeColumnVisibility(next, hideableColumnIds) };
    });
  }, [key, hideableColumnIds, defaults]);

  const resetColumnVisibility = useCallback(() => onColumnVisibilityChange(defaults), [onColumnVisibilityChange, defaults]);
  return { columnVisibility, onColumnVisibilityChange, resetColumnVisibility };
}
