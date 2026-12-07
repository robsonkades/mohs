import {expect, type Page} from "@playwright/test";
import {initialExecutions, initialJobs, runnerData} from "../../src/prototype/data";
import type {ExecutionResponse, JobResponse, OverviewResponse} from "../../src/types/api";
import {normalizeSearch} from "../../src/lib/jobSearch";

export const FIXED_TIME = "2026-11-15T17:32:20Z";
export const viewports = [
  { width: 1440, height: 900 }, { width: 1920, height: 1080 },
  { width: 1024, height: 900 }, { width: 768, height: 1024 },
  { width: 390, height: 844 }, { width: 320, height: 740 },
];
export const FIRST_EXECUTION_ID = "019ac810-0000-7000-8000-000000000001";

export async function ready(page: Page) {
  await page.evaluate(() => document.fonts.ready);
  await expect(page.locator("h1")).toBeVisible();
}

export async function prototypePage(page: Page, view: "Visão geral" | "Jobs" | "Execuções" | "Capacidade" = "Visão geral") {
  await page.clock.setFixedTime(new Date(FIXED_TIME));
  await page.goto("/prototype/index.html");
  await expect(page.locator(".recharts-area").first()).toBeVisible();
  await ready(page);
  if (view !== "Visão geral") {
    if ((page.viewportSize()?.width ?? 1440) <= 760) await page.getByRole("button", { name: "Abrir navegação" }).click();
    await page.getByRole("navigation", { name: "Navegação principal" }).getByRole("button", { name: view, exact: view !== "Jobs" }).click();
    await expect(page.getByRole("heading", { level: 1, name: view, exact: true })).toBeVisible();
  }
}

/** Maps only fields supported by today's REST contract. Fixtures never enter the app bundle. */
export async function mockApi(page: Page, apiBase = "/api/mohs/v1") {
  const jobs: JobResponse[] = initialJobs.map((job) => ({
    jobKey: job.id, name: job.name, executableKey: job.id,
    description: job.description, owner: job.owner,
    schedule: job.id === "statement-export" ? { type: "ON_DEMAND" } : { type: "INTERVAL", interval: "PT15M", afterFinish: false },
    runner: job.runner, paused: job.state === "paused", window: null, rateLimit: null,
    misfire: "FIRE_NOW", retries: 3, timeout: "PT30S", retryPolicy: null, source: "PROGRAMMATIC",
    nextFireAt: job.state === "paused" || job.id === "statement-export" ? null : "2026-11-15T17:45:00Z",
  }));
  const executions: ExecutionResponse[] = initialExecutions.map((execution, index) => ({
    executionId: index === 0 ? FIRST_EXECUTION_ID : `019ac80f-0000-7000-8000-${String(1000 - index).padStart(12, "0")}`,
    jobKey: execution.jobId,
    state: ({ succeeded: "SUCCEEDED", failed: "FAILED", running: "RUNNING", queued: "ENQUEUED" } as const)[execution.state],
    scheduledAt: "2026-11-15T17:28:00Z", firedAt: "2026-11-15T17:28:04Z", actor: "test-worker-01",
    lastAttempt: execution.state === "failed" ? { number: 3, startedAt: "2026-11-15T17:28:04Z", finishedAt: "2026-11-15T17:28:34Z", outcome: "FAILED", error: execution.error ?? null } : null,
  }));
  const commands: { method: string; path: string; headers: Record<string, string>; body: unknown }[] = [];
  const reads: string[] = [];
  let rejectPause = false;
  const browseCursors = new Map<string, { upper: string; revision: string; offset: number }>();
  await page.clock.setFixedTime(new Date(FIXED_TIME));
  await page.route(`**${apiBase}/**`, async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    const path = url.pathname.slice(apiBase.length);
    if (path === "/overview/stream") { await route.continue(); return; }
    const json = (body: unknown, status = 200) => route.fulfill({ status, contentType: "application/json", body: JSON.stringify(body) });
    if (request.method() !== "GET") {
      commands.push({ method: request.method(), path, headers: request.headers(), body: request.postData() ? request.postDataJSON() : null });
      const [, resource, key, action] = path.split("/");
      const job = jobs.find((item) => item.jobKey === decodeURIComponent(key));
      if (resource === "jobs" && job && (action === "pause" || action === "resume")) {
        if (rejectPause) return json({ detail: "Operação negada pela aplicação hospedeira." }, 403);
        job.paused = action === "pause";
        return json(job);
      }
      if (resource === "jobs" && job && action === "schedule" && request.method() === "POST") {
        const receipt = { executionId: FIRST_EXECUTION_ID, jobKey: job.jobKey, scheduledAt: FIXED_TIME, actor: "operator" };
        executions[0] = { ...receipt, state: "ENQUEUED", firedAt: null, lastAttempt: null };
        return json(receipt, 202);
      }
      return json({ detail: "Mutation not implemented by this test fixture" }, 501);
    }
    reads.push(`${path}${url.search}`);
    if (path === "/jobs") return json(jobs);
    if (path.startsWith("/jobs/")) {
      const [, , key, subresource] = path.split("/");
      const job = jobs.find((item) => item.jobKey === decodeURIComponent(key));
      if (!job) return json({ detail: "Job não encontrado." }, 404);
      if (subresource === "executions") {
        const all = executions.filter((execution) => execution.jobKey === job.jobKey);
        const size = Number(url.searchParams.get("size") ?? 20);
        return json({ items: all.slice(0, size), nextCursor: all.length > size ? "more" : null });
      }
      return json(job);
    }
    if (path === "/executions/browse") {
      const cursor = url.searchParams.get("cursor");
      const previous = cursor ? browseCursors.get(cursor) : undefined;
      const needle = normalizeSearch(url.searchParams.get("q") ?? "");
      const all = executions.filter((item) => (!url.searchParams.get("jobKey") || item.jobKey === url.searchParams.get("jobKey"))
        && (!url.searchParams.get("from") || item.scheduledAt >= url.searchParams.get("from")!)
        && (!url.searchParams.get("to") || item.scheduledAt < url.searchParams.get("to")!)
        && (!previous || item.executionId <= previous.upper)
        && normalizeSearch(`${item.executionId} ${item.jobKey} ${item.context?.jobName ?? jobs.find((job) => job.jobKey === item.jobKey)?.name ?? ""} ${item.context?.attemptStartRecorded ? item.context.startedRunner ?? "" : ""}`).includes(needle));
      all.sort((a, b) => a.executionId.localeCompare(b.executionId) * (url.searchParams.get("order") === "ASC" ? 1 : -1));
      const revision = JSON.stringify(all.map((row) => [row.executionId, row.state]));
      if (previous && previous.revision !== revision) return json({ detail: "Execution list changed" }, 409);
      const countsByStatus = Object.fromEntries(["ENQUEUED", "RUNNING", "RETRY_WAITING", "SUCCEEDED", "FAILED", "CANCELLED"].map((state) => [state, all.filter((row) => row.state === state).length]));
      const selected = all.filter((row) => !url.searchParams.get("status") || row.state === url.searchParams.get("status"));
      const offset = previous?.offset ?? 0;
      const size = Number(url.searchParams.get("size") ?? 8);
      const items = selected.slice(offset, offset + size);
      const nextCursor = offset + size < selected.length ? `browse-${browseCursors.size + 1}` : null;
      if (nextCursor) browseCursors.set(nextCursor, { upper: previous?.upper ?? all.map((row) => row.executionId).sort().at(-1)!, revision, offset: offset + size });
      return json({ items, nextCursor, total: selected.length, countsByStatus, asOf: FIXED_TIME, checkedAt: FIXED_TIME });
    }
    if (path === "/executions") {
      const status = url.searchParams.get("status");
      const jobKey = url.searchParams.get("jobKey");
      return json({ items: executions.filter((item) => (!status || item.state === status) && (!jobKey || item.jobKey === jobKey)), nextCursor: null });
    }
    if (path.startsWith("/executions/")) return json(executions.find((item) => item.executionId === path.slice(12)));
    if (path === "/cluster/capacity") return json([{ nodeId: "test-worker-01", state: "RUNNING", asOf: FIXED_TIME, live: true,
      capacity: { inFlight: 18, dispatchLimit: 64, runners: runnerData.map(r => ({
        name: r.name, mode: r.kind, max: r.capacity, active: r.running, queued: 0, description: r.description,
      })) } }]);
    if (path === "/runners/capacity") return json({ nodeId: "test-worker-01", state: "RUNNING", asOf: FIXED_TIME,
      runners: runnerData.map(r => ({ name: r.name, mode: r.kind, max: r.capacity, active: r.running, queued: 0, description: r.description })) });
    if (path === "/runners") return json(runnerData.map((runner) => ({ name: runner.name, mode: runner.kind, running: runner.running, max: runner.capacity })));
    if (path === "/rate-limits") return json([{ name: "partner-api", max: 100, window: "PT1M", available: 80 }]);
    if (path === "/nodes") return json([{ nodeId: "test-worker-01", state: "RUNNING", lastHeartbeatAt: FIXED_TIME }]);
    if (path === "/overview/activity") {
      const hours = Number.parseInt(url.searchParams.get("window") ?? "1", 10);
      const end = Date.parse(FIXED_TIME);
      const width = hours * 3_600_000 / 24;
      const at = (i: number) => new Date(end - (24 - i) * width).toISOString();
      return json({ hours, asOf: FIXED_TIME, coveredSince: at(1), succeeded: hours, failed: 0,
        buckets: Array.from({ length: 24 }, (_, i) => ({ start: at(i), end: at(i + 1), complete: i > 0,
          succeeded: i === 23 ? hours : 0, failed: 0 })) });
    }
    if (path === "/overview") return json({
      executionCountsByStatus: { ENQUEUED: 1, RUNNING: 1, RETRY_WAITING: 0 },
      throughput: { window: "PT1M", succeeded: 8, failed: 1, ratePerSecond: 0.15 },
      recent: { window: "PT10S", succeeded: 1, failed: 0, ratePerSecond: 0.1 },
    } satisfies OverviewResponse);
    return json({ detail: "Read not implemented by this test fixture" }, 501);
  });
  return { commands, reads, jobs, executions, denyPause: () => { rejectPause = true; } };
}
