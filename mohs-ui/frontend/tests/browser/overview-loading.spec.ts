import { test, expect, type Page } from "@playwright/test";
import { mockApi } from "./fixtures";

test("history switches windows, distinguishes unknown counts and restores the selection", async ({ page }) => {
  await mockApi(page);
  await page.goto("/mohs-ui/");
  await expect(page.getByText("Registros disponíveis · 1 com sucesso · 0 com falha")).toBeVisible();
  const legend = page.locator("figure figcaption").filter({ hasText: "Concluídas" });
  await expect(legend).toContainText("Falhas registradas 0");
  await expect(legend).toContainText("Última hora");
  for (const hours of [6, 24]) {
    await page.getByLabel("Período do histórico").getByText(hours + "h", { exact: true }).click();
    await expect(page.getByText(`Registros disponíveis · ${hours} com sucesso · 0 com falha`)).toBeVisible();
    await expect(legend).toContainText(`Últimas ${hours} horas`);
  }
  await page.reload();
  await expect(page.getByText("Registros disponíveis · 24 com sucesso · 0 com falha")).toBeVisible();
  const graph = page.getByRole("img", {name:"Concluídas e falhas por intervalo"});
  await graph.press("Home");
  await expect(page.getByText("Concluídas · Sem cobertura", { exact:true })).toBeVisible();
  await graph.press("End");
  await expect(page.getByText("Concluídas · 24", { exact:true })).toBeVisible();
  await graph.press("Escape");
  await expect(page.getByText("Concluídas · 24", { exact:true })).toBeHidden();
  await page.getByText("Contagens por intervalo").click();
  const rows = page.locator("details table tbody tr");
  await expect(rows).toHaveCount(24);
  await expect(rows.first()).toContainText("—");
  await expect(rows.nth(1).locator("td").first()).toHaveText("0");
});

test("a late history reply cannot replace the newly selected window", async ({ page }) => {
  await mockApi(page);
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  await page.route("**/overview/activity?window=6h", async route => {
    await gate;
    await route.fallback();
  });
  try {
    await page.goto("/mohs-ui/");
    const selector = page.getByLabel("Período do histórico");
    const started = page.waitForRequest(request => request.url().endsWith("/activity?window=6h"));
    await selector.getByText("6h", { exact: true }).click();
    await started;
    await selector.getByText("24h", { exact: true }).click();
    const totals = page.getByText("Registros disponíveis · 24 com sucesso · 0 com falha");
    await expect(totals).toBeVisible();
    release();
    await page.unrouteAll({ behavior: "wait" });
    await expect(totals).toBeVisible();
  } finally {
    release();
  }
});

async function activityReadings(page: Page) {
  const snapshots = ["2026-11-15T17:32:18Z", "2026-11-15T17:32:20Z"].map((asOf, index) => `event: overview\ndata: ${JSON.stringify({ asOf, data: {
    executionCountsByStatus: { ENQUEUED: 2 + index, RUNNING: 1, RETRY_WAITING: 1 },
    throughput: { window: "PT1M", succeeded: 8, failed: 1, ratePerSecond: 0.15 },
    recent: { window: "PT10S", succeeded: 1 + index, failed: 0, ratePerSecond: 0.1 + index / 10 },
  } })}\n\n`).join("");
  await page.route("**/api/mohs/v1/overview/stream**", (route) => route.fulfill({ contentType: "text/event-stream", body: snapshots }));
}

test("overview requests its chart before the held page module finishes, without eager downloads on executions", async ({ page }) => {
  await mockApi(page);
  await activityReadings(page);
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  let pageRequests = 0, chartRequests = 0, diagnosticsRequests = 0;
  page.on("request", request => { if (/\/assets\/ExecutionActivityChart-[^/]+\.js$/.test(request.url())) diagnosticsRequests++; });
  let releasePage!: () => void, releaseChart!: () => void;
  const pageGate = new Promise<void>((resolve) => { releasePage = resolve; });
  const chartGate = new Promise<void>((resolve) => { releaseChart = resolve; });
  await page.route(/\/assets\/OverviewPage-[^/]+\.js$/, async (route) => {
    pageRequests++; await pageGate; await route.continue();
  });
  await page.route(/\/assets\/HistoryPlot-[^/]+\.js$/, async (route) => {
    chartRequests++; await chartGate; await route.continue();
  });
  try {
    await page.goto("/mohs-ui/executions");
    await expect(page.getByRole("table", { name: "Histórico de execuções" })).toBeVisible();
    expect({ pageRequests, chartRequests }).toEqual({ pageRequests: 0, chartRequests: 0 });
    await page.getByRole("navigation", { name: "Navegação principal" }).getByRole("link", { name: "Visão geral", exact: true }).click();
    await expect.poll(() => pageRequests).toBe(1);
    await expect.poll(() => chartRequests, { timeout: 1500 }).toBe(1);
    releasePage();
    await expect(page.getByRole("heading", { name: "Últimas execuções", exact: true })).toBeVisible();
    await expect(page.getByRole("status", { name: "Carregando gráfico histórico" })).toBeVisible();
    releaseChart();
    await expect(page.getByLabel("Concluídas e falhas por intervalo", { exact: true })).toBeVisible();
    expect(chartRequests).toBe(1);
    expect(diagnosticsRequests).toBe(0);
    await page.getByText("Diagnóstico operacional", {exact:true}).click();
    await expect(page.getByLabel("Atividade de execuções nos últimos cinco minutos", {exact:true})).toBeVisible();
    expect(diagnosticsRequests).toBe(1);
    expect(errors).toEqual([]);
  } finally {
    releasePage(); releaseChart();
    await page.unrouteAll({ behavior: "wait" });
  }
});

test("direct overview renders its cards while the chart module is held", async ({ page }) => {
  await mockApi(page);
  await activityReadings(page);
  let releaseChart!: () => void;
  const chartGate = new Promise<void>((resolve) => { releaseChart = resolve; });
  await page.route(/\/assets\/HistoryPlot-[^/]+\.js$/, async (route) => {
    await chartGate; await route.continue();
  });
  try {
    await page.goto("/mohs-ui/");
    await expect(page.getByRole("heading", { name: "Últimas execuções", exact: true })).toBeVisible();
    await expect(page.getByRole("status", { name: "Carregando gráfico histórico" })).toBeVisible();
    releaseChart();
    await expect(page.getByLabel("Concluídas e falhas por intervalo", { exact: true })).toBeVisible();
  } finally {
    releaseChart(); await page.unrouteAll({ behavior: "wait" });
  }
});

test("a failed speculative chart import reaches the existing error boundary without an unhandled rejection", async ({ page }) => {
  await mockApi(page);
  const errors: string[] = [];
  page.on("pageerror", (error) => errors.push(error.message));
  await page.route(/\/assets\/HistoryPlot-[^/]+\.js$/, (route) => route.fulfill({
    status: 200, contentType: "text/javascript", body: 'throw new Error("chart-load-test-failure");',
  }));
  await page.goto("/mohs-ui/");
  await expect(page.getByRole("heading", { name: "Não foi possível exibir esta página", exact: true })).toBeVisible();
  await expect(page.getByRole("alert")).toContainText("chart-load-test-failure");
  expect(errors).toEqual([]);
  await page.getByRole("navigation", { name: "Navegação principal" }).getByRole("link", { name: /^Jobs/ }).click();
  await expect(page.getByRole("table", { name: "Jobs", exact: true })).toBeVisible();
});

test("overview links to the filtered execution and the responding node", async ({ page }) => {
  const { executions } = await mockApi(page);
  await page.goto("/mohs-ui/");
  const nav = page.getByRole("navigation", { name: "Navegação principal" });
  await expect(nav.getByRole("link")).toHaveCount(4);
  const recent = page.getByRole("table", { name: "Últimas execuções" });
  await expect(recent.locator("tbody tr")).toHaveCount(Math.min(executions.length, 5));
  const filters = page.getByLabel("Filtrar últimas execuções");
  await filters.getByText("Falhas", { exact: true }).click();
  const failed = executions.filter(row => row.state === "FAILED");
  expect(failed.length).toBeGreaterThan(0);
  await expect(recent.locator("tbody tr")).toHaveCount(Math.min(failed.length, 5));
  await page.getByLabel("Buscar nas últimas execuções").fill(failed[0].executionId);
  await expect(recent.locator("tbody tr")).toHaveCount(1);
  await recent.getByRole("button", { name: /^Abrir execução/ }).click();
  await expect(page.getByRole("dialog")).toContainText(failed[0].executionId);
  await page.getByRole("button", { name: "Fechar detalhes", exact: true }).click();
  await nav.getByRole("link", { name: "Capacidade", exact: true }).click();
  await expect(page.getByRole("heading", { name: "test-worker-01" })).toBeVisible();
  await expect(page.getByRole("progressbar", { name: "Ocupação de cpu" })).toHaveAttribute("aria-valuenow", "17");
  await page.getByRole("link", { name: "Ver políticas" }).click();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("Limites de throughput");
});

test("attention bounds its sample and the links retain the full failed or paused scope", async ({page}) => {
  const { jobs, executions } = await mockApi(page);
  for (const job of jobs) job.paused = true;
  for (const execution of executions) execution.state = "FAILED";
  await page.goto("/mohs-ui/");
  const attention = page.getByRole("list", { name: "Ocorrências que precisam de atenção" });
  await expect(attention.getByRole("listitem")).toHaveCount(10);
  const failures = page.getByRole("link", { name: `5 de ${executions.length} falhas · Ver todas` });
  await expect(failures).toBeVisible();
  await expect(page.getByRole("link", {name:`5 de ${jobs.length} pausados · Ver todos`})).toBeVisible();
  await page.getByLabel("Período do histórico").getByText("24h", {exact:true}).click();
  await expect(attention.getByRole("listitem")).toHaveCount(10);
  await failures.click();
  await expect(page).toHaveURL(/status=FAILED/);
  await expect(page.getByRole("table", {name:"Histórico de execuções"}).locator("tbody tr")).toHaveCount(8);
});
