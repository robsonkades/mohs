import { useEffect, useRef, useState } from "react";
import { useMutation, useQuery } from "@tanstack/react-query";
import { Play } from "lucide-react";
import { ApiError, fetchJobs, scheduleJob } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import { newSubmissionKey, parseJobPayload } from "../lib/manualSubmission";
import type { AcceptedExecutionResponse } from "../types/api";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "./ui/dialog";
import { Button } from "./ui/button";
import { Label } from "./ui/label";
import { Textarea } from "./ui/textarea";
import { ErrorState, Spinner } from "./Feedback";

/** Mounted for one intent. Once submitted, retries preserve both the payload and deduplication key. */
export function RunJobDialog({ initialJobKey, onClose, onAccepted }: {
  initialJobKey?: string;
  onClose: () => void;
  onAccepted: (receipt: AcceptedExecutionResponse) => void;
}) {
  const [text, setText] = useState("{}");
  const [selection, setSelection] = useState(initialJobKey);
  const [advanced, setAdvanced] = useState(false);
  const [validation, setValidation] = useState<string | null>(null);
  const payloadInput = useRef<HTMLTextAreaElement>(null);
  const opener = useRef<HTMLElement | null>(null);
  const accepted = useRef(false);
  const inFlight = useRef(false);
  const jobs = useQuery({ queryKey: queryKeys.jobs(), queryFn: ({ signal }) => fetchJobs(signal) });
  useEffect(() => {
    // A refreshed/reordered list must not silently change the operator's initial selection.
    const firstJobKey = jobs.data?.[0]?.jobKey;
    if (firstJobKey) setSelection((current) => current ?? firstJobKey);
  }, [jobs.data]);
  const jobKey = selection ?? jobs.data?.[0]?.jobKey ?? "";
  const job = jobs.data?.find((candidate) => candidate.jobKey === jobKey);
  const intent = useRef<{ key: string; jobKey: string; payload: Record<string, unknown> } | null>(null);
  const mutation = useMutation({
    mutationFn: (submission: NonNullable<typeof intent.current>) => scheduleJob(submission.jobKey, { payload: submission.payload }, submission.key),
    onSuccess: (receipt) => { accepted.current = true; onAccepted(receipt); },
    onSettled: () => { inFlight.current = false; },
  });
  const submitted = intent.current !== null;
  const rejected = mutation.error instanceof ApiError && mutation.error.status >= 400 && mutation.error.status < 500;
  useEffect(() => { if (validation && advanced) payloadInput.current?.focus(); }, [validation, advanced]);

  function submit() {
    if (inFlight.current || (!intent.current && (!job || jobs.isError))) return;
    try {
      intent.current ??= { key: newSubmissionKey(), jobKey, payload: parseJobPayload(text) };
      setValidation(null);
      // React's pending render can follow a second click; guard the request synchronously.
      inFlight.current = true;
      mutation.mutate(intent.current);
    } catch (error) {
      inFlight.current = false;
      setAdvanced(true);
      setValidation(error instanceof Error ? error.message : "Payload inválido");
    }
  }

  return <Dialog open onOpenChange={(open) => { if (!open && !inFlight.current) onClose(); }}>
    <DialogContent className="workspace-run-dialog" showCloseButton={!mutation.isPending}
      onOpenAutoFocus={() => { opener.current = document.activeElement instanceof HTMLElement ? document.activeElement : null; }}
      onCloseAutoFocus={(event) => {
        event.preventDefault();
        if (accepted.current) return; // The accepted execution inspector owns focus after navigation.
        if (opener.current?.isConnected) opener.current.focus({ preventScroll: true });
        else document.getElementById("workspace")?.focus({ preventScroll: true });
      }}>
      <DialogHeader>
        <DialogTitle>Executar um job</DialogTitle>
        <DialogDescription>Escolha um job para solicitar uma execução, independentemente do agendamento.</DialogDescription>
      </DialogHeader>
      <form className="flex flex-col gap-3" aria-busy={mutation.isPending} onSubmit={(event) => { event.preventDefault(); submit(); }}>
        <Label htmlFor="run-job-selection">Job</Label>
        <select id="run-job-selection" className="workspace-native-select workspace-job-select" value={jobKey} required disabled={submitted || jobs.isPending || jobs.isError || !jobs.data?.length}
          onChange={(event) => setSelection(event.target.value)} aria-describedby="run-job-context">
          {!job && <option value={jobKey}>{jobKey || "Selecione um job"}</option>}
          {jobs.data?.map((candidate) => <option key={candidate.jobKey} value={candidate.jobKey}>{candidate.name} · {candidate.jobKey}</option>)}
        </select>
        {jobs.isPending && <Spinner label="Carregando jobs…" />}
        {jobs.error && <ErrorState message={jobs.error.message} onRetry={() => void jobs.refetch()} />}
        {jobs.data?.length === 0 && <p role="status" className="text-sm text-muted-foreground">Nenhum job registrado para executar.</p>}
        {jobKey && !job && jobs.isSuccess && !!jobs.data.length && <p role="alert" className="text-sm text-critical">Este job não está mais disponível. Selecione outro job.</p>}
        <p id="run-job-context" className="text-xs leading-5 text-muted-foreground">
          {job?.paused ? "O agendamento está pausado. A execução manual continua disponível." : "A solicitação será enviada ao ambiente atual. Acompanhe o resultado nos detalhes da execução."}
        </p>
        <details open={advanced} onToggle={(event) => setAdvanced(event.currentTarget.open)} className="workspace-run-advanced">
          <summary>Payload avançado</summary>
          <div className="flex flex-col gap-2 pt-3">
            <Label htmlFor="run-job-payload">Payload · objeto JSON</Label>
            <Textarea ref={payloadInput} id="run-job-payload" className="min-h-40 font-mono" value={text} disabled={submitted || mutation.isPending}
              aria-invalid={!!validation} aria-describedby={validation ? "run-job-payload-error" : "run-job-payload-help"}
              onChange={(event) => { setText(event.target.value); setValidation(null); }} spellCheck={false} />
            <p id="run-job-payload-help" className="text-xs text-muted-foreground">Preencha os dados exigidos pelo job. Por padrão, será enviado um objeto vazio.</p>
            {validation && <p id="run-job-payload-error" role="alert" className="text-sm text-critical">{validation}</p>}
          </div>
        </details>
        {mutation.error && <div role="alert" className="space-y-2 text-sm text-critical">
          <p>{mutation.error.message}</p>
          {!rejected && <p>Não foi possível confirmar a aceitação. Tentar novamente reenvia a mesma solicitação; consulte as execuções antes de iniciar uma solicitação separada.</p>}
        </div>}
        {mutation.isPending && <p role="status" className="text-sm text-muted-foreground">Solicitando execução…</p>}
        <div className="flex flex-wrap justify-end gap-2">
          <Button type="button" variant="outline" disabled={mutation.isPending} onClick={() => { if (!inFlight.current) onClose(); }}>Cancelar</Button>
          {rejected && <Button type="button" variant="outline" onClick={() => { intent.current = null; mutation.reset(); setAdvanced(true); }}>Editar solicitação</Button>}
          <Button type="submit" disabled={mutation.isPending || (!submitted && (!job || jobs.isError))}><Play className="size-4" />{submitted ? "Reenviar solicitação" : "Executar agora"}</Button>
        </div>
      </form>
    </DialogContent>
  </Dialog>;
}
