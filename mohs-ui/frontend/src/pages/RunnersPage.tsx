import { useQuery } from "@tanstack/react-query";
import { fetchNodes, fetchRunners } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import { EmptyState, ErrorState, Spinner } from "../components/Feedback";
import { Panel } from "../components/Panel";
import { PageStack, StatGrid } from "../components/Layout";
import { StatCard } from "../components/StatCard";
import { Badge } from "@/components/ui/badge";
import { UtilizationBar, utilizationTone } from "../components/UtilizationBar";
import { IconServer } from "../components/Icons";
import { DataFreshness } from "../components/DataFreshness";
import type { RunnerResponse } from "../types/api";

/**
 * How busy a runner is right now, as a percentage of its declared ceiling. Clamped because
 * `running` counts what was accepted: a CPU runner with a queue can legitimately hold more than
 * `max` in flight, and a bar past 100% would read as a bug rather than as a backlog.
 */
function loadPercent(runner: RunnerResponse): number {
  if (runner.max <= 0) {
    return 0;
  }
  return Math.min(100, Math.max(0, (runner.running / runner.max) * 100));
}

function RunnerRow({ runner }: { runner: RunnerResponse }) {
  // Fila é conceito do modo CPU. No IO não há nada entre aceitar e executar — se running
  // passar de max ali, é a janela entre o incremento do contador e o semáforo, não acúmulo:
  // dizer "waiting in the queue" seria inventar um sintoma.
  const queued = runner.mode === "CPU" ? Math.max(0, runner.running - runner.max) : 0;

  return (
    <li className="grid min-w-0 grid-cols-1 gap-3 py-5 first:pt-0 last:pb-0 sm:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)] sm:gap-x-10 sm:gap-y-2">
      <div className="flex items-center justify-between gap-3 sm:row-span-2">
        <div className="flex min-w-0 items-center gap-2.5">
          <span className="min-w-0 font-medium [overflow-wrap:anywhere]">{runner.name}</span>
          <Badge variant="outline" className="mono-label shrink-0 bg-muted/40 text-muted-foreground">
            {runner.mode}
          </Badge>
        </div>
        <span className="shrink-0 font-mono text-sm tabular-nums">
          <span className="font-semibold text-foreground">{runner.running}</span>
          <span className="text-muted-foreground"> / {runner.max}</span>
        </span>
      </div>
      {/*
        Past the ceiling the bar is pinned at 100%, so saturation has to be said in another
        channel — otherwise 8/8 and 503/8 draw the same picture and the queue we chose to count
        becomes invisible. The tone is forced to critical when there IS a queue, rather than
        letting the clamped percentage decide.
      */}
      <UtilizationBar
        percent={loadPercent(runner)}
        label={`Ocupação de ${runner.name}`}
        tone={queued > 0 ? "critical" : utilizationTone(loadPercent(runner))}
      />
      {queued > 0 ? (
        <p className="text-xs font-medium text-destructive">
          {queued} na fila. Este runner recebe tarefas mais rápido do que consegue concluí-las.
        </p>
      ) : (
        <p className="text-xs leading-5 text-muted-foreground">
          {runner.mode === "IO"
            ? "Threads virtuais · tarefas acima da capacidade são rejeitadas."
            : "Threads de plataforma · a ocupação inclui tarefas na fila."}
        </p>
      )}
    </li>
  );
}

/**
 * The runners of the node that answered this request — not of the cluster.
 *
 * <p>A runner is a thread pool, and a thread pool lives in a process: two instances of the same
 * runner on different nodes have independent occupancy, and there is no sum that would mean
 * anything. Behind a load balancer, two refreshes can legitimately report different numbers. The
 * page says so out loud, because every other screen here shows cluster-wide state and the reader
 * has no reason to assume this one is different.
 */
export function RunnersPage() {
  // Fed by the stream's `runners` frame, reversing an earlier "node-local data stays out of a
  // cluster-wide channel" call. No interval of
  // its own: with both, an SSE pinned to one node and a poll round-robining across the load
  // balancer would write two different nodes' counters into one cache key twice a second.
  const runners = useQuery({
    queryKey: queryKeys.runners(),
    queryFn: ({ signal }) => fetchRunners(signal),
  });
  const nodes = useQuery({ queryKey: queryKeys.nodes(), queryFn: ({ signal }) => fetchNodes(signal) });

  const data = runners.data ?? [];
  const totalRunning = data.reduce((sum, runner) => sum + runner.running, 0);
  const totalCapacity = data.reduce((sum, runner) => sum + runner.max, 0);

  return (
    <PageStack>
      <StatGrid columns={4}>
        <StatCard
          label="Runners"
          value={runners.isPending ? "…" : runners.error ? "—" : data.length}
          icon={<IconServer className="size-4" />}
          accent
        />
        <StatCard label="Tarefas admitidas" value={runners.isPending ? "…" : runners.error ? "—" : totalRunning} />
        <StatCard label="Capacidade" value={runners.isPending ? "…" : runners.error ? "—" : totalCapacity} />
        <StatCard
          label="Nós no cluster"
          value={nodes.isPending ? "…" : nodes.error ? "—" : (nodes.data?.length ?? 0)}
        />
      </StatGrid>
      {nodes.error && <ErrorState compact message={nodes.error.message} onRetry={() => void nodes.refetch()} />}

      <Panel title="Capacidade dos runners" description="Leituras do nó que respondeu à consulta. O balanceador pode direcionar a próxima atualização para outro nó.">
        {runners.isPending && <Spinner label="Carregando runners" />}
        {runners.error && <ErrorState compact={!!runners.data} message={runners.error.message} onRetry={() => runners.refetch()} />}
        {runners.data && data.length === 0 && (
          <EmptyState
            title="Nenhum runner registrado"
            description="Os runners ficam disponíveis após a inicialização do motor. Verifique se o nó está em operação."
          />
        )}
        {data.length > 0 && (
          <ul className="divide-y divide-border/70">
            {data.map((runner) => (
              <RunnerRow key={runner.name} runner={runner} />
            ))}
          </ul>
        )}
      </Panel>
      <DataFreshness updatedAt={runners.dataUpdatedAt} hasError={runners.isError} isPaused={runners.fetchStatus === "paused"} />
    </PageStack>
  );
}
