import { Server } from "lucide-react";
import { Link } from "@tanstack/react-router";
import { useCapacity, capacityTotals } from "../lib/useCapacity";
import { PageStack, StatGrid } from "../components/Layout";
import { Panel } from "../components/Panel";
import { StatCard } from "../components/StatCard";
import { EngineStateBadge } from "../components/Badge";
import { ErrorState, Spinner } from "../components/Feedback";
import { RunnerDistribution } from "../components/RunnerDistribution";
import { TimeValue } from "../components/TimeValue";
import { RateLimitsPage } from "./RateLimitsPage";

export function CapacityPage() {
  const capacity = useCapacity();
  const data = capacity.data;
  const total = capacityTotals(data);
  return <PageStack className="workspace-capacity">
    {capacity.isPending && <Spinner label="Consultando capacidade" />}
    {capacity.error && <ErrorState message={capacity.error.message} onRetry={() => capacity.refetch()} />}
    {data && <section aria-label="Nó respondente" className="flex flex-wrap items-center gap-3 rounded-lg border bg-card p-4 sm:gap-[17px] sm:p-6">
      <span className="rounded-md bg-muted p-3"><Server aria-hidden className="size-6" /></span>
      <div className="min-w-0 flex-1 max-[440px]:basis-auto"><h2 className="[overflow-wrap:anywhere] font-mono text-base font-semibold">{data.nodeId ?? "Identidade indisponível"}</h2>
        <p className="mt-1 text-xs text-muted-foreground">Leitura deste nó · <TimeValue iso={data.asOf} format="compact" /></p></div>
      <EngineStateBadge state={data.state} />
    </section>}
    <StatGrid columns={3}><StatCard label="Slots ocupados" value={total ? total.active + " / " + total.max : "—"} />
      <StatCard label="Utilização" value={total?.max ? Math.round(100 * total.active / total.max) + "%" : "—"} />
      <StatCard label="Runners" value={data?.runners.length ?? "—"} /></StatGrid>
    <div className="workspace-capacity-layout">
      <Panel variant="plain" title="Distribuição de trabalho" description="Slots em uso e tarefas aguardando neste nó." action={<Link className="text-sm text-primary" to="/runners">Diagnóstico</Link>}>
        {data && <RunnerDistribution runners={data.runners} />}
      </Panel>
      <RateLimitsPage embedded />
    </div>
  </PageStack>;
}
