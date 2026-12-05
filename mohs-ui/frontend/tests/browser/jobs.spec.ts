import { test, expect, type Locator, type Page } from "@playwright/test";
import { writeFile } from "node:fs/promises";
import { FIRST_EXECUTION_ID, FIXED_TIME, mockApi, prototypePage, ready, viewports } from "./fixtures";

test("saved searches stay in the current document and legacy searches are removed", async ({ page }) => {
  await mockApi(page);
  const scope = "mohs:ui:v1:%2Fapi%2Fmohs%2Fv1:";
  const jobsKey = scope + "saved-views:jobs";
  const executionsKey = scope + "saved-views:executions";
  const sidebarKey = scope + "sidebar-open";
  const otherMount = "mohs:ui:v1:%2Fother:saved-views:jobs";
  await page.goto("/mohs-ui/jobs");
  await page.evaluate(([jobs, executions, sidebar, other]) => {
    const legacyView = JSON.stringify([{ id: "old", name: "Busca anterior", filters: {} }]);
    localStorage.setItem(jobs, legacyView);
    localStorage.setItem(executions, legacyView);
    localStorage.setItem(sidebar, "true");
    localStorage.setItem(other, "other mount");
  }, [jobsKey, executionsKey, sidebarKey, otherMount]);
  await page.reload();
  const openViews = async (tab: Page) => {
    await tab.getByRole("button", { name: "Opções da lista" }).click();
    await tab.getByRole("button", { name: "Visualizações salvas" }).click();
  };
  await openViews(page);
  await expect(page.getByRole("button", { name: "Busca anterior" })).toHaveCount(0);
  await page.getByPlaceholder("Nome da visualização").fill("Busca atual");
  await page.getByRole("button", { name: "Salvar visualização" }).click();
  await expect(page.getByRole("button", { name: /^Busca atual/ })).toBeVisible();
  expect(await page.evaluate(keys => keys.map(key => localStorage.getItem(key)), [jobsKey, executionsKey, sidebarKey, otherMount]))
    .toEqual([null, null, "true", "other mount"]);
  const anotherTab = await page.context().newPage();
  await mockApi(anotherTab);
  await anotherTab.goto("/mohs-ui/jobs");
  await openViews(anotherTab);
  await expect(anotherTab.getByRole("button", { name: /^Busca atual/ })).toHaveCount(0);
  await anotherTab.close();
  await page.reload();
  await openViews(page);
  await expect(page.getByRole("button", { name: /^Busca atual/ })).toHaveCount(0);
});

async function listGeometry(table: Locator) {
  return table.evaluate((node) => {
    const rows = [...node.querySelectorAll("tbody tr")].map((row) => row.getBoundingClientRect());
    return {
      complete: rows.filter((row) => row.top >= 0 && row.bottom <= innerHeight).length,
      firstTop: rows[0].top,
      rows: rows.map(({ top, bottom }) => ({ top, bottom })),
    };
  });
}

for (const viewport of viewports) {
  test(`jobs retain a table and inline actions at ${viewport.width}px`, async ({ page }, testInfo) => {
    await page.setViewportSize(viewport);
    const api = await mockApi(page);
    await page.goto("/mohs-ui/jobs");
    await ready(page);
    const table = page.getByRole("table", { name: "Jobs", exact: true });
    await expect(table.getByRole("row")).toHaveCount(9);
    await expect(table.getByRole("columnheader")).toHaveText(viewport.width <= 1000 ? ["Job", "Estado", "Ações"] : ["Job", "Estado", "Agendamento", "Última execução", "Ações"]);
    await expect(table.getByRole("button", { name: "Executar Conciliar faturas", exact: true })).toBeVisible();
    expect(await table.locator("tbody td[data-column=actions]").first().evaluate((cell) => {
      const buttons = cell.querySelectorAll("button");
      return buttons[buttons.length - 1].getBoundingClientRect().right <= cell.getBoundingClientRect().right;
    })).toBe(true);
    expect(await table.evaluate((node) => node.getBoundingClientRect().width <= node.parentElement!.clientWidth)).toBe(true);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    expect(api.reads.filter((path) => path.startsWith("/jobs/") && path.includes("/executions"))).toHaveLength(0);
    const path = testInfo.outputPath("jobs.png");
    const reference = await page.context().newPage();
    await reference.setViewportSize(viewport);
    await prototypePage(reference, "Jobs");
    const geometry = { app: await listGeometry(table), reference: await listGeometry(reference.locator(".mp-table")) };
    await writeFile(testInfo.outputPath("geometry.json"), JSON.stringify(geometry, null, 2));
    if (viewport.width <= 390) {
      expect(geometry.app.complete).toBeGreaterThanOrEqual(geometry.reference.complete);
      const state = await page.getByRole("combobox", { name: "Estado do job" }).boundingBox();
      const options = await page.getByRole("button", { name: "Opções da lista" }).boundingBox();
      expect(state!.y).toBe(options!.y);
    }
    if (viewport.width === 320) {
      await page.screenshot({ path: testInfo.outputPath("viewport.png") });
      await reference.screenshot({ path: testInfo.outputPath("reference.png") });
    }
    await reference.close();
    await page.screenshot({ path, fullPage: true, animations: "disabled" });
    await testInfo.attach("jobs", { path, contentType: "image/png" });
    await table.getByRole("button", { name: "Abrir detalhes de Conciliar faturas" }).click();
    const drawer = page.getByRole("dialog", { name: "Conciliar faturas" });
    await expect(drawer.getByRole("region", { name: "Execuções recentes" }).getByRole("link", { name: /^Abrir execução/ }).first()).toBeVisible();
    const inspectorPath = testInfo.outputPath("job-inspector.png");
    await page.screenshot({ path: inspectorPath, animations: "disabled" });
    await testInfo.attach("job-inspector", { path: inspectorPath, contentType: "image/png" });
    await drawer.getByRole("button", { name: "Executar job", exact: true }).click();
    const dialog = page.getByRole("dialog", { name: "Executar um job", exact: true });
    await expect(dialog.getByLabel("Job", { exact: true })).toHaveValue("invoice-reconciliation");
    const runPath = testInfo.outputPath("run-job.png");
    await page.screenshot({ path: runPath, animations: "disabled" });
    await testInfo.attach("run-job", { path: runPath, contentType: "image/png" });
    await dialog.getByRole("button", { name: "Cancelar", exact: true }).click();
    await expect(drawer.getByRole("button", { name: "Executar job", exact: true })).toBeFocused();
    expect(api.commands).toHaveLength(0);
  });
}

test("long mobile job names and keys remain readable and row actions work by keyboard", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 740 });
  const api = await mockApi(page);
  const job = api.jobs[0];
  job.name = "Conciliação internacional de pagamentos recorrentes";
  job.jobKey = "conciliacaointernacionaldepagamentosrecorrentes";
  await page.goto("/mohs-ui/jobs");
  const search = page.getByRole("textbox", { name: "Buscar jobs" });
  const state = page.getByRole("combobox", { name: "Estado do job" });
  const options = page.getByRole("button", { name: "Opções da lista" });
  await search.focus();
  await page.keyboard.press("Tab");
  await expect(state).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(options).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog", { name: "Opções da lista" })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(options).toBeFocused();
  await search.fill(job.jobKey);
  const row = page.getByRole("table", { name: "Jobs" }).locator("tbody tr");
  await expect(row).toHaveCount(1);
  const details = row.getByRole("button", { name: `Abrir detalhes de ${job.name}` });
  await expect(details).toHaveAccessibleDescription(job.jobKey);
  for (const text of [job.name, job.jobKey]) {
    const fits = await row.getByText(text, { exact: true }).evaluate((element) => {
      const cell = element.closest("td")!.getBoundingClientRect();
      const box = element.getBoundingClientRect();
      const range = document.createRange();
      range.selectNodeContents(element);
      return [...range.getClientRects()].every((line) => line.left >= cell.left && line.right <= cell.right
        && line.top >= box.top - 1 && line.bottom <= box.bottom + 1);
    });
    expect(fits).toBe(true);
  }
  await details.focus();
  await page.keyboard.press("Tab");
  const run = row.getByRole("button", { name: `Executar ${job.name}` });
  await expect(run).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("dialog").getByLabel("Job", { exact: true })).toHaveValue(job.jobKey);
  await page.keyboard.press("Escape");
  await expect(run).toBeFocused();
  await page.keyboard.press("Tab");
  const pause = row.getByRole("button", { name: `Pausar agendamento de ${job.name}` });
  await expect(pause).toBeFocused();
  await page.keyboard.press("Enter");
  await expect(page.getByRole("alertdialog")).toContainText(job.name);
  await page.keyboard.press("Escape");
  await expect(pause).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
  expect(api.commands).toHaveLength(0);
});

for (const width of [1440, 390]) {
  test(`global execution works from every existing page and cancellation restores focus at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    const api = await mockApi(page);
    for (const route of ["", "/jobs", "/executions", "/capacity", "/runners", "/rate-limits"]) {
      await page.goto(`/mohs-ui${route}`);
      const trigger = page.getByRole("button", { name: "Executar job", exact: true });
      await trigger.click();
      const dialog = page.getByRole("dialog", { name: "Executar um job" });
      await expect(dialog.getByLabel("Job", { exact: true })).toHaveValue(api.jobs[0].jobKey);
      await dialog.getByLabel("Job", { exact: true }).selectOption(api.jobs.find((job) => job.paused)!.jobKey);
      await expect(dialog).toContainText("A execução manual continua disponível.");
      await page.keyboard.press("Escape");
      await expect(dialog).toBeHidden();
      await expect(trigger).toBeFocused();
    }
    expect(api.commands).toHaveLength(0);
  });
}

test("accent-insensitive list and global search agree and preserve filtered history context", async ({ page }) => {
  const api = await mockApi(page, "/tenant/services/scheduler");
  await page.goto("/tenant/ops/jobs");
  await page.getByRole("textbox", { name: "Buscar jobs", exact: true }).fill("CATALOGO");
  const table = page.getByRole("table", { name: "Jobs", exact: true });
  await expect(table.getByRole("row")).toHaveCount(2);
  await expect(table).toContainText("Sincronizar catálogo");
  await table.getByRole("button", { name: "Abrir detalhes de Sincronizar catálogo" }).click();
  const previousUrl = page.url();
  const drawer = page.getByRole("dialog", { name: "Sincronizar catálogo" });
  await drawer.getByRole("link", { name: /^Abrir execução/ }).first().click();
  await expect(page).toHaveURL(/\/executions\?.*jobKey=catalog-sync/);
  await page.goBack();
  await expect(page).toHaveURL(previousUrl);
  await expect(drawer).toBeVisible();
  await drawer.getByRole("button", { name: "Fechar", exact: true }).click();
  await page.getByRole("button", { name: "Buscar páginas e jobs" }).click();
  const palette = page.getByRole("dialog", { name: "Buscar páginas e jobs" });
  await palette.getByRole("combobox").fill("CATALOGO");
  await expect(palette.getByRole("option", { name: /Sincronizar catálogo/ })).toBeVisible();
  await palette.getByRole("option", { name: /Ver todos os 1 jobs/ }).click();
  await expect(table.getByRole("row")).toHaveCount(2);
  expect(api.reads.some((path) => path === "/jobs/catalog-sync/executions?size=5")).toBe(true);
});

test("row actions keep the target, wait for the response, and allow running a paused job", async ({ page }) => {
  const api = await mockApi(page);
  let release!: () => void;
  const wait = new Promise<void>((resolve) => { release = resolve; });
  let attempts = 0;
  await page.route("**/jobs/invoice-reconciliation/pause", async (route) => {
    attempts++;
    await wait;
    api.jobs[0].paused = true;
    await route.fulfill({ json: api.jobs[0] });
  });
  await page.goto("/mohs-ui/jobs");
  const row = page.getByRole("row", { includeHidden: true }).filter({ hasText: "invoice-reconciliation" });
  await row.getByRole("button", { name: "Pausar agendamento de Conciliar faturas" }).click();
  const confirmation = page.getByRole("alertdialog");
  await confirmation.getByRole("button", { name: "Pausar agendamento", exact: true }).dblclick();
  await expect(confirmation.getByRole("button", { name: "Pausar agendamento", exact: true })).toBeDisabled();
  await expect(row.locator("[data-slot=badge]")).toHaveText("Ativo");
  await expect(row.getByRole("button", { name: "Pausar agendamento de Conciliar faturas", includeHidden: true })).toHaveAttribute("aria-busy", "true");
  await page.keyboard.press("Escape");
  await expect(confirmation).toBeVisible();
  release();
  await expect(confirmation).toBeHidden();
  await expect(row.locator("[data-slot=badge]")).toHaveText("Pausado");
  expect(attempts).toBe(1);
  await row.getByRole("button", { name: "Executar Conciliar faturas" }).click();
  const dialog = page.getByRole("dialog", { name: "Executar um job" });
  await expect(dialog).toContainText("O agendamento está pausado.");
  await dialog.getByRole("button", { name: "Executar agora" }).click();
  await expect(page).toHaveURL(new RegExp(`executionId=${FIRST_EXECUTION_ID}`));
  expect(api.commands).toHaveLength(1);
  expect(api.commands[0].path).toBe("/jobs/invoice-reconciliation/schedule");
});

test("manual submission validates JSON, locks its intent, and retries an uncertain response with the same key", async ({ page }) => {
  await mockApi(page, "/tenant/services/scheduler");
  const submissions: { key?: string; csrf?: string; body: unknown; path: string }[] = [];
  await page.route("**/jobs/catalog-sync/schedule", async (route) => {
    const request = route.request();
    submissions.push({ key: request.headers()["idempotency-key"], csrf: request.headers()["x-csrf-test"], body: request.postDataJSON(), path: new URL(request.url()).pathname });
    if (submissions.length === 1) return route.abort("failed");
    return route.fulfill({ status: 202, json: { executionId: FIRST_EXECUTION_ID, jobKey: "catalog-sync", scheduledAt: FIXED_TIME, actor: "operator" } });
  });
  await page.goto("/tenant/ops/runners");
  await page.getByRole("button", { name: "Executar job", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Executar um job" });
  await dialog.getByLabel("Job", { exact: true }).selectOption("catalog-sync");
  await dialog.getByText("Payload avançado", { exact: true }).click();
  await dialog.getByLabel("Payload · objeto JSON", { exact: true }).fill("[]");
  await dialog.getByRole("button", { name: "Executar agora" }).click();
  await expect(dialog.getByRole("alert")).toBeVisible();
  expect(submissions).toHaveLength(0);
  await dialog.getByLabel("Payload · objeto JSON", { exact: true }).fill('{"channel":"web"}');
  await dialog.getByRole("button", { name: "Executar agora" }).click();
  await expect(dialog.getByRole("alert")).toContainText("Não foi possível confirmar a aceitação.");
  await expect(dialog.getByLabel("Job", { exact: true })).toBeDisabled();
  await expect(dialog.getByLabel("Payload · objeto JSON", { exact: true })).toBeDisabled();
  await dialog.getByRole("button", { name: "Reenviar solicitação" }).click();
  await expect(page).toHaveURL(new RegExp(`/tenant/ops/executions\\?executionId=${FIRST_EXECUTION_ID}`));
  expect(submissions).toHaveLength(2);
  expect(submissions[0]).toEqual(submissions[1]);
  expect(submissions[0].key).toBeTruthy();
  expect(submissions[0].csrf).toBe("browser-fixture");
  expect(submissions[0].body).toEqual({ payload: { channel: "web" } });
  expect(submissions[0].path).toBe("/tenant/services/scheduler/jobs/catalog-sync/schedule");
});

test("legacy columns migrate without losing choices and can restore the new defaults", async ({ page }) => {
  await mockApi(page);
  await page.addInitScript(() => {
    const key = "mohs:ui:v1:%2Fapi%2Fmohs%2Fv1:columns:jobs";
    localStorage.setItem(key, JSON.stringify({ schedule: false, runner: false }));
  });
  await page.goto("/mohs-ui/jobs");
  const table = page.getByRole("table", { name: "Jobs", exact: true });
  await expect(table.getByRole("columnheader")).toHaveText(["Job", "Estado", "Última execução", "Próximo disparo", "Limite de throughput", "Ações"]);
  await page.getByText("Opções da lista", { exact: true }).click();
  await page.getByRole("button", { name: "Colunas", exact: true }).click();
  await page.getByRole("menuitem", { name: "Restaurar colunas padrão" }).click();
  await expect(table.getByRole("columnheader")).toHaveText(["Job", "Estado", "Agendamento", "Última execução", "Ações"]);
  await page.reload();
  await expect(table.getByRole("columnheader")).toHaveText(["Job", "Estado", "Agendamento", "Última execução", "Ações"]);
});

test("empty jobs and filtered emptiness remain recoverable without submitting a command", async ({ page }) => {
  const api = await mockApi(page);
  await page.goto("/mohs-ui/jobs?search=missing-job");
  await expect(page.getByText("Nenhum job encontrado", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Limpar filtros" }).click();
  await expect(page.getByRole("table", { name: "Jobs", exact: true }).getByRole("row")).toHaveCount(9);
  api.jobs.splice(0);
  await page.reload();
  await expect(page.getByText("Nenhum job registrado", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Executar job", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Executar um job" });
  await expect(dialog).toContainText("Nenhum job registrado para executar.");
  await expect(dialog.getByRole("button", { name: "Executar agora" })).toBeDisabled();
  await dialog.getByRole("button", { name: "Cancelar" }).click();
  expect(api.commands).toHaveLength(0);
});

test("server validation allows a new corrected intent and a pending submission cannot be duplicated or dismissed", async ({ page }) => {
  await mockApi(page);
  let release!: () => void;
  const held = new Promise<void>((resolve) => { release = resolve; });
  const requests: { key?: string; body: unknown }[] = [];
  await page.route("**/jobs/invoice-reconciliation/schedule", async (route) => {
    requests.push({ key: route.request().headers()["idempotency-key"], body: route.request().postDataJSON() });
    if (requests.length === 1) return route.fulfill({ status: 422, json: { detail: "O campo accountId é obrigatório." } });
    await held;
    return route.fulfill({ status: 202, json: { executionId: FIRST_EXECUTION_ID, jobKey: "invoice-reconciliation", scheduledAt: FIXED_TIME, actor: "operator" } });
  });
  await page.goto("/mohs-ui/jobs");
  await page.getByRole("button", { name: "Executar job", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Executar um job" });
  await dialog.getByRole("button", { name: "Executar agora" }).click();
  await expect(dialog.getByRole("alert")).toContainText("O campo accountId é obrigatório.");
  await dialog.getByRole("button", { name: "Editar solicitação" }).click();
  await expect(dialog.getByLabel("Job", { exact: true })).toBeEnabled();
  await dialog.getByLabel("Payload · objeto JSON", { exact: true }).fill('{"accountId":42}');
  await dialog.getByRole("button", { name: "Executar agora" }).dblclick();
  try {
    await expect(dialog.getByRole("button", { name: "Reenviar solicitação" })).toBeDisabled();
    await expect(dialog.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    await page.keyboard.press("Escape");
    await expect(dialog).toBeVisible();
    expect(requests).toHaveLength(2);
    expect(requests[0].key).not.toBe(requests[1].key);
    expect(requests[1].body).toEqual({ payload: { accountId: 42 } });
  } finally { release(); }
  await expect(page).toHaveURL(new RegExp(`executionId=${FIRST_EXECUTION_ID}`));
});

test("opening the modal during a list refresh preserves the initial selection and its draft", async ({ page }) => {
  const api = await mockApi(page);
  await page.goto("/mohs-ui/jobs");
  await expect(page.getByRole("table", { name: "Jobs", exact: true }).getByRole("row")).toHaveCount(9);
  let release!: () => void;
  const held = new Promise<void>((resolve) => { release = resolve; });
  await page.route("**/api/mohs/v1/jobs", async (route) => { await held; return route.fulfill({ json: [...api.jobs].reverse() }); });
  await page.clock.setFixedTime(new Date(Date.parse(FIXED_TIME) + 20_000));
  await page.getByRole("button", { name: "Executar job", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Executar um job" });
  await expect(dialog.getByLabel("Job", { exact: true })).toHaveValue("invoice-reconciliation");
  await dialog.getByText("Payload avançado", { exact: true }).click();
  await dialog.getByLabel("Payload · objeto JSON", { exact: true }).fill('{"keep":"draft"}');
  release();
  await expect(dialog.getByLabel("Job", { exact: true }).locator("option").first()).toHaveAttribute("value", api.jobs.at(-1)!.jobKey);
  await expect(dialog.getByLabel("Job", { exact: true })).toHaveValue("invoice-reconciliation");
  await expect(dialog.getByLabel("Payload · objeto JSON", { exact: true })).toHaveValue('{"keep":"draft"}');
  await dialog.getByRole("button", { name: "Cancelar" }).click();
  expect(api.commands).toHaveLength(0);
});

test("failed job reads are actionable and can be retried from the global dialog", async ({ page }) => {
  const api = await mockApi(page);
  let fail = true;
  await page.route("**/api/mohs/v1/jobs", (route) => fail
    ? route.fulfill({ status: 403, json: { detail: "Leitura indisponível nesta sessão." } }) : route.fallback());
  await page.goto("/mohs-ui/jobs");
  await page.getByRole("button", { name: "Executar job", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Executar um job" });
  await expect(dialog.getByRole("alert")).toContainText("Leitura indisponível nesta sessão.");
  await expect(dialog.getByRole("button", { name: "Executar agora" })).toBeDisabled();
  fail = false;
  await dialog.getByRole("button", { name: "Tentar novamente" }).click();
  await expect(dialog.getByLabel("Job", { exact: true })).toHaveValue("invoice-reconciliation");
  await expect(dialog.getByRole("button", { name: "Executar agora" })).toBeEnabled();
  await dialog.getByRole("button", { name: "Cancelar" }).click();
  expect(api.commands).toHaveLength(0);
});


test("business metadata is searchable and shown in the inspector with legacy fallbacks", async ({ page }) => {
  const api = await mockApi(page);
  api.jobs[0].description = "Conciliação única de pagamentos externos.";
  api.jobs[0].owner = "Operações especiais";
  delete api.jobs[1].description;
  delete api.jobs[1].owner;
  await page.goto("/mohs-ui/jobs");
  const search = page.getByRole("textbox", { name: "Buscar jobs", exact: true });
  const table = page.getByRole("table", { name: "Jobs", exact: true });
  for (const term of ["operacoes especiais", "CONCILIACAO UNICA"]) {
    await search.fill(term);
    await expect(table.getByRole("row")).toHaveCount(2);
    await expect(table).toContainText(api.jobs[0].name);
  }
  await table.getByRole("button", { name: "Abrir detalhes de Conciliar faturas" }).click();
  const drawer = page.getByRole("dialog", { name: "Conciliar faturas", exact: true });
  await expect(drawer).toContainText(api.jobs[0].description!);
  await expect(drawer).toContainText(api.jobs[0].owner!);
  await drawer.getByRole("button", { name: "Fechar", exact: true }).click();
  await page.getByRole("button", { name: "Buscar páginas e jobs" }).click();
  const palette = page.getByRole("dialog", { name: "Buscar páginas e jobs" });
  await palette.getByRole("combobox").fill("operacoes especiais");
  await expect(palette.getByRole("option", { name: /Conciliar faturas/ })).toBeVisible();
  await page.keyboard.press("Escape");
  await search.fill(api.jobs[1].jobKey);
  await table.getByRole("button", { name: `Abrir detalhes de ${api.jobs[1].name}` }).click();
  const legacy = page.getByRole("dialog", { name: api.jobs[1].name, exact: true });
  await expect(legacy).toContainText("Descrição não informada.");
  await expect(legacy).toContainText("Não informado");
  expect(api.commands).toHaveLength(0);
});


test("long metadata stays readable without overflowing the mobile inspector", async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 740 });
  const api = await mockApi(page);
  api.jobs[0].description = "á".repeat(2000);
  api.jobs[0].owner = "ó".repeat(255);
  await page.goto("/mohs-ui/jobs?jobKey=invoice-reconciliation");
  const drawer = page.getByRole("dialog", { name: "Conciliar faturas", exact: true });
  const description = drawer.getByRole("region", { name: "Descrição do job", exact: true });
  await expect(description).toHaveText(api.jobs[0].description);
  await description.focus();
  await page.keyboard.press("End");
  await expect.poll(() => description.evaluate((node) => node.scrollTop)).toBeGreaterThan(0);
  await expect(drawer.getByRole("button", { name: "Executar job", exact: true })).toBeInViewport();
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  expect(api.commands).toHaveLength(0);
});


for (const width of [1440, 320]) {
  test(`latest execution uses recorded attempt start and handles unknown history at ${width}px`, async ({ page }, testInfo) => {
    await page.setViewportSize({ width, height: 900 });
    const api = await mockApi(page);
    const job = api.jobs[0];
    const recorded = "2026-11-15T17:31:30Z";
    // A retry of an older execution ID can be later than all IDs in the recent-history page.
    job.lastExecution = { executionId: FIRST_EXECUTION_ID, attemptNumber: 4, startedAt: recorded };
    api.jobs[1].lastExecution = null;
    await page.goto("/mohs-ui/jobs");
    const table = page.getByRole("table", { name: "Jobs", exact: true });
    await expect(table.getByRole("row")).toHaveCount(9);
    if (width > 1000) {
      await expect(table.locator("td[data-column=lastExecution] time").first()).toHaveAttribute("datetime", new Date(recorded).toISOString());
      await expect(table.locator("td[data-column=lastExecution]").nth(1)).toHaveText("Sem início registrado");
    }
    expect(api.reads.some((path) => path.includes("/executions"))).toBe(false);
    await table.getByRole("button", { name: `Abrir detalhes de ${job.name}` }).click();
    const drawer = page.getByRole("dialog", { name: job.name, exact: true });
    await expect(drawer.getByText("Tentativa 4", { exact: true })).toBeVisible();
    await expect(drawer.locator(`time[datetime="${new Date(recorded).toISOString()}"]`)).toBeVisible();
    const path = testInfo.outputPath("latest-attempt.png");
    await page.screenshot({ path, animations: "disabled" });
    await testInfo.attach("latest-attempt", { path, contentType: "image/png" });
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    await page.keyboard.press("Escape");
    await table.getByRole("button", { name: `Abrir detalhes de ${api.jobs[1].name}` }).click();
    await expect(page.getByRole("dialog", { name: api.jobs[1].name, exact: true }).getByText("Sem início registrado", { exact: true })).toBeVisible();
  });
}


test("execution details distinguish the current claim, latest admitted retry and completed attempt", async ({ page }) => {
  await mockApi(page);
  const claimed = "2026-11-15T17:30:00Z";
  const started = "2026-11-15T17:31:30Z";
  await page.route(`**/executions/${FIRST_EXECUTION_ID}`, (route) => route.fulfill({ json: {
    executionId: FIRST_EXECUTION_ID, jobKey: "invoice-reconciliation", state: "RUNNING",
    scheduledAt: "2026-11-15T17:28:00Z", firedAt: claimed, actor: "operator",
    lastStartedAttempt: { number: 4, startedAt: started },
    lastAttempt: { number: 3, startedAt: "2026-11-15T17:28:04Z", finishedAt: "2026-11-15T17:28:34Z", outcome: "FAILED", error: "Previous attempt" },
  } }));
  await page.goto(`/mohs-ui/executions?executionId=${FIRST_EXECUTION_ID}`);
  const drawer = page.getByRole("dialog");
  await expect(drawer.getByText("Adquirida pelo worker", { exact: true })).toBeVisible();
  const previousStart = drawer.locator("section").filter({ has: page.getByRole("heading", { name: "Último início registrado", exact: true }) });
  await expect(previousStart).toContainText("Tentativa 4");
  await expect(previousStart.locator(`time[datetime="${new Date(started).toISOString()}"]`)).toBeVisible();
  await expect(drawer.locator(`time[datetime="${new Date(claimed).toISOString()}"]`)).toBeVisible();
  await expect(drawer.getByRole("heading", { name: "Erro registrado · tentativa 3" })).toBeVisible();
  await expect(drawer.getByText("Contexto da tentativa indisponível", { exact: true })).toBeVisible();
  await expect(drawer.getByText("Previous attempt", { exact: true })).toBeVisible();
});
