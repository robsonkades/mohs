import type { ReactNode } from "react";

/** Filters, their active selections and list controls share one visual scope. */
export function FilterBar({ children, label = "Filtros", action, footer }: {
  children: ReactNode;
  label?: string;
  action?: ReactNode;
  footer?: ReactNode;
}) {
  return (
    <section aria-label={label} className="min-w-0">
      <div className="flex flex-col items-start gap-3 lg:flex-row">
        <div className="flex w-full min-w-0 flex-1 flex-wrap items-center gap-2.5">{children}</div>
        {action && <div className="ml-auto flex shrink-0 items-center">{action}</div>}
      </div>
      {footer && <div className="mt-3 space-y-3 border-t border-border/70 pt-3">{footer}</div>}
    </section>
  );
}
