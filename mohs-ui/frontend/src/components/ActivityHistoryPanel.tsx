import { lazy, Suspense } from "react";
import { useActivityHistory } from "../lib/useHistoryHours";
import { Panel } from "./Panel";
import { ErrorState, Spinner } from "./Feedback";
import { DataFreshness } from "./DataFreshness";

const HistoryPlot = lazy(() => import("./HistoryPlot").then(module => ({ default: module.HistoryPlot })));
const localTime = new Intl.DateTimeFormat("pt-BR", { hour: "2-digit", minute: "2-digit" });
const localDate = new Intl.DateTimeFormat("pt-BR", { dateStyle: "short", timeStyle: "short" });

export function ActivityHistoryPanel() {
  const history = useActivityHistory();
  const data = history.data;
  const partial = data?.buckets.some(bucket => !bucket.complete);
  return <Panel title="Atividade de execuções" description="Volume de trabalho ao longo do período." variant="plain">
    {history.isPending && <Spinner label="Carregando histórico" className="min-h-[379px]" />}
    {history.error && <ErrorState compact={!!data} message={history.error.message} onRetry={() => history.refetch()} />}
    {data && <>
      {partial && <p className="mb-2 text-xs text-muted-foreground">Histórico parcial. Cobertura garantida desde {localDate.format(new Date(data.coveredSince))}.</p>}
      <figure className="m-0 min-w-0">
        <figcaption className="workspace-history-legend">
          <span><i aria-hidden="true" />Concluídas</span>
          <span>{partial ? "Falhas registradas" : "Falhas no período"} <strong>{data.failed.toLocaleString("pt-BR")}</strong></span>
          <span>{data.hours === 1 ? "Última hora" : `Últimas ${data.hours} horas`}</span>
        </figcaption>
        <Suspense fallback={<div role="status" className="mt-4 h-[280px]" aria-label="Carregando gráfico histórico" />}><HistoryPlot data={data} /></Suspense>
      </figure>
      <p className="mt-2 text-xs text-muted-foreground">{partial ? "Registros disponíveis" : "Total no período"} · {data.succeeded.toLocaleString("pt-BR")} com sucesso · {data.failed.toLocaleString("pt-BR")} com falha</p>
      <details className="mt-3 text-xs">
        <summary className="cursor-pointer">Contagens por intervalo</summary>
        <table className="mt-2 w-full text-left tabular-nums"><thead><tr><th>Início</th><th>Sucessos</th><th>Falhas</th><th>Cobertura</th></tr></thead>
          <tbody>{data.buckets.map(b => <tr key={b.start}><th scope="row">{localTime.format(new Date(b.start))}</th>
            <td>{b.succeeded || (b.complete ? 0 : "—")}</td><td>{b.failed || (b.complete ? 0 : "—")}</td><td>{b.complete ? "Completa" : "Parcial"}</td>
          </tr>)}</tbody></table>
      </details>
      <DataFreshness className="mt-3" updatedAt={history.dataUpdatedAt} hasError={history.isError} />
    </>}
  </Panel>;
}
