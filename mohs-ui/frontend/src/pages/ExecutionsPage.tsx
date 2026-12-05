import { lazy, Suspense, useCallback, useEffect, useMemo, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { CalendarIcon, SearchIcon, XIcon } from "lucide-react";
import type { DateRange } from "react-day-picker";
import { ApiError, browseExecutions, cancelExecution, fetchExecution, retryExecution } from "../lib/api";
import { EXECUTION_STATES, type ExecutionState } from "../types/api";
import { DataFreshness } from "../components/DataFreshness";
import { LOCAL_TIME_ZONE, TimeValue } from "../components/TimeValue";
import { SavedViews } from "../components/SavedViews";
import { PageStack, Section } from "../components/Layout";
import { FilterBar } from "../components/Form";
import { ActiveFilters, type ActiveFilter } from "../components/ActiveFilters";
import { ExecutionInspector } from "../components/ExecutionInspector";
import { ExecutionsTable } from "../components/ExecutionsTable";
import { useIsMobile } from "../hooks/use-mobile";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { Input } from "@/components/ui/input";
import { Button } from "@/components/ui/button";
import { JobPicker } from "../components/JobPicker";
import {
  EXECUTION_STATE_LABEL,
} from "../components/Badge";
import { EmptyState, ErrorState, Spinner } from "../components/Feedback";
import { Drawer } from "../components/Drawer";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { useToast } from "../components/ToastProvider";
import { messages } from "../lib/locale";
import { IconBan, IconRefresh } from "../components/Icons";
import { rangeDay } from "../lib/format";
import { EXECUTIONS_KEY_PREFIX, queryKeys } from "../lib/queryKeys";
import { TIME_WINDOWS, TIME_WINDOW_KEYS, TIME_WINDOW_LABEL, type TimeWindow } from "../lib/timeWindows";
import type { ExecutionsSearch } from "../lib/executionSearch";
import { useDebouncedValue } from "../lib/useDebouncedValue";

const Calendar = lazy(() => import("@/components/ui/calendar").then(module => ({ default: module.Calendar })));

type ExecutionAction = "cancel" | "retry";

const ACTION_COPY: Record<
  ExecutionAction,
  { title: string; description: string; confirmLabel: string; tone: "default" | "danger" }
> = {
  cancel: {
    title: "Cancelar esta execução?",
    description:
      "Uma execução que ainda não começou é cancelada. Se estiver em andamento, receberá uma solicitação para parar e será encerrada quando o handler atender ao pedido.",
    confirmLabel: "Cancelar execução",
    tone: "danger",
  },
  retry: {
    title: "Tentar esta execução novamente?",
    description:
      "Uma nova tentativa será solicitada para a mesma execução, mesmo após esgotar a política de tentativas. Ela aguardará a capacidade disponível.",
    confirmLabel: "Solicitar nova tentativa",
    tone: "default",
  },
};

/** States that can still be cancelled: the non-terminal ones. */
const CANCELLABLE: readonly ExecutionState[] = ["ENQUEUED", "RUNNING", "RETRY_WAITING"];

const routeApi = getRouteApi("/executions");

function timeInputValue(date: Date): string {
  const pad = (value: number) => String(value).padStart(2, "0");
  return `${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

/**
 * Applies an `<input type="time">` value to a date. A partial or empty value returns the date
 * unchanged instead of an Invalid Date: destructuring `"1".split(":")` yields `undefined` for the
 * minutes, and `setHours(1, undefined)` produces NaN — a filter that silently stops matching
 * anything, which is worse than a filter that does not move.
 */
function withTime(date: Date, hhmm: string): Date {
  const [hours, minutes] = hhmm.split(":").map(Number);
  if (hours === undefined || minutes === undefined || !Number.isFinite(hours) || !Number.isFinite(minutes)) {
    return date;
  }
  const next = new Date(date);
  next.setHours(hours, minutes, 0, 0);
  return next;
}

function withDay(date: Date, day: Date): Date {
  const next = new Date(date);
  next.setFullYear(day.getFullYear(), day.getMonth(), day.getDate());
  return next;
}

function startOfDay(daysAgo: number): Date {
  const date = new Date();
  date.setDate(date.getDate() - daysAgo);
  date.setHours(0, 0, 0, 0);
  return date;
}

function endOfDay(daysAgo: number): Date {
  const date = startOfDay(daysAgo);
  date.setHours(23, 59, 59, 999);
  return date;
}

/**
 * Calendar-day anchors, in LOCAL time — "yesterday" is a day on the operator's wall clock, not a
 * 24-hour slice ending now, and the two are only the same at midnight. Bounded on both ends,
 * which is exactly what the rolling windows cannot express.
 */
const DAY_RANGES: ReadonlyArray<{ label: string; range: () => { from: Date; to: Date } }> = [
  { label: "Hoje", range: () => ({ from: startOfDay(0), to: new Date() }) },
  { label: "Ontem", range: () => ({ from: startOfDay(1), to: endOfDay(1) }) },
  { label: "Últimos 7 dias", range: () => ({ from: startOfDay(6), to: new Date() }) },
];

/**
 * The trigger's label. Same day on both ends collapses to one date — "Aug 22, 2026 – Aug 22,
 * 2026" says nothing the shorter form does not. The applied range summary keeps both times visible.
 */
function rangeLabel(from: Date, to: Date): string {
  const start = rangeDay(from);
  const end = rangeDay(to);
  return start === end ? start : `${start} – ${end}`;
}

/** Custom `scheduledAt` range: day anchors, a calendar for the span, plus a time input per end. */
function CustomRangeFilter({
  active,
  from,
  to,
  onChange,
  onClear,
}: {
  active: boolean;
  from: Date;
  to: Date;
  onChange: (range: { from: Date; to: Date }) => void;
  onClear: () => void;
}) {
  const [open, setOpen] = useState(false);
  const isMobile = useIsMobile();
  const selected: DateRange = { from, to };

  return (
    <div className="flex min-w-0 max-w-full items-center gap-1.5">
      <Popover open={open} onOpenChange={setOpen}>
        <PopoverTrigger asChild>
          <Button variant={active ? "secondary" : "outline"} className="min-w-0 flex-1 justify-start font-normal">
            <CalendarIcon className="size-3.5" />
            <span className="truncate">{active ? rangeLabel(from, to) : "Selecionar período"}</span>
          </Button>
        </PopoverTrigger>
        <PopoverContent align="start" className="max-h-[80svh] w-auto max-w-[calc(100vw-2rem)] overflow-auto p-0">
          {/*
            Anchored intervals, which the toggle group above cannot express: every preset there is
            a rolling window ending NOW, so "yesterday" — a bounded interval in the past — had no
            control at all and could only be reached by driving the calendar by hand. The data was
            always one query away; what was missing was a way to aim at it.
          */}
          <div className="flex gap-1.5 border-b p-2">
            {DAY_RANGES.map((preset) => (
              <Button
                key={preset.label}
                variant="ghost"
                size="sm"
                className="flex-1"
                onClick={() => {
                  onChange(preset.range());
                  setOpen(false);
                }}
              >
                {preset.label}
              </Button>
            ))}
          </div>
          {/*
            Two months side by side on desktop, one on narrow screens. Only the DAY
            is taken from the calendar; the time-of-day inputs below keep whatever was set, so
            picking a new day never silently resets a narrowed window back to midnight.
          */}
          <Suspense fallback={<Spinner label="Carregando calendário" />}>
            <Calendar
              className="[--cell-size:clamp(2rem,calc((100vw-3.25rem)/7),2.75rem)] sm:[--cell-size:--spacing(7)]"
              mode="range"
              numberOfMonths={isMobile ? 1 : 2}
              selected={selected}
              defaultMonth={from}
              onSelect={(range: DateRange | undefined) => {
                if (!range?.from) {
                  return;
                }
                onChange({ from: withDay(from, range.from), to: withDay(to, range.to ?? range.from) });
              }}
            />
          </Suspense>
          <p className="border-t px-3 pt-3 text-xs text-muted-foreground">Horários em {LOCAL_TIME_ZONE}</p>
          <div className="flex items-center justify-center gap-2 p-3">
            <Input
              type="time"
              aria-label="Horário inicial do período"
              value={timeInputValue(from)}
              onChange={(event) => event.target.value && onChange({ from: withTime(from, event.target.value), to })}
              className="w-auto"
            />
            <span className="text-muted-foreground">→</span>
            <Input
              type="time"
              aria-label="Horário final do período"
              value={timeInputValue(to)}
              onChange={(event) => event.target.value && onChange({ from, to: withTime(to, event.target.value) })}
              className="w-auto"
            />
          </div>
        </PopoverContent>
      </Popover>
      {active && (
        <Button variant="ghost" size="icon-xs" onClick={onClear} aria-label="Limpar período personalizado">
          <XIcon />
        </Button>
      )}
    </div>
  );
}

export function ExecutionsPage() {
  const search = routeApi.useSearch();
  const navigate = routeApi.useNavigate();
  const queryClient = useQueryClient();
  const [read, setRead] = useState(() => ({ version: 0, anchor: Date.now() }));
  const anchor = read.anchor;
  const reset = useCallback(() => setRead((previous) => ({ version: previous.version + 1, anchor: Date.now() })), []);
  useEffect(() => {
    window.addEventListener("mohs:refresh", reset);
    return () => window.removeEventListener("mohs:refresh", reset);
  }, [reset]);
  const text = useDebouncedValue(search.q ?? "");
  const changingSearch = text !== (search.q ?? "");
  const [rangeError, setRangeError] = useState<string | null>(null);

  // The window is fixed for this exploration and moves only on intentional refresh.
  const presetFrom = useMemo(() => {
    const span = search.window ? TIME_WINDOWS[search.window] : null;
    // `all` (and an absent window) carry no lower bound — the search goes back as far as the
    // retained history does, which is the point of having the option.
    return span === null ? undefined : new Date(anchor - span).toISOString();
  }, [search.window, anchor]);
  const from = search.from ?? (search.to ? undefined : presetFrom);
  const filters = useMemo(
    () => ({ jobKey: search.jobKey, status: search.status, from, to: search.to, q: text || undefined, order: search.order }),
    [search.jobKey, search.status, from, search.to, text, search.order],
  );
  const filterKey = JSON.stringify(filters);
  const [scope, setScope] = useState(() => ({ key: filterKey, revision: 0 }));
  // Returning to a previous filter must start at eight, not restore its accumulated cache pages.
  if (scope.key !== filterKey) setScope({ key: filterKey, revision: scope.revision + 1 });

  const rangeDefaults = useMemo(() => {
    const to = search.to ? new Date(search.to).getTime() : Math.floor(anchor / 60_000) * 60_000;
    // The calendar has to open on SOME span, so "all" falls back to an hour here — this only
    // seeds the picker's initial selection, it is not the query.
    const span = (search.window ? TIME_WINDOWS[search.window] : null) ?? TIME_WINDOWS["1h"];
    const start = search.from ? new Date(search.from).getTime() : to - span;
    return { from: start, to };
  }, [search.from, search.to, search.window, anchor]);

  const executionsQuery = useInfiniteQuery({
    queryKey: ["execution-browse", filters, read.anchor, read.version, scope.revision],
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam, signal }) => browseExecutions(filters, pageParam, signal),
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    // Exploration is frozen even across SSE, focus, reconnection and cache invalidation.
    // Both refresh controls intentionally start a new first page through `reset`.
    staleTime: "static",
    retry: false,
  });

  // Narrowed once, into a name the closures below can capture. The alternative — `enabled` plus
  // `search.executionId!` in every callback — asks the reader to re-derive the same invariant at
  // four call sites, and a `!` is only ever as true as the guard someone remembers to keep.
  const selectedId = search.executionId;

  const executionDetail = useQuery({
    queryKey: queryKeys.execution(selectedId ?? ""),
    queryFn: ({ signal }) => fetchExecution(selectedId ?? "", signal),
    enabled: selectedId !== undefined,
  });

  const [pendingAction, setPendingAction] = useState<ExecutionAction | null>(null);
  const notify = useToast();
  const executionActionMutation = useMutation({
    mutationFn: ({ action, executionId }: { action: ExecutionAction; executionId: string }) =>
      action === "cancel" ? cancelExecution(executionId) : retryExecution(executionId),
    onSuccess: (_result, { executionId, action }) => {
      notify(action === "retry" ? "Nova tentativa solicitada para esta execução." : "Pedido de cancelamento processado. Execuções em andamento param de forma cooperativa.");
      void queryClient.invalidateQueries({ queryKey: EXECUTIONS_KEY_PREFIX });
      void queryClient.invalidateQueries({ queryKey: queryKeys.execution(executionId) });
      setPendingAction(null);
    },
    onError: async (_error, { executionId, action }) => {
      // An uncertain retry response does not authorize another POST. Read the durable state first.
      try {
        await queryClient.cancelQueries({ queryKey: queryKeys.execution(executionId), exact: true });
        const current = await queryClient.fetchQuery({ queryKey: queryKeys.execution(executionId),
          queryFn: ({ signal }) => fetchExecution(executionId, signal), staleTime: 0, retry: false });
        if (action === "retry" && current.state !== "FAILED") {
          setPendingAction(null);
          notify("O estado da execução mudou. Os detalhes foram atualizados.");
          void queryClient.invalidateQueries({ queryKey: EXECUTIONS_KEY_PREFIX });
        }
      } catch {
        // The detail query retains the read error; the confirmation remains disabled until reconciled.
      }
    },
  });

  const actionCopy = pendingAction === null ? null : ACTION_COPY[pendingAction];

  function startAction(action: ExecutionAction) {
    executionActionMutation.reset();
    setPendingAction(action);
  }

  const patchSearch = useCallback(
    (patch: Partial<ExecutionsSearch>) => {
      setRangeError(null);
      void navigate({ search: (prev) => ({ ...prev, ...patch, filterWarning: undefined }) });
    },
    [navigate],
  );

  const onJobKeyClick = useCallback((jobKey: string) => patchSearch({ jobKey }), [patchSearch]);
  const onExecutionOpen = useCallback((row: { executionId: string }) => patchSearch({ executionId: row.executionId }), [patchSearch]);



  const detail = executionDetail.data;

  const firstPage = executionsQuery.data?.pages[0];
  const executions = useMemo(() => {
    const unique = new Map<string, NonNullable<typeof firstPage>["items"][number]>();
    for (const page of executionsQuery.data?.pages ?? []) for (const row of page.items) unique.set(row.executionId, row);
    return [...unique.values()];
  }, [executionsQuery.data]);
  const changed = executionsQuery.error instanceof ApiError && executionsQuery.error.status === 409;
  const freshness = <DataFreshness updatedAt={firstPage ? Date.parse(firstPage.asOf) : 0} isPlaceholderData={changingSearch}
    isPaused hasError={executionsQuery.isError} />;
  const activeFilters: ActiveFilter[] = [];
  if (search.q) activeFilters.push({ id: "text", label: `Busca: ${search.q}`, onRemove: () => patchSearch({ q: undefined }) });
  if (search.jobKey) activeFilters.push({ id: "job", label: `Job: ${search.jobKey}`, onRemove: () => patchSearch({ jobKey: undefined }) });
  if (search.status) activeFilters.push({ id: "state", label: EXECUTION_STATE_LABEL[search.status], onRemove: () => patchSearch({ status: undefined }) });
  if (search.from || search.to) activeFilters.push({ id: "range", label: "Período personalizado", onRemove: () => patchSearch({ from: undefined, to: undefined, window: "all" }) });
  else if (search.window !== "all") activeFilters.push({ id: "window", label: `Agendadas em ${TIME_WINDOW_LABEL[search.window ?? "1h"]}`, onRemove: () => patchSearch({ window: "all" }) });

  return (
    <PageStack>
      <Section>
        <details className="workspace-execution-filters">
        <summary>Filtros avançados{activeFilters.length > 0 && <span> · {activeFilters.map((filter) => filter.label).join(" · ")}</span>}</summary>
        <FilterBar
          label="Filtros de execuções"
          action={
            <div className="flex flex-wrap items-center justify-end gap-2">
              <SavedViews scope="executions" filters={search} onApply={(filters) => {
                setRangeError(null);
                void navigate({ search: () => filters });
              }} />
            </div>
          }
          footer={(activeFilters.length > 0 || rangeError || search.filterWarning) && <>
            {(rangeError || search.filterWarning) && <p role="alert" className="text-sm text-warning">{rangeError ?? search.filterWarning}</p>}
            {(search.from || search.to) && <p aria-label="Período de agendamento aplicado" className="flex flex-wrap gap-x-4 gap-y-1 text-xs leading-5 text-muted-foreground">
              <span>Início: {search.from ? <TimeValue iso={search.from} format="absolute" className="text-foreground" /> : "Sem limite"}</span>
              <span>Fim: {search.to ? <TimeValue iso={search.to} format="absolute" className="text-foreground" /> : "Sem limite"}</span>
              <span>{LOCAL_TIME_ZONE}</span>
            </p>}
            <ActiveFilters filters={activeFilters} onClear={() => patchSearch({ q: undefined, jobKey: undefined, status: undefined, from: undefined, to: undefined, window: "all" })} />
          </>}
        >
        <ToggleGroup
          type="single"
          variant="outline"
          className="max-w-full flex-wrap sm:flex-nowrap"
          value={search.window && !search.from ? search.window : ""}
          onValueChange={(value) =>
            patchSearch({ window: (value || undefined) as TimeWindow | undefined, from: undefined, to: undefined })
          }
          aria-label="Agendadas no período"
        >
          {TIME_WINDOW_KEYS.map((window) => (
            <ToggleGroupItem key={window} value={window} className="font-mono text-xs">
              {TIME_WINDOW_LABEL[window]}
            </ToggleGroupItem>
          ))}
        </ToggleGroup>

        <CustomRangeFilter
          active={!!(search.from || search.to)}
          from={new Date(search.from ?? new Date(rangeDefaults.from).toISOString())}
          to={new Date(search.to ?? new Date(rangeDefaults.to).toISOString())}
          onChange={({ from: start, to }) => {
            if (!Number.isFinite(start.getTime()) || !Number.isFinite(to.getTime()) || start >= to) {
              setRangeError("Escolha uma data e horário final posteriores ao início.");
              return;
            }
            // Choosing an explicit range is an unambiguous statement of intent: the operator is
            // reading, not watching. Stopping the stream here is what makes the range readable.
            patchSearch({ from: start.toISOString(), to: to.toISOString(), window: undefined });
          }}
          onClear={() => patchSearch({ from: undefined, to: undefined })}
        />

        <JobPicker jobKey={search.jobKey} onChange={(jobKey) => patchSearch({ jobKey })} />
        <Select
          value={search.status ?? "all"}
          onValueChange={(value) => patchSearch({ status: value === "all" ? undefined : (value as ExecutionState) })}
        >
          <SelectTrigger aria-label="Status da execução" className="w-40">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="all">Todos os status</SelectItem>
            {EXECUTION_STATES.map((state) => (
              <SelectItem key={state} value={state}>
                {EXECUTION_STATE_LABEL[state]}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>

        </FilterBar>
        </details>

        {executionsQuery.error && firstPage && <p role="alert" className="mb-3 text-sm text-warning">
          {changed ? "O histórico mudou desde esta consulta. Atualize a lista para continuar; os resultados anteriores foram preservados."
            : "Não foi possível carregar mais execuções. Os resultados anteriores foram preservados."}
        </p>}
          <div className={changingSearch ? "opacity-60 transition-opacity" : "transition-opacity"} aria-busy={executionsQuery.isFetching || changingSearch}>
            <ExecutionsTable
              rows={executions}
              selectedId={selectedId}
              onOpen={onExecutionOpen}
              onJob={onJobKeyClick}
              emptyState={executionsQuery.isPending ? <Spinner label="Carregando execuções" className="workspace-executions-loading" />
                : !firstPage && executionsQuery.error ? <ErrorState message={executionsQuery.error.message} onRetry={reset} />
                : executions.length === 0 ? <EmptyState title="Nenhuma execução encontrada" description="Experimente outra busca ou ajuste os filtros."
                  action={activeFilters.length > 0 && <Button variant="outline" onClick={() => patchSearch({ q: undefined, jobKey: undefined, status: undefined, from: undefined, to: undefined, window: "all" })}>Limpar filtros</Button>} /> : undefined}
              toolbar={<><div role="group" className="workspace-execution-tabs" aria-label="Filtrar execuções por status">
                {([{ label: "Todas", value: undefined }, { label: "Falhas", value: "FAILED" }, { label: "Em execução", value: "RUNNING" }] as const).map((tab) =>
                  <button key={tab.label} aria-pressed={search.status === tab.value} onClick={() => patchSearch({ status: tab.value })}>{tab.label}
                    {tab.value === "FAILED" && firstPage && <span className="workspace-failure-count">{firstPage.countsByStatus.FAILED.toLocaleString("pt-BR")}</span>}
                  </button>)}
              </div>
              <label className="workspace-execution-search"><SearchIcon size={14} aria-hidden /><Input
                aria-label="Buscar execuções" placeholder="Buscar execução, job ou runner…" maxLength={200}
                value={search.q ?? ""} onChange={(event) => patchSearch({ q: event.target.value || undefined })} /></label>
              <Select value={search.order ?? "DESC"} onValueChange={(order) => patchSearch({ order: order as "ASC" | "DESC" })}>
                <SelectTrigger aria-label="Ordenar execuções" className="workspace-execution-order"><SelectValue /></SelectTrigger>
                <SelectContent><SelectItem value="DESC">Mais recentes</SelectItem><SelectItem value="ASC">Mais antigas</SelectItem></SelectContent>
              </Select></>}
              footer={
                <div className="flex w-full flex-col gap-3 sm:flex-row sm:flex-wrap sm:items-center sm:justify-between">
                  <span className="text-xs text-muted-foreground" role="status">{changingSearch ? "Buscando…" : firstPage
                    ? `${executions.length.toLocaleString("pt-BR")} de ${firstPage.total.toLocaleString("pt-BR")} execuções` : "Consultando histórico…"}</span>
                  {freshness}
                  <div className="flex flex-wrap items-center gap-2">
                    <Button variant="ghost" size="sm" onClick={reset} disabled={executionsQuery.isFetching}><IconRefresh className="size-3.5" />Atualizar lista</Button>
                    {/* Keep keyboard focus during continuation; the handler enforces the busy state. */}
                    {executionsQuery.hasNextPage && <Button variant="outline" size="sm" disabled={changingSearch || changed}
                      aria-disabled={executionsQuery.isFetching || changingSearch || changed} aria-busy={executionsQuery.isFetchingNextPage}
                      className="aria-disabled:opacity-50"
                      onClick={() => {
                        if (!executionsQuery.isFetching && !changingSearch && !changed) void executionsQuery.fetchNextPage({ cancelRefetch: false });
                      }}>
                      {executionsQuery.isFetchingNextPage ? "Carregando…" : executionsQuery.isFetchNextPageError && !changed ? "Tentar carregar mais" : "Carregar mais"}
                    </Button>}
                  </div>
                  <p className="w-full text-xs text-muted-foreground">A lista permanece nesta consulta até você atualizar. Os detalhes mostram o estado atual da execução.</p>
                </div>
              }
            />
          </div>
      </Section>

      <Drawer
        open={!!search.executionId}
        label="Detalhes da execução"
        title={detail?.context?.jobName ?? detail?.jobKey ?? "Detalhes da execução"}
        description={detail ? "Estado, contexto e marcos registrados desta execução." : undefined}
        onClose={() => patchSearch({ executionId: undefined })}
        footer={<>
          <Button variant="outline" onClick={() => patchSearch({ executionId: undefined })}>{messages.closeDetails}</Button>
          {detail?.state === "FAILED" && <Button disabled={executionActionMutation.isPending || executionDetail.isError || executionDetail.isFetching} onClick={() => startAction("retry")}><IconRefresh className="size-4" />{messages.retry}</Button>}
          {detail && CANCELLABLE.includes(detail.state) && <Button variant="outline" disabled={executionActionMutation.isPending} className="text-critical" onClick={() => startAction("cancel")}><IconBan className="size-4" />Cancelar execução</Button>}
        </>}
      >
        {executionDetail.isPending && <Spinner />}
        {executionDetail.error && <ErrorState compact={!!detail} message={executionDetail.error.message} onRetry={() => executionDetail.refetch()} />}
        {detail && <ExecutionInspector execution={detail} onJob={(jobKey) => patchSearch({ executionId: undefined, jobKey })} />}
      </Drawer>

      <ConfirmDialog
        open={pendingAction !== null}
        title={actionCopy?.title ?? ""}
        description={actionCopy?.description ?? ""}
        confirmLabel={actionCopy?.confirmLabel ?? ""}
        tone={actionCopy?.tone ?? "default"}
        pending={executionActionMutation.isPending}
        confirmDisabled={executionDetail.isFetching || executionDetail.isError || (pendingAction === "retry" && detail?.state !== "FAILED")}
        error={executionActionMutation.error?.message}
        onConfirm={() => {
          if (pendingAction !== null && selectedId !== undefined) {
            executionActionMutation.mutate({ action: pendingAction, executionId: selectedId });
          }
        }}
        onCancel={() => setPendingAction(null)}
      />
    </PageStack>
  );
}
