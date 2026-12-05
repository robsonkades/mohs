import { createContext, useCallback, useContext, useId, useRef, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { Toast } from "radix-ui";
import { CheckCircle2, X } from "lucide-react";
import { messages } from "../lib/locale";

const ToastContext = createContext<((message: string) => void) | null>(null);
const ToastHostContext = createContext<((id: string, node: HTMLDivElement | null) => void) | null>(null);

/** Transient, confirmed success only. Action errors and runtime notices stay with their forms. */
export function ToastProvider({ children }: { children: ReactNode }) {
  const serial = useRef(0);
  const [notice, setNotice] = useState<{ id: number; message: string } | null>(null);
  const [hosts, setHosts] = useState<{ id: string; node: HTMLDivElement }[]>([]);
  const registerHost = useCallback((id: string, node: HTMLDivElement | null) => {
    setHosts((current) => [...current.filter((host) => host.id !== id), ...(node ? [{ id, node }] : [])]);
  }, []);
  const host = hosts.at(-1)?.node;
  const notify = useCallback((message: string) => {
    setNotice({ id: ++serial.current, message });
  }, []);

  return <ToastContext.Provider value={notify}><ToastHostContext.Provider value={registerHost}>
    <Toast.Provider duration={5000} swipeDirection="down" label="Aviso" announcerContainer={host}>
      {children}
      {notice && <Toast.Root key={notice.id} className="mohs-toast" type="background" open
        onOpenChange={(open) => { if (!open) setNotice((current) => current?.id === notice.id ? null : current); }}>
        <CheckCircle2 size={17} aria-hidden="true" />
        <Toast.Description>{notice.message}</Toast.Description>
        <Toast.Close className="mohs-toast-close" aria-label={messages.closeNotice}><X size={15} /></Toast.Close>
      </Toast.Root>}
      {createPortal(<Toast.Viewport className="mohs-toast-viewport" label="Avisos ({hotkey})" />, host ?? document.body)}
    </Toast.Provider>
  </ToastHostContext.Provider></ToastContext.Provider>;
}

/** Keep feedback inside the top modal's focus/aria boundary, including nested dialogs. */
export function useToastHost() {
  const id = useId();
  const register = useContext(ToastHostContext);
  return useCallback((node: HTMLDivElement | null) => register?.(id, node), [id, register]);
}

export function useToast() {
  const notify = useContext(ToastContext);
  if (!notify) throw new Error("useToast requires ToastProvider");
  return notify;
}
