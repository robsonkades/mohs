import {useState} from "react";
import {useQuery} from "@tanstack/react-query";
import {ChevronRight, Server} from "lucide-react";
import {type ClusterNodeCapacity, fetchClusterCapacity} from "../lib/api";
import {PageStack, StatGrid} from "../components/Layout";
import {Panel} from "../components/Panel";
import {StatCard} from "../components/StatCard";
import {EngineStateBadge, StatusBadge} from "../components/Badge";
import {EmptyState, ErrorState, Spinner} from "../components/Feedback";
import {Drawer} from "../components/Drawer";
import {RunnerDistribution} from "../components/RunnerDistribution";
import {UtilizationBar} from "../components/UtilizationBar";
import {TimeValue} from "../components/TimeValue";
import {DataFreshness} from "../components/DataFreshness";
import {Button} from "../components/ui/button";
import {RateLimitsPage} from "./RateLimitsPage";

function NodeRow({ node, onSelect }: { node: ClusterNodeCapacity; onSelect: () => void }) {
  const sample = node.capacity;
  const expired = !node.live && node.state !== "STOPPED";
  return <section aria-label={node.nodeId} className="min-w-0 space-y-3 py-4">
    <div className="flex flex-wrap items-center justify-between gap-2">
      <div className="flex min-w-0 items-center gap-2">
        <Server aria-hidden className="size-4 shrink-0 text-muted-foreground" />
        <h3 className="min-w-0 font-mono text-sm font-medium [overflow-wrap:anywhere]">{node.nodeId}</h3>
      </div>
      {expired ? <StatusBadge tone="warning" label="Sessão expirada" /> : <EngineStateBadge state={node.state} />}
    </div>
    <p className="text-xs text-muted-foreground">Último heartbeat · <TimeValue iso={node.asOf} format="compact" /></p>
    {sample ? <>
      <div className="flex items-center justify-between gap-2 text-xs text-muted-foreground">
        <span>Execuções em andamento</span><span className="font-mono text-foreground">{sample.inFlight} / {sample.dispatchLimit}</span>
      </div>
      <UtilizationBar label={"Ocupação de " + node.nodeId} percent={100 * sample.inFlight / sample.dispatchLimit} />
      <Button variant="outline" size="sm" aria-label={"Ver runners de " + node.nodeId} aria-haspopup="dialog" onClick={onSelect}>
        Ver runners <ChevronRight aria-hidden className="size-3.5" />
      </Button>
    </> : <p className="text-xs text-muted-foreground">{node.live ? "Capacidade ainda não publicada." : "Sem leitura de capacidade vigente."}</p>}
  </section>;
}

export function CapacityPage() {
  const query = useQuery({ queryKey: ["cluster-capacity"], queryFn: ({ signal }) => fetchClusterCapacity(signal) });
  const [selectedId, setSelectedId] = useState<string>();
  const nodes = query.data;
  const retained = nodes?.filter(node => node.state !== "STOPPED") ?? [];
  const fresh = retained.filter(node => node.live && node.capacity).length;
  const running = nodes?.filter(node => node.state === "RUNNING") ?? [];
  const readings = running.flatMap(node => node.live && node.capacity ? [node.capacity] : []);
  const inFlight = readings.reduce((sum, sample) => sum + sample.inFlight, 0);
  const limit = readings.reduce((sum, sample) => sum + sample.dispatchLimit, 0);
  const selected = nodes?.find(node => node.nodeId === selectedId);

  return <PageStack className="workspace-capacity">
    {query.isPending && <Spinner label="Consultando capacidade do cluster" />}
    {query.error && <ErrorState compact={!!nodes} message={query.error.message} onRetry={() => query.refetch()} />}
    <StatGrid columns={3}>
      <StatCard label="Execuções em andamento" value={limit ? inFlight + " / " + limit : "—"} detail="Nos nós em operação" />
      <StatCard label="Ocupação de despacho" value={limit ? Math.round(100 * inFlight / limit) + "%" : "—"} />
      <StatCard label="Nós com leitura vigente" value={nodes ? fresh + " / " + retained.length : "—"} detail="Exclui sessões encerradas" />
    </StatGrid>
    {readings.length < running.length && <p role="status" className="rounded-md border border-warning/20 bg-warning/5 p-3 text-xs leading-5 text-warning">
      Total parcial. Há instâncias com sessão expirada ou sem leitura de capacidade.
    </p>}
    <div className="workspace-capacity-layout">
      <Panel variant="plain" title="Capacidade por nó" description="Ocupação em relação ao limite de despacho de cada instância.">
        {nodes?.length === 0 && <EmptyState title="Nenhuma instância registrada" />}
        <div className="divide-y">{nodes?.map(node => <NodeRow key={node.nodeId} node={node} onSelect={() => setSelectedId(node.nodeId)} />)}</div>
      </Panel>
      <RateLimitsPage embedded />
    </div>
    <DataFreshness updatedAt={query.dataUpdatedAt} hasError={query.isError} isPaused={query.fetchStatus === "paused"} />
    <Drawer open={selectedId !== undefined} onClose={() => setSelectedId(undefined)} label="Runners do nó" title={selectedId}
      description={selected && <>Último heartbeat · <TimeValue iso={selected.asOf} format="compact" /></>}>
      {selected?.capacity ? <RunnerDistribution runners={selected.capacity.runners} /> : <EmptyState title="Leitura de capacidade indisponível" />}
    </Drawer>
  </PageStack>;
}
