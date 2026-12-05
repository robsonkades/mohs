import type { ReactNode } from "react";
import { Card, CardAction, CardContent, CardDescription, CardHeader } from "@/components/ui/card";
import { cn } from "@/lib/utils";

/**
 * The titled container every page section lives in — one header treatment, one divider, one set
 * of paddings, so panels line up across routes instead of each page inventing a card.
 *
 * <p>`action` is the panel's own control (a window selector, a column menu). Keep those at
 * `size="sm"`: page-level toolbars sit at the 32px control height, panel-local controls one step
 * below, and that difference is what tells the eye which scope a control belongs to.
 *
 * <p>`flush` drops the content padding for children that draw their own edge — a table whose
 * border should meet the panel's, not float inside it.
 */
export function Panel({
  title,
  description,
  action,
  toolbar,
  showTitleWithToolbar = false,
  flush = false,
  variant = "default",
  className,
  children,
}: {
  title: string;
  description?: string;
  action?: ReactNode;
  toolbar?: ReactNode;
  showTitleWithToolbar?: boolean;
  flush?: boolean;
  /** Sections sharing an outer surface should not acquire a second frame. */
  variant?: "default" | "plain";
  className?: string;
  children: ReactNode;
}) {
  return (
    <Card className={cn("workspace-panel min-w-0 gap-0 py-0 shadow-none ring-0 [--card-spacing:--spacing(5)] sm:[--card-spacing:--spacing(6)]", variant === "plain" ? "rounded-none border-0 bg-transparent" : "rounded-[var(--panel-radius)] border", className)}>
      {toolbar && !showTitleWithToolbar ? <h2 className="sr-only">{title}</h2> : <CardHeader className={cn("items-center gap-2 py-5 max-sm:has-data-[slot=card-action]:grid-cols-1", variant === "default" && !toolbar && "border-b")}>
        <h2 className="min-w-0 text-[14px] font-semibold leading-5 tracking-tight [overflow-wrap:anywhere]">{title}</h2>
        {description && <CardDescription className="text-xs leading-5">{description}</CardDescription>}
        {action && <CardAction className="max-w-full self-center max-sm:col-start-1 max-sm:row-start-auto max-sm:row-span-1 max-sm:justify-self-start">{action}</CardAction>}
      </CardHeader>}
      {toolbar}
      <CardContent className={cn("min-w-0", flush ? "p-0" : variant === "plain" ? "pb-5 pt-0" : "py-5")}>{children}</CardContent>
    </Card>
  );
}

/**
 * A panel footer for controls that belong to the content above it — pagination under a table.
 * Separated by the same hairline as the header, so a panel reads as header / body / footer at any
 * size instead of the footer floating off the bottom edge.
 */
export function PanelFooter({ children }: { children: ReactNode }) {
  return <div className="workspace-panel-footer flex min-w-0 flex-wrap items-center justify-end gap-3 border-t px-5 py-3">{children}</div>;
}
