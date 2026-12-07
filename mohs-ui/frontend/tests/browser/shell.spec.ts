import {expect, type Page, test} from "@playwright/test";
import {writeFile} from "node:fs/promises";
import {activityData} from "../../src/prototype/data";
import {FIRST_EXECUTION_ID, FIXED_TIME, mockApi, prototypePage, ready, viewports} from "./fixtures";

async function openJob(page: Page, base = "/mohs-ui") {
  await page.goto(`${base}/jobs?jobKey=invoice-reconciliation`);
  await expect(page.getByRole("dialog", { name: "Conciliar faturas" })).toBeVisible();
  await ready(page);
}

for (const viewport of [...viewports, ...[760, 761, 1000, 1001].map((width) => ({ width, height: 900 }))]) {
  test(`shell geometry and navigation at ${viewport.width}px`, async ({ page, context }, testInfo) => {
    await page.setViewportSize(viewport);
    const reference = await context.newPage();
    await reference.setViewportSize(viewport);
    await prototypePage(reference, "Jobs");
    const expected = await reference.evaluate(() => {
      const brand = document.querySelector(".mp-brand")!.getBoundingClientRect();
      const title = document.querySelector("h1")!;
      return { brandHeight: brand.height, titleX: title.getBoundingClientRect().x, titleY: title.getBoundingClientRect().y,
        titleSize: getComputedStyle(title).fontSize, headerHeight: document.querySelector(".mp-topbar")!.getBoundingClientRect().height };
    });
    await mockApi(page);
    await page.goto("/mohs-ui/jobs");
    await ready(page);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText("Jobs");
    const actual = await page.evaluate(() => {
      const title = document.querySelector("h1")!;
      return { titleX: title.getBoundingClientRect().x, titleY: title.getBoundingClientRect().y,
        titleSize: getComputedStyle(title).fontSize, headerHeight: document.querySelector(".workspace-topbar")!.getBoundingClientRect().height };
    });
    expect(actual).toEqual({ titleX: expected.titleX, titleY: expected.titleY, titleSize: expected.titleSize, headerHeight: expected.headerHeight });
    const mobile = viewport.width <= 760;
    if (mobile) await page.getByRole("button", { name: "Abrir navegação" }).click();
    const navigation = page.getByRole("navigation", { name: "Navegação principal" });
    await expect(navigation.getByRole("link", { name: /Jobs/ })).toHaveAttribute("aria-current", "page");
    await expect(navigation.getByLabel("8 jobs cadastrados")).toBeVisible();
    expect(await page.locator(".workspace-brand").evaluate((node) => node.getBoundingClientRect().height)).toBe(86);
    await navigation.getByRole("link", { name: "Execuções", exact: true }).click();
    await expect(page.getByRole("heading", { level: 1 })).toHaveText("Execuções");
    if (mobile) {
      await expect(page.getByRole("dialog", { name: "Navegação", exact: true })).toBeHidden();
      await expect(page.getByRole("button", { name: "Abrir navegação" })).toBeFocused();
    }
    await page.goto("/mohs-ui/jobs");
    await ready(page);
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true);
    for (const [name, target] of [["operational-shell", page], ["prototype-shell", reference]] as const) {
      const path = testInfo.outputPath(`${name}.png`);
      await target.screenshot({ path, fullPage: true });
      await testInfo.attach(name, { path, contentType: "image/png" });
    }
    await reference.close();
  });
}

test("global search opens the correct job and restores keyboard focus", async ({ page }) => {
  await mockApi(page);
  await page.goto("/mohs-ui/jobs");
  const trigger = page.getByRole("button", { name: "Buscar páginas e jobs" });
  await trigger.focus();
  await page.keyboard.press("Control+k");
  const dialog = page.getByRole("dialog", { name: "Buscar páginas e jobs" });
  await dialog.getByRole("combobox").fill("faturas");
  await expect(dialog.getByRole("option", { name: /Conciliar faturas/ })).toBeVisible();
  await page.keyboard.press("Escape");
  await expect(trigger).toBeFocused();
  await trigger.click();
  await dialog.getByRole("combobox").fill("faturas");
  await dialog.getByRole("option", { name: /Conciliar faturas/ }).click();
  await expect(page).toHaveURL(/jobKey=invoice-reconciliation/);
  await expect(page.getByRole("dialog", { name: "Conciliar faturas" })).toBeVisible();
});

test("custom UI/API bases preserve filters, deep links, reload and back navigation", async ({ page }) => {
  await mockApi(page, "/tenant/services/scheduler");
  await page.goto("/tenant/ops/jobs?search=faturas&jobKey=invoice-reconciliation");
  await expect(page.getByRole("dialog", { name: "Conciliar faturas" })).toBeVisible();
  await page.reload();
  await expect(page.getByRole("dialog", { name: "Conciliar faturas" })).toBeVisible();
  await page.getByRole("button", { name: "Fechar", exact: true }).click();
  await expect(page).toHaveURL(/search=faturas$/);
  await page.goBack();
  await expect(page.getByRole("dialog", { name: "Conciliar faturas" })).toBeVisible();
});

test("a deep link fetches a small font subset only when its characters are used", async ({ page }) => {
  await mockApi(page, "/tenant/services/scheduler");
  const subset = /\/tenant\/ops\/assets\/geist-cyrillic-ext-400-normal-.*\.woff2$/;
  const requests: string[] = [];
  page.on("request", request => { if (subset.test(request.url())) requests.push(request.url()); });
  await page.goto("/tenant/ops/jobs");
  await ready(page);
  expect(requests).toEqual([]);
  const loaded = await page.evaluate(async () => {
    const faces = await document.fonts.load('400 16px "Geist"', "\u0460");
    return faces.map(face => face.status);
  });
  expect(loaded).toEqual(["loaded"]);
  expect(requests).toHaveLength(1);
});

test("collapsed navigation remains usable and restores its scoped preference", async ({ page }) => {
  await mockApi(page);
  await page.goto("/mohs-ui/jobs");
  await page.getByRole("button", { name: "Recolher navegação" }).click();
  await expect(page.locator(".workspace-context")).toBeHidden();
  await page.reload();
  await expect(page.getByRole("button", { name: "Expandir navegação" })).toBeVisible();
  await expect(page.locator(".workspace-context")).toBeHidden();
  await page.getByRole("navigation", { name: "Navegação principal" }).getByRole("link", { name: "Execuções", exact: true }).click();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("Execuções");
  await page.getByRole("button", { name: "Expandir navegação" }).click();
  await expect(page.locator(".workspace-context")).toBeVisible();
});

for (const width of [1440, 390, 320]) {
  test(`inspector footer stays visible while its content scrolls at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 740 });
    await mockApi(page);
    await openJob(page);
    const drawer = page.getByRole("dialog", { name: "Conciliar faturas" });
    const geometry = await drawer.evaluate((node) => {
      const body = node.querySelector(".workspace-inspector-body")!;
      const footer = node.querySelector(".workspace-inspector-footer")!;
      body.scrollTop = body.scrollHeight;
      return { width: node.getBoundingClientRect().width, footerBottom: footer.getBoundingClientRect().bottom, scrolls: body.scrollHeight > body.clientHeight };
    });
    expect(geometry.width).toBeCloseTo(width <= 760 ? width : 466, 2);
    expect(geometry.footerBottom).toBeLessThanOrEqual(740);
    expect(geometry.scrolls).toBe(true);
    await expect(drawer.getByRole("button", { name: "Executar job" })).toBeInViewport();
    await expect(drawer.getByRole("button", { name: "Pausar agendamento" })).toBeInViewport();
  });
}

test("confirmed success has a dismissible toast; rejected actions keep their error", async ({ page }) => {
  const api = await mockApi(page);
  await openJob(page);
  await page.getByRole("button", { name: "Pausar agendamento", exact: true }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Pausar agendamento" }).click();
  await expect(page.locator(".mohs-toast")).toContainText("Agendamento pausado.");
  expect(api.commands).toHaveLength(1);
  expect(api.commands[0].headers["x-csrf-test"]).toBe("browser-fixture");
  await expect(page.getByRole("button", { name: "Retomar agendamento", exact: true })).toBeVisible();
  await page.keyboard.press("F8");
  await expect(page.locator(".mohs-toast-viewport")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.locator(".mohs-toast")).toBeFocused();
  await page.keyboard.press("Tab");
  await expect(page.getByRole("button", { name: "Fechar aviso" })).toBeFocused();
  await page.getByRole("button", { name: "Fechar aviso" }).click();
  await expect(page.locator(".mohs-toast")).toBeHidden();
  await page.getByRole("button", { name: "Fechar", exact: true }).click();
  api.denyPause();
  await openJob(page);
  await page.getByRole("button", { name: "Retomar agendamento", exact: true }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Retomar agendamento" }).click();
  await expect(page.getByRole("alertdialog").getByRole("alert")).toHaveText("Operação negada pela aplicação hospedeira.");
  await expect(page.locator(".mohs-toast")).toBeHidden();
});

test("transient success expires after five seconds", async ({ page }) => {
  await mockApi(page);
  await openJob(page);
  await page.getByRole("button", { name: "Pausar agendamento", exact: true }).click();
  await page.getByRole("alertdialog").getByRole("button", { name: "Pausar agendamento" }).click();
  await expect(page.locator(".mohs-toast")).toBeVisible();
  await expect(page.locator(".mohs-toast")).toBeHidden({ timeout: 6500 });
});

test("manual submission still opens the accepted execution and sends CSRF and idempotency", async ({ page }) => {
  const api = await mockApi(page);
  await openJob(page);
  await page.getByRole("button", { name: "Executar job", exact: true }).click();
  await page.getByRole("button", { name: "Executar agora", exact: true }).click();
  await expect(page).toHaveURL(new RegExp(`executionId=${FIRST_EXECUTION_ID}`));
  await expect(page.locator(".mohs-toast")).toContainText("Solicitação de execução aceita.");
  expect(api.commands).toHaveLength(1);
  expect(api.commands[0].headers["x-csrf-test"]).toBe("browser-fixture");
  expect(api.commands[0].headers["idempotency-key"]).toBeTruthy();
  expect(api.commands[0].body).toEqual({ payload: {} });
});

async function occupancyGeometry(page: Page, reference = false) {
  const metric = page.locator(reference ? ".mp-metric" : ".metric-cell").filter({ hasText: reference ? "Ocupação do nó" : "Slots dos runners" });
  const value = metric.locator(reference ? "strong" : ":scope > p").first();
  const reading = await value.evaluate((element) => {
    const bounds = element.getBoundingClientRect();
    const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT);
    const lines: number[] = [];
    let fits = true;
    while (walker.nextNode()) {
      if (!walker.currentNode.textContent?.trim()) continue;
      const range = document.createRange();
      range.selectNodeContents(walker.currentNode);
      for (const rect of range.getClientRects()) {
        const center = (rect.top + rect.bottom) / 2;
        if (!lines.some((line) => line >= rect.top && line <= rect.bottom)) lines.push(center);
        fits &&= rect.left >= bounds.left - 1 && rect.right <= bounds.right + 1
          && rect.top >= bounds.top - 1 && rect.bottom <= bounds.bottom + 1;
      }
    }
    return { value: element.textContent, lines: lines.length, fits };
  });
  const chart = page.locator(reference ? ".mp-chart .recharts-surface" : '[aria-label="Concluídas e falhas por intervalo"]').first();
  const { y: chartTop, height: chartHeight } = (await chart.boundingBox())!;
  return { ...reading, chartTop, chartHeight };
}

async function nodeGeometry(page: Page, reference = false) {
  const banner = reference ? page.locator(".mp-node-banner") : page.getByRole("region", { name: "test-worker-01" });
  const heading = banner.getByRole("heading");
  const nameLines = await heading.evaluate(node => {
    const range = document.createRange();
    range.selectNodeContents(node);
    return range.getClientRects().length;
  });
  const { height } = (await banner.boundingBox())!;
  const { y: distributionTop } = (await page.getByRole("heading", { name: reference ? "Distribuição de trabalho" : "Capacidade por nó" }).boundingBox())!;
  return { nameLines, bannerHeight: height, distributionTop };
}

for (const viewport of viewports) for (const capacity of [false, true]) {
  test(`compares ${capacity ? "capacity" : "overview"} composition at ${viewport.width}px`, async ({ page, context }, info) => {
    await page.setViewportSize(viewport);
    const reference = await context.newPage();
    try {
      await reference.setViewportSize(viewport);
      await prototypePage(reference, capacity ? "Capacidade" : "Visão geral");
      await mockApi(page);
      await page.route("**/overview/activity?window=24h", route => {
        const source = activityData["24h"];
        const end = Date.parse(FIXED_TIME);
        const at = (i: number) => new Date(end - (24 - i) * 3_600_000).toISOString();
        return route.fulfill({ json: { hours: 24, asOf: FIXED_TIME, coveredSince: at(0),
          succeeded: source.reduce((n,p) => n+p.completed,0), failed: source.reduce((n,p) => n+p.failed,0),
          buckets: source.map((p,i) => ({ start: at(i), end: at(i+1), complete: true, succeeded: p.completed, failed: p.failed })) } });
      });
      await page.goto(capacity ? "/mohs-ui/capacity" : "/mohs-ui/");
      if (!capacity) {
        await page.getByLabel("Período do histórico").getByText("24h", {exact:true}).click();
        await expect(page.getByLabel("Concluídas e falhas por intervalo")).toBeVisible();
        const legend = page.locator("figure figcaption").filter({ hasText: "Concluídas" });
        await expect(legend).toContainText("Falhas no período 15");
        await expect(legend).toContainText("Últimas 24 horas");
        if (viewport.width <= 760) {
          const periods = page.getByLabel("Período do histórico").locator("button");
          await expect(periods).toHaveCount(3);
          const targets = await periods.evaluateAll(buttons => buttons.map(button => {
            const { width, height } = button.getBoundingClientRect();
            return { width, height };
          }));
          for (const target of targets) {
            expect(target.width).toBeGreaterThanOrEqual(44);
            expect(target.height).toBeGreaterThanOrEqual(44);
          }
        }
        await expect(page.getByRole("table", {name:"Últimas execuções"}).locator("tbody tr")).toHaveCount(5);
      } else {
        await expect(page.getByRole("heading", {name:"test-worker-01"})).toBeVisible();
        await expect(page.getByRole("progressbar", {name:"Ocupação de test-worker-01"})).toBeVisible();
      }
      await ready(page);
      const measure = (target: Page, selector: string) => target.locator(selector).evaluate(element => {
        const { x, width } = element.getBoundingClientRect();
        return { x, width, tracks: getComputedStyle(element).gridTemplateColumns.split(" ").map(parseFloat) };
      });
      for (const [actualSelector, referenceSelector] of [
        [".metric-strip", capacity ? ".mp-capacity-summary" : ".mp-metrics"],
        [capacity ? ".workspace-capacity-layout" : ".workspace-overview-activity", capacity ? ".mp-capacity-layout" : ".mp-activity-layout"],
      ]) {
        const expected = await measure(reference, referenceSelector);
        const actual = await measure(page, actualSelector);
        expect(Math.abs(actual.x-expected.x)).toBeLessThanOrEqual(1);
        expect(Math.abs(actual.width-expected.width)).toBeLessThanOrEqual(1);
        expect(actual.tracks).toHaveLength(expected.tracks.length);
        for (let i=0;i<expected.tracks.length;i++) expect(Math.abs(actual.tracks[i]-expected.tracks[i])).toBeLessThanOrEqual(1);
      }
      if (!capacity) {
        const app = await occupancyGeometry(page);
        const prototype = await occupancyGeometry(reference, true);
        expect(app.value).toBe("18 / 106");
        expect(app.lines).toBe(1);
        expect(app.fits).toBe(true);
        expect(app.chartHeight).toBe(prototype.chartHeight);
        if (viewport.width <= 1000) expect(Math.abs(app.chartTop - prototype.chartTop)).toBeLessThanOrEqual(5);
        await writeFile(info.outputPath("occupancy.json"), JSON.stringify({ app, prototype }, null, 2));
      } else {
        const app = await nodeGeometry(page);
        const prototype = await nodeGeometry(reference, true);
        expect(app.nameLines).toBe(1);
        await writeFile(info.outputPath("node.json"), JSON.stringify({ app, prototype }, null, 2));
      }
      await info.attach("referência", { body:await reference.screenshot(),contentType:"image/png" });
      await info.attach("aplicação", { body:await page.screenshot(),contentType:"image/png" });
    } finally { await reference.close(); }
  });
}

for (const width of [320, 768]) {
  test(`overview preserves large and zero occupancy readings at ${width}px`, async ({ page }, info) => {
    await page.setViewportSize({ width, height: width === 320 ? 740 : 1024 });
    await mockApi(page);
    const occupancy = page.getByRole("link", { name: /Slots dos runners/ });
    let active = 0, max = 0;
    await page.route("**/runners/capacity", (route) => route.fulfill({ json: {
      nodeId: "test-worker-01", state: "RUNNING", asOf: FIXED_TIME,
      runners: [{ name: "io", mode: "IO", active, max, queued: 0 }],
    } }));
    for ([active, max] of [[0, 0], [1024, 65536], [987654, 999999], [2147483646, 2147483647]]) {
      await page.goto("/mohs-ui/");
      await expect(occupancy).toContainText(`${active} / ${max}`);
      await expect(occupancy).toContainText("1 runner · test-worker-01");
      await ready(page);
      const reading = await occupancyGeometry(page);
      expect(reading.fits).toBe(true);
      expect(reading.lines).toBeLessThanOrEqual(2);
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
      if (active > 0) await info.attach(`occupancy-${active}`, { body: await occupancy.screenshot(), contentType: "image/png" });
    }
    await occupancy.press("Enter");
    await expect(page).toHaveURL(/\/capacity$/);
    await expect(page.getByRole("heading", { name: "test-worker-01" })).toBeVisible();
  });
}

test("the workspace keeps the displayed table's heading and styles while the next route loads", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 844 });
  await mockApi(page);
  let release!: () => void;
  const gate = new Promise<void>(resolve => { release = resolve; });
  const chunk = "**/assets/JobsPage-*.js";
  await page.route(chunk, async route => {
    await gate;
    await route.continue();
  });
  try {
    await page.goto("/mohs-ui/executions?window=all");
    const history = page.getByRole("table", { name: "Histórico de execuções" });
    await expect(history.locator("tbody tr").first()).toBeVisible();
    await page.getByRole("button", { name: "Abrir navegação" }).click();
    const requested = page.waitForRequest(chunk);
    await page.getByRole("navigation", { name: "Navegação principal" }).getByRole("link", { name: /^Jobs/ }).click();
    await requested;
    await expect(page).toHaveURL(/\/jobs$/);
    await expect(history).toBeVisible();
    await expect(page.getByRole("heading", { level: 1 })).toHaveText("Execuções");
    await expect(page.locator("#workspace")).toHaveAttribute("data-page", "/executions");
    release();
    await expect(page.getByRole("table", { name: "Jobs", exact: true })).toBeVisible();
    await expect(page.getByRole("heading", { level: 1 })).toHaveText("Jobs");
    await expect(page.locator("#workspace")).toHaveAttribute("data-page", "/jobs");
  } finally {
    release();
  }
});
