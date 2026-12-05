import assert from "node:assert/strict";
import { expect } from "@playwright/test";

export function observeHistoryText(complete) {
  const paints = {};
  const observer = new PerformanceObserver(list => {
    for (const e of list.getEntries()) {
      if (e.identifier === "history-title" || e.identifier === "history-notice") paints[e.identifier] ??= e.renderTime;
    }
  });
  observer.observe({ type: "element", buffered: true });
  window.__historyPaints = paints;
  const dom = new MutationObserver(() => {
    const title = document.querySelector("h1");
    if (title?.textContent !== "Visão geral") return;
    title.setAttribute("elementtiming", "history-title");
    if (!complete) {
      const notice = [...document.querySelectorAll(".workspace-overview-activity p")].find(p => p.textContent.startsWith("Histórico parcial."));
      if (!notice) return;
      notice.setAttribute("elementtiming", "history-notice");
    }
    dom.disconnect();
  });
  dom.observe(document, { childList: true, subtree: true });
}

export async function checkIntervals(page, body, scope, deferred) {
  const summary = page.locator("summary").filter({ hasText: "Contagens por intervalo" });
  const details = page.locator("details").filter({ has: summary });
  const rows = details.locator("tbody tr");
  const collapsed = await rows.count();
  assert.equal(collapsed, deferred ? 0 : body.buckets.length);
  assert.equal(await details.evaluate(e => e.open), false);
  const paints = await page.evaluate(() => window.__historyPaints);
  assert.ok(paints["history-title"] > 0);
  assert.equal(!!paints["history-notice"], body.buckets.some(b => !b.complete));

  async function verifyRows(payload) {
    const clock = new Intl.DateTimeFormat("pt-BR", { timeZone: "America/Sao_Paulo", hour: "2-digit", minute: "2-digit" });
    const expected = payload.buckets.map(b => [clock.format(new Date(b.start)),
      String(b.succeeded || (b.complete ? 0 : "—")), String(b.failed || (b.complete ? 0 : "—")), b.complete ? "Completa" : "Parcial"]);
    await expect(rows).toHaveCount(expected.length);
    await expect(rows.first()).toBeVisible();
    assert.deepEqual(await rows.evaluateAll(rs => rs.map(r => [...r.cells].map(c => c.textContent))), expected);
  }

  await summary.focus();
  await page.keyboard.press("Shift+Tab");
  await page.keyboard.press("Tab");
  await expect(summary).toBeFocused();
  await summary.evaluate(el => {
    el.addEventListener("keydown", e => {
      const start = e.timeStamp;
      function frame() {
        const row = el.parentElement.querySelector("tbody tr");
        if (el.parentElement.open && row?.getBoundingClientRect().height > 0) window.__intervalOpenMs = performance.now() - start;
        else requestAnimationFrame(frame);
      }
      requestAnimationFrame(frame);
    }, { once: true });
  });
  await page.keyboard.press("Enter");
  await verifyRows(body);
  await page.waitForFunction(() => window.__intervalOpenMs > 0);
  const openMs = await page.evaluate(() => window.__intervalOpenMs);
  const nextHours = body.hours === 24 ? 1 : body.hours === 6 ? 24 : 6;
  const [response] = await Promise.all([
    page.waitForResponse(r => r.url() === scope + "/overview/activity?window=" + nextHours + "h"),
    page.getByLabel("Período do histórico").getByText(nextHours + "h", { exact: true }).click(),
  ]);
  assert.equal(response.status(), 200);
  const next = await response.json();
  assert.equal(next.hours, nextHours);
  assert.equal(next.buckets.every(b => b.complete), body.buckets.every(b => b.complete));
  const total = (next.buckets.every(b => b.complete) ? "Total no período" : "Registros disponíveis") +
    ` · ${next.succeeded} com sucesso · ${next.failed} com falha`;
  await expect(page.getByText(total, { exact: true })).toBeVisible();
  if (!await details.evaluate(e => e.open)) await summary.press("Enter");
  await verifyRows(next);
  await summary.press("Space");
  await expect(details).not.toHaveAttribute("open");
  if (deferred) await expect(rows).toHaveCount(0);
  await summary.press("Space");
  await verifyRows(next);
  return { titleMs: paints["history-title"], noticeMs: paints["history-notice"] ?? null, collapsed, openMs,
    buckets: body.buckets.length, nextHours, nextBuckets: next.buckets.length, cellsVerified: 4 * (body.buckets.length + next.buckets.length) };
}
