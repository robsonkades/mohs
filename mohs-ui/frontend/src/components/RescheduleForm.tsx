import {useEffect, useState} from "react";
import {Button} from "@/components/ui/button";
import {Input} from "@/components/ui/input";
import {Label} from "@/components/ui/label";
import {Checkbox} from "@/components/ui/checkbox";
import {Select, SelectContent, SelectItem, SelectTrigger, SelectValue} from "@/components/ui/select";
import {
    acknowledgeScheduleDraft,
    createScheduleDraft,
    hasScheduleConflict,
    prepareScheduleSubmission,
    type ScheduleFields
} from "../lib/scheduleDraft";
import type {ScheduleType, ScheduleView} from "../types/api";

/**
 * The body of PATCH /jobs/{jobKey}/schedule. Three shapes, because the union is sealed
 * at three: cron, interval and on-demand — and picking ON_DEMAND is what disarms recurrence, not a
 * separate button.
 *
 * The cron expression is not validated here: the server is what knows whether it is satisfiable,
 * and answers 422 with the reason. Reimplementing the parser would create a second truth about
 * what a valid expression is, and this one would be the wrong one.
 */
export function RescheduleForm({
  current,
  pending,
  error,
  onSubmit,
}: {
  current: ScheduleView;
  pending: boolean;
  error?: string;
  onSubmit: (schedule: ScheduleView) => void;
}) {
  const [defaultZone] = useState(() => Intl.DateTimeFormat().resolvedOptions().timeZone);
  const [draft, setDraft] = useState(() => createScheduleDraft(current, defaultZone));
  const { type, expression, zone, seconds, afterFinish } = draft.fields;
  const changedRemotely = hasScheduleConflict(draft, current);

  useEffect(() => {
    // Only acknowledge our submitted values. A different remote change requires an explicit reload.
    setDraft((previous) => acknowledgeScheduleDraft(previous, current));
  }, [current]);

  function edit(fields: Partial<ScheduleFields>) {
    setDraft((previous) => ({ ...previous, fields: { ...previous.fields, ...fields } }));
  }

  function submit() {
    if (pending) return;
    const submission = prepareScheduleSubmission(draft, current);
    if (!submission) return;
    setDraft(submission.draft);
    onSubmit(submission.schedule);
  }

  return (
    <form
      aria-label="Reagendar job"
      aria-busy={pending}
      className="flex flex-col gap-3"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
    >
      {changedRemotely && (
        <div role="alert" className="space-y-2 rounded-md border border-warning/20 bg-warning/5 p-3 text-xs leading-5 text-warning">
          <p>O agendamento mudou enquanto este formulário estava aberto. Seu rascunho foi preservado. Recarregue os valores atuais antes de aplicar; isso substituirá o rascunho.</p>
          <Button type="button" size="sm" variant="outline" disabled={pending}
            onClick={() => setDraft(createScheduleDraft(current, defaultZone))}>
            Recarregar valores atuais
          </Button>
        </div>
      )}
      <div className="space-y-1">
        <Label className="text-[11px]" htmlFor="reschedule-type">
          Tipo
        </Label>
        <Select value={type} disabled={pending} onValueChange={(value) => edit({ type: value as ScheduleType })}>
          <SelectTrigger id="reschedule-type">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="CRON">Cron</SelectItem>
            <SelectItem value="INTERVAL">Intervalo</SelectItem>
            <SelectItem value="ON_DEMAND">Sob demanda</SelectItem>
          </SelectContent>
        </Select>
      </div>

      {type === "CRON" && (
        <>
          <div className="space-y-1">
            <Label className="text-[11px]" htmlFor="reschedule-expression">
              Expressão · segundos primeiro
            </Label>
            <Input
              id="reschedule-expression"
              required
              className="font-mono"
              placeholder="0 */5 * * * *"
              disabled={pending}
              value={expression}
              onChange={(event) => edit({ expression: event.target.value })}
            />
          </div>
          <div className="space-y-1">
            <Label className="text-[11px]" htmlFor="reschedule-zone">
              Fuso horário
            </Label>
            <Input
              id="reschedule-zone"
              required
              disabled={pending}
              className="font-mono"
              value={zone}
              onChange={(event) => edit({ zone: event.target.value })}
            />
          </div>
        </>
      )}

      {type === "INTERVAL" && (
        <>
          <div className="space-y-1">
            <Label className="text-[11px]" htmlFor="reschedule-interval">
              Intervalo (segundos)
            </Label>
            <Input
              id="reschedule-interval"
              disabled={pending}
              type="number"
              min={0.000001}
              step="any"
              required
              value={seconds}
              onChange={(event) => edit({ seconds: event.target.value })}
            />
          </div>
          <label className="flex min-h-11 items-center gap-3 text-xs leading-5 text-muted-foreground">
            <Checkbox
              disabled={pending}
              checked={afterFinish}
              onCheckedChange={(checked) => edit({ afterFinish: checked === true })}
            />
            Contar o intervalo a partir do término da execução anterior
          </label>
        </>
      )}

      {type === "ON_DEMAND" && (
        <p className="text-xs text-muted-foreground">
          Desativa a recorrência. O job só executa quando há uma solicitação explícita.
        </p>
      )}

      <Button type="submit" size="sm" disabled={pending || changedRemotely} className="self-start">
        {pending ? "Aplicando…" : "Aplicar"}
      </Button>
      {error && <p role="alert" className="text-xs text-critical">{error}</p>}
    </form>
  );
}
