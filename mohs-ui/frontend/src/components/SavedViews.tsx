import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { BookmarkIcon, CheckIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { API_BASE } from "../lib/api";
import { preferenceKey, readPreference, writePreference } from "../lib/uiPreferences";
import { decodeSavedViews, MAX_SAVED_VIEWS, MAX_VIEW_NAME, newSavedViewId, QUICK_VIEWS, sameViewFilters, viewFilters, type SavedView, type ViewFilters, type ViewScope } from "../lib/savedViews";

export function SavedViews<S extends ViewScope>({ scope, filters, onApply }: {
  scope: S;
  filters: ViewFilters[S];
  onApply: (filters: ViewFilters[S]) => void;
}) {
  const storageKey = preferenceKey(API_BASE, `saved-views:${scope}`);
  const [views, setViews] = useState(() => decodeSavedViews(scope, readPreference(storageKey)));
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [removed, setRemoved] = useState<SavedView<S> | null>(null);
  const nameId = useId();
  const undoButton = useRef<HTMLButtonElement>(null);
  const viewButtons = useRef(new Map<string, HTMLButtonElement>());
  const pendingFocus = useRef<string | null>(null);
  const alreadySaved = views.some((view) => sameViewFilters(scope, view.filters, filters));

  useLayoutEffect(() => {
    const destination = pendingFocus.current;
    if (destination === null) return;
    if (destination === "undo") undoButton.current?.focus();
    else viewButtons.current.get(destination)?.focus();
    pendingFocus.current = null;
  }, [views]);

  useEffect(() => {
    function refresh(event: StorageEvent) {
      if (event.key === storageKey || event.key === null) setViews(decodeSavedViews(scope, readPreference(storageKey)));
    }
    window.addEventListener("storage", refresh);
    return () => window.removeEventListener("storage", refresh);
  }, [scope, storageKey]);

  function persist(next: SavedView<S>[], message: string) {
    setViews(next);
    setNotice(writePreference(storageKey, next) ? message : `${message} Disponível apenas nesta sessão.`);
    setError(null);
  }

  function save() {
    const trimmed = name.trim();
    const normalized = viewFilters(scope, filters);
    if (!trimmed || !normalized || alreadySaved || views.length >= MAX_SAVED_VIEWS) return;
    if (views.some((view) => view.name.toLowerCase() === trimmed.toLowerCase())) {
      setError("Já existe uma visualização com esse nome. Escolha outro.");
      return;
    }
    const id = newSavedViewId();
    pendingFocus.current = id;
    persist([...views, { id, name: trimmed, filters: normalized }], `Visualização salva: “${trimmed}”.`);
    setName("");
    setRemoved(null);
  }

  function apply(value: unknown) {
    const normalized = viewFilters(scope, value);
    if (!normalized) return;
    setOpen(false);
    onApply(normalized);
  }

  return (
    <Popover open={open} onOpenChange={setOpen}>
      <PopoverTrigger asChild>
        <Button variant="outline" className="gap-2 text-xs">
          <BookmarkIcon className="size-3.5" />Visualizações salvas
        </Button>
      </PopoverTrigger>
      <PopoverContent align="end" className="max-h-[min(36rem,80svh)] w-80 max-w-[calc(100vw-2rem)] overflow-y-auto p-0">
        <div className="border-b px-4 py-3">
          <h2 className="text-sm font-semibold">Visualizações</h2>
          <p className="mt-1 text-xs text-muted-foreground">Filtros rápidos e suas combinações salvas.</p>
        </div>
        <div className="space-y-1 p-2">
          <p className="px-2 py-1.5 text-[11px] font-medium text-muted-foreground">Acesso rápido</p>
          {QUICK_VIEWS[scope].map((view) => (
            <button key={view.name} type="button" onClick={() => apply(view.filters)}
              className="flex min-h-10 w-full items-center gap-2 rounded-md px-2 py-2 text-left text-xs hover:bg-accent focus-visible:bg-accent">
              <span className="min-w-0 flex-1">{view.name}</span>
              {sameViewFilters(scope, view.filters, filters) && <><CheckIcon className="size-3.5 shrink-0 text-primary" /><span className="sr-only">Visualização atual</span></>}
            </button>
          ))}
        </div>
        {views.length > 0 && <div className="border-t p-2">
          <p className="px-2 py-1.5 text-[11px] font-medium text-muted-foreground">Salvas neste navegador · {views.length}/{MAX_SAVED_VIEWS}</p>
          {views.map((view) => <div key={view.id} className="flex min-w-0 items-center gap-1">
            <button type="button" onClick={() => apply(view.filters)} title={view.name}
              ref={(element) => { if (element) viewButtons.current.set(view.id, element); else viewButtons.current.delete(view.id); }}
              className="flex min-h-11 min-w-0 flex-1 items-center gap-2 rounded-md px-2 py-2 text-left text-xs hover:bg-accent focus-visible:bg-accent">
              <span className="min-w-0 flex-1 truncate">{view.name}</span>
              {sameViewFilters(scope, view.filters, filters) && <><CheckIcon className="size-3.5 shrink-0 text-primary" /><span className="sr-only">Visualização atual</span></>}
            </button>
            <Button variant="ghost" size="icon" className="text-muted-foreground hover:text-critical" aria-label={`Remover visualização ${view.name}`}
              onClick={() => { pendingFocus.current = "undo"; setRemoved(view); persist(views.filter((candidate) => candidate.id !== view.id), `Visualização removida: “${view.name}”.`); }}><Trash2Icon className="size-3.5" /></Button>
          </div>)}
        </div>}
        <form className="space-y-2 border-t bg-muted/30 p-4" onSubmit={(event) => { event.preventDefault(); save(); }}>
          <Label htmlFor={nameId} className="text-xs">Salvar filtros atuais</Label>
          <Input id={nameId} value={name} maxLength={MAX_VIEW_NAME} placeholder="Nome da visualização" autoComplete="off"
            disabled={alreadySaved || views.length >= MAX_SAVED_VIEWS} aria-invalid={!!error} aria-describedby={error ? `${nameId}-error` : undefined}
            onChange={(event) => { setName(event.target.value); setError(null); }} />
          <Button type="submit" variant="outline" className="w-full text-xs" disabled={!name.trim() || alreadySaved || views.length >= MAX_SAVED_VIEWS || viewFilters(scope, filters) === null}>
            <PlusIcon className="size-3.5" />Salvar visualização
          </Button>
          {alreadySaved && <p className="text-xs leading-5 text-muted-foreground">Estes filtros já estão salvos.</p>}
          {!alreadySaved && views.length >= MAX_SAVED_VIEWS && <p className="text-xs leading-5 text-muted-foreground">Remova uma visualização salva para adicionar outra.</p>}
          {error && <p id={`${nameId}-error`} role="alert" className="text-xs leading-5 text-critical">{error}</p>}
          {notice && <div className="flex flex-wrap items-center gap-2">
            <p role="status" className="min-w-0 flex-1 text-xs leading-5 text-muted-foreground">{notice}</p>
            {removed && views.length < MAX_SAVED_VIEWS && !views.some((view) => view.id === removed.id || view.name.toLowerCase() === removed.name.toLowerCase()) &&
              <Button ref={undoButton} type="button" variant="ghost" size="sm" className="text-primary" onClick={() => { pendingFocus.current = removed.id; persist([...views, removed], `Visualização restaurada: “${removed.name}”.`); setRemoved(null); }}>Desfazer</Button>}
          </div>}
        </form>
      </PopoverContent>
    </Popover>
  );
}
