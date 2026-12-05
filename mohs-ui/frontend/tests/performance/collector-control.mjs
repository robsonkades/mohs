import { chromium } from "@playwright/test";
import { createServer } from "node:http";
import { writeFile } from "node:fs/promises";
import { setTimeout as delay } from "node:timers/promises";
import assert from "node:assert/strict";
import { installObservers, performanceSummary } from "./metrics.mjs";

// A positive control on a separate synthetic document, never part of the application timings.
const server = createServer((_request, response) => {
  response.writeHead(200, { "Content-Type": "text/html" });
  response.end(`<!doctype html><html lang="pt-BR"><head><title>Collector control</title></head><body>
    <h1>Controle positivo dos coletores</h1><div id="spacer" style="height:10px"></div>
    <p>Este texto deve mudar de posição sem interação recente.</p><button>Bloquear por 90 ms</button>
    <script>document.querySelector('button').onclick=()=>{const start=performance.now();while(performance.now()-start<90){}}</script>
    </body></html>`);
});
await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
const browser = await chromium.launch();
try {
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 } });
  await context.addInitScript(installObservers);
  const page = await context.newPage();
  await page.goto(`http://127.0.0.1:${server.address().port}/`);
  await delay(150);
  await page.evaluate(() => { document.getElementById("spacer").style.height = "200px"; });
  await delay(150);
  await page.getByRole("button", { name: "Bloquear por 90 ms" }).click();
  await delay(150);
  const raw = await page.evaluate(() => window.__mohsPerformance());
  const summary = performanceSummary(raw);
  const result = { browser: browser.version(), raw, summary };
  if (process.argv[2]) await writeFile(process.argv[2], JSON.stringify(result, null, 2) + "\n", { flag: "wx" });
  assert.ok(summary.lcpMs > 0, "visible content must produce LCP");
  assert.ok(summary.cls > 0, "unprompted displacement must produce CLS");
  assert.ok(summary.blockingMs >= 40, "the 90 ms task must contribute at least 40 ms blocking");
  assert.ok(summary.eventDurationMs.max >= 80, "the slow click must reach Event Timing (8 ms quantization)");
  assert.equal(raw.observerErrors.length, 0);
  assert.equal(raw.dropped, 0);
  process.stdout.write(JSON.stringify({ passed: true, summary }) + "\n");
} finally {
  await browser.close();
  await new Promise((resolve) => server.close(resolve));
}
