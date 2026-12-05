import type { JobResponse } from "../types/api";

export function normalizeSearch(value: string): string {
  return value.normalize("NFD").replace(/\p{M}/gu, "").toLocaleLowerCase("pt-BR").trim();
}

/** Search only fields supplied by the current job contract. */
export function matchesJob(job: JobResponse, term: string): boolean {
  const needle = normalizeSearch(term);
  return !needle || [job.name, job.jobKey, job.executableKey, job.runner, job.description, job.owner]
    .some((value) => value != null && normalizeSearch(value).includes(needle));
}
