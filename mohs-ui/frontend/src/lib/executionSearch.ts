import { EXECUTION_STATES, type ExecutionState } from "../types/api.ts";
import { isTimeWindow, type TimeWindow } from "./timeWindows.ts";
import { elapsedMilliseconds } from "./instant.ts";

export interface ExecutionsSearch {
  q?: string;
  order?: "ASC" | "DESC";
  jobKey?: string;
  status?: ExecutionState;
  executionId?: string;
  window?: TimeWindow;
  from?: string;
  to?: string;
  filterWarning?: string;
}

function nonEmpty(value: unknown): string | undefined {
  return typeof value === "string" && value.length > 0 ? value : undefined;
}

// TimePrecision.eligible rounds up to a stored microsecond. The last nanoseconds
// before year 1000 can therefore reach the first representable timestamp.
const FIRST_ELIGIBLE_INPUT = "0999-12-31T23:59:59.999999001Z";
const LAST_ELIGIBLE_INPUT = "9999-12-31T23:59:59.999999Z";

function instant(value: unknown): string | undefined {
  const text = nonEmpty(value);
  // Require an explicit zone: shared links must describe the same instants on every browser.
  if (!text) return undefined;
  const parts = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2})(?:\.\d{1,9})?)?(?:Z|[+-](\d{2}):(\d{2}))$/i.exec(text);
  if (!parts || !Number.isFinite(Date.parse(text))) return undefined;
  const [, year, month, day, hour, minute, second = "0", offsetHour = "0", offsetMinute = "0"] = parts;
  const lastDay = new Date(0);
  lastDay.setUTCFullYear(Number(year), Number(month), 0);
  if (Number(month) < 1 || Number(month) > 12 || Number(day) < 1 || Number(day) > lastDay.getUTCDate()
    || Number(hour) > 23 || Number(minute) > 59 || Number(second) > 59) return undefined;
  if (Number(offsetHour) * 60 + Number(offsetMinute) > 18 * 60) return undefined;
  if (elapsedMilliseconds(FIRST_ELIGIBLE_INPUT, text) < 0 || elapsedMilliseconds(text, LAST_ELIGIBLE_INPUT) < 0) {
    return undefined;
  }
  return text;
}

const FILTER_WARNING = "Filtros inválidos foram removidos. O período precisa de datas válidas com fuso e término após o início.";

export function validateExecutionsSearch(search: Record<string, unknown>): ExecutionsSearch {
  let from = instant(search.from);
  let to = instant(search.to);
  const rawStatus = nonEmpty(search.status);
  const status = EXECUTION_STATES.find((state) => state === rawStatus);
  const invalidRange = (nonEmpty(search.from) !== undefined && !from)
    || (nonEmpty(search.to) !== undefined && !to)
    || (from !== undefined && to !== undefined && elapsedMilliseconds(from, to) <= 0);
  if (invalidRange) {
    from = undefined;
    to = undefined;
  }
  const invalidWindow = search.window !== undefined && !isTimeWindow(search.window);
  const invalidStatus = rawStatus !== undefined && status === undefined;
  return {
    q: nonEmpty(search.q)?.slice(0, 200),
    order: search.order === "ASC" ? "ASC" : "DESC",
    jobKey: nonEmpty(search.jobKey),
    executionId: nonEmpty(search.executionId),
    status,
    window: invalidRange || invalidWindow ? "1h" : isTimeWindow(search.window) ? search.window : "1h",
    from,
    to,
    // The router may validate an already-normalized search again before rendering it.
    filterWarning: invalidRange || invalidWindow || invalidStatus || search.filterWarning === FILTER_WARNING
      ? FILTER_WARNING
      : undefined,
  };
}
