import { useMemo, type ReactNode } from "react";
import { createColumnHelper } from "@tanstack/react-table";
import type { ExecutionSummaryResponse } from "../types/api";
import type { AppFeatures } from "../lib/table";
import { durationLabel, executionAttempt } from "../lib/executionView";
import { DataTable } from "./DataTable";
import { ExecutionStateBadge } from "./Badge";
import { TimeValue } from "./TimeValue";

const column = createColumnHelper<AppFeatures, ExecutionSummaryResponse>();
const DEFAULT_COLUMNS = { jobKey: false, scheduledAt: false, firedAt: false, actor: false };
const COMPACT_COLUMNS = ["executionId", "state", "duration"];

export function ExecutionsTable({ rows, title = "Histórico de execuções", selectedId, onOpen, onJob, footer, toolbar, extraTools, emptyState }: {
  rows: ExecutionSummaryResponse[];
  title?: string;
  selectedId?: string;
  onOpen: (execution: ExecutionSummaryResponse) => void;
  onJob: (jobKey: string) => void;
  footer: ReactNode;
  toolbar: ReactNode;
  extraTools?: ReactNode;
  emptyState?: ReactNode;
}) {
  const columns = useMemo(() => [
    column.accessor("executionId", { header: "Job / execução", size: 280, enableHiding: false, cell: ({ row }) => <button className="workspace-job-link"
      onClick={(event) => { event.stopPropagation(); onOpen(row.original); }} aria-haspopup="dialog"
      aria-label={`Abrir execução ${row.original.executionId} de ${row.original.context?.jobName ?? row.original.jobKey}`}>
      <span>{row.original.context?.jobName ?? row.original.jobKey}</span><small title={row.original.executionId}>{row.original.executionId}</small>
    </button> }),
    column.accessor("state", { header: "Status", size: 170, cell: (info) => <ExecutionStateBadge state={info.getValue()} /> }),
    column.display({ id: "startedAt", header: "Início", size: 140, cell: ({ row }) => {
      const start = executionAttempt(row.original).startedAt;
      return start ? <TimeValue iso={start} /> : <span title="Sem início registrado para esta tentativa">—</span>;
    } }),
    column.display({ id: "duration", header: "Duração", size: 125, cell: ({ row }) => {
      const attempt = executionAttempt(row.original);
      return <span className="font-mono text-xs" title={attempt.duration === null ? "Duração disponível quando início e término da mesma tentativa estão registrados" : "Duração da tentativa"}>{durationLabel(attempt.duration)}</span>;
    } }),
    column.display({ id: "runner", header: "Runner", size: 135, cell: ({ row }) => {
      const runner = executionAttempt(row.original).runner;
      return runner ? <span className="workspace-runner-tag" title={runner}>{runner}</span> : <span title="Runner histórico não registrado para esta tentativa">—</span>;
    } }),
    column.accessor("jobKey", { header: "ID do job", size: 200, cell: (info) => <button className="text-primary hover:underline" onClick={(event) => {
      event.stopPropagation(); onJob(info.getValue());
    }}>{info.getValue()}</button> }),
    column.accessor("scheduledAt", { header: "Agendamento previsto", size: 140, cell: (info) => <TimeValue iso={info.getValue()} /> }),
    column.accessor("firedAt", { header: "Aquisição", size: 140, cell: (info) => info.getValue() ? <TimeValue iso={info.getValue()!} /> : "—" }),
    column.accessor("actor", { header: "Solicitante", size: 150, cell: (info) => info.getValue() }),
  ], [onOpen, onJob]);

  return <div className="workspace-executions"><DataTable title={title} preferencesKey="executions" showTitleWithToolbar
    data={rows} columns={columns} getRowId={(row) => row.executionId} selectedId={selectedId}
    onRowClick={onOpen} rowAccent={(row) => row.state === "FAILED" ? "var(--status-critical)" : undefined}
    compactColumnIds={COMPACT_COLUMNS} defaultColumnVisibility={DEFAULT_COLUMNS}
    toolbar={toolbar} extraTools={extraTools} emptyState={emptyState} footer={footer} /></div>;
}
