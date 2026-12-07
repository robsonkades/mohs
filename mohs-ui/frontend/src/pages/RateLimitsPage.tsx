import {Link} from "@tanstack/react-router";
import {useId, useState} from "react";
import {useQuery} from "@tanstack/react-query";
import {fetchRateLimits} from "../lib/api";
import {queryKeys} from "../lib/queryKeys";
import {formatDuration} from "../lib/format";
import {EmptyState, ErrorState, Spinner} from "../components/Feedback";
import {IconClock} from "../components/Icons";
import {PageStack} from "../components/Layout";
import {Drawer} from "../components/Drawer";
import {Panel} from "../components/Panel";
import {UtilizationBar} from "../components/UtilizationBar";
import {DataFreshness} from "../components/DataFreshness";
import type {RateLimitResponse} from "../types/api";

/**
 * `available` is the bucket's balance right NOW, cluster-wide — the bar shows
 * consumption, which is what gets read at 3 a.m. ("is it saturated?"), not balance. A negative
 * balance is not in the contract, but the clamp keeps the bar from breaking if it ever is.
 */
function usedFraction(rateLimit: RateLimitResponse): number {
  if (rateLimit.max <= 0) {
    return 0;
  }
  const used = rateLimit.max - rateLimit.available;
  return Math.min(100, Math.max(0, (used / rateLimit.max) * 100));
}

function RateLimitCard({ rateLimit }: { rateLimit: RateLimitResponse }) {
  const fieldId = useId();
  const used = usedFraction(rateLimit);

  return (
    <section aria-labelledby={`${fieldId}-title`} className="workspace-rate-limit flex min-w-0 flex-col gap-4">
      <div className="flex min-w-0 items-center gap-2.5">
        <span className="flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground">
          <IconClock className="size-4" />
        </span>
        <h3 id={`${fieldId}-title`} className="min-w-0 text-sm font-semibold [overflow-wrap:anywhere]">{rateLimit.name}</h3>
      </div>

      {rateLimit.description && <p className="text-sm text-muted-foreground">{rateLimit.description}</p>}
      <div className="flex flex-wrap items-baseline gap-x-2 gap-y-0.5">
        <span className="text-[32px] font-medium leading-10 tracking-tight tabular-nums">{rateLimit.max}</span>
        <span className="text-xs text-muted-foreground">
          execuções a cada {formatDuration(rateLimit.window)}
        </span>
      </div>

      <div className="space-y-1.5">
        <UtilizationBar percent={used} label={`Consumo de ${rateLimit.name}`} />
        <div className="flex justify-between gap-3 text-xs text-muted-foreground tabular-nums">
          <span>{rateLimit.available.toLocaleString("pt-BR")} disponíveis</span>
          <span>{Math.round(used)}% utilizado</span>
        </div>
      </div>
    </section>
  );
}

export function RateLimitsPage({ embedded = false }: { embedded?: boolean } = {}) {
  const rateLimitsQuery = useQuery({ queryKey: queryKeys.rateLimits(), queryFn: ({ signal }) => fetchRateLimits(signal) });
  const rateLimits = rateLimitsQuery.data;
  const [selectedName, setSelectedName] = useState<string>();
  const selected = rateLimits?.find(limit => limit.name === selectedName);

  return (
    <PageStack>
      <Panel
        variant={embedded ? "plain" : "default"}
        title={embedded ? "Limites de throughput" : "Políticas de consumo"}
        action={embedded && <Link to="/rate-limits" className="text-sm text-primary">Ver políticas</Link>}
        description={embedded ? undefined : "Limites definidos na configuração da aplicação e compartilhados pelo cluster."}
      >
        {rateLimitsQuery.isPending && <Spinner label="Carregando limites" />}
        {rateLimitsQuery.error && (
          <ErrorState compact={!!rateLimits} message={rateLimitsQuery.error.message} onRetry={() => rateLimitsQuery.refetch()} />
        )}
        {rateLimits?.length === 0 && (
          <EmptyState
            title="Nenhum limite de throughput declarado"
            description="A aplicação declara os limites ao iniciar. Jobs sem um limite associado executam sem essa restrição de consumo."
          />
        )}
        {rateLimits !== undefined && rateLimits.length > 0 && (
          <div className={"workspace-rate-limits grid grid-cols-1 items-start gap-6 " + (embedded ? "" : "lg:grid-cols-2")}>
            {rateLimits.map((rateLimit) => (
              embedded ? <div key={rateLimit.name} className="space-y-2 text-xs">
                <button className="min-h-11 font-mono text-primary hover:underline sm:min-h-8" aria-haspopup="dialog" onClick={() => setSelectedName(rateLimit.name)}>{rateLimit.name}</button>
                <p><strong className="text-2xl font-medium">{rateLimit.max.toLocaleString("pt-BR")}</strong> execuções a cada {formatDuration(rateLimit.window)}</p>
                <p className="text-muted-foreground">{rateLimit.description ?? "Compartilhado entre todos os nós do cluster."}</p>
              </div> : <RateLimitCard key={rateLimit.name} rateLimit={rateLimit} />
            ))}
          </div>
        )}
      </Panel>
      {embedded && <Drawer open={!!selectedName} title={selectedName} label="Limite de throughput" onClose={() => setSelectedName(undefined)}>
          {selected ? <RateLimitCard rateLimit={selected} /> : <EmptyState title="Limite indisponível" />}
        </Drawer>}
      <DataFreshness updatedAt={rateLimitsQuery.dataUpdatedAt} hasError={rateLimitsQuery.isError} isPaused={rateLimitsQuery.fetchStatus === "paused"} />
    </PageStack>
  );
}
