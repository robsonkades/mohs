import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { browseExecutions } from "../lib/api";
import { useDebouncedValue } from "../lib/useDebouncedValue";
import { ExecutionsTable } from "./ExecutionsTable";
import { DataFreshness } from "./DataFreshness";
import { EmptyState, ErrorState, Spinner } from "./Feedback";
import { Input } from "./ui/input";
import { ToggleGroup, ToggleGroupItem } from "./ui/toggle-group";

const statuses = { all: "Todas", FAILED: "Falhas", RUNNING: "Em execução" } as const;
export function RecentExecutions() {
  const [filter, setFilter] = useState<keyof typeof statuses>("all");
  const [search, setSearch] = useState("");
  const q = useDebouncedValue(search.trim());
  const navigate = useNavigate();
  const query = useQuery({
    queryKey: ["recent-executions", filter, q],
    queryFn: ({ signal }) => browseExecutions({ q: q || undefined, status: filter === "all" ? undefined : filter, order: "DESC" }, undefined, signal, 5),
  });
  const rows = query.data?.items.slice(0, 5) ?? [];
  return <ExecutionsTable title="Últimas execuções" rows={rows}
    onOpen={row => void navigate({ to: "/executions", search: { executionId: row.executionId } })}
    onJob={jobKey => void navigate({ to: "/jobs", search: { jobKey } })}
    toolbar={<div className="flex w-full flex-wrap items-center gap-2">
      <ToggleGroup type="single" aria-label="Filtrar últimas execuções" value={filter} onValueChange={key => { if (Object.hasOwn(statuses, key)) setFilter(key as keyof typeof statuses); }}>
        {Object.entries(statuses).map(([key, label]) => <ToggleGroupItem key={key} value={key}>{label}</ToggleGroupItem>)}
      </ToggleGroup>
      <Input className="w-full sm:max-w-60" aria-label="Buscar nas últimas execuções" placeholder="Buscar execução ou job" value={search} onChange={event => setSearch(event.target.value)} />
      <Link to="/executions" search={{}} className="text-sm text-primary">Ver todas</Link>
    </div>}
    emptyState={query.isPending ? <Spinner /> : query.isError ? <ErrorState message={query.error.message} onRetry={() => query.refetch()} />
      : rows.length ? undefined : <EmptyState title="Nenhuma execução encontrada" action={filter !== "all" || search ? <button onClick={() => { setFilter("all"); setSearch(""); }}>Limpar filtros</button> : undefined} />}
    footer={<div className="flex flex-wrap items-center justify-between gap-2 text-xs">
      {query.data && <span>{rows.length} de {query.data.total.toLocaleString("pt-BR")} execuções</span>}
      <DataFreshness updatedAt={query.dataUpdatedAt} hasError={query.isError} />
    </div>} />;
}
