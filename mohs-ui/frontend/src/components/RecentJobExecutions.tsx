import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { ChevronRight } from "lucide-react";
import { fetchJobExecutions } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import { ExecutionStateBadge } from "./Badge";
import { DataFreshness } from "./DataFreshness";
import { ErrorState, Spinner } from "./Feedback";
import { TimeValue } from "./TimeValue";

export function RecentJobExecutions({ jobKey }: { jobKey: string }) {
  const query = useQuery({ queryKey: [...queryKeys.jobExecutions(jobKey), "recent", 5],
    queryFn: ({ signal }) => fetchJobExecutions(jobKey, undefined, 5, signal) });
  return <section className="workspace-job-section" aria-label="Execuções recentes">
    <div className="flex items-center justify-between gap-3"><h3>Execuções recentes</h3>
      <Link to="/executions" search={{ jobKey }} className="text-xs text-primary underline-offset-4 hover:underline">Ver todas</Link>
    </div>
    {query.isPending && <Spinner label="Carregando execuções…" />}
    {query.error && <ErrorState compact={!!query.data} message={query.error.message} onRetry={() => void query.refetch()} />}
    {query.data && <>
      {query.data.items.length === 0 ? <p className="text-xs text-muted-foreground">Nenhuma execução retida para este job.</p> : <ul className="workspace-related-list">
        {query.data.items.map((execution) => <li key={execution.executionId}>
          <Link to="/executions" search={{ jobKey, executionId: execution.executionId }} aria-label={`Abrir execução ${execution.executionId}`}>
            <span><small>Agendada para</small><TimeValue iso={execution.scheduledAt} format="compact" /></span>
            <ExecutionStateBadge state={execution.state} /><ChevronRight aria-hidden="true" className="size-4 shrink-0" />
          </Link>
        </li>)}
      </ul>}
      {query.data.nextCursor && <p className="text-xs text-muted-foreground">Exibindo as 5 execuções mais recentes. Consulte o histórico para ver as demais.</p>}
      <DataFreshness updatedAt={query.dataUpdatedAt} isPaused={query.fetchStatus === "paused"} hasError={query.isError} />
    </>}
  </section>;
}
