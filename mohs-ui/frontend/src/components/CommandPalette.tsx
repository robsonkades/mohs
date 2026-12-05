import { useMemo, useState } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { fetchJobs } from "../lib/api";
import { queryKeys } from "../lib/queryKeys";
import { messages } from "../lib/locale";
import { matchesJob, normalizeSearch } from "../lib/jobSearch";
import { NAV_ITEMS } from "@/components/AppSidebar";
import { IconArrowRight, IconListChecks } from "@/components/Icons";
import { Button } from "@/components/ui/button";
import {
  Command,
  CommandDialog,
  CommandEmpty,
  CommandGroup,
  CommandInput,
  CommandItem,
  CommandList,
} from "@/components/ui/command";

const MAX_JOB_RESULTS = 6;

/**
 * Global search: pages by name, jobs by key. Opened with / or Ctrl+K.
 *
 * Pages come from NAV_ITEMS rather than a list of its own: two route lists is how the palette ends
 * up still offering a page the sidebar no longer has.
 */
export function CommandPalette({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate();
  const [query, setQuery] = useState("");

  const jobs = useQuery({ queryKey: queryKeys.jobs(), queryFn: ({ signal }) => fetchJobs(signal) });

  const pages = useMemo(() => {
    const needle = normalizeSearch(query);
    return NAV_ITEMS.filter((page) => !needle || normalizeSearch(page.label).includes(needle));
  }, [query]);

  const matchingJobs = useMemo(() => {
    const needle = normalizeSearch(query);
    if (!needle) {
      return [];
    }
    return (jobs.data ?? []).filter((job) => matchesJob(job, needle));
  }, [jobs.data, query]);

  function goToPage(to: string) {
    onClose();
    void navigate({ to });
  }

  function goToJob(jobKey: string) {
    onClose();
    void navigate({ to: "/jobs", search: { jobKey } });
  }

  function goToAllJobs() {
    onClose();
    void navigate({ to: "/jobs", search: { search: query.trim() } });
  }

  return (
    <CommandDialog
      open
      onOpenChange={(next) => !next && onClose()}
      title={messages.searchLabel}
      description={messages.searchPlaceholder}
    >
      <Command shouldFilter={false}>
        <CommandInput aria-label={messages.searchLabel} placeholder={messages.searchPlaceholder} value={query} onValueChange={setQuery} />
        <CommandList>
          {jobs.isError && (
            <div role="status" className="flex items-center justify-between gap-3 border-b px-3 py-3 text-xs text-muted-foreground">
              <span>A busca de jobs está indisponível. A navegação entre páginas continua disponível.</span>
              <Button size="sm" variant="outline" disabled={jobs.isFetching} onClick={() => void jobs.refetch()}>{messages.retry}</Button>
            </div>
          )}
          {pages.length === 0 && matchingJobs.length === 0 && (
            <CommandEmpty>{jobs.isFetching ? "Buscando…" : jobs.isError ? "Nenhuma página encontrada. Tente buscar os jobs novamente." : `Nenhum resultado para “${query}”.`}</CommandEmpty>
          )}
          {pages.length > 0 && (
            <CommandGroup heading={messages.pages}>
              {pages.map((page) => (
                <CommandItem key={page.to} value={"page:" + page.to} onSelect={() => goToPage(page.to)} className="gap-3 py-3">
                  <page.icon className="size-4 text-muted-foreground" />
                  <span className="flex min-w-0 flex-col gap-0.5">
                    <span className="font-medium">{page.label}</span>
                    <span className="truncate text-xs text-muted-foreground">{page.subtitle}</span>
                  </span>
                  <IconArrowRight className="ml-auto size-3.5 text-muted-foreground" />
                </CommandItem>
              ))}
            </CommandGroup>
          )}
          {matchingJobs.length > 0 && (
            <CommandGroup heading={`Jobs · ${matchingJobs.length}`}>
              {matchingJobs.slice(0, MAX_JOB_RESULTS).map((job) => (
                <CommandItem key={job.jobKey} value={"job:" + job.jobKey} onSelect={() => goToJob(job.jobKey)} className="gap-3 py-3">
                  <IconListChecks className="size-4 text-muted-foreground" />
                  <span className="flex min-w-0 flex-col gap-0.5">
                    <span className="truncate font-medium">{job.name}</span>
                    <span className="truncate font-mono text-xs text-muted-foreground">{job.jobKey}</span>
                  </span>
                  <span className="ml-auto shrink-0 text-xs text-muted-foreground">{job.paused ? messages.paused : messages.active}</span>
                </CommandItem>
              ))}
              <CommandItem value="jobs:view-all" onSelect={goToAllJobs} className="gap-3 border-t py-3 font-medium text-primary">
                <IconListChecks className="size-4" />
                <span>Ver todos os {matchingJobs.length} jobs</span>
                <IconArrowRight className="ml-auto size-3.5" />
              </CommandItem>
            </CommandGroup>
          )}
        </CommandList>
        <div className="flex gap-4 border-t px-3 py-2.5 text-[11px] text-muted-foreground" aria-hidden="true">
          <span>↑ ↓ navegar</span><span>↵ abrir</span><span className="ml-auto">Esc fechar</span>
        </div>
      </Command>
    </CommandDialog>
  );
}
