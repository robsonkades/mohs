import { useEffect, type CSSProperties, type ReactNode } from "react";
import { useRouterState } from "@tanstack/react-router";
import { SidebarInset, SidebarProvider } from "@/components/ui/sidebar";
import { TooltipProvider } from "@/components/ui/tooltip";
import { activeNavItem, AppSidebar } from "@/components/AppSidebar";
import { SiteHeader } from "@/components/SiteHeader";
import { GlobalProgressBar } from "@/components/GlobalProgressBar";
import { useLiveUpdates } from "../lib/useLiveUpdates";
import { ErrorBoundary } from "@/components/ErrorBoundary";
import { ToastProvider } from "@/components/ToastProvider";
import { messages } from "../lib/locale";
import { HistoryPeriod } from "./HistoryPeriod";
import { Plus } from "lucide-react";
import { Button } from "./ui/button";
import { RunJobProvider, useRunJob } from "./RunJobProvider";

function RunJobButton() {
  const openRunJob = useRunJob();
  return <Button className="workspace-run-primary" onClick={() => openRunJob()}><Plus className="size-4" />{messages.runJob}</Button>;
}

export function AppLayout({ children }: { children: ReactNode }) {
  const { status } = useLiveUpdates();
  // Keep the heading and the page-specific table styles with the visible route during lazy navigation.
  const contentPathname = useRouterState({ select: (state) => state.matches.at(-1)?.pathname ?? state.location.pathname });
  const currentItem = activeNavItem(contentPathname);
  useEffect(() => { document.title = `${currentItem?.label ?? messages.workspace} · Mohs`; }, [currentItem]);

  return (
    <ToastProvider><TooltipProvider><RunJobProvider>
      <SidebarProvider className="mohs-shell" style={{ "--sidebar-width": "var(--workspace-sidebar-width)" } as CSSProperties}>
        <a href="#workspace" className="sr-only fixed left-4 top-4 z-50 rounded-md bg-primary px-4 py-2 text-primary-foreground focus:not-sr-only">{messages.skipToContent}</a>
        <GlobalProgressBar />
        <AppSidebar />
        <SidebarInset className="min-w-0">
          <SiteHeader streamStatus={status} />
          <div id="workspace" tabIndex={-1} data-page={currentItem?.to} className="workspace-content min-w-0 outline-none">
            <div className="workspace-page-heading">
              <div>
                <p className="workspace-eyebrow">{messages.workspaceLabel}</p>
                <h1>{currentItem?.label ?? messages.workspace}</h1>
                {currentItem && <p className="workspace-page-description">{currentItem.subtitle}</p>}
              </div>
              <div className="workspace-page-actions">{currentItem?.to === "/" && <HistoryPeriod />}<RunJobButton /></div>
            </div>
            <ErrorBoundary resetKey={contentPathname}>{children}</ErrorBoundary>
            <footer className="workspace-footer"><span>Mohs <span aria-hidden="true">/</span> {messages.footer}</span><span>{messages.operational}</span></footer>
          </div>
        </SidebarInset>
      </SidebarProvider>
    </RunJobProvider></TooltipProvider></ToastProvider>
  );
}
