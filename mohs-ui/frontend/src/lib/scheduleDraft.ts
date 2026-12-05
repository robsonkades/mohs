import { durationSeconds } from "./format.ts";
import type { ScheduleType, ScheduleView } from "../types/api.ts";

export interface ScheduleFields {
  type: ScheduleType;
  expression: string;
  zone: string;
  seconds: string;
  afterFinish: boolean;
}

export interface ScheduleDraft {
  base: ScheduleView;
  fields: ScheduleFields;
  submitted: ScheduleView | null;
}

/** Compare schedule values, including the server's canonical duration representation. */
function sameSchedule(left: ScheduleView, right: ScheduleView): boolean {
  if (left.type === "CRON" && right.type === "CRON") {
    return left.expression.trim().replace(/\s+/g, " ") === right.expression.trim().replace(/\s+/g, " ")
      && left.zone === right.zone;
  }
  if (left.type === "INTERVAL" && right.type === "INTERVAL") {
    const leftSeconds = durationSeconds(left.interval);
    const rightSeconds = durationSeconds(right.interval);
    return left.afterFinish === right.afterFinish
      && (left.interval === right.interval || (leftSeconds !== null && rightSeconds !== null && leftSeconds === rightSeconds));
  }
  return left.type === "ON_DEMAND" && right.type === "ON_DEMAND";
}

/** Used for the initial form and an explicit reload; neither runs on unrelated live updates. */
export function createScheduleDraft(current: ScheduleView, defaultZone: string): ScheduleDraft {
  return {
    base: current,
    fields: {
      type: current.type,
      expression: current.type === "CRON" ? current.expression : "",
      zone: current.type === "CRON" ? current.zone : defaultZone,
      seconds: current.type === "INTERVAL" ? String(durationSeconds(current.interval) ?? "") : "",
      afterFinish: current.type === "INTERVAL" ? current.afterFinish : false,
    },
    submitted: null,
  };
}

/** A snapshot confirming our submitted values advances the base without erasing any fields. */
export function acknowledgeScheduleDraft(draft: ScheduleDraft, current: ScheduleView): ScheduleDraft {
  return draft.submitted && sameSchedule(draft.submitted, current)
    ? { ...draft, base: current, submitted: null }
    : draft;
}

export function hasScheduleConflict(draft: ScheduleDraft, current: ScheduleView): boolean {
  return !sameSchedule(acknowledgeScheduleDraft(draft, current).base, current);
}

/** The submit guard lives with the comparison so keyboard submission cannot bypass a conflict. */
export function prepareScheduleSubmission(draft: ScheduleDraft, current: ScheduleView): {
  draft: ScheduleDraft;
  schedule: ScheduleView;
} | null {
  if (hasScheduleConflict(draft, current)) return null;
  const { type, expression, zone, seconds, afterFinish } = draft.fields;
  const schedule: ScheduleView = type === "CRON"
    ? { type, expression, zone }
    : type === "INTERVAL"
      ? { type, interval: `PT${Number(seconds)}S`, afterFinish }
      : { type };
  return { draft: { ...acknowledgeScheduleDraft(draft, current), submitted: schedule }, schedule };
}
