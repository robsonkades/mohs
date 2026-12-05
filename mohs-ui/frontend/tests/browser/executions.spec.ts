import { test, expect, type Page } from "@playwright/test";
import { writeFile } from "node:fs/promises";
import { mockApi, ready, viewports, prototypePage, FIRST_EXECUTION_ID } from "./fixtures";
import { EXECUTION_STATES, type ExecutionState } from "../../src/types/api";

async function browseApi(page: Page) {
  const api = await contextApi(page);
  while (api.executions.length < 25) {
    const index = api.executions.length;
    api.executions.push({ ...api.executions[0], executionId: `019ac80e-0000-7000-8000-${String(1000 - index).padStart(12, "0")}`,
      context: { ...api.executions[0].context!, jobName: index === 24 ? "Conciliação última %_[" : "Histórico de pagamentos", startedRunner: index === 24 ? "archive-runner" : "historical-cpu" } });
  }
  return api;
}

test("a shared microsecond interval reaches the history API unchanged", async ({ page }) => {
  await browseApi(page);
  const from = "2026-12-04T12:00:00.000001Z";
  const to = "2026-12-04T12:00:00.000002Z";
  const search = new URLSearchParams({ from, to });
  const request = page.waitForRequest((request) => new URL(request.url()).pathname.endsWith("/executions/browse"));

  await page.goto(`/mohs-ui/executions?${search}`);
  const params = new URL((await request).url()).searchParams;
  expect(params.get("from")).toBe(from);
  expect(params.get("to")).toBe(to);
});

test("global search finds execution, normalized job and historical runner beyond the first eight", async ({ page }) => {
  const api = await browseApi(page);
  await page.goto("/mohs-ui/executions?window=all");
  const table = page.getByRole("table", { name: "Histórico de execuções" });
  await expect(table.locator("tbody tr")).toHaveCount(8);
  const last = api.executions.at(-1)!;
  for (const term of ["CONCILIACAO ULTIMA", "%_[", "archive-runner", last.executionId]) {
    await page.getByRole("textbox", { name: "Buscar execuções" }).fill(term);
    await expect(page.getByText("1 de 1 execuções", { exact: true })).toBeVisible();
    await expect(table.getByRole("button", { name: new RegExp(`^Abrir execução ${last.executionId}`) })).toBeVisible();
  }
  await page.getByRole("textbox", { name: "Buscar execuções" }).fill("sem-resultado");
  await expect(page.getByText("0 de 0 execuções", { exact: true })).toBeVisible();
  await expect(page.getByRole("textbox", { name: "Buscar execuções" })).toBeVisible();
  await page.getByRole("textbox", { name: "Buscar execuções" }).fill("");
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
});

test("mobile history keeps its footer below the viewport while the first page loads", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await browseApi(page);
  let release!: () => void;
  const pending = new Promise<void>((resolve) => { release = resolve; });
  await page.route("**/executions/browse?**", async (route) => {
    await pending;
    await route.fallback();
  });
  try {
    await page.goto("/mohs-ui/executions?window=all");
    await expect(page.getByRole("status").filter({ hasText: "Carregando execuções" })).toBeInViewport();
    await expect(page.locator(".workspace-panel-footer")).toBeAttached();
    await expect(page.locator(".workspace-panel-footer")).not.toBeInViewport();
  } finally {
    release();
  }
  await expect(page.getByRole("table").locator("tbody tr")).toHaveCount(8);
});

test("load more accumulates eight at a time and ordering covers the whole history", async ({ page }) => {
  const api = await browseApi(page);
  await page.goto("/mohs-ui/executions?window=all");
  for (const count of [8, 16, 24, 25]) {
    await expect(page.getByText(`${count} de 25 execuções`, { exact: true })).toBeVisible();
    if (count < 25) await page.getByRole("button", { name: "Carregar mais", exact: true }).click();
  }
  const ids = await page.getByRole("table").locator("tbody .workspace-job-link small").allTextContents();
  expect(new Set(ids).size).toBe(25);
  expect(ids).toEqual(api.executions.map((row) => row.executionId).sort().reverse());
  await expect(page.getByRole("button", { name: "Carregar mais", exact: true })).toHaveCount(0);
  await page.getByRole("combobox", { name: "Ordenar execuções" }).click();
  await page.getByRole("option", { name: "Mais antigas" }).click();
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  expect(await page.getByRole("table").locator("tbody .workspace-job-link small").allTextContents()).toEqual([...ids].reverse().slice(0, 8));
  await page.getByRole("combobox", { name: "Ordenar execuções" }).click();
  await page.getByRole("option", { name: "Mais recentes" }).click();
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  await expect(page.getByRole("table").locator("tbody tr")).toHaveCount(8);
});

test("failure count shares search and period but ignores the selected status", async ({ page }) => {
  const api = await browseApi(page);
  const failures = api.executions.filter((row) => row.state === "FAILED").length;
  await page.goto("/mohs-ui/executions?window=all");
  const tabs = page.getByRole("group", { name: "Filtrar execuções por status" });
  await expect(tabs.getByRole("button", { name: `Falhas ${failures}` })).toBeVisible();
  await tabs.getByRole("button", { name: "Em execução", exact: true }).click();
  await expect(tabs.getByRole("button", { name: `Falhas ${failures}` })).toBeVisible();
  await page.getByRole("textbox", { name: "Buscar execuções" }).fill("archive-runner");
  await expect(tabs.getByRole("button", { name: "Falhas 0" })).toBeVisible();
  await expect(page.getByText("0 de 0 execuções", { exact: true })).toBeVisible();
  await tabs.getByRole("button", { name: "Todas", exact: true }).click();
  await expect(page.getByText("1 de 1 execuções", { exact: true })).toBeVisible();
});

test("a changed cohort preserves loaded rows and requires explicit refresh", async ({ page }) => {
  const api = await browseApi(page);
  await page.goto("/mohs-ui/executions?window=all");
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  const before = await page.getByRole("table").locator("tbody").innerText();
  api.executions[0].state = "CANCELLED";
  await page.getByRole("button", { name: "Carregar mais", exact: true }).click();
  await expect(page.getByRole("alert").filter({ hasText: "O histórico mudou" })).toBeVisible();
  await expect(page.getByRole("button", { name: "Carregar mais", exact: true })).toBeDisabled();
  expect(await page.getByRole("table").locator("tbody").innerText()).toBe(before);
  await page.getByRole("button", { name: "Atualizar lista", exact: true }).click();
  await expect(page.getByRole("alert").filter({ hasText: "O histórico mudou" })).toHaveCount(0);
  await expect(page.getByRole("table").locator("tbody tr").first()).toContainText("Cancelada");
});

test("failed continuation can retry without duplicating the existing eight rows", async ({ page }) => {
  await browseApi(page);
  let failed = false;
  await page.route("**/executions/browse?**", (route) => {
    if (new URL(route.request().url()).searchParams.has("cursor") && !failed) {
      failed = true;
      return route.fulfill({ status: 503, json: { detail: "Temporarily unavailable" } });
    }
    return route.fallback();
  });
  await page.goto("/mohs-ui/executions?window=all");
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Carregar mais", exact: true }).click();
  await expect(page.getByRole("button", { name: "Tentar carregar mais" })).toBeVisible();
  await expect(page.getByRole("table").locator("tbody tr")).toHaveCount(8);
  await page.getByRole("button", { name: "Tentar carregar mais" }).click();
  await expect(page.getByText("16 de 25 execuções", { exact: true })).toBeVisible();
});

test("new arrivals stay outside exploration until a deliberate refresh", async ({ page }) => {
  const api = await browseApi(page);
  await page.goto("/mohs-ui/executions?window=all");
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  api.executions.unshift({ ...api.executions[0], executionId: "019ac811-0000-7000-8000-000000000001" });
  await page.getByRole("button", { name: "Carregar mais", exact: true }).click();
  await expect(page.getByText("16 de 25 execuções", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Atualizar dados", exact: true }).click();
  await expect(page.getByText("8 de 26 execuções", { exact: true })).toBeVisible();
  await expect(page.getByRole("table").locator("tbody tr").first()).toContainText(api.executions[0].executionId);
});

test("a late continuation cannot enter a different search and repeated clicks share one request", async ({ page }) => {
  await browseApi(page);
  let release!: () => void;
  const gate = new Promise<void>((resolve) => { release = resolve; });
  let continuations = 0;
  await page.route("**/executions/browse?**", async (route) => {
    if (new URL(route.request().url()).searchParams.has("cursor")) {
      continuations++;
      await gate;
    }
    await route.fallback();
  });
  await page.goto("/mohs-ui/executions?window=all");
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  const load = page.getByRole("button", { name: "Carregar mais", exact: true });
  await load.evaluate((button) => { (button as HTMLButtonElement).click(); (button as HTMLButtonElement).click(); });
  await expect.poll(() => continuations).toBe(1);
  await page.getByRole("textbox", { name: "Buscar execuções" }).fill("archive-runner");
  await expect(page.getByText("1 de 1 execuções", { exact: true })).toBeVisible();
  release();
  await expect(page.getByRole("table").locator("tbody tr")).toHaveCount(1);
  await expect(page.getByRole("textbox", { name: "Buscar execuções" })).toBeFocused();
});

test("mobile search, sort and continuation remain keyboard accessible", async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 320, height: 740 });
  await browseApi(page);
  let release!: () => void;
  let continuations = 0;
  const gate = new Promise<void>((resolve) => { release = resolve; });
  await page.route("**/executions/browse?**", async (route) => {
    if (new URL(route.request().url()).searchParams.has("cursor")) {
      continuations++;
      await gate;
    }
    await route.fallback();
  });
  await page.goto("/mohs-ui/executions?window=all");
  await expect(page.getByText("8 de 25 execuções", { exact: true })).toBeVisible();
  const order = page.getByRole("combobox", { name: "Ordenar execuções" });
  await order.focus();
  await page.keyboard.press("Enter");
  await page.getByRole("option", { name: "Mais antigas" }).click();
  await expect(order).toBeFocused();
  const load = page.getByRole("button", { name: "Carregar mais", exact: true });
  await expect(load).toBeEnabled();
  await load.focus();
  await page.keyboard.press("Enter");
  try {
    const pending = page.getByRole("button", { name: "Carregando…", exact: true });
    await expect(pending).toBeVisible();
    await expect(pending).toBeFocused();
    await expect(pending).toHaveAttribute("aria-busy", "true");
    await pending.press("Enter");
    await expect.poll(() => continuations).toBe(1);
  } finally { release(); }
  await expect(page.getByText("16 de 25 execuções", { exact: true })).toBeVisible();
  await expect(load).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  await page.screenshot({ path: testInfo.outputPath("browse-mobile-full.png"), fullPage: true, animations: "disabled" });
});

async function contextApi(page: Page) {
  const api = await mockApi(page);
  for (const [index, row] of api.executions.entries()) {
    const state: ExecutionState = ["SUCCEEDED", "FAILED", "RUNNING", "ENQUEUED", "RETRY_WAITING", "CANCELLED"][index % 6] as ExecutionState;
    row.state = state;
    const finished = state === "SUCCEEDED" || state === "FAILED" || state === "RETRY_WAITING";
    const started = finished || state === "RUNNING";
    row.firedAt = state === "RUNNING" ? "2026-11-15T17:28:02Z" : null;
    row.lastStartedAttempt = started ? { number: 1, startedAt: "2026-11-15T17:28:04Z" } : null;
    row.lastAttempt = finished ? { number: 1, startedAt: "2026-11-15T17:28:04Z", finishedAt: "2026-11-15T17:28:06Z",
      outcome: state === "SUCCEEDED" ? "SUCCEEDED" : "FAILED", error: state === "SUCCEEDED" ? null : "Falha no serviço de pagamentos" } : null;
    row.context = {
      jobName: api.jobs.find((job) => job.jobKey === row.jobKey)!.name,
      activeAttemptNumber: state === "RETRY_WAITING" ? 2 : state === "RUNNING" || state === "ENQUEUED" ? 1 : null,
      nextAttemptAt: state === "RETRY_WAITING" ? "2026-11-15T17:35:00Z" : null,
      finishedAt: ["SUCCEEDED", "FAILED", "CANCELLED"].includes(state) ? "2026-11-15T17:28:06Z" : null,
      lastFinishedAttempt: row.lastAttempt ? { number: 1, finishedAt: row.lastAttempt.finishedAt!, outcome: row.lastAttempt.outcome } : null,
      attemptStartRecorded: started && state !== "RETRY_WAITING", startedRunner: started ? "historical-cpu" : null,
      startedNodeId: started ? "historical-node" : null,
    };
  }
  return api;
}

async function executionListGeometry(page: Page, selector: string) {
  return page.locator(selector).evaluate(table => {
    const rect = (element: Element) => {
      const { top, bottom, height } = element.getBoundingClientRect();
      return { top, bottom, height };
    };
    const rows = [...table.querySelectorAll("tbody tr")].map(rect);
    const controls = [".workspace-page-heading", ".workspace-execution-filters", ".workspace-list-toolbar",
      ".workspace-execution-tabs", ".workspace-execution-search", ".workspace-execution-order", ".workspace-list-options"];
    return { viewport: [innerWidth, innerHeight], scrollWidth: document.documentElement.scrollWidth, rows,
      complete: rows.filter(r => r.top >= 0 && r.bottom <= innerHeight).length,
      intersecting: rows.filter(r => r.bottom > 0 && r.top < innerHeight).length,
      controls: Object.fromEntries(controls.flatMap(selector => {
        const element = document.querySelector(selector);
        return element ? [[selector, rect(element)]] : [];
      })) };
  });
}

for (const viewport of viewports) {
  test(`execution table and inspector preserve context at ${viewport.width}px`, async ({ page }, testInfo) => {
    await page.setViewportSize(viewport);
    const api = await contextApi(page);
    await page.goto("/mohs-ui/executions?window=all");
    await ready(page);
    const table = page.getByRole("table", { name: "Histórico de execuções" });
    await expect(table).toBeVisible();
    await expect(table.getByRole("columnheader", { name: "Job / execução", exact: true })).toBeVisible();
    await expect(table.getByRole("columnheader", { name: "Status", exact: true })).toBeVisible();
    if (viewport.width > 760) {
      await expect(table.locator("td[data-column=runner]").first()).toHaveText("historical-cpu");
      await expect(table.locator("td[data-column=startedAt] time").first()).toHaveAttribute("datetime", "2026-11-15T17:28:04.000Z");
    }
    if (viewport.width > 440) await expect(table.locator("td[data-column=duration]").first()).toHaveText("2 s");
    expect(api.reads.filter((read) => /^\/executions\/[0-9a-f]{8}-/.test(read))).toHaveLength(0);
    const listPath = testInfo.outputPath("list.png");
    await page.screenshot({ path: listPath, animations: "disabled" });
    await testInfo.attach("candidate-list", { path: listPath, contentType: "image/png" });
    const reference = await page.context().newPage();
    await reference.setViewportSize(viewport);
    await prototypePage(reference, "Execuções");
    const referencePath = testInfo.outputPath("reference.png");
    await reference.screenshot({ path: referencePath, animations: "disabled" });
    await testInfo.attach("reference-list", { path: referencePath, contentType: "image/png" });
    const geometry = {
      app: await executionListGeometry(page, 'table[aria-label="Histórico de execuções"]'),
      reference: await executionListGeometry(reference, ".mp-table"),
    };
    await writeFile(testInfo.outputPath("geometry.json"), JSON.stringify(geometry, null, 2));
    expect(geometry.app.complete).toBeGreaterThanOrEqual(geometry.reference.complete);
    if (viewport.width > 1000) {
      expect(geometry.app.complete).toBe(8);
      const names = table.locator("tbody .workspace-job-link");
      expect(await names.evaluateAll(buttons => buttons.every(button => button.getBoundingClientRect().height >= 44))).toBe(true);
    }
    if (viewport.width === 320) {
      expect(geometry.app.controls[".workspace-execution-order"].top).toBe(geometry.app.controls[".workspace-list-options"].top);
    }
    await reference.close();
    const opener = table.getByRole("button", { name: new RegExp(`^Abrir execução ${FIRST_EXECUTION_ID} de`) });
    await opener.click();
    const drawer = page.getByRole("dialog", { name: api.executions[0].context!.jobName!, exact: true });
    await expect(drawer.getByRole("heading", { name: "Contexto", exact: true })).toBeVisible();
    await expect(drawer.locator("dd").filter({ hasText: /^historical-cpu$/ })).toBeVisible();
    await expect(drawer.getByText("Tentativa 1 admitida", { exact: true })).toBeVisible();
    await expect(drawer.getByText("2 s", { exact: true })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const inspectorPath = testInfo.outputPath("inspector.png");
    await page.screenshot({ path: inspectorPath, animations: "disabled" });
    await testInfo.attach("candidate-inspector", { path: inspectorPath, contentType: "image/png" });
    await expect(drawer.getByRole("button", { name: "Fechar detalhes" })).toBeInViewport();
    await drawer.getByRole("button", { name: "Fechar detalhes" }).click();
    await expect(opener).toBeFocused();
  });
}

test("compact execution controls follow visual order by keyboard at 320px", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 740 });
  await contextApi(page);
  await page.goto("/mohs-ui/executions?window=all");
  const summary = page.locator(".workspace-execution-filters > summary");
  await page.getByRole("button", { name: "Executar job", exact: true }).focus();
  await page.keyboard.press("Tab");
  await expect(summary).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("combobox", { name: "Status da execução" })).toBeVisible();
  await page.keyboard.press("Space");
  const tabs = page.getByRole("group", { name: "Filtrar execuções por status" });
  const search = page.getByRole("textbox", { name: "Buscar execuções" });
  const order = page.getByRole("combobox", { name: "Ordenar execuções" });
  const options = page.getByRole("button", { name: "Opções da lista" });
  for (const control of [tabs.getByRole("button", { name: "Todas" }), tabs.getByRole("button", { name: /Falhas/ }),
    tabs.getByRole("button", { name: "Em execução" }), search, order]) {
    await page.keyboard.press("Tab");
    await expect(control).toBeFocused();
  }
  await page.keyboard.press("Enter");
  await expect(page.getByRole("option", { name: "Mais recentes" })).toBeFocused();
  await page.keyboard.press("ArrowDown");
  await expect(page.getByRole("option", { name: "Mais antigas" })).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(order).toHaveText("Mais antigas");
  await expect(order).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(options).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("button", { name: "Colunas" })).toBeFocused();
  await page.keyboard.press("Escape");
  await expect(options).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
});

test("all six states distinguish known milestones and previous retries", async ({ page }) => {
  const api = await contextApi(page);
  for (const state of EXECUTION_STATES) {
    const row = api.executions.find((item) => item.state === state)!;
    await page.goto(`/mohs-ui/executions?executionId=${row.executionId}&window=all`);
    const drawer = page.getByRole("dialog");
    await expect(drawer.getByRole("heading", { name: "Linha do tempo" })).toBeVisible();
    if (state === "ENQUEUED" || state === "RETRY_WAITING") {
      await expect(drawer.getByText("Sem início registrado", { exact: true }).first()).toBeVisible();
      await expect(drawer.getByText(/Tentativa \d+ admitida/)).toHaveCount(0);
    }
    if (state === "RETRY_WAITING") {
      await expect(drawer.getByText("Nova tentativa programada", { exact: true })).toBeVisible();
      await expect(drawer.getByText("2 · atual", { exact: true })).toBeVisible();
      await expect(drawer.getByRole("heading", { name: "Última tentativa concluída", exact: true })).toBeVisible();
      await expect(drawer.getByRole("heading", { name: "Erro registrado · tentativa 1" })).toBeVisible();
    }
    if (state === "RUNNING") await expect(drawer.getByText("Sem resultado registrado", { exact: true })).toBeVisible();
    if (state === "CANCELLED") await expect(drawer.getByText("Execução cancelada", { exact: true })).toBeVisible();
  }
});

test("legacy diagnostics cannot manufacture admission or runner from current job configuration", async ({ page }) => {
  const api = await contextApi(page);
  const row = api.executions[1];
  row.lastStartedAttempt = null;
  row.context!.attemptStartRecorded = false;
  row.context!.startedRunner = null;
  await page.goto(`/mohs-ui/executions?executionId=${row.executionId}`);
  const drawer = page.getByRole("dialog");
  await expect(drawer.getByText("Sem início registrado", { exact: true }).first()).toBeVisible();
  await expect(drawer.getByText("Indisponível", { exact: true })).toBeVisible();
  await expect(drawer.getByText("Tentativa 1 admitida", { exact: true })).toHaveCount(0);
  await expect(drawer.getByRole("heading", { name: "Erro registrado · tentativa 1" })).toBeVisible();
});

for (const lost of [false, true]) {
  test(`retry reconciles the same execution after ${lost ? "a lost response" : "a conflict"}`, async ({ page }) => {
    const api = await contextApi(page);
    const row = api.executions[1];
    let posts = 0;
    await page.route(`**/executions/${row.executionId}/retry`, async (route) => {
      posts++;
      row.state = "RETRY_WAITING";
      row.context!.activeAttemptNumber = 2;
      row.context!.attemptStartRecorded = false;
      row.context!.finishedAt = null;
      row.context!.nextAttemptAt = "2026-11-15T17:35:00Z";
      if (lost) await route.abort("connectionreset");
      else await route.fulfill({ status: 409, json: { detail: "A execução já mudou de estado." } });
    });
    await page.goto(`/mohs-ui/executions?executionId=${row.executionId}`);
    await page.getByRole("dialog").getByRole("button", { name: "Tentar novamente", exact: true }).click();
    await page.getByRole("alertdialog").getByRole("button", { name: "Solicitar nova tentativa" }).click();
    await expect(page.getByRole("alertdialog")).toBeHidden();
    await expect(page.getByRole("dialog").getByText("2 · atual", { exact: true })).toBeVisible();
    await expect(page.getByRole("dialog").getByRole("button", { name: "Tentar novamente", exact: true })).toHaveCount(0);
    await expect(page).toHaveURL(new RegExp(`executionId=${row.executionId}`));
    expect(posts).toBe(1);
  });
}

test("long errors wrap on mobile while close and retry remain reachable", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 740 });
  const api = await contextApi(page);
  const row = api.executions[1];
  row.lastAttempt!.error = "failure-without-spaces".repeat(2000);
  await page.goto(`/mohs-ui/executions?executionId=${row.executionId}`);
  const drawer = page.getByRole("dialog");
  await expect(drawer.locator("pre")).toHaveText(row.lastAttempt!.error);
  await drawer.locator("pre").scrollIntoViewIfNeeded();
  await expect(drawer.getByRole("button", { name: "Copiar erro da tentativa 1" })).toBeVisible();
  await expect(drawer.getByRole("button", { name: "Tentar novamente", exact: true })).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
});

test("execution v2 columns preserve hidden and implicit visible choices before restoring the new default", async ({ page }) => {
  await page.addInitScript(() => {
    localStorage.setItem("mohs:ui:v1:%2Fapi%2Fmohs%2Fv1:columns:executions:v2", JSON.stringify({ actor: false, state: false }));
  });
  await contextApi(page);
  await page.goto("/mohs-ui/executions?window=all");
  const table = page.getByRole("table", { name: "Histórico de execuções" });
  await expect(table.getByRole("columnheader", { name: "Status", exact: true })).toHaveCount(0);
  await expect(table.getByRole("columnheader", { name: "Solicitante", exact: true })).toHaveCount(0);
  await expect(table.getByRole("columnheader", { name: "Agendamento previsto", exact: true })).toBeVisible();
  await page.getByText("Opções da lista", { exact: true }).click();
  await page.getByRole("button", { name: "Colunas", exact: true }).click();
  await page.getByRole("menuitem", { name: "Restaurar colunas padrão" }).click();
  await expect(table.getByRole("columnheader", { name: "Status", exact: true })).toBeVisible();
  await expect(table.getByRole("columnheader", { name: "Agendamento previsto", exact: true })).toHaveCount(0);
  await page.reload();
  await expect(table.getByRole("columnheader", { name: "Status", exact: true })).toBeVisible();
  await expect(table.getByRole("columnheader", { name: "Agendamento previsto", exact: true })).toHaveCount(0);
});

test("an uncertain retry cannot be sent again while its state cannot be reconciled", async ({ page }) => {
  const api = await contextApi(page);
  const row = api.executions[1];
  let posts = 0;
  await page.route(`**/executions/${row.executionId}`, (route) => posts
    ? route.fulfill({ status: 503, json: { detail: "Estado temporariamente indisponível" } })
    : route.fulfill({ json: row }));
  await page.route(`**/executions/${row.executionId}/retry`, async (route) => {
    posts++;
    await route.abort("connectionreset");
  });
  await page.goto(`/mohs-ui/executions?executionId=${row.executionId}`);
  await page.getByRole("dialog").getByRole("button", { name: "Tentar novamente", exact: true }).click();
  const confirmation = page.getByRole("alertdialog");
  await confirmation.getByRole("button", { name: "Solicitar nova tentativa" }).click();
  await expect(confirmation.getByRole("alert")).toBeVisible();
  await expect(confirmation.getByRole("button", { name: "Solicitar nova tentativa" })).toBeDisabled();
  await confirmation.getByRole("button", { name: "Cancelar", exact: true }).click();
  await expect(page.getByRole("dialog").getByText("Estado temporariamente indisponível", { exact: true })).toBeVisible();
  expect(posts).toBe(1);
});
