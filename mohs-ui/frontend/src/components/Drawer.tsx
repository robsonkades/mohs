import { useRef, type ReactNode } from "react";
import { Sheet, SheetContent, SheetHeader, SheetTitle, SheetDescription } from "@/components/ui/sheet";
import { messages } from "../lib/locale";

export function Drawer({
  open,
  title,
  label = messages.inspector,
  description,
  footer,
  onClose,
  children,
}: {
  open: boolean;
  title: ReactNode;
  label?: string;
  description?: ReactNode;
  footer?: ReactNode;
  onClose: () => void;
  children: ReactNode;
}) {
  const previousFocus = useRef<HTMLElement | null>(null);
  return (
    <Sheet open={open} onOpenChange={(next) => !next && onClose()}>
      <SheetContent className="workspace-inspector" {...(!description ? { "aria-describedby": undefined } : {})}
        onOpenAutoFocus={() => { previousFocus.current = document.activeElement instanceof HTMLElement && document.activeElement !== document.body ? document.activeElement : null; }}
        onCloseAutoFocus={(event) => {
          event.preventDefault();
          const target = previousFocus.current;
          if (target?.isConnected) target.focus({ preventScroll: true });
          else document.getElementById("workspace")?.focus({ preventScroll: true });
        }}>
        <SheetHeader className="workspace-inspector-header">
          <p className="workspace-eyebrow">{label}</p>
          <SheetTitle className="workspace-inspector-title">{title}</SheetTitle>
          {description && <SheetDescription>{description}</SheetDescription>}
        </SheetHeader>
        <div className="workspace-inspector-body">{children}</div>
        {footer && <div className="workspace-inspector-footer">{footer}</div>}
      </SheetContent>
    </Sheet>
  );
}

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <dl className="grid grid-cols-1 items-baseline gap-1.5 py-3 sm:grid-cols-[8rem_minmax(0,1fr)] sm:gap-4">
      <dt className="text-xs text-muted-foreground">{label}</dt>
      <dd className="min-w-0 text-sm leading-5 [overflow-wrap:anywhere]">{children}</dd>
    </dl>
  );
}
