import { UtilizationBar } from "./UtilizationBar";
import type { NodeCapacity } from "../lib/api";

export function RunnerDistribution({ runners, compact = false }: { runners: NodeCapacity["runners"]; compact?: boolean }) {
  if (!runners.length) return <p className="text-sm text-muted-foreground">Nenhum runner registrado.</p>;
  return <ul className={compact ? "workspace-runner-bars compact" : "workspace-runner-bars"}>{runners.map(r => <li key={r.name}>
    <div className="flex justify-between gap-2 text-sm"><span className="break-all font-mono">{r.name}</span><span>{r.active} / {r.max}</span></div>
    {r.max > 0 ? <UtilizationBar tone={r.active >= r.max ? "serious" : "info"} label={"Ocupação de " + r.name} percent={100 * r.active / r.max} /> : <span className="text-xs text-muted-foreground">Sem slots configurados</span>}
    {!compact && r.description && <p className="mt-2 text-sm">{r.description}</p>}
    {!compact && (!r.description || r.queued > 0) && <p className="mt-1 text-xs text-muted-foreground">{r.mode === "CPU" ? "Pool de processamento · " + r.queued + " na fila" : "Execução de E/S com concorrência limitada"}</p>}
  </li>)}</ul>;
}
