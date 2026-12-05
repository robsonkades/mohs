import { useSyncExternalStore } from "react";
import { API_BASE, fetchActivityHistory } from "./api";
import { useQuery } from "@tanstack/react-query";
import { preferenceKey, readPreference, writePreference } from "./uiPreferences";

const key = preferenceKey(API_BASE, "history-hours");
export const periods = [1, 6, 24] as const;
const changes = new EventTarget();
function currentHours() {
  const saved = readPreference(key);
  return saved === 6 || saved === 24 ? saved : 1;
}
function subscribe(listener: () => void) {
  changes.addEventListener("change", listener);
  return () => changes.removeEventListener("change", listener);
}
export function useHistoryHours() {
  return useSyncExternalStore(subscribe, currentHours, () => 1);
}
export function selectHistoryHours(hours: number) {
  if (hours !== 1 && hours !== 6 && hours !== 24) return;
  writePreference(key, hours);
  changes.dispatchEvent(new Event("change"));
}
export function useActivityHistory() {
  const hours = useHistoryHours();
  return useQuery({ queryKey: ["activity-history", hours], queryFn: ({ signal }) => fetchActivityHistory(hours, signal) });
}
