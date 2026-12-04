import { useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { Button } from "@/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { IconRefresh } from "@/components/Icons";
import { useIsLoadingFresh } from "@/lib/useIsLoadingFresh";
import type { StreamStatus } from "@/lib/useLiveUpdates";

const CONNECTION: Record<StreamStatus, { label: string; description: string; color: string }> = {
  live: { label: "Conexão ativa", description: "Conectado às atualizações em tempo real. Pausar a lista de execuções não desconecta o painel nem interrompe os jobs.", color: "var(--status-good)" },
  connecting: { label: "Conectando", description: "Conectando às atualizações em tempo real. Os valores exibidos podem estar desatualizados; atualize para consultar os dados mais recentes.", color: "var(--status-warning)" },
  offline: { label: "Atualizações interrompidas", description: "As atualizações em tempo real foram interrompidas. Os dados podem estar desatualizados. A reconexão é automática; você também pode atualizar manualmente.", color: "var(--status-critical)" },
};

/** Connection state is separate from query activity: a failed request must never imply fresh data. */
export function RefreshControls({ streamStatus }: { streamStatus: StreamStatus }) {
  const queryClient = useQueryClient();
  const loadingFresh = useIsLoadingFresh();
  const [refreshing, setRefreshing] = useState(false);
  const busy = loadingFresh || refreshing;
  const connection = CONNECTION[streamStatus];

  function refresh() {
    window.dispatchEvent(new Event("mohs:refresh"));
    setRefreshing(true);
    void queryClient.invalidateQueries().finally(() => setRefreshing(false));
  }

  return (
    <div className="flex shrink-0 items-center gap-1 sm:gap-2">
      <Popover>
        <PopoverTrigger asChild>
          <Button variant="ghost" aria-label={`Estado da conexão: ${connection.label}`} className="gap-2 px-2">
            <span aria-hidden className="size-2 shrink-0 rounded-full" style={{ background: connection.color }} />
            <span className="hidden text-xs text-muted-foreground lg:inline">{connection.label}</span>
          </Button>
        </PopoverTrigger>
        <PopoverContent align="end" className="max-w-[calc(100vw-2rem)]">
          <p className="text-sm font-medium">{connection.label}</p>
          <p className="text-xs leading-relaxed text-muted-foreground">{connection.description}</p>
        </PopoverContent>
      </Popover>
      <Button variant="outline" size="icon" onClick={refresh} disabled={busy} aria-label="Atualizar dados" title="Atualizar dados">
        <IconRefresh className={busy ? "animate-spin motion-reduce:animate-none" : undefined} />
      </Button>
      <span role="status" className="sr-only">{refreshing ? "Atualizando dados" : ""}</span>
    </div>
  );
}
