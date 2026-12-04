import { createContext, useCallback, useContext, useState, type ReactNode } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useQueryClient } from "@tanstack/react-query";
import { RunJobDialog } from "./RunJobDialog";
import { useToast } from "./ToastProvider";
import { queryKeys } from "../lib/queryKeys";

const RunJobContext = createContext<((jobKey?: string) => void) | null>(null);

/** The same submission intent survives route changes and is shared by every entry point. */
export function RunJobProvider({ children }: { children: ReactNode }) {
  const [selection, setSelection] = useState<{ jobKey?: string } | null>(null);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const notify = useToast();
  const open = useCallback((jobKey?: string) => setSelection((current) => current ?? { jobKey }), []);

  return <RunJobContext.Provider value={open}>
    {children}
    {selection && <RunJobDialog initialJobKey={selection.jobKey} onClose={() => setSelection(null)} onAccepted={(receipt) => {
      setSelection(null);
      notify("Solicitação de execução aceita. Acompanhe o resultado nos detalhes.");
      void queryClient.invalidateQueries({ queryKey: ["executions"] });
      void queryClient.invalidateQueries({ queryKey: queryKeys.jobExecutions(receipt.jobKey) });
      void queryClient.invalidateQueries({ queryKey: ["recent-executions"] });
      void navigate({ to: "/executions", search: { executionId: receipt.executionId } });
    }} />}
  </RunJobContext.Provider>;
}

export function useRunJob() {
  const open = useContext(RunJobContext);
  if (!open) throw new Error("useRunJob requires RunJobProvider");
  return open;
}
