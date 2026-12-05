import { test, expect, type Page, type TestInfo } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import { FIRST_EXECUTION_ID, FIXED_TIME, mockApi, ready } from "./fixtures";

const screens = [
  { path: "", title: "Visão geral" },
  { path: "jobs", title: "Jobs" },
  { path: "executions", title: "Execuções" },
  { path: "capacity", title: "Capacidade" },
  { path: "runners", title: "Runners" },
  { path: "rate-limits", title: "Limites de throughput" },
] as const;

async function readableStatuses(page: Page) {
  const clipped = await page.locator("td .status-badge:visible").evaluateAll((badges) => badges.flatMap((badge) => {
    const bounds = badge.getBoundingClientRect(), cell = badge.closest("td")!.getBoundingClientRect();
    const walker = document.createTreeWalker(badge, NodeFilter.SHOW_TEXT);
    const content = [...badge.querySelectorAll("svg")].map((icon) => icon.getBoundingClientRect());
    while (walker.nextNode()) {
      if (!walker.currentNode.textContent?.trim()) continue;
      const range = document.createRange();
      range.selectNodeContents(walker.currentNode);
      content.push(...range.getClientRects());
    }
    const cut = bounds.left < cell.left - .5 || bounds.right > cell.right + .5 || content.some((rect) =>
      rect.left < bounds.left - .5 || rect.right > bounds.right + .5 || rect.top < bounds.top - .5 || rect.bottom > bounds.bottom + .5);
    return cut ? [badge.textContent] : [];
  }));
  expect(clipped, "Status labels and icons must remain fully visible inside their cells").toEqual([]);
}

async function accessible(page: Page, info: TestInfo, name: string) {
  const overflow = await page.locator('[role="dialog"]:visible, [role="alertdialog"]:visible').evaluateAll((dialogs) => dialogs
    .filter((dialog) => dialog.scrollWidth > dialog.clientWidth)
    .map((dialog) => ({ label: dialog.getAttribute("aria-label"), width: dialog.clientWidth, scrollWidth: dialog.scrollWidth })));
  expect(overflow).toEqual([]);
  const results = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  await info.attach(`${name}-accessibility`, { body: JSON.stringify(results, null, 2), contentType: "application/json" });
  await info.attach(`${name}-screen`, { body: await page.screenshot({ fullPage: true }), contentType: "image/png" });
  expect(results.violations.map(({ id, impact, nodes }) => ({ id, impact, nodes: nodes.map(({ target, failureSummary }) => ({ target, failureSummary })) }))).toEqual([]);
}

for (const width of [1440, 768, 320]) for (const screen of screens) {
  test(`${screen.title}: readable and accessible at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: width === 320 ? 740 : 900 });
    const errors: string[] = [];
    page.on("pageerror", (error) => errors.push(error.message));
    await mockApi(page);
    await page.goto(`/mohs-ui/${screen.path}`);
    await ready(page);
    await expect(page.getByText(/^Carregando/).first()).toBeHidden();
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(screen.title);
    await expect(page).toHaveTitle(`${screen.title} · Mohs`);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
    const clippedActions = await page.locator("td button:visible").evaluateAll((buttons) => buttons.filter((button) => {
      const control = button.getBoundingClientRect(), cell = button.closest("td")!.getBoundingClientRect();
      return control.left < cell.left - .5 || control.right > cell.right + .5;
    }).map((button) => button.getAttribute("aria-label")));
    expect(clippedActions).toEqual([]);
    await readableStatuses(page);
    if (width <= 760) {
      const smallButtons = await page.locator("#workspace button:visible, .workspace-topbar button:visible").evaluateAll((buttons) => buttons
        .filter((button) => button.getBoundingClientRect().height < 43.5)
        .map((button) => ({ text: button.textContent, label: button.getAttribute("aria-label"), height: button.getBoundingClientRect().height })));
      expect(smallButtons).toEqual([]);
    }
    await accessible(page, info, "screen");
    const screenshot = info.outputPath("screen.png");
    await page.screenshot({ path: screenshot, fullPage: true });
    await info.attach("screen", { path: screenshot, contentType: "image/png" });
    expect(errors).toEqual([]);
  });
}

for (const width of [761, 1000, 1001, 1024]) for (const path of ["jobs", "executions"]) {
  test(`${path}: status labels remain readable at breakpoint ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    await mockApi(page);
    await page.goto(`/mohs-ui/${path}`);
    await ready(page);
    await expect(page.locator("td .status-badge").first()).toBeVisible();
    await readableStatuses(page);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
  });
}

for (const width of [1440, 320]) {
  test(`list options dismiss and restore focus at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 900 });
    await mockApi(page);
    await page.goto("/mohs-ui/jobs");
    const trigger = page.getByRole("button", { name: "Opções da lista", exact: true });
    await trigger.click();
    const panel = page.getByRole("dialog", { name: "Opções da lista", exact: true });
    await expect(panel.getByRole("button", { name: "Colunas", exact: true })).toBeFocused();
    await accessible(page, info, "list-options");
    await page.keyboard.press("Escape");
    await expect(panel).toBeHidden();
    await expect(trigger).toBeFocused();
    await trigger.click();
    await page.getByRole("heading", { level: 1 }).click();
    await expect(panel).toBeHidden();
  });

  test(`run form focuses invalid payload and keeps context at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 740 });
    const api = await mockApi(page);
    await page.goto("/mohs-ui/jobs");
    const trigger = page.getByRole("button", { name: "Executar job", exact: true });
    await trigger.click();
    const dialog = page.getByRole("dialog", { name: "Executar um job" });
    await dialog.getByText("Payload avançado", { exact: true }).click();
    const payload = dialog.getByRole("textbox", { name: "Payload · objeto JSON" });
    await payload.fill("not-json");
    await dialog.getByRole("button", { name: "Executar agora" }).click();
    await expect(payload).toBeFocused();
    await expect(payload).toHaveAttribute("aria-invalid", "true");
    await accessible(page, info, "invalid-run-form");
    await dialog.getByRole("button", { name: "Cancelar" }).click();
    await expect(trigger).toBeFocused();
    expect(api.commands).toHaveLength(0);
  });

  test(`calendar is localized and keyboard accessible at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 900 });
    await mockApi(page);
    await page.goto("/mohs-ui/executions");
    await page.getByText("Filtros avançados", { exact: false }).click();
    const trigger = page.getByRole("button", { name: "Selecionar período" });
    await trigger.click();
    await expect(page.locator("[data-slot=calendar]")).toContainText("novembro");
    await expect(page.getByRole("button", { name: /próximo mês/i })).toBeVisible();
    await accessible(page, info, "calendar");
    await page.keyboard.press("Escape");
    await expect(trigger).toBeFocused();
  });

  test(`inspectors and confirmation remain accessible at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 740 });
    await mockApi(page);
    await page.goto("/mohs-ui/jobs?jobKey=invoice-reconciliation");
    const inspector = page.getByRole("dialog", { name: "Conciliar faturas" });
    await expect(inspector).toBeVisible();
    await accessible(page, info, "job-inspector");
    await inspector.getByRole("button", { name: "Pausar agendamento" }).click();
    await expect(page.getByRole("alertdialog")).toBeVisible();
    await accessible(page, info, "confirmation");
    await page.getByRole("alertdialog").getByRole("button", { name: "Cancelar", exact: true }).click();
    await inspector.getByRole("button", { name: "Fechar", exact: true }).click();
    await page.goto(`/mohs-ui/executions?executionId=${FIRST_EXECUTION_ID}`);
    await expect(page.getByRole("dialog")).toBeVisible();
    await accessible(page, info, "execution-inspector");
  });

  test(`live chart supports series selection and keyboard inspection at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: 900 });
    await mockApi(page);
    const snapshots = ["2026-11-15T17:32:18Z", "2026-11-15T17:32:20Z"].map((asOf, index) => `event: overview\ndata: ${JSON.stringify({ asOf, data: {
      executionCountsByStatus: { ENQUEUED: 2 + index, RUNNING: 1, RETRY_WAITING: 1 },
      throughput: { window: "PT1M", succeeded: 8, failed: 1, ratePerSecond: 0.15 },
      recent: { window: "PT10S", succeeded: 1 + index, failed: 0, ratePerSecond: 0.1 + index / 10 },
    } })}\n\n`).join("");
    await page.route("**/api/mohs/v1/overview/stream**", (route) => route.fulfill({ contentType: "text/event-stream", body: snapshots }));
    await page.goto("/mohs-ui/");
    await page.getByText("Diagnóstico operacional", { exact:true }).press("Enter");
    const legend = page.getByRole("group", { name: "Séries do gráfico" });
    await expect(legend).toBeVisible();
    await accessible(page, info, "live-chart");
    const plot = page.getByRole("application", { name: "Atividade de execuções nos últimos cinco minutos" });
    await plot.focus();
    await expect(plot).toBeFocused();
    expect(await plot.evaluate((element) => getComputedStyle(element).outlineStyle)).toBe("solid");
    for (const button of await legend.getByRole("button").all()) await button.click();
    await expect(page.getByText("Todas as séries estão ocultas. Selecione uma série acima para exibi-la.")).toBeVisible();
    await legend.getByRole("button", { name: "Execuções/s", exact: true }).click();
    await expect(legend.getByRole("button", { name: "Execuções/s", exact: true })).toHaveAttribute("aria-pressed", "true");
  });
}

for (const width of [320, 390, 1280, 1440]) {
  test(`live updates preserve the diagnostic layout at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 900 });
    const { jobs } = await mockApi(page);
    const scheduled = jobs.filter(job => job.nextFireAt !== null && !job.paused);
    for (const job of scheduled) job.nextFireAt = FIXED_TIME;
    await page.addInitScript(() => {
      class DiagnosticStream extends EventTarget {
        constructor() {
          super();
          document.addEventListener("test-overview-frame", this.forward);
        }
        forward = (event: Event) => this.dispatchEvent(new MessageEvent("overview", { data: (event as CustomEvent).detail }));
        close() { document.removeEventListener("test-overview-frame", this.forward); }
      }
      Object.defineProperty(window, "EventSource", { value: DiagnosticStream });
    });
    const frame = (seconds: number, busy: boolean) => page.evaluate(({ seconds, busy, start }) => {
      const data = { executionCountsByStatus: { ENQUEUED: busy ? 3000 : 0, RUNNING: busy ? 35 : 0, RETRY_WAITING: busy ? 20 : 0 },
        throughput: { window: "PT1M", succeeded: 8, failed: 1, ratePerSecond: 0.15 },
        recent: { window: "PT10S", succeeded: 1, failed: 0, ratePerSecond: 0.1 } };
      document.dispatchEvent(new CustomEvent("test-overview-frame", { detail: JSON.stringify({ asOf: new Date(Date.parse(start) + seconds * 1000), data }) }));
    }, { seconds, busy, start: FIXED_TIME });
    await page.goto("/mohs-ui/");
    await page.getByText("Diagnóstico operacional", { exact: true }).click();
    const waiting = page.getByText("Aguardando leituras em tempo real");
    await expect(waiting).toBeVisible();
    const section = page.locator("details[open]").filter({ has: page.getByRole("heading", { name: "Atividade", exact: true }) });
    const plot = section.getByRole("application");
    const gauge = section.getByRole("button", { name: "Em execução · cluster", exact: true });
    const rate = section.getByRole("button", { name: "Execuções/s", exact: true });
    const cardGrid = section.getByRole("heading", { name: "Próximos disparos" }).locator('xpath=ancestor::*[@data-slot="card"]/parent::*');
    const geometry = async () => {
      const bounds = (await section.boundingBox())!, svg = (await plot.boundingBox())!, cards = (await cardGrid.boundingBox())!;
      expect(cards.width).toBeCloseTo(bounds.width, 0);
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
      return [svg.x - bounds.x, svg.y - bounds.y, svg.width, svg.height, cards.y - bounds.y, cards.width];
    };
    await frame(0, false); await frame(2, false);
    await expect(plot).toBeVisible();
    await expect(gauge).toBeDisabled();
    await ready(page);
    const idle = await geometry();
    await rate.focus();
    await frame(4, true);
    await expect(gauge).toBeEnabled();
    await expect(rate).toBeFocused();
    expect(await geometry()).toEqual(idle);
    await frame(310, false);
    await expect(waiting).toBeVisible();
    await frame(312, false);
    await expect(gauge).toBeDisabled();
    await expect(plot).toBeVisible();
    expect(await geometry()).toEqual(idle);
    const scheduleCard = cardGrid.locator('[data-slot="card"]').first();
    await expect(scheduleCard.locator("time").first()).toHaveText("agora");
    const scheduleHeight = (await scheduleCard.boundingBox())!.height;
    const timeLeft = () => scheduleCard.locator("time").first().evaluate(el =>
      el.getBoundingClientRect().left - el.closest("li")!.getBoundingClientRect().left);
    const initialTimeLeft = await timeLeft();
    const nodeCard = cardGrid.locator('[data-slot="card"]').filter({ has: page.getByRole("heading", { name: "Nós do cluster" }) });
    const heartbeat = nodeCard.locator("li time").first();
    await expect(heartbeat).toHaveText("agora");
    const nodeHeight = (await nodeCard.boundingBox())!.height;
    const nextSecond = Date.parse(FIXED_TIME) + 1000;
    await page.clock.setFixedTime(new Date(nextSecond));
    for (const job of scheduled) job.nextFireAt = new Date(nextSecond + 35_000).toISOString();
    await page.getByRole("button", { name: "Atualizar dados", exact: true }).click();
    await expect(scheduleCard.locator("time").first()).toHaveText(/35 segundos/);
    expect(await timeLeft()).toEqual(initialTimeLeft);
    await expect(heartbeat).toHaveText("há 1 segundo");
    expect((await scheduleCard.boundingBox())!.height).toEqual(scheduleHeight);
    expect((await nodeCard.boundingBox())!.height).toEqual(nodeHeight);
    expect(await geometry()).toEqual(idle);
  });
}

test("empty execution search offers a direct recovery action", async ({ page }) => {
  await mockApi(page);
  await page.goto("/mohs-ui/executions?q=no-such-execution&window=all");
  await page.getByRole("button", { name: "Limpar filtros", exact: true }).click();
  await expect(page.getByRole("table", { name: "Histórico de execuções" }).getByRole("row")).toHaveCount(9);
  await expect(page).not.toHaveURL(/[?&]q=/);
});

for (const resource of ["runners", "rate-limits"]) {
  test(`${resource}: loading, retry, stale data and empty states stay distinct`, async ({ page }, info) => {
    await mockApi(page);
    let state: "loading" | "ready" | "failed" | "empty" = "loading";
    let release: (() => void) | undefined;
    await page.route(`**/api/mohs/v1/${resource}`, async (route) => {
      if (state === "loading") await new Promise<void>((resolve) => { release = resolve; });
      if (state === "failed") return route.fulfill({ status: 503, json: { detail: "Consulta temporariamente indisponível." } });
      if (state === "empty") return route.fulfill({ json: [] });
      return route.fallback();
    });
    await page.goto(`/mohs-ui/${resource}`);
    await expect(page.getByText(resource === "runners" ? "Carregando runners…" : "Carregando limites…")).toBeVisible();
    state = "failed"; release?.();
    await expect(page.getByText("Não foi possível carregar esta seção")).toBeVisible();
    await accessible(page, info, "initial-error");
    state = "ready";
    await page.getByRole("button", { name: "Tentar novamente", exact: true }).click();
    await expect(page.getByRole("progressbar").first()).toBeVisible();
    state = "failed";
    await page.getByRole("button", { name: "Atualizar dados", exact: true }).click();
    await expect(page.getByText("Não foi possível atualizar os dados")).toBeVisible();
    await expect(page.getByRole("progressbar").first()).toBeVisible();
    await expect(page.getByText(/Falha ao atualizar · Últimos dados recebidos em/)).toBeVisible();
    state = "empty";
    await page.getByRole("button", { name: "Tentar novamente", exact: true }).click();
    await expect(page.getByText(resource === "runners" ? "Nenhum runner registrado" : "Nenhum limite de throughput declarado", { exact: true })).toBeVisible();
    await expect(page.getByRole("progressbar")).toHaveCount(0);
    await accessible(page, info, "empty");
  });
}

test("rate limit editing validates, detects conflict, handles failure and restores focus on success", async ({ page }, info) => {
  await mockApi(page);
  let limit = { name: "partner-api", max: 100, window: "PT1M", available: 80 };
  let reject = true;
  const writes: unknown[] = [];
  await page.route("**/api/mohs/v1/rate-limits", (route) => route.fulfill({ json: [limit] }));
  await page.route("**/api/mohs/v1/rate-limits/partner-api", async (route) => {
    writes.push(route.request().postDataJSON());
    if (reject) return route.fulfill({ status: 503, json: { detail: "Ajuste temporariamente indisponível." } });
    limit = { ...limit, ...route.request().postDataJSON() };
    return route.fulfill({ json: { resource: limit, notice: "O ajuste vale até a próxima inicialização." } });
  });
  await page.goto("/mohs-ui/rate-limits");
  const edit = page.getByRole("button", { name: "Ajustar limite", exact: true });
  await edit.click();
  const maximum = page.getByRole("spinbutton", { name: "Máximo de execuções" });
  await expect(maximum).toBeFocused();
  await maximum.fill("0");
  await page.getByRole("button", { name: "Aplicar ajuste", exact: true }).click();
  expect(writes).toHaveLength(0);
  await maximum.fill("200");
  limit = { ...limit, max: 150 };
  await page.getByRole("button", { name: "Atualizar dados", exact: true }).click();
  await expect(page.getByRole("button", { name: "Aplicar ajuste", exact: true })).toBeDisabled();
  await expect(maximum).toHaveValue("200");
  await page.getByRole("button", { name: "Recarregar valores atuais" }).click();
  await expect(maximum).toHaveValue("150");
  await expect(maximum).toBeFocused();
  await maximum.fill("250");
  await page.getByRole("button", { name: "Aplicar ajuste", exact: true }).click();
  await expect(page.getByRole("alert")).toContainText("Ajuste temporariamente indisponível.");
  await expect(maximum).toHaveValue("250");
  await accessible(page, info, "limit-error");
  reject = false;
  await page.getByRole("button", { name: "Aplicar ajuste", exact: true }).click();
  await expect(edit).toBeFocused();
  await expect(page.locator(".mohs-toast")).toContainText("Limite partner-api ajustado.");
  await expect(page.getByText("O ajuste vale até a próxima inicialização.")).toBeVisible();
  expect(writes).toEqual([{ max: 250, window: "PT60S" }, { max: 250, window: "PT60S" }]);
});

test("capacity keeps CPU queue outside occupied slots and opens the selected cluster policy", async ({page}) => {
  await mockApi(page);
  await page.route("**/runners/capacity", route => route.fulfill({json:{
    nodeId:"worker-B",state:"RUNNING",asOf:"2026-12-02T12:00:00Z",
    runners:[{name:"cpu",mode:"CPU",max:2,active:2,queued:7,description:"Cálculos"}],
  }}));
  await page.goto("/mohs-ui/capacity");
  await expect(page.getByRole("heading",{name:"worker-B"})).toBeVisible();
  await expect(page.locator(".metric-cell").first()).toContainText("2 / 2");
  await expect(page.getByText("Pool de processamento · 7 na fila")).toBeVisible();
  const link = page.getByRole("button",{name:"partner-api"});
  await link.click();
  const dialog = page.getByRole("dialog",{name:"partner-api"});
  await dialog.getByRole("button",{name:"Ajustar limite"}).click();
  await expect(dialog.getByLabel("Máximo de execuções")).toHaveValue("100");
  await page.keyboard.press("Escape");
  await expect(link).toBeFocused();
});

test("capacity distinguishes an unavailable node reading from a node with no runners", async ({page}) => {
  await mockApi(page);
  let available = false;
  await page.route("**/runners/capacity",route => route.fulfill(available ? {json:{nodeId:null,state:"STOPPED",asOf:"2026-12-02T12:00:00Z",runners:[]}}
    : {status:503,json:{detail:"Leitura local indisponível"}}));
  await page.goto("/mohs-ui/capacity");
  await expect(page.getByRole("alert")).toContainText("Leitura local indisponível");
  available = true;
  await page.getByRole("button",{name:"Tentar novamente"}).click();
  await expect(page.getByText("Identidade indisponível")).toBeVisible();
  await expect(page.getByText("Nenhum runner registrado.")).toBeVisible();
  await expect(page.locator(".metric-cell").nth(1)).toContainText("—");
});

test("mobile capacity shows the complete node identity, state and time", async ({ page }, info) => {
  await page.setViewportSize({ width: 320, height: 740 });
  await mockApi(page);
  const readings = [
    { nodeId: "scheduler-sao-paulo-01.equipe-de-processamento.internal", state: "DRAINING", label: "Encerrando tarefas" },
    { nodeId: "a".repeat(96), state: "STARTING", label: "Iniciando" },
    { nodeId: null, state: "STOPPED", label: "Parado" },
  ];
  const banner = page.getByRole("region", { name: "Nó respondente" });
  for (const { nodeId, state, label } of readings) {
    await page.route("**/runners/capacity", route => route.fulfill({ json: { nodeId, state, asOf: FIXED_TIME, runners: [] } }), { times: 1 });
    await page.goto("/mohs-ui/capacity");
    await expect(banner.getByRole("heading")).toHaveText(nodeId ?? "Identidade indisponível");
    await expect(banner.getByText(label, { exact: true })).toBeVisible();
    await expect(banner.locator("time")).toHaveAttribute("datetime", new Date(FIXED_TIME).toISOString());
    await expect(banner.locator("time")).toContainText("14:32:20 GMT-3");
    await ready(page);
    const fits = await banner.evaluate(card => {
      const bounds = card.getBoundingClientRect();
      const walker = document.createTreeWalker(card, NodeFilter.SHOW_TEXT);
      const rects: DOMRect[] = [];
      while (walker.nextNode()) {
        if (!walker.currentNode.textContent?.trim()) continue;
        const range = document.createRange();
        range.selectNodeContents(walker.currentNode);
        rects.push(...range.getClientRects());
      }
      return rects.every((rect, i) => rect.left >= bounds.left && rect.right <= bounds.right
        && rect.top >= bounds.top && rect.bottom <= bounds.bottom
        && rects.slice(i + 1).every(other => rect.right <= other.left + 1 || other.right <= rect.left + 1
          || rect.bottom <= other.top + 1 || other.bottom <= rect.top + 1))
        && card.scrollWidth <= card.clientWidth && document.documentElement.scrollWidth === innerWidth;
    });
    expect(fits).toBe(true);
    if (state === "DRAINING") await info.attach("long-node", { body: await banner.screenshot(), contentType: "image/png" });
  }
});
