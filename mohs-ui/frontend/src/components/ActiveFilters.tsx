import { XIcon } from "lucide-react";
import { Button } from "@/components/ui/button";

export interface ActiveFilter {
  id: string;
  label: string;
  onRemove: () => void;
}

export function ActiveFilters({ filters, onClear }: { filters: ActiveFilter[]; onClear: () => void }) {
  if (filters.length === 0) return null;
  return (
    <div role="group" aria-label="Filtros ativos" className="flex min-w-0 flex-wrap items-center gap-2">
      <span className="mr-1 text-xs text-muted-foreground">Filtros ativos</span>
      {filters.map((filter) => (
        <Button key={filter.id} variant="secondary" size="sm" onClick={filter.onRemove}
          aria-label={`Remover filtro: ${filter.label}`} title={filter.label} className="max-w-full gap-2 rounded-md border border-primary/15 bg-primary/5 text-xs text-primary hover:bg-primary/10">
          <span className="truncate">{filter.label}</span><XIcon aria-hidden className="size-3 shrink-0 text-muted-foreground" />
        </Button>
      ))}
      <Button variant="ghost" size="sm" onClick={onClear} className="ml-auto text-xs text-muted-foreground hover:text-foreground">Limpar todos</Button>
    </div>
  );
}
