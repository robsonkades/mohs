import { createContext, useContext, type ReactNode } from "react";
import { createColumnHelper } from "@tanstack/react-table";
import { Loader2, Pause, Play, RotateCcw, Search, SlidersHorizontal } from "lucide-react";
import type { JobResponse } from "../types/api";
import type { AppFeatures } from "../lib/table";
import type { ColumnVisibility } from "../lib/uiPreferences";
import type { JobsSearch } from "../pages/JobsPage";
import { scheduleLabel } from "../lib/schedule";
import { DataTable } from "./DataTable";
import { TimeValue } from "./TimeValue";
import { JobPausedBadge } from "./Badge";
import { SavedViews } from "./SavedViews";
import { Button } from "./ui/button";
import { Input } from "./ui/input";

const column = createColumnHelper<AppFeatures, JobResponse>();
const DEFAULT_COLUMNS: ColumnVisibility = { runner: false, rateLimit: false, nextFireAt: false };
const COMPACT_COLUMNS = ["jobKey", "paused", "actions"];

type JobControls = {
  onOpen: (job: JobResponse) => void;
  onRun: (jobKey: string) => void;
  onAction: (job: JobResponse) => void;
  pendingJobKey?: string;
};
const JobControlsContext = createContext<JobControls | null>(null);

// Stable cell components keep the original buttons mounted while their dialogs are open.
const columns = [
  column.accessor("jobKey", { header: "Job", size: 240, enableHiding: false, cell: function JobIdentity({ row }) {
    const { onOpen } = useContext(JobControlsContext)!;
    return <button className="workspace-job-link"
      onClick={() => onOpen(row.original)} aria-haspopup="dialog" aria-label={`Abrir detalhes de ${row.original.name}`} aria-description={row.original.jobKey}>
      <span>{row.original.name}</span><small title={row.original.jobKey}>{row.original.jobKey}</small>
    </button>;
  } }),
  column.accessor("paused", { header: "Estado", size: 145, cell: (info) => <JobPausedBadge paused={info.getValue()} /> }),
  column.display({ id: "schedule", header: "Agendamento", size: 210, cell: ({ row }) => <span title={scheduleLabel(row.original.schedule)}>{scheduleLabel(row.original.schedule)}</span> }),
  column.accessor("lastExecution", { header: "Última execução", size: 170, cell: (info) => info.getValue()
    ? <TimeValue iso={info.getValue()!.startedAt} /> : <span className="text-muted-foreground">Sem início registrado</span> }),
  column.accessor("nextFireAt", { header: "Próximo disparo", size: 150, cell: (info) => info.getValue() ? <TimeValue iso={info.getValue()!} /> : "—" }),
  column.accessor("runner", { header: "Runner", size: 130, cell: (info) => info.getValue() ?? "—" }),
  column.accessor("rateLimit", { header: "Limite de throughput", size: 160, cell: (info) => info.getValue() ?? "—" }),
  column.display({ id: "actions", header: "Ações", size: 90, enableHiding: false, cell: function JobActions({ row }) {
    const { onRun, onAction, pendingJobKey } = useContext(JobControlsContext)!;
    const job = row.original;
    const pending = pendingJobKey === job.jobKey;
    return <div className="workspace-row-actions">
      <Button variant="ghost" size="icon-sm" aria-label={`Executar ${job.name}`} title="Executar job" onClick={() => onRun(job.jobKey)}><Play /></Button>
      <Button variant="ghost" size="icon-sm" disabled={pending} aria-busy={pending} aria-label={`${job.paused ? "Retomar" : "Pausar"} agendamento de ${job.name}`}
        title={job.paused ? "Retomar agendamento" : "Pausar agendamento"} onClick={() => onAction(job)}>
        {pending ? <Loader2 className="animate-spin" /> : job.paused ? <RotateCcw /> : <Pause />}
      </Button>
    </div>;
  } }),
];

export function JobsTable({ rows, total, search, onFilter, emptyState, freshness, ...controls }: JobControls & {
  rows: JobResponse[];
  total: number;
  search: JobsSearch;
  onFilter: (patch: Partial<JobsSearch>) => void;
  emptyState?: ReactNode;
  freshness: ReactNode;
}) {
  return <JobControlsContext.Provider value={controls}>
    <DataTable title="Jobs" preferencesKey="jobs" data={rows} columns={columns} getRowId={(job) => job.jobKey}
      selectedId={search.jobKey} compactColumnIds={COMPACT_COLUMNS} defaultColumnVisibility={DEFAULT_COLUMNS} emptyState={emptyState}
      toolbar={<>
        <div className="workspace-list-search">
          <Search aria-hidden="true" className="size-4" />
          <Input aria-label="Buscar jobs" placeholder="Buscar jobs ou responsáveis…" value={search.search ?? ""}
            onChange={(event) => onFilter({ search: event.target.value || undefined })} />
        </div>
        <label className="workspace-list-state"><SlidersHorizontal aria-hidden="true" className="size-4" /><span className="sr-only">Estado do job</span>
          <select className="workspace-native-select" value={search.paused ?? "all"} onChange={(event) => onFilter({ paused: event.target.value === "all" ? undefined : event.target.value as JobsSearch["paused"] })}>
            <option value="all">Todos os estados</option><option value="false">Ativos</option><option value="true">Pausados</option>
          </select>
        </label>
        {(search.search || search.paused) && <Button variant="ghost" size="sm" onClick={() => onFilter({ search: undefined, paused: undefined })}>Limpar filtros</Button>}
      </>}
      extraTools={<SavedViews scope="jobs" filters={search} onApply={(filters) => onFilter({ search: undefined, paused: undefined, ...filters })} />}
      footer={<><span className="mr-auto text-xs text-muted-foreground">{rows.length} de {total} jobs</span>{freshness}</>} />
  </JobControlsContext.Provider>;
}
