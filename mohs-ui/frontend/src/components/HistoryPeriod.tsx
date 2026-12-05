import { ToggleGroup, ToggleGroupItem } from "./ui/toggle-group";
import { periods, selectHistoryHours, useHistoryHours } from "../lib/useHistoryHours";
export function HistoryPeriod() {
  const hours = useHistoryHours();
  return <ToggleGroup type="single" size="sm" className="workspace-history-period" aria-label="Período do histórico" value={String(hours)} onValueChange={v => selectHistoryHours(Number(v))}>
    {periods.map(period => <ToggleGroupItem key={period} value={String(period)}>{period}h</ToggleGroupItem>)}
  </ToggleGroup>;
}
