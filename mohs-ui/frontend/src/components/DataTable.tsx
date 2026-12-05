import { useMemo, type ReactNode } from "react";
import { flexRender, useTable, type ColumnDef, type RowData, type Table as TableInstance } from "@tanstack/react-table";
import { ArrowUpRightIcon, ChevronLeftIcon, ChevronRightIcon, Columns3Icon, SlidersHorizontal } from "lucide-react";
import { features, type AppFeatures } from "../lib/table";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Button } from "@/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "./ui/popover";
import { Panel, PanelFooter } from "./Panel";
import {
  DropdownMenu,
  DropdownMenuCheckboxItem,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { cn } from "@/lib/utils";
import { useTablePreferences } from "../hooks/useTablePreferences";
import type { ColumnVisibility, TablePreferenceKey } from "../lib/uiPreferences";

/**
 * Tall enough that the sticky header has something to stick to, short enough that the pager stays
 * reachable without scrolling the page first. A viewport unit rather than a row count: the row
 * height is a design decision that may change, the "most of the screen, not all of it" intent
 * does not.
 */
const TABLE_MAX_HEIGHT = "max-h-[max(16rem,calc(100dvh-22rem))] min-h-64";

function columnLabel(header: unknown, fallbackId: string): string {
  return typeof header === "string" ? header : fallbackId;
}

function ColumnsMenu<T extends RowData>({ table, onReset }: { table: TableInstance<AppFeatures, T>; onReset: () => void }) {
  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button variant="ghost" size="sm" className="text-muted-foreground">
          <Columns3Icon />
          Colunas
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" className="min-w-44">
        {table
          .getAllColumns()
          .filter((column) => column.getCanHide())
          .map((column) => (
            <DropdownMenuCheckboxItem
              key={column.id}
              checked={column.getIsVisible()}
              onCheckedChange={(checked) => column.toggleVisibility(checked)}
              onSelect={(event) => event.preventDefault()}
            >
              {columnLabel(column.columnDef.header, column.id)}
            </DropdownMenuCheckboxItem>
          ))}
        <DropdownMenuSeparator />
        <DropdownMenuItem onSelect={onReset}>Restaurar colunas padrão</DropdownMenuItem>
      </DropdownMenuContent>
    </DropdownMenu>
  );
}

/**
 * A grid inside its own panel. The panel is not the caller's job on purpose: two of the four
 * pages used to render a bare table with a column menu floating above it while the other two put
 * everything in panels, and a table that carries its own frame cannot drift from that again.
 *
 * <p>Widths come from the columns' declared `size`, never from the cells — see
 * {@link ../lib/table}.
 */
export function DataTable<T extends RowData>({
  title,
  description,
  data,
  columns,
  onRowClick,
  getRowId,
  rowAccent,
  footer,
  selectedId,
  renderMobileRow,
  getMobileRowLabel,
  preferencesKey,
  toolbar,
  extraTools,
  emptyState,
  compactColumnIds,
  defaultColumnVisibility,
  showTitleWithToolbar,
}: {
  title: string;
  description?: string;
  data: T[];
  columns: ColumnDef<AppFeatures, T, any>[];
  onRowClick?: (row: T) => void;
  getRowId?: (row: T) => string;
  /** A CSS color for the 3px bar on the row's edge — typically tied to its state. */
  rowAccent?: (row: T) => string | undefined;
  footer?: ReactNode;
  selectedId?: string;
  /** Compact, non-interactive content; the list supplies the accessible details button. */
  renderMobileRow?: (row: T) => ReactNode;
  getMobileRowLabel?: (row: T) => string;
  preferencesKey?: TablePreferenceKey;
  /** An internal toolbar opts into the responsive workspace list treatment. */
  toolbar?: ReactNode;
  extraTools?: ReactNode;
  emptyState?: ReactNode;
  compactColumnIds?: readonly string[];
  defaultColumnVisibility?: ColumnVisibility;
  showTitleWithToolbar?: boolean;
}) {
  const hideableColumnIds = useMemo(() => columns
    .filter((column) => column.enableHiding !== false)
    .map((column) => column.id ?? ("accessorKey" in column ? String(column.accessorKey).replaceAll(".", "_") : undefined))
    .filter((id): id is string => id !== undefined), [columns]);
  const { columnVisibility, onColumnVisibilityChange, resetColumnVisibility } = useTablePreferences(preferencesKey, hideableColumnIds, defaultColumnVisibility);
  const table = useTable({ features, data, columns, getRowId, state: { columnVisibility }, onColumnVisibilityChange });
  const totalWidth = table.getVisibleLeafColumns().reduce((width, column) => width + column.getSize(), onRowClick ? 48 : 0);
  const actionWidth = toolbar ? table.getVisibleLeafColumns().find((column) => column.id === "actions")?.getSize() ?? 0 : 0;
  const secondaryClass = (id: string) => compactColumnIds && !compactColumnIds.includes(id) ? "workspace-table-secondary" : undefined;
  const columnMenu = <ColumnsMenu table={table} onReset={resetColumnVisibility} />;

  return (
    <Panel title={title} description={description} className={toolbar ? "workspace-list-panel" : undefined}
      showTitleWithToolbar={showTitleWithToolbar}
      toolbar={toolbar && <div className="workspace-list-toolbar">{toolbar}<div className="workspace-list-options">
        <Popover><PopoverTrigger asChild>
          <Button variant="ghost" size="sm"><SlidersHorizontal className="size-3.5" />Opções da lista</Button>
        </PopoverTrigger><PopoverContent align="end" aria-label="Opções da lista" className="w-60 max-w-[calc(100vw-2rem)]">
          {columnMenu}{extraTools}
        </PopoverContent></Popover>
      </div></div>}
      action={!toolbar && <div className={renderMobileRow ? "hidden sm:block" : undefined}>{columnMenu}</div>} flush>
      {emptyState ?? <>
      {renderMobileRow && (
        <ul aria-label={`Lista de ${title.toLocaleLowerCase("pt-BR")}`} className={cn(TABLE_MAX_HEIGHT, "divide-y divide-border/70 overflow-y-auto sm:hidden")}>
          {table.getRowModel().rows.map((row) => {
            const accent = rowAccent?.(row.original);
            const content = <><span className="min-w-0">{renderMobileRow(row.original)}</span><ChevronRightIcon aria-hidden className="size-4 text-muted-foreground" /></>;
            return (
              <li key={row.id}>
                {onRowClick ? (
                  <button type="button" onClick={() => onRowClick(row.original)} aria-haspopup="dialog"
                    aria-current={row.id === selectedId ? true : undefined}
                    style={accent ? { boxShadow: `inset 3px 0 0 0 ${accent}` } : undefined}
                    className="grid min-h-11 w-full grid-cols-[minmax(0,1fr)_1rem] items-center gap-3 px-4 py-4 text-left transition-colors hover:bg-primary/5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring aria-[current=true]:bg-primary/5">
                    <span className="sr-only">{getMobileRowLabel?.(row.original) ?? "Abrir detalhes"}</span>
                    {content}
                  </button>
                ) : <div className="px-4 py-4">{renderMobileRow(row.original)}</div>}
              </li>
            );
          })}
        </ul>
      )}
      {/*
        `table-fixed` plus the colgroup below is the whole point: it makes the browser lay the
        grid out from the declared widths and never from the cells. Without it every stream tick
        re-measures the content — a relative timestamp growing by one character is enough to
        shove every column sideways.
      */}
        <Table className={cn("table-fixed", toolbar && "workspace-list-table")} aria-label={title}
          style={toolbar ? undefined : { minWidth: totalWidth }}
          containerProps={{ className: cn(!toolbar && TABLE_MAX_HEIGHT, renderMobileRow && "hidden sm:block"), role: "region", "aria-label": `Tabela de ${title.toLocaleLowerCase("pt-BR")}`, tabIndex: 0 }}>
          <colgroup>
            {table.getVisibleLeafColumns().map((column) => (
              <col key={column.id} data-column={column.id} className={secondaryClass(column.id)} style={{ width: toolbar && column.id !== "actions"
                ? `calc((100% - ${actionWidth}px) * ${column.getSize() / (totalWidth - actionWidth)})` : `${column.getSize()}px` }} />
            ))}
            {onRowClick && <col data-column="details" style={{ width: "48px" }} />}
          </colgroup>
          <TableHeader className="sticky top-0 z-10 [--table-header-background:color-mix(in_oklab,var(--muted)_40%,var(--card))] bg-[var(--table-header-background)]">
            {table.getHeaderGroups().map((headerGroup) => (
              <TableRow key={headerGroup.id} className="hover:bg-transparent">
                {headerGroup.headers.map((header) => (
                  <TableHead key={header.id} scope="col" data-column={header.column.id} className={cn("h-11 px-4 text-xs font-medium text-muted-foreground sm:first:sticky sm:first:left-0 sm:first:z-20 sm:first:bg-[var(--table-header-background)]", secondaryClass(header.column.id))}>
                    {header.isPlaceholder ? null : flexRender(header.column.columnDef.header, header.getContext())}
                  </TableHead>
                ))}
                {onRowClick && <TableHead scope="col" data-column="details"><span className="sr-only">Detalhes</span></TableHead>}
              </TableRow>
            ))}
          </TableHeader>
          <TableBody>
            {table.getRowModel().rows.map((row) => {
              const accent = rowAccent?.(row.original);
              return (
                <TableRow
                  key={row.id}
                  onClick={() => onRowClick?.(row.original)}
                  data-state={row.id === selectedId ? "selected" : undefined}
                  className={cn(
                    "group border-border/70 [--row-background:var(--card)] bg-[var(--row-background)] transition-colors",
                    "hover:[--row-background:color-mix(in_oklab,var(--primary)_5%,var(--card))] hover:bg-[var(--row-background)]",
                    "focus-within:[--row-background:color-mix(in_oklab,var(--primary)_5%,var(--card))] focus-within:bg-[var(--row-background)]",
                    "data-[state=selected]:[--row-background:color-mix(in_oklab,var(--primary)_7%,var(--card))] data-[state=selected]:bg-[var(--row-background)]",
                    onRowClick && "cursor-pointer",
                  )}
                >
                  {row.getVisibleCells().map((cell, index) => (
                    // Fixed widths mean content can no longer push a column wider, so it has to
                    // be told what to do instead: clip, with the full value one hover away.
                    <TableCell key={cell.id} data-column={cell.column.id}
                      style={index === 0 && accent ? { boxShadow: `inset 3px 0 0 0 ${accent}` } : undefined}
                      className={cn("truncate bg-[var(--row-background)] px-4 py-3 sm:first:sticky sm:first:left-0 sm:first:z-10", secondaryClass(cell.column.id))}>
                      {flexRender(cell.column.columnDef.cell, cell.getContext())}
                    </TableCell>
                  ))}
                  {onRowClick && <TableCell data-column="details" className="px-1">
                    <Button variant="ghost" size="icon-sm" aria-label={`Abrir detalhes de ${row.id}`}
                      onClick={(event) => { event.stopPropagation(); onRowClick(row.original); }}>
                      <ArrowUpRightIcon className="size-4 text-muted-foreground transition-colors group-hover:text-primary" />
                    </Button>
                  </TableCell>}
                </TableRow>
              );
            })}
          </TableBody>
        </Table>
      </>}
      {footer && <PanelFooter>{footer}</PanelFooter>}
    </Panel>
  );
}

/**
 * Previous/next over a keyset cursor — no total, no page count, because `CursorPage` carries
 * neither. Rendered as a {@link DataTable} footer, not as a floating row under the panel.
 */
export function CursorPager({
  pageNumber,
  hasPrev,
  hasNext,
  onPrev,
  onNext,
}: {
  pageNumber: number;
  hasPrev: boolean;
  hasNext: boolean;
  onPrev: () => void;
  onNext: () => void;
}) {
  return (
    <>
      <span className="mr-auto text-xs tabular-nums text-muted-foreground">Página {pageNumber}</span>
      <Button variant="outline" size="sm" disabled={!hasPrev} onClick={onPrev} aria-label="Página anterior">
        <ChevronLeftIcon />
        <span className="hidden sm:inline">Anterior</span>
      </Button>
      <Button variant="outline" size="sm" disabled={!hasNext} onClick={onNext} aria-label="Próxima página">
        <span className="hidden sm:inline">Próxima</span>
        <ChevronRightIcon />
      </Button>
    </>
  );
}
