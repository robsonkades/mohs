import { Link } from "@tanstack/react-router";
import { useEffect, useId, useRef, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { fetchRateLimits, patchRateLimit } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import { durationSeconds, formatDuration } from "../lib/format";
import { EmptyState, ErrorState, Spinner } from "../components/Feedback";
import { IconClock } from "../components/Icons";
import { PageStack } from "../components/Layout";
import { Drawer } from "../components/Drawer";
import { Panel } from "../components/Panel";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { UtilizationBar } from "../components/UtilizationBar";
import { DataFreshness } from "../components/DataFreshness";
import { useToast } from "../components/ToastProvider";
import type { RateLimitResponse } from "../types/api";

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
  const queryClient = useQueryClient();
  const notify = useToast();
  const fieldId = useId();
  const editButton = useRef<HTMLButtonElement>(null);
  const maxInput = useRef<HTMLInputElement>(null);
  const wasEditing = useRef(false);
  const [editing, setEditing] = useState(false);
  const [max, setMax] = useState(String(rateLimit.max));
  const [window, setWindow] = useState(String(durationSeconds(rateLimit.window) ?? ""));
  const [notice, setNotice] = useState<string | null>(null);
  const [editBase, setEditBase] = useState<RateLimitResponse | null>(null);
  const changedRemotely = editing && editBase !== null
    && (editBase.max !== rateLimit.max || editBase.window !== rateLimit.window);

  useEffect(() => {
    if (editing) maxInput.current?.focus();
    else if (wasEditing.current) editButton.current?.focus({ preventScroll: true });
    wasEditing.current = editing;
  }, [editing]);

  const patch = useMutation({
    mutationFn: () => patchRateLimit(rateLimit.name, { max: Number(max), window: `PT${Number(window)}S` }),
    onSuccess: (response) => {
      setNotice(response.notice);
      setEditing(false);
      notify(`Limite ${rateLimit.name} ajustado.`);
      void queryClient.invalidateQueries({ queryKey: queryKeys.rateLimits() });
    },
  });

  const used = usedFraction(rateLimit);

  function beginEditing() {
    if (patch.isPending) return;
    setMax(String(rateLimit.max));
    setWindow(String(durationSeconds(rateLimit.window) ?? ""));
    setEditBase(rateLimit);
    setNotice(null);
    patch.reset();
    setEditing(true);
    maxInput.current?.focus();
  }

  return (
    // The panel supplies the frame; a light divider separates each policy's controls.
    <section aria-labelledby={`${fieldId}-title`} className="workspace-rate-limit flex min-w-0 flex-col gap-4">
      <div className="flex items-center justify-between gap-2">
        <div className="flex min-w-0 items-center gap-2.5">
          <span className="flex size-8 shrink-0 items-center justify-center rounded-md bg-muted text-muted-foreground">
            <IconClock className="size-4" />
          </span>
          <h3 id={`${fieldId}-title`} className="min-w-0 text-sm font-semibold [overflow-wrap:anywhere]">{rateLimit.name}</h3>
        </div>
        <Button ref={editButton} variant="outline" size="sm" disabled={patch.isPending}
          aria-expanded={editing} aria-controls={editing ? `${fieldId}-form` : undefined}
          onClick={() => editing ? setEditing(false) : beginEditing()}>
          {editing ? "Cancelar" : "Ajustar limite"}
        </Button>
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

      {editing && (
        <form
          id={`${fieldId}-form`}
          aria-label={`Ajustar limite ${rateLimit.name}`}
          aria-busy={patch.isPending}
          className="grid grid-cols-1 items-end gap-3 border-t border-border/70 pt-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (!changedRemotely && !patch.isPending) patch.mutate();
          }}
        >
          <div className="space-y-1">
            <Label className="text-xs" htmlFor={`${fieldId}-max`}>
              Máximo de execuções
            </Label>
            <Input
              ref={maxInput}
              id={`${fieldId}-max`}
              type="number"
              min={1}
              max={2147483647}
              required
              disabled={patch.isPending}
              value={max}
              onChange={(event) => setMax(event.target.value)}
            />
          </div>
          <div className="space-y-1">
            <Label className="text-xs" htmlFor={`${fieldId}-window`}>
              Janela (segundos)
            </Label>
            <Input
              id={`${fieldId}-window`}
              type="number"
              min={0.000001}
              step="any"
              required
              disabled={patch.isPending}
              value={window}
              onChange={(event) => setWindow(event.target.value)}
            />
          </div>
          <Button type="submit" size="sm" disabled={patch.isPending || changedRemotely}>
            {patch.isPending ? "Aplicando…" : "Aplicar ajuste"}
          </Button>
        </form>
      )}

      {changedRemotely && <div role="alert" className="rounded-md border border-warning/20 bg-warning/5 p-3 text-xs leading-5 text-warning">
        <p>Este limite mudou durante a edição. Recarregue os valores atuais antes de aplicar o ajuste. Seu rascunho será substituído.</p>
        <Button className="mt-2" size="sm" variant="outline" disabled={patch.isPending} onClick={beginEditing}>Recarregar valores atuais</Button>
      </div>}

      {patch.error && <p role="alert" className="text-xs text-critical">{patch.error.message}</p>}
      {patch.isPending && <p role="status" className="text-xs text-muted-foreground">Aplicando ajuste…</p>}
      {notice && <p role="status" className="text-xs text-warning">{notice}</p>}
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
        description={embedded ? undefined : "Limites compartilhados pelo cluster. Os ajustes valem até a próxima inicialização do serviço."}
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
      {embedded && <><p className="text-xs text-muted-foreground">Limites do cluster · Ajustes válidos até a próxima inicialização.</p>
        <Drawer open={!!selectedName} title={selectedName} label="Limite de throughput" onClose={() => setSelectedName(undefined)}>
          {selected ? <RateLimitCard rateLimit={selected} /> : <EmptyState title="Limite indisponível" />}
        </Drawer></>}
      <DataFreshness updatedAt={rateLimitsQuery.dataUpdatedAt} hasError={rateLimitsQuery.isError} isPaused={rateLimitsQuery.fetchStatus === "paused"} />
    </PageStack>
  );
}
