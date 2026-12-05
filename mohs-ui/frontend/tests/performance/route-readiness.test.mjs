import assert from "node:assert/strict";
import test from "node:test";
import { chromium } from "@playwright/test";
import { readRouteFrame } from "./route-readiness.mjs";

test("Jobs requires a captured click and three consecutive frames with its heading and row", async () => {
  const browser = await chromium.launch();
  try {
    const page = await browser.newPage();
    await page.setContent('<main><h1>Execuções</h1><table aria-label="Jobs"><tbody><tr><td>Demo</td></tr></tbody></table><span role="status"></span></main>');
    const frame = async () => {
      await page.evaluate(() => new Promise(requestAnimationFrame));
      return page.evaluate(readRouteFrame, { route: "jobs", title: "Jobs" });
    };
    assert.equal(await page.evaluate(readRouteFrame, { route: "jobs" }), true);
    assert.equal(await frame(), false);
    await page.evaluate(() => { window.__mohsAction = { start: performance.now() }; });
    assert.equal(await frame(), false);
    await page.locator("h1").evaluate(el => { el.textContent = "Jobs"; });
    assert.equal(await frame(), false);
    await page.locator("tr").evaluate(el => { el.hidden = true; });
    assert.equal(await frame(), false);
    await page.locator("tr").evaluate(el => { el.hidden = false; });
    assert.equal(await frame(), false);
    assert.equal(await frame(), false);
    await page.locator("[role=status]").evaluate(el => { el.textContent = "Carregando"; });
    assert.equal(await frame(), false);
    await page.locator("[role=status]").evaluate(el => { el.textContent = ""; });
    assert.equal(await frame(), false);
    assert.equal(await frame(), false);
    const timing = await frame();
    assert.ok(timing.start > 0 && timing.end > timing.start && timing.timeOrigin > 0);
  } finally {
    await browser.close();
  }
});
