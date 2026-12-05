import { lazy, Suspense, useState, type ReactNode } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { CircleAlert, Pause } from "lucide-react";
import { Link } from "@tanstack/react-router";
import { browseExecutions, fetchJobs, fetchNodes, fetchOverview } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import { STREAM_OVERVIEW_WINDOW } from "../lib/useLiveUpdates";
import { ActivityHistoryPanel } from "../components/ActivityHistoryPanel";
import { useActivityHistory } from "../lib/useHistoryHours";
import { capacityTotals, useCapacity } from "../lib/useCapacity";
import { RunnerDistribution } from "../components/RunnerDistribution";
import { RecentExecutions } from "../components/RecentExecutions";
import { StatCard } from "../components/StatCard";
import { Panel } from "../components/Panel";
import { PageStack, StatGrid } from "../components/Layout";
import { BarBreakdown, type BreakdownRow } from "../components/BarBreakdown";
import { DataFreshness } from "../components/DataFreshness";
import { TimeValue } from "../components/TimeValue";
import { EmptyState, ErrorState, Spinner } from "../components/Feedback";
import { EngineStateBadge, StatusBadge } from "../components/Badge";
import { formatDuration } from "../lib/format";
import { nodeFreshness } from "../lib/nodeStatus";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import {
  IconActivity,
  IconArrowRight,
  IconClock,
  IconGauge,
  IconListChecks,

} from "../components/Icons";
import type { JobResponse } from "../types/api";

/**
 * Recharts is the single heaviest thing this dashboard ships, and it is used by exactly one panel
 * on one route. Deferring it lets the overview paint its cards and lists immediately and stream
 * the chart in behind them. The fallback is the SAME height as the chart, so the arrival swaps
 * pixels in place instead of pushing the page down.
 */
const ExecutionActivityChart = lazy(() =>
  import("../components/ExecutionActivityChart").then((module) => ({ default: module.ExecutionActivityChart })),
);

const CHART_HEIGHT = "h-[344px] sm:h-[312px]";

/**
 * The windows the selector offers. `PT1M` is first on purpose: it is the one the SSE stream pushes,
 * so opening the dashboard on it means the snapshot arrives pushed, with no extra GET — the other
 * two fall back to polling, which is the price of choosing a window.
 */
const THROUGHPUT_WINDOWS = [STREAM_OVERVIEW_WINDOW, "PT15M", "PT1H"] as const;

function AttentionRow({ children, description, to, search, icon }: {
  children: ReactNode;
  description: string;
  to: string;
  search: Record<string, string>;
  icon: ReactNode;
}) {
  return <li><Link to={to} search={search} className="flex items-center gap-3 rounded px-1 py-2 hover:bg-muted focus-visible:outline-primary">
    {icon}
    <span className="min-w-0 flex-1"><strong className="block break-words text-xs">{children}</strong>
      <small className="text-xs text-muted-foreground">{description}</small></span>
    <IconArrowRight aria-hidden className="size-3.5 shrink-0" />
  </Link></li>;
}

function ViewAllLink({ to, search, label }: { to: string; search?: Record<string, string>; label: string }) {
  return (
    <Link to={to} search={search} className="inline-flex min-h-9 items-center gap-1.5 text-xs font-medium text-primary hover:text-brand-strong">
      {label}
      <IconArrowRight className="size-3" />
    </Link>
  );
}

/**
 * There is no "upcoming fires" endpoint — but `GET /jobs` already returns `nextFireAt` for every
 * job, and the definition list is bounded by nature (it is what the application declared at boot),
 * not by history. Sorting client-side is honest here; it would be wrong if the list were paged.
 */
type ScheduledJob = JobResponse & { nextFireAt: string };

function upcoming(jobs: JobResponse[], limit: number): ScheduledJob[] {
  return jobs
    .filter((job): job is ScheduledJob => job.nextFireAt !== null && !job.paused)
    .sort((left, right) => left.nextFireAt.localeCompare(right.nextFireAt))
    .slice(0, limit);
}

export function OverviewPage() {
  const [diagnosticsOpen, setDiagnosticsOpen] = useState(false);
  const [window, setWindow] = useState<string>(STREAM_OVERVIEW_WINDOW);

  const overview = useQuery({
    queryKey: queryKeys.overview(window),
    queryFn: ({ signal }) => fetchOverview(window, signal),
    // Switching the window changes the key, and dropping to `undefined` would blank the throughput
    // panel and the three stat cards fed by this query. Keeping the previous snapshot lets the new
    // one ease in over it — the numbers change, the layout does not.
    placeholderData: keepPreviousData,
  });
  const jobs = useQuery({ queryKey: queryKeys.jobs(), queryFn: ({ signal }) => fetchJobs(signal) });
  const nodes = useQuery({ enabled: diagnosticsOpen, queryKey: queryKeys.nodes(), queryFn: ({ signal }) => fetchNodes(signal) });
  const capacity = useCapacity();
  const slots = capacityTotals(capacity.data);
  const history = useActivityHistory().data;
  const finished = history && history.succeeded + history.failed;
  const partial = history?.buckets.some(bucket => !bucket.complete);
  const failedRecent = useQuery({
    queryKey: ["recent-executions", "FAILED", ""],
    queryFn: ({ signal }) => browseExecutions({ status: "FAILED", order: "DESC" }, undefined, signal, 5),
  });

  const failedTotal = failedRecent.data?.total;
  const pausedJobs = (jobs.data ?? []).filter((job) => job.paused);


  const attentionLoaded = !!failedRecent.data && !!jobs.data;
  const attentionError = failedRecent.error ?? jobs.error;
  const attentionEmpty =
    attentionLoaded && failedRecent.data!.items.length === 0 && pausedJobs.length === 0;

  const throughput = overview.data?.throughput;
  const throughputRows: BreakdownRow[] = [
    { label: "Concluídas", value: throughput?.succeeded ?? 0, color: "var(--status-good)" },
    { label: "Falhas", value: throughput?.failed ?? 0, color: "var(--status-critical)" },
  ];

  const nextUp = upcoming(jobs.data ?? [], 6);

  return (
    <PageStack className="workspace-overview">
      <StatGrid columns={4}>
        <StatCard label="Execuções no período" value={partial && !finished ? "—" : finished ?? "—"} detail={history ? (history.hours === 1 ? "Última hora" : "Últimas " + history.hours + " horas") + (partial ? " · cobertura parcial" : "") : undefined} icon={<IconActivity className="size-4" />} />
        <StatCard label="Taxa de sucesso" value={finished && history ? (history.succeeded / finished).toLocaleString("pt-BR", { style: "percent", minimumFractionDigits: 2, maximumFractionDigits: 2 }) : "—"} detail={history ? history.succeeded.toLocaleString("pt-BR") + " concluídas" + (partial ? " · cobertura parcial" : "") : undefined} />
        <StatCard label="Jobs ativos" to="/jobs" value={jobs.data ? (jobs.data.length - pausedJobs.length) + " / " + jobs.data.length : "—"} detail={jobs.data ? pausedJobs.length + (pausedJobs.length === 1 ? " agendamento pausado" : " agendamentos pausados") : undefined} icon={<IconListChecks className="size-4" />} />
        <StatCard label="Ocupação do nó" to="/capacity"
          value={slots ? <span className="workspace-occupancy" data-long={Math.max(slots.active, slots.max) >= 100_000}>
            {slots.active} <span>/ {slots.max}</span>
          </span> : "—"}
          detail={capacity.data ? capacity.data.runners.length + (capacity.data.runners.length === 1 ? " runner · " : " runners · ") + (capacity.data.nodeId ?? "Identidade indisponível") : undefined}
          icon={<IconGauge className="size-4" />} />
      </StatGrid>
      <section aria-label="Atividade e atenção" className="workspace-overview-activity">
        <ActivityHistoryPanel />
        <aside className="workspace-overview-context">
        <Panel variant="plain" title="Precisa de atenção" action={attentionLoaded && failedTotal !== undefined ? <span>{failedTotal + pausedJobs.length}</span> : undefined}>
          {!attentionLoaded && !attentionError && <Spinner label="Verificando" />}
          {attentionError && (
            <ErrorState compact={attentionLoaded} message={attentionError.message} onRetry={() => {
              if (failedRecent.error) void failedRecent.refetch();
              if (jobs.error) void jobs.refetch();
            }} />
          )}
          {attentionEmpty && !attentionError && (
            <div className="flex items-start gap-2.5 py-3">
              <span className="mt-1.5 size-2 shrink-0 rounded-full bg-good" aria-hidden />
              <div className="space-y-1">
                <p className="text-sm font-medium">Tudo em ordem</p>
                <p className="text-xs leading-5 text-muted-foreground">Nenhuma ocorrência precisa de atenção neste momento.</p>
              </div>
            </div>
          )}
          {attentionLoaded && !attentionEmpty && (
            <ul className="flex max-h-[356px] flex-col divide-y overflow-y-auto pr-1" aria-label="Ocorrências que precisam de atenção" tabIndex={0}>
              {failedRecent.data!.items.map((execution) => (
                <AttentionRow
                  key={execution.executionId}
                  icon={<CircleAlert className="size-4 shrink-0 text-critical" aria-hidden />}
                  description="Falha na última tentativa"
                  to="/executions"
                  search={{ executionId: execution.executionId }}
                >
                  {execution.context?.jobName ?? jobs.data?.find(job => job.jobKey === execution.jobKey)?.name ?? execution.jobKey}
                </AttentionRow>
              ))}
              {pausedJobs.slice(0, 5).map((job) => (
                <AttentionRow
                  key={job.jobKey}
                  icon={<Pause className="size-4 shrink-0 text-warning" aria-hidden />}
                  description={job.schedule.type === "ON_DEMAND" ? "Job pausado · sob demanda" : "Agendamento pausado"}
                  to="/jobs"
                  search={{ jobKey: job.jobKey }}
                >
                  {job.name}
                </AttentionRow>
              ))}
            </ul>
          )}
          {failedTotal !== undefined && failedTotal > 5 && <ViewAllLink to="/executions" search={{ status: "FAILED", window: "all" }} label={`5 de ${failedTotal} falhas · Ver todas`} />}
          {pausedJobs.length > 5 && <ViewAllLink to="/jobs" search={{ paused: "true" }} label={`5 de ${pausedJobs.length} pausados · Ver todos`} />}
        </Panel>
        <Panel variant="plain" title="Capacidade do nó" action={<ViewAllLink to="/capacity" label="Ver capacidade" />}>
          {capacity.isPending && <Spinner />}
          {capacity.error && <ErrorState message={capacity.error.message} onRetry={() => capacity.refetch()} />}
          {capacity.data && <RunnerDistribution runners={capacity.data.runners} compact />}
        </Panel>
        </aside>
      </section>
      <RecentExecutions />
      <details className="min-w-0" onToggle={event => setDiagnosticsOpen(event.currentTarget.open)}>
        <summary className="cursor-pointer py-3 text-sm font-semibold">Diagnóstico operacional</summary>
        {diagnosticsOpen && <div className="grid grid-cols-1 gap-5">
        <Panel title="Atividade" description="Ritmo de execução e tarefas pendentes no cluster." variant="plain">
          <Suspense fallback={<div className={`${CHART_HEIGHT} flex items-center justify-center`}><Spinner label="Carregando atividade" /></div>}>
            <ExecutionActivityChart />
          </Suspense>
          <p className="pt-3 text-xs leading-5 text-muted-foreground">
            Últimos 5 minutos nesta sessão do navegador. Execuções/s à esquerda; contagens do cluster à direita.
          </p>
        </Panel>

      <div className="grid min-w-0 grid-cols-1 items-start gap-5 lg:grid-cols-2">
        <Panel title="Próximos disparos" className="lg:row-span-2" action={<ViewAllLink to="/jobs" label="Ver todos os jobs" />}>
          {jobs.isPending && <Spinner label="Carregando" />}
          {jobs.error && <ErrorState compact={!!jobs.data} message={jobs.error.message} onRetry={() => jobs.refetch()} />}
          {jobs.data && nextUp.length === 0 && (
            <EmptyState
              title="Nenhum disparo agendado"
              description="Jobs recorrentes ativos aparecem aqui, em ordem de próximo disparo."
            />
          )}
          {nextUp.length > 0 && (
            <ul className="@container flex flex-col divide-y">
              {nextUp.map((job) => (
                <li key={job.jobKey} className="grid grid-cols-1 items-center gap-x-4 gap-y-1.5 py-3 first:pt-0 last:pb-0 @min-[20rem]:grid-cols-[minmax(0,1fr)_7.5rem]">
                  <div className="flex min-w-0 flex-col gap-1">
                    <Link
                      to="/jobs"
                      search={{ jobKey: job.jobKey }}
                      className="text-sm font-medium leading-5 [overflow-wrap:anywhere] hover:text-primary hover:underline"
                    >
                      {job.name}
                    </Link>
                    {job.name !== job.jobKey && <span className="font-mono text-[11px] leading-5 text-muted-foreground [overflow-wrap:anywhere]">{job.jobKey}</span>}
                  </div>
                  <span className="inline-flex items-center gap-1.5 text-xs tabular-nums text-muted-foreground">
                    <IconClock className="size-3.5 shrink-0" aria-hidden />
                    <TimeValue iso={job.nextFireAt} />
                  </span>
                </li>
              ))}
            </ul>
          )}
        </Panel>

        <Panel
          title="Execuções concluídas"
          action={
            <ToggleGroup
              type="single"
              size="sm"
              aria-label="Período das execuções concluídas"
              value={window}
              onValueChange={(next) => next && setWindow(next)}
            >
              {THROUGHPUT_WINDOWS.map((candidate) => (
                <ToggleGroupItem key={candidate} value={candidate} className="mono-label px-2">
                  {formatDuration(candidate)}
                </ToggleGroupItem>
              ))}
            </ToggleGroup>
          }
        >
          {overview.isPending && <Spinner label="Carregando" />}
          {overview.error && <ErrorState compact={!!overview.data} message={overview.error.message} onRetry={() => overview.refetch()} />}
          {throughput && <BarBreakdown rows={throughputRows} />}
          {throughput && (
            <p className="pt-2 text-xs text-muted-foreground">
              Execuções finalizadas nos últimos {formatDuration(throughput.window)}.
            </p>
          )}
          <DataFreshness className="mt-3" updatedAt={overview.dataUpdatedAt} isPlaceholderData={overview.isPlaceholderData} hasError={overview.isError} isPaused={overview.fetchStatus === "paused"} />
        </Panel>

        <Panel title="Nós do cluster">
          {nodes.isPending && <Spinner label="Carregando" />}
          {nodes.error && <ErrorState compact={!!nodes.data} message={nodes.error.message} onRetry={() => nodes.refetch()} />}
          {nodes.data && nodes.data.length === 0 && <EmptyState title="Nenhum sinal de vida registrado" />}
          {nodes.data && nodes.data.length > 0 && (
            <ul className="flex flex-col divide-y">
              {nodes.data.map((node) => {
                const status = nodeFreshness(node);
                return (
                  <li key={node.nodeId} className="space-y-2.5 py-3 first:pt-0 last:pb-0">
                    <span className="block font-mono text-xs leading-5 [overflow-wrap:anywhere]">
                      {node.nodeId}
                    </span>
                    <div className="@container flex flex-wrap items-center gap-x-3 gap-y-2">
                      <EngineStateBadge state={node.state} />
                      <StatusBadge tone={status.tone} label={status.label} live={status.tone === "good"} />
                      <span className="w-full text-xs text-muted-foreground @min-[26rem]:w-auto">
                        Sinal de vida <TimeValue iso={node.lastHeartbeatAt} />
                      </span>
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
          <DataFreshness className="mt-3" updatedAt={nodes.dataUpdatedAt} hasError={nodes.isError} isPaused={nodes.fetchStatus === "paused"} />
        </Panel>
      </div>
        </div>}
      </details>
    </PageStack>
  );
}
