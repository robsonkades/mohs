import assert from "node:assert/strict";

export async function measureActivityOpening(session, run, hours, scope, complete) {
  const endpoint = new URL(scope);
  await session.context.addInitScript(({ hours, scopePath }) => {
    if (hours !== 1) localStorage.setItem(`mohs:ui:v1:${encodeURIComponent(scopePath)}:history-hours`, JSON.stringify(hours));
    function observeTable(at) {
      if (document.querySelectorAll('table[aria-label="Últimas execuções"] tbody tr').length === 5) {
        window.__mohsRecentFrame = at;
      } else requestAnimationFrame(observeTable);
    }
    requestAnimationFrame(observeTable);
  }, { hours, scopePath: endpoint.pathname });
  const activityPath = endpoint.pathname + "/overview/activity";
  const [traced, response] = await Promise.all([
    run(),
    session.page.waitForResponse(r => new URL(r.url()).pathname === activityPath),
  ]);
  const body = await response.json();
  assert.equal(body.hours, hours);
  assert.ok(body.buckets.length > 0);
  assert.equal(body.buckets.every(b => b.complete), complete);
  const calls = traced.load.resources.filter(r => new URL(r.url).pathname === activityPath);
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, scope + "/overview/activity?window=" + hours + "h");
  assert.equal(calls[0].status, 200);
  const partial = session.page.getByText(/^Histórico parcial\. Cobertura garantida desde/);
  assert.equal(await partial.count(), complete ? 0 : 1);
  if (!complete) assert.ok(await partial.isVisible());
  const counts = (complete ? "Total no período" : "Registros disponíveis") + ` · ${body.succeeded} com sucesso · ${body.failed} com falha`;
  assert.ok(await session.page.getByText(counts, { exact: true }).isVisible());
  const recentFrame = await session.page.evaluate(() => window.__mohsRecentFrame);
  assert.ok(recentFrame > 0 && recentFrame <= traced.load.summary.readyMs);
  return { ...traced, body, activity: { hours, complete, requests: calls.length, succeeded: body.succeeded, failed: body.failed, recentFrame } };
}

export async function verifyVisibilityRefresh(page, activityUrl) {
  await page.evaluate(async () => {
    Object.defineProperty(document, "visibilityState", { configurable: true, value: "hidden" });
    document.dispatchEvent(new Event("visibilitychange"));
    await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
  });
  const [response] = await Promise.all([
    page.waitForResponse(r => r.url() === activityUrl),
    page.evaluate(() => {
      delete document.visibilityState;
      document.dispatchEvent(new Event("visibilitychange"));
    }),
  ]);
  assert.equal(response.status(), 200);
  assert.equal((await response.json()).hours, 6);
}
