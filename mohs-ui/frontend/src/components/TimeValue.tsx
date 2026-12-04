import { useSyncExternalStore } from "react";
import { relativeTime } from "../lib/format";
import { cn } from "../lib/utils";
import { relativeTimeClock } from "../lib/relativeTimeClock";
import { UI_LOCALE } from "../lib/locale";

export const LOCAL_TIME_ZONE = Intl.DateTimeFormat().resolvedOptions().timeZone;
const subscribeToNothing = () => () => {};
const frozenSnapshot = () => 0;

const absoluteFormatter = new Intl.DateTimeFormat(UI_LOCALE, {
  year: "numeric",
  month: "short",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
  timeZoneName: "shortOffset",
});

const compactFormatter = new Intl.DateTimeFormat(UI_LOCALE, {
  month: "short",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
  timeZoneName: "shortOffset",
});

/** The offset belongs to this instant, including ranges that cross a daylight-saving change. */
export function absoluteZonedTime(iso: string): string {
  const date = new Date(iso);
  return Number.isFinite(date.getTime()) ? `${absoluteFormatter.format(date)} (${LOCAL_TIME_ZONE})` : "—";
}

/** Relative list labels retain an exact, zoned timestamp for inspection and assistive tools. */
export function TimeValue({ iso, format = "relative", className }: {
  iso: string;
  format?: "relative" | "absolute" | "compact";
  className?: string;
}) {
  const date = new Date(iso);
  const valid = Number.isFinite(date.getTime());
  const followsClock = valid && format === "relative";
  useSyncExternalStore(
    followsClock ? relativeTimeClock.subscribe : subscribeToNothing,
    followsClock ? relativeTimeClock.getSnapshot : frozenSnapshot,
    frozenSnapshot,
  );
  if (!valid) return <span className={className}>—</span>;
  const label = format === "relative" ? relativeTime(iso)
    : format === "compact" ? compactFormatter.format(date) : absoluteFormatter.format(date);
  return <time dateTime={date.toISOString()} title={absoluteZonedTime(iso)} className={cn("tabular-nums", className)}>{label}</time>;
}
