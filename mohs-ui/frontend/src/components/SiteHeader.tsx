import { lazy, Suspense, useEffect, useState } from "react";
import { useRouterState } from "@tanstack/react-router";
import { Button } from "@/components/ui/button";
import { ChevronRight } from "lucide-react";
import { SidebarTrigger } from "@/components/ui/sidebar";
import { RefreshControls } from "@/components/RefreshControls";
import { ErrorBoundary } from "./ErrorBoundary";
import { IconSearch } from "@/components/Icons";
import { activeNavItem } from "@/components/AppSidebar";
import type { StreamStatus } from "@/lib/useLiveUpdates";
import { messages } from "../lib/locale";

const CommandPalette = lazy(() => import("./CommandPalette").then(module => ({ default: module.CommandPalette })));

export function SiteHeader({ streamStatus }: { streamStatus: StreamStatus }) {
  const [paletteOpen, setPaletteOpen] = useState(false);
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const currentItem = activeNavItem(pathname);
  const shortcut = /Mac|iPhone|iPad/.test(navigator.platform) ? "⌘ K" : "Ctrl K";

  useEffect(() => {
    function onKeyDown(e: KeyboardEvent) {
      const target = e.target instanceof HTMLElement ? e.target : null;
      const typing = target?.isContentEditable || !!target?.closest("input, textarea, select, [role='textbox']");
      if (e.isComposing || e.defaultPrevented || e.repeat) return;
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") {
        e.preventDefault();
        setPaletteOpen((open) => !open);
      } else if (e.key === "/" && !typing && !e.altKey && !e.ctrlKey && !e.metaKey && !document.querySelector('[role="dialog"]')) {
        e.preventDefault();
        setPaletteOpen(true);
      }
    }
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, []);

  return (
    <header className="workspace-topbar">
      <SidebarTrigger className="min-[761px]:hidden" />
      <nav aria-label="Localização" className="workspace-breadcrumb">
        <span>{messages.workspace}</span>
        <ChevronRight size={13} aria-hidden="true" />
        <strong aria-current="page">{currentItem?.label ?? "Mohs"}</strong>
      </nav>
      <div className="workspace-topbar-end">
      <RefreshControls streamStatus={streamStatus} />
      <Button
        variant="ghost"
        onClick={() => setPaletteOpen(true)}
        className="workspace-global-search"
        aria-label={messages.searchLabel}
      >
        <IconSearch className="size-3.5" />
        <span>{messages.search}</span>
        <kbd>{shortcut}</kbd>
      </Button>
      </div>

      {paletteOpen && <ErrorBoundary resetKey={pathname}>
        <Suspense fallback={<span role="status" className="sr-only">Carregando busca</span>}>
          <CommandPalette onClose={() => setPaletteOpen(false)} />
        </Suspense>
      </ErrorBoundary>}
    </header>
  );
}
