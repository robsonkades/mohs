import { TimeValue } from "./TimeValue";
import { cn } from "../lib/utils";

/** Only pass the query timestamp belonging to the displayed data, never the stream heartbeat. */
export function DataFreshness({ updatedAt, isPlaceholderData = false, isPaused = false, hasError = false, className }: {
  updatedAt: number;
  isPlaceholderData?: boolean;
  isPaused?: boolean;
  hasError?: boolean;
  className?: string;
}) {
  if (isPlaceholderData) {
    return <p className={cn("text-xs leading-5 text-muted-foreground", className)}>Carregando resultados selecionados · Exibindo dados anteriores</p>;
  }
  if (!Number.isFinite(updatedAt) || updatedAt <= 0) return null;

  // An absolute receipt time stays truthful while paused without a timer suggesting live data.
  const label = hasError ? "Falha ao atualizar · Últimos dados recebidos em"
    : isPaused ? "Atualizações pausadas · Dados recebidos em" : "Atualizado em";
  return (
    <p className={cn("text-xs leading-5 text-muted-foreground", className)}>
      {label} <TimeValue iso={new Date(updatedAt).toISOString()} format="compact" />
    </p>
  );
}
