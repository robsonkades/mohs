import type { ReactNode } from "react";
import { Loader2Icon } from "lucide-react";
import { IconAlertTriangle, IconInbox } from "./Icons";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";

/**
 * One reserved height for all three async states.
 *
 * <p>These render in place of the content they are waiting on, and they replace each other:
 * loading → error → retry → loading → empty. Sized independently they would each hand the page a
 * different height and the surrounding layout would step every time one swapped for another —
 * the same class of jump as a table that re-measures its columns. A single floor means the panel
 * takes its shape once and keeps it.
 */
const RESERVED = "flex min-h-40 min-w-0 flex-col items-center justify-center gap-3 px-4 py-10 text-center [overflow-wrap:anywhere]";

export function Spinner({ label = "Carregando", className }: { label?: string; className?: string }) {
  return (
    <div className={cn(RESERVED, "text-muted-foreground", className)} role="status" aria-live="polite">
      <Loader2Icon className="size-5 animate-spin motion-reduce:animate-none" />
      <span className="text-sm">{label.replace(/[.…]+$/u, "")}…</span>
    </div>
  );
}

export function ErrorState({
  message,
  onRetry,
  className,
  compact = false,
}: {
  message: string;
  onRetry?: () => void;
  className?: string;
  /** A failed refresh keeps the last successful content in place. */
  compact?: boolean;
}) {
  return (
    <div className={cn(compact ? "feedback-inline" : RESERVED, className)} role="alert">
      <span className="flex size-10 items-center justify-center rounded-lg bg-critical/5"><IconAlertTriangle className="size-5 text-critical" /></span>
      <p className="text-sm font-semibold">{compact ? "Não foi possível atualizar os dados" : "Não foi possível carregar esta seção"}</p>
      <p className="max-w-sm text-sm leading-6 text-muted-foreground">{message}</p>
      {onRetry && (
        <Button variant="outline" onClick={onRetry}>
          Tentar novamente
        </Button>
      )}
    </div>
  );
}

export function EmptyState({
  title,
  description,
  className,
  action,
}: {
  title: string;
  description?: ReactNode;
  className?: string;
  action?: ReactNode;
}) {
  return (
    <div className={cn(RESERVED, className)}>
      <span className="flex size-10 items-center justify-center rounded-lg bg-muted"><IconInbox className="size-5 text-muted-foreground" /></span>
      <p className="text-sm font-semibold">{title}</p>
      {description && <p className="max-w-sm text-sm leading-6 text-muted-foreground">{description}</p>}
      {action}
    </div>
  );
}
