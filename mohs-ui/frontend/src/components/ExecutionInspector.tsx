import { Activity, Check, CircleAlert, Clock3, Terminal, X } from "lucide-react";
import type { ReactNode } from "react";
import type { ExecutionResponse } from "../types/api";
import { durationLabel, executionAttempt } from "../lib/executionView";
import { ExecutionStateBadge, EXECUTION_STATE_LABEL } from "./Badge";
import { CopyButton } from "./CopyButton";
import { TimeValue } from "./TimeValue";

function Milestone({ title, time, tone = "known", children }: {
  title: string; time?: string | null; tone?: "known" | "pending" | "failed"; children?: ReactNode;
}) {
  return <li className={tone}><span aria-hidden="true">{tone === "pending" ? <Clock3 size={12} /> : tone === "failed" ? <X size={12} /> : <Check size={12} />}</span>
    <div><strong>{title}</strong>{time && <small><TimeValue iso={time} format="absolute" /></small>}{children && <small>{children}</small>}</div></li>;
}

export function ExecutionInspector({ execution, onJob }: { execution: ExecutionResponse; onJob: (key: string) => void }) {
  const attempt = executionAttempt(execution);
  const context = execution.context;
  const previous = execution.lastAttempt;
  const active = context?.activeAttemptNumber != null;
  const priorStart = execution.lastStartedAttempt && !attempt.startedAt ? execution.lastStartedAttempt : null;
  const cancelledBetweenAttempts = execution.state === "CANCELLED" && attempt.outcome !== "CANCELLED";
  return <div className="workspace-execution-inspector">
    <div className="workspace-inspector-status"><ExecutionStateBadge state={execution.state} /><span className="font-mono text-[10px]" title={execution.executionId}>{execution.executionId}<CopyButton value={execution.executionId} label="Copiar ID da execução" /></span></div>
    {execution.state === "FAILED" && <div className="workspace-execution-alert"><CircleAlert size={18} /><div><strong>A execução precisa de atenção</strong><p>Consulte o erro antes de iniciar uma nova tentativa.</p></div></div>}
    <section className="workspace-detail-section"><h3>Contexto</h3><dl className="workspace-detail-grid">
      <dt>Job</dt><dd><button className="font-mono text-primary hover:underline" onClick={() => onJob(execution.jobKey)}>{execution.jobKey}</button></dd>
      <dt>Runner</dt><dd className="font-mono">{attempt.runner ?? "Não registrado"}</dd>
      <dt>Início</dt><dd>{attempt.startedAt ? <TimeValue iso={attempt.startedAt} format="absolute" /> : "Sem início registrado"}</dd>
      <dt>Duração</dt><dd>{attempt.duration !== null ? durationLabel(attempt.duration) : attempt.startedAt && active ? "Sem término registrado" : "Indisponível"}</dd>
      <dt>Tentativa</dt><dd>{attempt.number === null ? "Não informada" : `${attempt.number}${active ? " · atual" : " · última concluída"}`}</dd>
    </dl></section>
    <section className="workspace-detail-section"><h3>Linha do tempo</h3><ol className="workspace-execution-timeline">
      <Milestone title="Agendamento previsto" time={execution.scheduledAt} tone="pending" />
      {execution.firedAt && <Milestone title="Adquirida pelo worker" time={execution.firedAt} />}
      {attempt.startedAt && <Milestone title={`Tentativa ${attempt.number} admitida`} time={attempt.startedAt}>{attempt.runner ?? "Runner não registrado"}</Milestone>}
      {active && !attempt.startedAt && <Milestone title={execution.state === "RETRY_WAITING" ? "Nova tentativa programada" : execution.state === "RUNNING" ? "Aguardando admissão" : "Aguardando runner"}
        time={context?.nextAttemptAt} tone="pending">Tentativa {attempt.number}</Milestone>}
      {attempt.finishedAt && <Milestone title={`Tentativa ${attempt.number}: ${EXECUTION_STATE_LABEL[attempt.outcome!]}`} time={attempt.finishedAt}
        tone={attempt.outcome === "FAILED" ? "failed" : "known"} />}
      {cancelledBetweenAttempts && <Milestone title="Execução cancelada" time={context?.finishedAt} />}
      {active && attempt.startedAt && <Milestone title="Sem resultado registrado" tone="pending"><Activity size={12} className="inline mr-1" />Aguardando o resultado desta tentativa.</Milestone>}
      {!context && <Milestone title="Contexto da tentativa indisponível" tone="pending">Esta leitura não informa os marcos da tentativa atual.</Milestone>}
    </ol></section>
    {priorStart && <section className="workspace-detail-section"><h3>Último início registrado</h3><p className="text-xs leading-6 text-muted-foreground">
      Tentativa {priorStart.number} · <TimeValue iso={priorStart.startedAt} format="absolute" /><br />
      {context?.startedRunner ? `Runner ${context.startedRunner}` : "Runner não registrado"}. Não há vínculo confirmado com a tentativa exibida.
    </p></section>}
    {previous && previous.number !== attempt.number && <section className="workspace-detail-section"><h3>Última tentativa concluída</h3>
      <p className="flex flex-wrap items-center gap-2 text-xs">Tentativa {previous.number}<ExecutionStateBadge state={previous.outcome} /></p>
      {previous.finishedAt && <p className="mt-2 text-xs text-muted-foreground"><TimeValue iso={previous.finishedAt} format="absolute" /></p>}
    </section>}
    {previous?.error && <section className="workspace-detail-section"><h3><Terminal size={14} />Erro registrado · tentativa {previous.number}<CopyButton value={previous.error} label={`Copiar erro da tentativa ${previous.number}`} /></h3>
      <pre tabIndex={0} aria-label={`Erro da tentativa ${previous.number}`} className="workspace-execution-error">{previous.error}</pre>
    </section>}
    <details className="workspace-execution-technical"><summary>Detalhes técnicos</summary><dl className="workspace-detail-grid mt-4">
      <dt>Solicitante</dt><dd>{execution.actor}</dd><dt>Nó da admissão</dt><dd className="font-mono">{attempt.nodeId ?? "Não registrado"}</dd>
      <dt>Último início registrado</dt><dd>{execution.lastStartedAttempt ? <>Tentativa {execution.lastStartedAttempt.number} · <TimeValue iso={execution.lastStartedAttempt.startedAt} format="absolute" /></> : "Sem início registrado"}</dd>
    </dl><p className="mt-3 text-xs leading-5 text-muted-foreground">A admissão é registrada antes da chamada do job. Uma interrupção do worker nesse intervalo pode impedir a chamada.</p></details>
  </div>;
}
