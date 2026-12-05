import { useMemo, useRef, useState } from "react";
import { getRouteApi } from "@tanstack/react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Clock3 } from "lucide-react";
import { fetchJob, fetchJobs, pauseJob, rescheduleJob, resumeJob } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import type { JobResponse } from "../types/api";
import { DataFreshness } from "../components/DataFreshness";
import { TimeValue } from "../components/TimeValue";
import { PageStack, Section } from "../components/Layout";
import { Button } from "@/components/ui/button";
import { JobPausedBadge } from "../components/Badge";
import { EmptyState, ErrorState, Spinner } from "../components/Feedback";
import { Drawer, Field } from "../components/Drawer";
import { ConfirmDialog } from "../components/ConfirmDialog";
import { CopyButton } from "../components/CopyButton";
import { RescheduleForm } from "../components/RescheduleForm";
import { JobsTable } from "../components/JobsTable";
import { RecentJobExecutions } from "../components/RecentJobExecutions";
import { useRunJob } from "../components/RunJobProvider";
import { useToast } from "../components/ToastProvider";
import { messages } from "../lib/locale";
import { IconPause, IconPlay, IconTicks } from "../components/Icons";
import { formatDuration } from "../lib/format";
import { scheduleLabel } from "../lib/schedule";
import { matchesJob } from "../lib/jobSearch";
import { useDebouncedValue } from "../lib/useDebouncedValue";

type JobAction = "pause" | "resume";
const ACTION_COPY: Record<JobAction, { title: string; description: string; confirmLabel: string }> = {
  pause: {
    title: "Pausar este agendamento?",
    description: "Os disparos automáticos ficam suspensos até a retomada. Execuções manuais continuam disponíveis e execuções em andamento não são afetadas.",
    confirmLabel: messages.pauseJob,
  },
  resume: {
    title: "Retomar este agendamento?",
    description: "Os disparos automáticos voltam a seguir o agendamento do job.",
    confirmLabel: messages.resumeJob,
  },
};

export interface JobsSearch {
  paused?: "true" | "false";
  search?: string;
  jobKey?: string;
}

const routeApi = getRouteApi("/jobs");

export function JobsPage() {
  const search = routeApi.useSearch();
  const navigate = routeApi.useNavigate();
  const queryClient = useQueryClient();
  const notify = useToast();
  const openRunJob = useRunJob();
  const debouncedSearch = useDebouncedValue(search.search ?? "");
  const jobsQuery = useQuery({ queryKey: queryKeys.jobs(), queryFn: ({ signal }) => fetchJobs(signal) });
  const jobDetail = useQuery({
    queryKey: queryKeys.job(search.jobKey ?? ""),
    queryFn: ({ signal }) => fetchJob(search.jobKey!, signal),
    enabled: !!search.jobKey,
  });

  // GET /jobs is the complete, bounded set of definitions, not paginated execution history.
  const rows = useMemo(() => (jobsQuery.data ?? []).filter((job) =>
    (!search.paused || String(job.paused) === search.paused) && matchesJob(job, debouncedSearch)),
  [jobsQuery.data, debouncedSearch, search.paused]);

  const [pendingAction, setPendingAction] = useState<{ action: JobAction; job: JobResponse } | null>(null);
  const actionInFlight = useRef(false);
  const jobActionMutation = useMutation({
    mutationFn: ({ action, jobKey }: { action: JobAction; jobKey: string }) => action === "pause" ? pauseJob(jobKey) : resumeJob(jobKey),
    onSuccess: async (job, { action, jobKey }) => {
      await Promise.all([
        queryClient.cancelQueries({ queryKey: queryKeys.jobs() }),
        queryClient.cancelQueries({ queryKey: queryKeys.job(jobKey) }),
      ]);
      // Reconcile with the server response; never flip a badge before acceptance.
      queryClient.setQueryData(queryKeys.job(jobKey), job);
      queryClient.setQueryData<JobResponse[]>(queryKeys.jobs(), (current) => current?.map((item) => item.jobKey === jobKey ? job : item));
      void queryClient.invalidateQueries({ queryKey: queryKeys.jobs() });
      void queryClient.invalidateQueries({ queryKey: queryKeys.job(jobKey) });
      void queryClient.invalidateQueries({ queryKey: queryKeys.executions({}) });
      notify(action === "pause" ? "Agendamento pausado. Execuções manuais continuam disponíveis." : "Agendamento retomado.");
      setPendingAction(null);
    },
    onSettled: () => { actionInFlight.current = false; },
  });

  const [notice, setNotice] = useState<{ jobKey: string; message: string } | null>(null);
  const rescheduleMutation = useMutation({
    mutationFn: ({ jobKey, schedule }: { jobKey: string; schedule: Parameters<typeof rescheduleJob>[1] }) => rescheduleJob(jobKey, schedule),
    onSuccess: (response, { jobKey }) => {
      setNotice({ jobKey, message: response.notice });
      void queryClient.invalidateQueries({ queryKey: queryKeys.jobs() });
      void queryClient.invalidateQueries({ queryKey: queryKeys.job(jobKey) });
    },
  });

  function patchSearch(patch: Partial<JobsSearch>) {
    void navigate({ search: (prev) => ({ ...prev, ...patch }) });
  }

  function startAction(job: JobResponse) {
    if (actionInFlight.current) return;
    jobActionMutation.reset();
    setPendingAction({ action: job.paused ? "resume" : "pause", job });
  }

  function closeDrawer() {
    setNotice(null);
    if (!rescheduleMutation.isPending) rescheduleMutation.reset();
    patchSearch({ jobKey: undefined });
  }

  const actionCopy = pendingAction ? ACTION_COPY[pendingAction.action] : null;
  const pendingJobKey = jobActionMutation.isPending ? jobActionMutation.variables.jobKey : undefined;
  const job = jobDetail.data;
  const freshness = <DataFreshness updatedAt={jobsQuery.dataUpdatedAt} isPlaceholderData={jobsQuery.isPlaceholderData}
    isPaused={jobsQuery.fetchStatus === "paused"} hasError={jobsQuery.isError} />;
  const emptyState = jobsQuery.isPending ? <Spinner label="Carregando jobs…" /> : !jobsQuery.data && jobsQuery.error
    ? <ErrorState message={jobsQuery.error.message} onRetry={() => void jobsQuery.refetch()} />
    : rows.length === 0 ? <EmptyState title={jobsQuery.data?.length === 0 ? "Nenhum job registrado" : "Nenhum job encontrado"}
      description={jobsQuery.data?.length === 0 ? "Os jobs declarados pela aplicação aparecem aqui após a inicialização." : "Tente outro termo ou limpe os filtros."} /> : undefined;

  return <PageStack>
    <Section>
      {jobsQuery.data && jobsQuery.error && <ErrorState compact message={jobsQuery.error.message} onRetry={() => void jobsQuery.refetch()} />}
      <JobsTable rows={rows} total={jobsQuery.data?.length ?? 0} search={search} onFilter={patchSearch}
        onOpen={(selected) => patchSearch({ jobKey: selected.jobKey })} onRun={openRunJob} onAction={startAction}
        pendingJobKey={pendingJobKey} emptyState={emptyState} freshness={freshness} />
    </Section>

    <Drawer open={!!search.jobKey} label="Configuração do job" title={job?.name ?? "Detalhes do job"} description={job ? <span className="block max-h-24 overflow-y-auto whitespace-pre-wrap [overflow-wrap:anywhere]" tabIndex={0} role="region" aria-label="Descrição do job">{job.description || "Descrição não informada."}</span> : undefined} onClose={closeDrawer}
      footer={job && <>
        <Button variant="outline" disabled={pendingJobKey === job.jobKey} onClick={() => startAction(job)}>
          {job.paused ? <IconPlay className="size-4" /> : <IconPause className="size-4" />}
          {job.paused ? messages.resumeJob : messages.pauseJob}
        </Button>
        <Button onClick={() => openRunJob(job.jobKey)}><IconTicks className="size-4" />{messages.runJob}</Button>
      </>}>
      {jobDetail.isPending && <Spinner />}
      {jobDetail.error && <ErrorState compact={!!job} message={jobDetail.error.message} onRetry={() => void jobDetail.refetch()} />}
      {job && <div className="workspace-job-details">
        <JobPausedBadge paused={job.paused} />
        <section className="workspace-job-section">
          <h3>Agendamento</h3>
          <div className="workspace-schedule-detail"><Clock3 aria-hidden="true" className="size-5 shrink-0" /><div>
            <strong>{scheduleLabel(job.schedule)}</strong>
            <p>{job.schedule.type === "ON_DEMAND" ? "Este job não tem disparos automáticos." : job.paused
              ? "Disparo automático pausado. Execuções manuais continuam disponíveis." : "Disparo automático habilitado."}</p>
          </div></div>
          <Field label="Próximo disparo">{job.nextFireAt ? <TimeValue iso={job.nextFireAt} format="absolute" /> : "Sem disparo agendado"}</Field>
          <Field label="Última execução">{job.lastExecution ? <span>
            <TimeValue iso={job.lastExecution.startedAt} format="absolute" />
            <span className="block text-xs text-muted-foreground">Tentativa {job.lastExecution.attemptNumber}</span>
          </span> : "Sem início registrado"}</Field>
          {job.schedule.type === "CRON" && <Field label="Fuso do cron">{job.schedule.zone}</Field>}
        </section>
        <section className="workspace-job-section">
          <h3>Configuração</h3>
          <Field label="Responsável">{job.owner || "Não informado"}</Field>
          <Field label="Identificador"><span className="inline-flex items-center gap-1.5">
            <span className="font-mono text-xs">{job.jobKey}</span><CopyButton value={job.jobKey} label="Copiar identificador do job" />
          </span></Field>
          <Field label="Executável"><span className="font-mono text-xs">{job.executableKey}</span></Field>
          <Field label="Runner">{job.runner ?? "—"}</Field>
          <Field label="Limite de throughput">{job.rateLimit ?? "—"}</Field>
        </section>
        <RecentJobExecutions jobKey={job.jobKey} />
        <details className="workspace-job-advanced">
          <summary>Configurações avançadas</summary>
          <div className="pt-3">
            <Field label="Disparo atrasado">{job.misfire}</Field>
            <Field label="Novas tentativas">{job.retries}</Field>
            <Field label="Política de retry">{job.retryPolicy ?? "—"}</Field>
            <Field label="Tempo limite">{job.timeout ? formatDuration(job.timeout) : "—"}</Field>
            <Field label="Janela de execução">{job.window ?? "—"}</Field>
            <Field label="Origem">{job.source}</Field>
            <h3 className="mb-3 mt-5 text-sm font-medium">Reagendar durante esta sessão do serviço</h3>
            <RescheduleForm key={job.jobKey} current={job.schedule} pending={rescheduleMutation.isPending}
              error={rescheduleMutation.variables?.jobKey === job.jobKey ? rescheduleMutation.error?.message : undefined}
              onSubmit={(schedule) => { if (!rescheduleMutation.isPending) rescheduleMutation.mutate({ jobKey: job.jobKey, schedule }); }} />
            {notice?.jobKey === job.jobKey && <p role="status" className="pt-2 text-xs text-warning">{notice.message}</p>}
          </div>
        </details>
      </div>}
    </Drawer>

    <ConfirmDialog open={!!pendingAction} title={actionCopy?.title ?? ""}
      description={pendingAction && actionCopy ? `${pendingAction.job.name}: ${actionCopy.description}${pendingAction.job.schedule.type === "ON_DEMAND" ? " Este job é executado sob demanda e não tem disparos automáticos." : ""}` : ""}
      confirmLabel={actionCopy?.confirmLabel ?? ""} tone="default" pending={jobActionMutation.isPending} error={jobActionMutation.error?.message}
      onConfirm={() => {
        if (pendingAction && !actionInFlight.current) {
          actionInFlight.current = true;
          jobActionMutation.mutate({ action: pendingAction.action, jobKey: pendingAction.job.jobKey });
        }
      }}
      onCancel={() => { if (!actionInFlight.current) setPendingAction(null); }} />
  </PageStack>;
}
