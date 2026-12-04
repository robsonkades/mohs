import { chromium, expect } from "@playwright/test";
import { spawn, execFileSync } from "node:child_process";
import { createServer } from "node:net";
import { createWriteStream } from "node:fs";
import { mkdir, readFile, writeFile, copyFile } from "node:fs/promises";
import { createHash, randomUUID } from "node:crypto";
import os from "node:os";
import path from "node:path";
import { pathToFileURL } from "node:url";
import { setTimeout as delay } from "node:timers/promises";
import { distribution, installObservers, performanceSummary, retainedGrowth, thresholdFlags } from "./metrics.mjs";
import { readRouteFrame } from "./route-readiness.mjs";
import { FACTORIAL_PROFILES, factorialOrder } from "./factorial.mjs";
import { assetProbe } from "./asset-probe.mjs";

const repo = path.resolve(import.meta.dirname, "../../../..");
const args = Object.fromEntries(process.argv.slice(2).map((arg) => {
  const index = arg.indexOf("=");
  if (!arg.startsWith("--") || index < 3) throw new Error(`Expected --name=value: ${arg}`);
  return [arg.slice(2, index), arg.slice(index + 1)];
}));
for (const key of Object.keys(args)) if (!["output", "jar", "java", "mode", "variant", "application-manifest", "context-path", "api-path", "phase-order", "heap-snapshots", "coverage", "replica", "mobile-viewport"].includes(key)) throw new Error(`Unknown argument: ${key}`);
const mode = args.mode ?? "pilot";
if (!["pilot", "baseline", "lifecycle", "factorial", "factorial-pilot", "assets", "assets-pilot", "route", "route-pilot", "phase", "phase-pilot", "lcp", "lcp-pilot", "preload", "preload-pilot", "dependency-preload", "dependency-preload-pilot", "packaged-executions", "response-paint", "response-paint-reverse", "activity-prefetch", "interval-rows"].includes(mode)) throw new Error("Unknown collection mode");
if (args["heap-snapshots"] !== undefined && (mode !== "lifecycle" || args["heap-snapshots"] !== "true")) throw new Error("Heap snapshots require lifecycle mode");
const factorial = mode.startsWith("factorial");
const assets = mode.startsWith("assets");
const routeComparison = mode.startsWith("route");
const phase = mode.startsWith("phase");
const comparison = assets || routeComparison || phase;
const pilot = mode.endsWith("pilot");
const lcp = mode.startsWith("lcp");
const intervalRows = mode === "interval-rows";
if (intervalRows && !["control", "candidate"].includes(args.variant)) throw new Error("Expected interval table variant");
const activityPrefetch = mode === "activity-prefetch" || intervalRows;
if (activityPrefetch && (!["partial", "complete"].includes(args.coverage) || !["1", "2"].includes(args.replica))) throw new Error("Expected coverage and replica");
const responsePaint = mode.startsWith("response-paint");
const packagedExecutions = mode === "packaged-executions";
const dependencyPreload = mode.startsWith("dependency-preload");
const preload = mode.startsWith("preload") || dependencyPreload;
const protocol = intervalRows ? "overview-interval-rows/experiment.md" : activityPrefetch ? "overview-activity-prefetch/experiment.md" : responsePaint ? "overview-response-paint/experiment.md" : packagedExecutions ? "packaged-executions-preload/experiment.md" : dependencyPreload ? "dependency-preload/experiment.md" : preload ? "route-preload/experiment.md" : lcp ? "mobile-lcp/experiment.md" : phase ? "overview-phase/experiment.md" : routeComparison ? "overview-route/experiment.md" : assets ? "asset-compression/experiment.md" : factorial ? "browser-factorial/experiment.md" : "browser-runtime/experiment.md";
if (comparison && (!["control", "candidate"].includes(args.variant) || !args["application-manifest"])) throw new Error("Comparisons require variant and application-manifest");
if (!args.output || !args.jar || !args.java) throw new Error("Required: --output=<new directory> --jar=<demo.jar> --java=<java.exe>");
const output = path.resolve(args.output);
const target = path.join(repo, "target") + path.sep;
if (!output.startsWith(target)) throw new Error("Output must be a new directory below this repository's target");
const origin = "http://127.0.0.1:8087";
const contextPath = args["context-path"] ?? "";
const apiPath = args["api-path"] ?? "/api/mohs/v1";
if ((args["context-path"] || args["api-path"]) && !["assets-pilot", "route-pilot"].includes(mode)) throw new Error("Custom paths are only for the package pilot");
const uiPath = `${contextPath}/mohs-ui`;
const apiBase = `${origin}${contextPath}${apiPath}`;
const historyPath = `${uiPath}/executions?window=all&jobKey=every-job2`;
const fixtureSize = pilot ? 32 : 512;
const rowsToLoad = pilot ? 16 : 128;
const desktop = { name: "desktop", viewport: { width: 1440, height: 900 }, cpu: 1, latency: 0, download: -1, upload: -1 };
const mobileViewports = new Map([["390x844", { width: 390, height: 844 }], ["320x740", { width: 320, height: 740 }]]);
const viewport = mobileViewports.get(args["mobile-viewport"] ?? "390x844");
if (!viewport) throw new Error("Expected --mobile-viewport=390x844 or 320x740");
const mobile = { name: "constrained", viewport, cpu: 4, latency: 150, download: 200_000, upload: 93_750 };
const save = (file, value) => writeFile(path.join(output, file), JSON.stringify(value, null, 2) + "\n");
const sha = (bytes) => createHash("sha256").update(bytes).digest("hex");
const log = (message) => process.stdout.write(`${new Date().toISOString()} ${message}\n`);
let server, serverExit, hostTimer, processSampler;
const browsers = new Set();
const result = { protocol, mode, variant: args.variant, startedAt: new Date().toISOString(), profiles: factorial ? FACTORIAL_PROFILES : { desktop, mobile }, blocks: [], flags: [], hostSamples: [], completed: false };

async function checkPort() {
  const probe = createServer();
  await new Promise((resolve, reject) => { probe.once("error", reject); probe.listen(8087, "127.0.0.1", resolve); });
  await new Promise((resolve) => probe.close(resolve));
}

async function api(endpoint, init) {
  const response = await fetch(apiBase + endpoint, { ...init, signal: AbortSignal.timeout(15_000) });
  if (!response.ok) throw new Error(`${init?.method ?? "GET"} ${endpoint}: ${response.status} ${await response.text()}`);
  return response.status === 204 ? null : response.json();
}

async function until(check, timeout = 60_000) {
  const deadline = performance.now() + timeout;
  do { if (await check()) return; await delay(250); } while (performance.now() < deadline);
  throw new Error("Timed out waiting for readiness");
}

async function provenance() {
  const paths = execFileSync("git", ["ls-files", "--cached", "--others", "--exclude-standard", "-z"], { cwd: repo }).toString().split("\0").filter(Boolean);
  const production = paths.filter((file) => /(^pom\.xml$|^mohs-[^/]+\/(pom\.xml$|src\/main\/)|^mohs-ui\/frontend\/(src\/|precompress-assets\.ts|index\.html|package.*\.json|vite\.config|tsconfig))/.test(file));
  const manifests = [];
  for (const file of production.toSorted()) manifests.push({ path: file, sha256: sha(await readFile(path.join(repo, file))) });
  await save("production-source-manifest.json", manifests);
  const tools = ["mohs-ui/frontend/tests/performance/browser-runtime.mjs", "mohs-ui/frontend/tests/performance/route-readiness.mjs", "mohs-ui/frontend/tests/performance/metrics.mjs",
    "mohs-ui/frontend/tests/performance/metrics.test.mjs", "mohs-ui/frontend/tests/performance/route-readiness.test.mjs", "mohs-ui/frontend/tests/performance/collector-control.mjs",
    "mohs-ui/frontend/tests/performance/factorial.mjs", "mohs-ui/frontend/tests/performance/factorial.test.mjs",
    "mohs-ui/frontend/tests/performance/asset-probe.mjs", "mohs-ui/frontend/tests/performance/asset-probe.test.mjs",
    "mohs-ui/frontend/tests/performance/sample-process.ps1", `docs/reviews/performance/${protocol}`];
  if (lcp || preload || packagedExecutions || responsePaint || activityPrefetch) tools.push("mohs-ui/frontend/tests/performance/lcp-trace.mjs");
  if (packagedExecutions) tools.push("mohs-ui/frontend/tests/performance/html-serving-probe.mjs");
  if (intervalRows) tools.push("mohs-ui/frontend/tests/performance/interval-rows.mjs");
  if (activityPrefetch) tools.push("mohs-ui/frontend/tests/performance/activity-prefetch.mjs");
  if (responsePaint) tools.push("mohs-ui/frontend/tests/performance/overview-response.mjs");
  if (preload) tools.push("mohs-ui/frontend/tests/performance/route-preload.mjs");
  await mkdir(path.join(output, "tools"));
  for (const file of tools) await copyFile(path.join(repo, file), path.join(output, "tools", path.basename(file)));
  await save("tool-manifest.json", await Promise.all(tools.map(async (file) => ({ path: file, sha256: sha(await readFile(path.join(repo, file))) }))));
  await writeFile(path.join(output, "git-status.txt"), execFileSync("git", ["status", "--short", "--branch"], { cwd: repo }));
  if (comparison) await copyFile(args["application-manifest"], path.join(output, "application-production-source-manifest.json"));
  await save("environment.json", { startedAt: result.startedAt, mode, contextPath, apiPath, node: process.version, os: { platform: os.platform(), release: os.release(), arch: os.arch(), cpus: os.cpus().map(({ model, speed }) => ({ model, speed })), totalMemory: os.totalmem(), freeMemory: os.freemem() },
    playwright: JSON.parse(await readFile(path.join(repo, "mohs-ui/frontend/node_modules/@playwright/test/package.json"))).version,
    jar: args.jar, jarSha256: sha(await readFile(args.jar)), java: args.java,
    applicationManifest: args["application-manifest"], applicationManifestSha256: comparison ? sha(await readFile(args["application-manifest"])) : undefined,
    gitHead: execFileSync("git", ["rev-parse", "HEAD"], { cwd: repo }).toString().trim(), sharedHost: true });
}

async function startBackend() {
  await copyFile(args.jar, path.join(output, "application.jar"));
  const diagnosticArgs = assets ? ["-XX:StartFlightRecording=name=mohs-assets,settings=profile,disk=true,maxsize=128m",
    `-Xlog:gc*,safepoint:file=${path.relative(repo, path.join(output, "gc.log")).replaceAll(path.sep, "/")}:time,uptime,level,tags`] : [];
  const seedCoverage = activityPrefetch && args.coverage === "complete";
  const sql = path.join(output, "coverage.sql");
  if (seedCoverage) await writeFile(sql, "UPDATE mohs_history_coverage SET covered_since = TIMESTAMP '2000-01-01 00:00:00' WHERE singleton_id = 1;\n");
  const javaArgs = ["-Xms128m", "-Xmx512m", "-Dspring.devtools.restart.enabled=false", ...diagnosticArgs, "-jar", path.join(output, "application.jar"),
    "--server.address=127.0.0.1", "--server.port=8087", "--mohs.api.enabled=true", "--mohs.jdbc.dialect=h2",
    "--spring.datasource.url=jdbc:h2:mem:mohs-browser-runtime;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
    "--spring.datasource.username=sa", "--spring.datasource.password=", "--spring.sql.init.mode=always", "--spring.sql.init.schema-locations=classpath:schema-h2.sql",
    ...(seedCoverage ? ["--spring.sql.init.data-locations=" + pathToFileURL(sql).href] : []),
    ...(contextPath ? [`--server.servlet.context-path=${contextPath}`] : []), ...(args["api-path"] ? [`--mohs.api.base-path=${apiPath}`] : [])];
  server = spawn(args.java, javaArgs, { cwd: repo, windowsHide: true, stdio: ["ignore", "pipe", "pipe"] });
  const stdout = createWriteStream(path.join(output, "backend.log"));
  const stderr = createWriteStream(path.join(output, "backend-error.log"));
  server.stdout.pipe(stdout); server.stderr.pipe(stderr);
  serverExit = new Promise((resolve) => server.once("close", (code, signal) => resolve({ code, signal, endedAt: new Date().toISOString() })));
  server.on("error", (error) => { result.backendSpawnError = String(error); });
  await save("backend-process.json", { pid: server.pid, executable: args.java, args: javaArgs, startedAt: new Date().toISOString() });
  if (assets) {
    processSampler = spawn("powershell.exe", ["-NoProfile", "-File", path.join(import.meta.dirname, "sample-process.ps1"),
      "-TargetProcessId", String(server.pid), "-OutputFile", path.join(output, "process-samples.jsonl")], { windowsHide: true, stdio: ["ignore", "ignore", "pipe"] });
    processSampler.stderr.pipe(createWriteStream(path.join(output, "process-sampler-error.log")));
  }
  await until(async () => {
    if (server.exitCode !== null || result.backendSpawnError) throw new Error(`Backend failed: ${result.backendSpawnError ?? server.exitCode}`);
    try { return (await (await fetch(`${origin}${contextPath}/actuator/health`, { signal: AbortSignal.timeout(1000) })).json()).status === "UP"; } catch { return false; }
  });
  for (const command of ["VM.version", "VM.command_line", "VM.flags"]) {
    await writeFile(path.join(output, `${command}.txt`), execFileSync(path.join(path.dirname(args.java), "jcmd.exe"), [String(server.pid), command, ...(comparison && command === "VM.flags" ? ["-all"] : [])]));
  }
  log(`Backend ready, PID ${server.pid}; seeding ${fixtureSize} executions`);
}

async function seed() {
  const jobs = await api("/jobs");
  if (!jobs.some((job) => job.jobKey === "every-job2")) throw new Error("Expected demo handler is absent");
  const receipts = [];
  let index = 0;
  await Promise.all(Array.from({ length: 4 }, async () => {
    while (index < fixtureSize) {
      const sequence = index++;
      const receipt = await api("/jobs/every-job2/schedule", { method: "POST", headers: { "Content-Type": "application/json", "Idempotency-Key": `browser-${randomUUID()}` }, body: JSON.stringify({ payload: {} }) });
      receipts.push({ sequence, ...receipt });
    }
  }));
  if (new Set(receipts.map((receipt) => receipt.executionId)).size !== fixtureSize) throw new Error("Receipt IDs are not unique");
  await until(async () => {
    const page = await api(`/executions/browse?jobKey=every-job2&size=8`);
    return page.total === fixtureSize && page.countsByStatus.SUCCEEDED === fixtureSize;
  });
  const ids = receipts.map((receipt) => receipt.executionId).sort();
  const fixture = { jobs, receipts: receipts.toSorted((a, b) => a.sequence - b.sequence), ids,
    firstPage: await api("/executions/browse?jobKey=every-job2&size=8"), seededAt: new Date().toISOString() };
  await save("fixture.json", fixture);
  return fixture;
}

function attachNetwork(cdp, page) {
  const requests = [], latest = new Map(), errors = [], consoleErrors = [], sse = {}, sseEvents = [];
  let dropped = 0, currentLoaderId;
  cdp.on("Page.frameNavigated", ({ frame }) => { if (!frame.parentId) currentLoaderId = frame.loaderId; });
  cdp.on("Network.requestWillBeSent", (event) => {
    if (requests.length >= 50_000) { dropped++; return; }
    const item = { id: event.requestId, url: event.request.url, method: event.request.method, type: event.type, start: event.timestamp, wallTime: event.wallTime, loaderId: event.loaderId };
    if (latest.has(event.requestId)) item.redirectedFrom = latest.get(event.requestId).url;
    requests.push(item); latest.set(event.requestId, item);
  });
  cdp.on("Network.requestServedFromCache", ({ requestId }) => { const item = latest.get(requestId); if (item) item.servedFromCache = true; });
  cdp.on("Network.responseReceived", ({ requestId, response, timestamp, type }) => {
    const item = latest.get(requestId);
    if (item) Object.assign(item, { status: response.status, mimeType: response.mimeType, responseAt: timestamp, type, fromDiskCache: response.fromDiskCache, fromServiceWorker: response.fromServiceWorker, protocol: response.protocol });
    if (item && (factorial || comparison)) {
      const header = (name) => Object.entries(response.headers).find(([key]) => key.toLowerCase() === name)?.[1] ?? null;
      Object.assign(item, { contentEncoding: header("content-encoding"), contentLength: header("content-length"), cacheControl: header("cache-control"), vary: header("vary") });
    }
  });
  cdp.on("Network.loadingFinished", ({ requestId, timestamp, encodedDataLength }) => {
    const item = latest.get(requestId); if (item) Object.assign(item, { end: timestamp, encodedDataLength });
  });
  cdp.on("Network.loadingFailed", ({ requestId, timestamp, errorText, canceled }) => {
    const item = latest.get(requestId); if (item) Object.assign(item, { end: timestamp, errorText, canceled: !!canceled });
  });
  cdp.on("Network.eventSourceMessageReceived", ({ eventName, requestId, timestamp, data }) => {
    sse[eventName] = (sse[eventName] ?? 0) + 1;
    if ((phase || routeComparison) && eventName === "overview") {
      if (sseEvents.length >= 50_000) { dropped++; return; }
      let asOf = null;
      try { asOf = JSON.parse(data).asOf ?? null; } catch { /* Keep malformed metadata visible. */ }
      sseEvents.push({ requestId, timestamp, eventName, asOf });
    }
  });
  page.on("pageerror", (error) => errors.push(String(error)));
  page.on("console", (message) => { if (message.type() === "error") consoleErrors.push(message.text()); });
  return { requests, errors, consoleErrors, sse, snapshot: () => ({ requests: [...requests], errors: [...errors], consoleErrors: [...consoleErrors], sse: { ...sse }, ...(routeComparison || phase ? { sseEvents: [...sseEvents] } : {}), dropped,
    currentLoaderId,
    // Chromium may omit loadingFailed when destroying a document with an open EventSource.
    // Preserve those records without treating the old document as the active document.
    activeStreams: requests.filter((item) => item.loaderId === currentLoaderId && item.url.includes("/overview/stream") && item.status === 200 && item.end === undefined).length }) };
}

async function session(browser, profile) {
  const context = await browser.newContext({ viewport: profile.viewport, deviceScaleFactor: 1, locale: "pt-BR", timezoneId: "America/Sao_Paulo", colorScheme: "light", reducedMotion: "reduce", serviceWorkers: "block" });
  await context.addInitScript(installObservers);
  const page = await context.newPage();
  page.setDefaultTimeout(15_000);
  const cdp = await context.newCDPSession(page);
  const network = attachNetwork(cdp, page);
  await cdp.send("Page.enable");
  await cdp.send("Network.enable");
  await cdp.send("Performance.enable");
  await cdp.send("Emulation.setCPUThrottlingRate", { rate: profile.cpu });
  const networkRules = await cdp.send("Network.emulateNetworkConditionsByRule", { matchedNetworkConditions: [{ urlPattern: "", latency: profile.latency, downloadThroughput: profile.download, uploadThroughput: profile.upload }] });
  await cdp.send("Network.overrideNetworkState", { offline: false, latency: profile.latency, downloadThroughput: profile.download, uploadThroughput: profile.upload, connectionType: profile.latency ? "cellular4g" : "ethernet" });
  return { context, page, cdp, network, networkRules, profile };
}

const rows = (page) => page.getByRole("table", { name: "Histórico de execuções" }).locator("tbody tr");

async function visibleHistory(page, count = 8, total = fixtureSize) {
  await page.waitForFunction(({ count, total }) => {
    const table = document.querySelector('table[aria-label="Histórico de execuções"]');
    const status = [...document.querySelectorAll('[role="status"]')].some((element) => element.textContent === `${count} de ${total} execuções`);
    return table?.querySelectorAll("tbody tr").length === count && status && !document.querySelector('[aria-busy="true"]');
  }, { count, total }, { polling: "raf" });
}

const routeTitles = { jobs: "Jobs", capacity: "Capacidade", runners: "Runners", "rate-limits": "Limites de throughput", overview: "Visão geral", executions: "Execuções" };

async function readyRoute(page, route) {
  await expect(page.getByRole("heading", { name: routeTitles[route], exact: true, level: 1 })).toBeVisible();
  await page.waitForFunction(readRouteFrame, { route }, { polling: "raf" });
}

async function painted(page) {
  return page.evaluate(async () => { await document.fonts.ready; return new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(() => resolve(performance.now())))); });
}

async function load(s, name, route, reload = false) {
  const networkStart = s.network.requests.length;
  if (reload) await s.page.reload({ waitUntil: "domcontentloaded" });
  else await s.page.goto(origin + (route === "executions" ? historyPath : `${uiPath}/`), { waitUntil: "domcontentloaded" });
  if (route === "executions") await visibleHistory(s.page); else await readyRoute(s.page, route);
  const readyMs = await painted(s.page);
  await delay(2000);
  const raw = await s.page.evaluate(() => window.__mohsPerformance());
  const network = s.network.snapshot();
  const resources = network.requests.slice(networkStart);
  const jsFontBytes = resources.filter((item) => item.type === "Script" || item.type === "Font").reduce((sum, item) => sum + (item.encodedDataLength ?? 0), 0);
  const summary = { readyMs, ...performanceSummary(raw), jsFontBytes, activeStreams: network.activeStreams };
  return { name, summary, raw, resources, observedAt: new Date().toISOString() };
}

async function armAction(s, event) {
  await s.page.evaluate((type) => {
    window.__mohsAction = { event: type, start: null };
    document.addEventListener(type, () => { window.__mohsAction.start = performance.now(); }, { capture: true, once: true });
  }, event);
}

async function action(s, name, trigger, complete, event = "click") {
  await armAction(s, event);
  await trigger();
  await complete();
  const end = await painted(s.page);
  const start = await s.page.evaluate(() => window.__mohsAction.start);
  if (!Number.isFinite(start)) throw new Error(`${name}: no input event captured`);
  return { name, start, end, durationMs: end - start, timeOrigin: await s.page.evaluate(() => performance.timeOrigin) };
}

async function navigate(s, route, actions) {
  const labels = { jobs: /^Jobs(?:\s|$)/, runners: /^Runners$/, "rate-limits": /^Limites de throughput$/, overview: /^Visão geral$/, executions: /^Execuções$/ };
  if (s.profile.viewport.width < 761) await s.page.locator("header").getByRole("button", { name: "Abrir navegação" }).click();
  const navigation = s.page.getByRole("navigation", { name: "Navegação principal" });
  let link = navigation.getByRole("link", { name: labels[route] });
  if ((route === "runners" || route === "rate-limits") && !(await link.count())) {
    const capacity = navigation.getByRole("link", { name: "Capacidade", exact: true });
    await capacity.click();
    await readyRoute(s.page, "capacity");
    link = s.page.getByRole("link", { name: route === "runners" ? "Diagnóstico" : "Ver políticas", exact: true });
  }
  await link.scrollIntoViewIfNeeded();
  await armAction(s, "click");
  const [reading] = await Promise.all([
    s.page.waitForFunction(readRouteFrame, { route, title: routeTitles[route] }, { polling: "raf" }),
    link.click(),
  ]);
  const timing = await reading.jsonValue();
  await reading.dispose();
  // Checking the accessibility tree while the old table unmounts can delay the next frame.
  await readyRoute(s.page, route);
  actions.push({ name: `route-${route}`, ...timing, durationMs: timing.end - timing.start, method: "browser-frames" });
}

async function inspect(s, actions) {
  const opener = rows(s.page).first().getByRole("button", { name: /^Abrir execução/ });
  await opener.scrollIntoViewIfNeeded();
  actions.push(await action(s, "detail-open", () => opener.click(), async () => {
    await s.page.getByRole("dialog").getByRole("heading", { name: "Linha do tempo", exact: true }).waitFor({ state: "visible" });
  }));
  actions.push(await action(s, "detail-close", () => s.page.getByRole("dialog").getByRole("button", { name: "Fechar detalhes", exact: true }).click(), () => s.page.getByRole("dialog").waitFor({ state: "hidden" })));
}

async function search(s, term, actions) {
  const input = s.page.getByRole("textbox", { name: "Buscar execuções" });
  await input.scrollIntoViewIfNeeded();
  actions.push(await action(s, term ? "search-id" : "search-clear", () => input.fill(term), () => visibleHistory(s.page, term ? 1 : 8, term ? 1 : fixtureSize), "input"));
  if (term) await expect(rows(s.page).first()).toContainText(term);
}

async function accumulate(s, count, actions) {
  for (let loaded = 16; loaded <= count; loaded += 8) {
    const loadMore = s.page.getByRole("button", { name: "Carregar mais", exact: true });
    await loadMore.scrollIntoViewIfNeeded();
    actions.push(await action(s, `page-${loaded}`, () => loadMore.click(), () => visibleHistory(s.page, loaded)));
  }
  const ids = await rows(s.page).locator("td[data-column=executionId] small").allTextContents();
  if (ids.length !== count || new Set(ids).size !== count) throw new Error(`Page accumulation mismatch: ${ids.length}/${count}`);
  return ids;
}

async function heapSnapshot(s, label) {
  if (!args["heap-snapshots"]) return;
  const file = createWriteStream(path.join(output, label + ".heapsnapshot"), { flags: "wx" });
  const done = new Promise((resolve, reject) => { file.once("finish", resolve); file.once("error", reject); });
  const append = event => file.write(event.chunk);
  s.cdp.on("HeapProfiler.addHeapSnapshotChunk", append);
  try {
    await s.cdp.send("HeapProfiler.takeHeapSnapshot", { reportProgress: false });
  } finally {
    s.cdp.off("HeapProfiler.addHeapSnapshotChunk", append);
    file.end();
    await done;
  }
}

async function memory(s, label) {
  const natural = await s.cdp.send("Runtime.getHeapUsage");
  await s.cdp.send("HeapProfiler.collectGarbage");
  const heap = await s.cdp.send("Runtime.getHeapUsage");
  const counters = await s.cdp.send("Memory.getDOMCounters");
  const elements = await s.page.evaluate(() => document.getElementsByTagName("*").length);
  return { label, at: new Date().toISOString(), naturalHeap: natural.usedSize, heap: heap.usedSize, elements, documents: counters.documents,
    nodes: counters.nodes, listeners: counters.jsEventListeners, requests: s.network.requests.length, activeStreams: s.network.snapshot().activeStreams };
}

async function verifySession(s, label) {
  const net = s.network.snapshot();
  const raw = await s.page.evaluate(() => window.__mohsPerformance());
  const unexpected = net.requests.filter((item) => (item.status >= 400) || (item.errorText && !item.canceled));
  const issues = [];
  if (unexpected.length) issues.push({ kind: "network", requests: unexpected });
  if (net.errors.length || net.consoleErrors.length) issues.push({ kind: "javascript", errors: net.errors, console: net.consoleErrors });
  if (net.dropped || raw.dropped || raw.observerErrors.length) issues.push({ kind: "collector", dropped: net.dropped + raw.dropped, errors: raw.observerErrors });
  if (net.activeStreams !== 1) issues.push({ kind: "stream-count", actual: net.activeStreams });
  await save(`${label}-network.json`, net);
  await save(`${label}-performance.json`, raw);
  if (issues.length) { await save(`${label}-issues.json`, issues); throw new Error(`${label}: correctness/collector guardrail failed; see issues`); }
  return { requests: net.requests.length, sse: net.sse, activeStreams: net.activeStreams, dropped: net.dropped + raw.dropped, errors: 0 };
}

function flagsForBlock(block) {
  const constrained = block.budgetClass === "constrained" || block.profile === "constrained";
  const flags = block.loads.flatMap((load) => thresholdFlags(`${block.name}/${load.name}`, load.summary,
    { readyMs: constrained ? 5000 : 2500, lcpMs: 2500, cls: 0.1, blockingMs: constrained ? 600 : 200, ...(load.name.endsWith("cold") ? { jsFontBytes: 1024 * 1024 } : {}) }));
  for (const item of block.actions) flags.push(...thresholdFlags(`${block.name}/${item.name}`, item,
    { durationMs: item.name.startsWith("search-") ? (constrained ? 1200 : 600) : (constrained ? 1000 : 500) }));
  return flags;
}

async function baselineBlock(profile, name, fixture) {
  const browser = await chromium.launch({ headless: true }); browsers.add(browser);
  const block = { name, profile: profile.name, cell: profile.cell, budgetClass: profile.budgetClass, settings: profile,
    startedAt: new Date().toISOString(), browserVersion: browser.version(), loads: [], actions: [], checkpoints: [], completed: false };
  result.blocks.push(block);
  const sessions = [];
  try {
    const s = await session(browser, profile);
    sessions.push(s);
    block.networkRules = s.networkRules;
    block.loads.push(await load(s, "executions-cold", "executions"));
    block.loads.push(await load(s, "executions-warm", "executions", true));
    block.checkpoints.push(await memory(s, "initial-eight"));
    await search(s, fixture.ids[0], block.actions);
    await search(s, "", block.actions);
    await inspect(s, block.actions);
    const order = s.page.getByRole("combobox", { name: "Ordenar execuções" });
    await order.scrollIntoViewIfNeeded();
    await order.click();
    block.actions.push(await action(s, "sort-ascending", () => s.page.getByRole("option", { name: "Mais antigas", exact: true }).click(), async () => {
      await visibleHistory(s.page);
      await expect(rows(s.page).first()).toContainText(fixture.ids[0]);
    }, "pointerup"));
    block.loadedIds = await accumulate(s, rowsToLoad, block.actions);
    expect(block.loadedIds).toEqual(fixture.ids.slice(0, rowsToLoad));
    block.checkpoints.push(await memory(s, `accumulated-${rowsToLoad}`));
    await s.page.screenshot({ path: path.join(output, `${name}-history.png`), animations: "disabled" });
    for (const route of ["jobs", "runners", "rate-limits", "overview", "executions"]) await navigate(s, route, block.actions);
    block.guards = await verifySession(s, `${name}-history`);
    await s.context.close();
    const overview = await session(browser, profile);
    sessions.push(overview);
    block.loads.push(await load(overview, "overview-cold", "overview"));
    block.loads.push(await load(overview, "overview-warm", "overview", true));
    await overview.page.screenshot({ path: path.join(output, `${name}-overview.png`), animations: "disabled" });
    block.overviewGuards = await verifySession(overview, `${name}-overview`);
    await overview.context.close();
    block.completed = true;
    block.flags = flagsForBlock(block);
    result.flags.push(...block.flags);
    log(`${name} complete: ${block.actions.length} actions, ${block.flags.length} laboratory flags`);
  } catch (error) { block.error = String(error); throw error; }
  finally {
    for (const [index, s] of sessions.entries()) {
      await save(`${name}-session-${index}-network.json`, s.network.snapshot());
      if (!s.page.isClosed()) {
        await save(`${name}-session-${index}-performance.json`, await s.page.evaluate(() => window.__mohsPerformance()).catch((error) => ({ error: String(error) })));
        await s.page.screenshot({ path: path.join(output, `${name}-session-${index}-final.png`) }).catch(() => {});
      }
    }
    block.endedAt = new Date().toISOString();
    await save(`${name}.json`, block); await browser.close(); browsers.delete(browser);
  }
}

async function lifecycle(fixture) {
  const browser = await chromium.launch({ headless: true }); browsers.add(browser);
  const s = await session(browser, desktop);
  const lifecycle = { browserVersion: browser.version(), actions: [], samples: [], cycles: [], completed: false };
  result.lifecycle = lifecycle;
  try {
    await load(s, "lifecycle-initial", "executions");
    for (const route of ["overview", "runners", "rate-limits", "jobs"]) await navigate(s, route, lifecycle.actions);
    // Warm the exact same cycle before the retained baseline, including query entries/portals.
    const cycle = async (index) => {
      await navigate(s, "executions", lifecycle.actions);
      // Use the existing job filter rather than creating a test-only route or response.
      const advanced = s.page.locator("details.workspace-execution-filters");
      if (await advanced.getAttribute("open") === null) await advanced.locator("summary").click();
      if (new URL(s.page.url()).searchParams.get("window") !== "all") await s.page.getByRole("radiogroup", { name: "Agendadas no período" }).getByRole("radio", { name: "Todo o histórico" }).click();
      if (new URL(s.page.url()).searchParams.get("jobKey") !== "every-job2") {
        await s.page.getByRole("button", { name: "Filtrar por job…", exact: true }).click();
        await s.page.getByRole("combobox", { name: "Buscar jobs" }).fill("every-job2");
        await s.page.getByRole("option").filter({ hasText: "every-job2" }).click();
      }
      await visibleHistory(s.page);
      await search(s, fixture.ids[index], lifecycle.actions);
      await inspect(s, lifecycle.actions);
      await search(s, "", lifecycle.actions);
      await accumulate(s, 32, lifecycle.actions);
      await navigate(s, "overview", lifecycle.actions);
      await navigate(s, "jobs", lifecycle.actions);
    };
    await cycle(0);
    lifecycle.samples.push(await memory(s, "warm-baseline"));
    await heapSnapshot(s, "warm-baseline");
    const start = performance.now();
    for (let index = 0; index < 20; index++) {
      const scheduled = start + index * 15_000;
      if (performance.now() < scheduled) await delay(scheduled - performance.now());
      const actual = performance.now();
      await cycle(index + 1);
      lifecycle.cycles.push({ index, scheduledMs: scheduled - start, actualMs: actual - start, latenessMs: actual - scheduled, durationMs: performance.now() - actual });
      lifecycle.samples.push(await memory(s, `cycle-${index + 1}`));
      await save("lifecycle-progress.json", lifecycle);
      log(`Lifecycle ${index + 1}/20, heap ${(lifecycle.samples.at(-1).heap / 1048576).toFixed(1)} MiB`);
    }
    if (performance.now() < start + 300_000) await delay(start + 300_000 - performance.now());
    lifecycle.churnElapsedMs = performance.now() - start;
    const settleStart = performance.now();
    for (let index = 1; index <= 11; index++) {
      await delay(Math.max(0, settleStart + index * 30_000 - performance.now()));
      lifecycle.samples.push(await memory(s, `settle-${index * 30}s`));
      await save("lifecycle-progress.json", lifecycle);
      log(`Settling ${index * 30}/330 seconds`);
    }
    lifecycle.settleElapsedMs = performance.now() - settleStart;
    await heapSnapshot(s, "settled");
    lifecycle.growth = retainedGrowth(lifecycle.samples[0], lifecycle.samples.at(-1));
    lifecycle.guards = await verifySession(s, "lifecycle");
    lifecycle.completed = true;
    result.flags.push(...lifecycle.growth.flags);
    await s.page.screenshot({ path: path.join(output, "lifecycle-settled.png"), animations: "disabled" });
  } finally {
    await save("lifecycle-network-final.json", s.network.snapshot());
    await save("lifecycle-performance-final.json", await s.page.evaluate(() => window.__mohsPerformance()).catch((error) => ({ error: String(error) })));
    await save("lifecycle.json", lifecycle); await s.context.close(); await browser.close(); browsers.delete(browser);
  }
}

async function measureOverviewPhase() {
  const offsets = args["phase-order"] === "late-first" ? [1250, 250] : [250, 1250];
  const browser = await chromium.launch({ headless: true });
  browsers.add(browser);
  const observer = await browser.newPage();
  await observer.goto(origin + "/actuator/health");
  await observer.evaluate((url) => {
    window.ticks = [];
    const source = new EventSource(url);
    source.addEventListener("overview", (event) => {
      window.ticks.push({ asOf: JSON.parse(event.data).asOf, epoch: performance.timeOrigin + performance.now() });
    });
    source.onerror = () => { window.streamFailed = true; };
  }, apiBase + "/overview/stream?executionMode=invalidation");
  await observer.waitForFunction(() => window.ticks.length >= 2);
  result.phaseLoads = [];
  for (const offset of offsets) {
    const s = await session(browser, desktop);
    const index = await observer.evaluate(() => window.ticks.length);
    await observer.waitForFunction((index) => window.ticks.length > index, index, { polling: 5, timeout: 10000 });
    const anchor = await observer.evaluate((index) => window.ticks[index], index);
    await delay(Math.max(0, anchor.epoch + offset - Date.now()));
    const sample = await load(s, "overview-cold", "overview");
    const ticks = await observer.evaluate(() => {
      if (window.streamFailed) throw new Error("Reference SSE disconnected");
      return window.ticks;
    });
    const guards = await verifySession(s, 'phase-' + offset);
    const net = s.network.snapshot();
    const events = net.sseEvents.filter(e => Number.isFinite(Date.parse(e.asOf)));
    const second = events.find(e => e.asOf !== events[0]?.asOf);
    const req = net.requests.find(r => r.id === second?.requestId);
    const secondMs = req && (second.timestamp - req.start) * 1000 + req.wallTime * 1000 - sample.raw.timeOrigin;
    const observedOffset = sample.raw.timeOrigin - anchor.epoch;
    const readyMs = sample.summary.readyMs;
    const record = { offset, observedOffset, anchor, ticks, guards, summary: sample.summary, secondMs, secondAsOf: second?.asOf,
      afterSecondMs: readyMs - secondMs };
    result.phaseLoads.push(record);
    await save("phase.json", result.phaseLoads);
    if (!Number.isFinite(secondMs) || secondMs < 0 || secondMs > readyMs || ticks[index + 1]?.asOf !== second.asOf)
      throw new Error("Second reading or reference correlation failed");
    result.flags.push(...thresholdFlags("phase-" + offset, { offsetError: Math.abs(observedOffset - offset), readyMs }, { offsetError: 75, readyMs: 2500 }));
    await s.context.close();
  }
  await browser.close();
  browsers.delete(browser);
}

await checkPort();
await mkdir(path.dirname(output), { recursive: true });
await mkdir(output); // Refuse to overwrite an indexed attempt, even after an earlier failure.
try {
  await provenance();
  let previousCpu = os.cpus();
  hostTimer = setInterval(() => {
    const currentCpu = os.cpus();
    const deltas = currentCpu.map((cpu, index) => ({ idle: cpu.times.idle - previousCpu[index].times.idle,
      total: Object.values(cpu.times).reduce((a, b) => a + b, 0) - Object.values(previousCpu[index].times).reduce((a, b) => a + b, 0) }));
    result.hostSamples.push({ at: new Date().toISOString(), cpuPercent: 100 * (1 - deltas.reduce((a, b) => a + b.idle, 0) / deltas.reduce((a, b) => a + b.total, 0)), freeMemory: os.freemem() });
    previousCpu = currentCpu;
  }, 2000);
  await startBackend();
  const fixture = await seed();
  if (activityPrefetch) {
    const { traceColdLoad } = await import("./lcp-trace.mjs");
    const intervals = intervalRows ? await import("./interval-rows.mjs") : null;
    const { measureActivityOpening, verifyVisibilityRefresh } = await import("./activity-prefetch.mjs");
    for (const hours of args.replica === "1" ? [1, 6, 24] : [24, 6, 1]) {
      const label = "overview-" + hours + "h";
      const browser = await chromium.launch({ headless: true });
      browsers.add(browser);
      const s = await session(browser, mobile);
      if (intervals) await s.context.addInitScript(intervals.observeHistoryText, args.coverage === "complete");
      const measured = await measureActivityOpening(s,
        () => traceColdLoad(s, () => load(s, "overview-cold", "overview"), save, label),
        hours, apiBase, args.coverage === "complete");
      const block = { name: label, profile: mobile.name, browserVersion: browser.version(), loads: [measured.load], actions: [],
        activity: measured.activity, observation: measured.observation, guards: await verifySession(s, label), completed: true };
      block.flags = flagsForBlock(block);
      result.blocks.push(block);
      result.flags.push(...block.flags);
      if (intervals) {
        block.intervals = await intervals.checkIntervals(s.page, measured.body, apiBase, args.variant === "candidate");
      } else if (hours === 6) {
        await verifyVisibilityRefresh(s.page, apiBase + "/overview/activity?window=6h");
        result.visibilityRefresh = true;
      }
      await save("progress.json", result);
      await browser.close();
      browsers.delete(browser);
      log(label + ": LCP " + measured.load.summary.lcpMs + " ms");
    }
    const browser = await chromium.launch({ headless: true });
    browsers.add(browser);
    const s = await session(browser, desktop);
    await s.page.goto(origin + uiPath + "/jobs");
    await readyRoute(s.page, "jobs");
    await painted(s.page);
    const activityCalls = s.network.requests.filter(r => new URL(r.url).pathname === apiPath + "/overview/activity").length;
    if (activityCalls) throw new Error("Direct Jobs load requested activity");
    result.jobsActivityCalls = activityCalls;
    await browser.close();
    browsers.delete(browser);
  } else if (lcp || preload || packagedExecutions || responsePaint) {
    const { traceColdLoad } = await import("./lcp-trace.mjs");
    const hint = preload ? await import("./route-preload.mjs") : null;
    if (hint && sha(await readFile(path.join(output, "application.jar"))) !== hint.frozenPreloadJar) throw new Error("Preload targets belong to a different JAR");
    const routes = ["executions", "overview", "overview", "executions", "executions", "overview"];
    const responseProbe = responsePaint ? await import("./overview-response.mjs") : null;
    const openings = responseProbe ? responseProbe.responseOpenings(mode.endsWith("-reverse")) : dependencyPreload ? hint.dependencyOpenings(pilot) : hint ? hint.preloadOpenings(pilot) :
      routes.slice(0, pilot ? 2 : 6).map((route, index) => ({ route, label: `L${index + 1}-${route}` }));
    for (const opening of openings) {
      const { label, route } = opening;
      const browser = await chromium.launch({ headless: true }); browsers.add(browser);
      const s = await session(browser, mobile);
      if (responseProbe) await s.context.addInitScript(responseProbe.measureRecentResponse, {
        endpoint: apiBase + "/executions/browse?order=DESC&size=5", delayMs: opening.delayMs,
      });
      if (hint) await hint.installRouteHint(s.context, opening, uiPath);
      const { load: reading, observation } = await traceColdLoad(s, () => load(s, route + "-cold", route), save, label);
      const loads = [reading];
      if (packagedExecutions) loads.push(await load(s, route + "-warm", route, true));
      const block = { name: label, profile: mobile.name, browserVersion: browser.version(), loads, actions: [],
        observation, guards: await verifySession(s, label), completed: true };
      if (responseProbe) {
        const recent = await s.page.evaluate(() => performance.getEntriesByName("mohs-recent-delivered").map(e => e.detail));
        const count = await s.page.getByRole("table", { name: "Últimas execuções" }).locator("tbody tr").count();
        if (recent.length !== 1 || recent[0] !== 5 || count !== 5) throw new Error(label + ": incomplete recent list");
        block.recentRows = count;
      }
      block.flags = flagsForBlock(block);
      result.blocks.push(block);
      result.flags.push(...block.flags);
      await save("progress.json", result);
      await browser.close(); browsers.delete(browser);
      log(`${label}: LCP ${reading.summary.lcpMs} ms`);
    }
  } else if (phase) await measureOverviewPhase();
  else if (mode === "lifecycle") await lifecycle(fixture);
  else {
    const order = factorial ? factorialOrder(pilot) : pilot || comparison ? [[desktop, pilot ? "pilot-desktop" : "desktop"], [mobile, pilot ? "pilot-constrained" : "constrained"]] : [[desktop, "D1"], [mobile, "M1"], [mobile, "M2"], [desktop, "D2"], [desktop, "D3"], [mobile, "M3"]];
    for (const [profile, name] of order) { log(`Starting ${name}`); await baselineBlock(profile, name, fixture); await save("progress.json", result); }
  }
  if (packagedExecutions) {
    const { measureHtml } = await import("./html-serving-probe.mjs");
    await save("html-serving.json", await measureHtml(origin + uiPath + "/executions", server.pid));
  }
  if (assets) {
    log("Starting fixed asset-serving probe");
    const browser = await chromium.launch({ headless: true }); browsers.add(browser);
    const live = await session(browser, desktop);
    await live.page.goto(origin + uiPath + "/"); await readyRoute(live.page, "overview");
    result.assetProbe = await assetProbe({ output, repo, origin, uiPath, apiBase, variant: args.variant, blocks: result.blocks, java: args.java, pid: server.pid, fixtureSize,
      submit: (key) => api("/jobs/every-job2/schedule", { method: "POST", headers: { "Content-Type": "application/json", "Idempotency-Key": key }, body: JSON.stringify({ payload: {} }) }),
      completed: async (count) => { const page = await api("/executions/browse?jobKey=every-job2&size=8"); return page.total === count && page.countsByStatus.SUCCEEDED === count; } });
    result.assetProbe.liveGuards = await verifySession(live, "asset-probe-live");
    await live.context.close(); await browser.close(); browsers.delete(browser);
    await save("asset-probe.json", result.assetProbe);
  }
  result.completed = true;
} catch (error) {
  result.error = error.stack ?? String(error);
  process.exitCode = 1;
  log(`FAILED: ${result.error}`);
} finally {
  clearInterval(hostTimer);
  for (const browser of browsers) await browser.close();
  if (assets && server && server.exitCode === null) {
    try {
      const jcmd = path.join(path.dirname(args.java), "jcmd.exe");
      for (const command of ["Thread.print", "JFR.check"]) await writeFile(path.join(output, `${command}.txt`), execFileSync(jcmd, [String(server.pid), command]));
      await writeFile(path.join(output, "JFR.dump.txt"), execFileSync(jcmd, [String(server.pid), "JFR.dump", "name=mohs-assets", `filename=${path.join(output, "recording.jfr")}`]));
    } catch (error) { result.diagnosticError = String(error); result.completed = false; process.exitCode = 1; }
  }
  if (server) { server.kill(); result.backendExit = await serverExit; }
  if (processSampler) { await delay(2100); if (processSampler.exitCode === null) processSampler.kill(); }
  result.endedAt = new Date().toISOString();
  await save("result.json", result);
  const grouped = {};
  for (const block of result.blocks) for (const item of [...block.actions.map((action) => ({ name: action.name, ms: action.durationMs })), ...block.loads.map((load) => ({ name: load.name, ms: load.summary.readyMs }))]) {
    const key = `${block.profile}/${item.name}`;
    (grouped[key] ??= []).push(item.ms);
  }
  await save("summary.json", { mode, completed: result.completed, error: result.error, blocks: result.blocks.map(({ name, completed, flags, error }) => ({ name, completed, flags: flags?.length, error })),
    durations: Object.fromEntries(Object.entries(grouped).map(([key, values]) => [key, distribution(values)])), flags: result.flags, lifecycle: result.lifecycle?.growth,
    hostCpuPercent: distribution(result.hostSamples.map((sample) => sample.cpuPercent)) });
  log(`Finished ${mode}: complete=${result.completed}, flags=${result.flags.length}; owned backend stopped`);
}
