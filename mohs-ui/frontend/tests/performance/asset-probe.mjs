import { request, Agent } from "node:http";
import { readFile, writeFile } from "node:fs/promises";
import { createHash, randomUUID } from "node:crypto";
import { gunzipSync } from "node:zlib";
import { execFileSync } from "node:child_process";
import { setTimeout as delay } from "node:timers/promises";
import path from "node:path";

const hash = (body) => createHash("sha256").update(body).digest("hex");
export const quantiles = (values) => {
  const sorted = values.toSorted((a, b) => a - b);
  const at = (p) => sorted.length ? sorted[Math.max(0, Math.ceil(p * sorted.length) - 1)] : null;
  return { n: sorted.length, min: sorted[0] ?? null, p50: at(.5), p95: at(.95), p99: at(.99), max: sorted.at(-1) ?? null };
};

export function processSnapshot(pid) {
  const script = `$p=Get-Process -Id ${pid}; [pscustomobject]@{at=[DateTime]::UtcNow.ToString('o');cpuMs=$p.TotalProcessorTime.TotalMilliseconds;workingSet=$p.WorkingSet64;privateBytes=$p.PrivateMemorySize64;threads=$p.Threads.Count}|ConvertTo-Json -Compress`;
  return JSON.parse(execFileSync("powershell.exe", ["-NoProfile", "-Command", script], { windowsHide: true }).toString());
}

export function heapUsedBytes(info) {
  const used = /\bheap[^\r\n]*\bused\s+(\d+)K\b/.exec(info);
  if (!used) throw new Error(`Unrecognized heap checkpoint: ${info}`);
  return Number(used[1]) * 1024;
}

export function heapCheckpoint(java, pid) {
  const jcmd = path.join(path.dirname(java), "jcmd.exe");
  const gc = execFileSync(jcmd, [String(pid), "GC.run"], { windowsHide: true }).toString();
  const info = execFileSync(jcmd, [String(pid), "GC.heap_info"], { windowsHide: true }).toString();
  return { at: new Date().toISOString(), usedBytes: heapUsedBytes(info), gc, info };
}

export async function assetProbe({ output, repo, origin, uiPath, apiBase, variant, blocks, java, pid, submit, completed, fixtureSize }) {
  const result = { completed: false, variant, stages: [], jobs: [], errors: [], saturation: 0 };
  const agent = new Agent({ keepAlive: true, maxSockets: 8 });
  const resources = blocks.flatMap((block) => block.loads.flatMap((load) => load.resources));
  const select = (regex) => {
    const found = resources.find((resource) => regex.test(new URL(resource.url).pathname));
    if (!found) throw new Error(`Missing probe asset ${regex}`);
    return found.url;
  };
  const urls = { entry: select(/\/index-[^/]+\.js$/), chart: select(/\/ExecutionActivityChart-[^/]+\.js$/), css: select(/\/index-[^/]+\.css$/), api: `${apiBase}/overview` };
  const expected = {};
  for (const [name, url] of Object.entries(urls)) if (name !== "api") {
    const file = new URL(url).pathname.slice(uiPath.length + 1);
    expected[name] = hash(await readFile(path.join(repo, "mohs-ui/frontend/dist", file)));
  }
  result.assets = { urls, decodedHashes: expected };
  const raw = (url, headers = { "Accept-Encoding": "gzip" }, method = "GET") => new Promise((resolve, reject) => {
    const started = performance.now();
    const req = request(url, { agent, headers, method, timeout: 5000 }, (response) => {
      const chunks = []; let bytes = 0;
      response.on("data", (chunk) => { bytes += chunk.length; if (bytes > 2 * 1024 * 1024) req.destroy(new Error("Response exceeds probe bound")); else chunks.push(chunk); });
      response.on("error", reject);
      response.on("end", () => resolve({ status: response.statusCode, headers: response.headers, body: Buffer.concat(chunks), durationMs: performance.now() - started }));
    });
    req.on("timeout", () => req.destroy(new Error("Probe response timeout")));
    req.on("error", reject); req.end();
  });
  const check = (condition, label) => { if (!condition) throw new Error(`Packaged resource contract: ${label}`); };
  const contract = async () => {
    result.contract = [];
    for (const [accept, encoding, status] of [[null, null, 200], ["", null, 200], ["gzip", "gzip", 200], ["gzip;q=0", null, 200],
      ["*", "gzip", 200], ["identity;q=1,gzip;q=0.5", null, 200], ["gzip;q=0, *;q=1", null, 200], ["identity;q=0,gzip;q=0", null, 406]]) {
      const response = await raw(urls.entry, accept === null ? {} : { "Accept-Encoding": accept });
      check(response.status === status, `status for ${accept}`);
      check((response.headers.vary ?? "").toLowerCase().includes("accept-encoding"), `Vary for ${accept}`);
      if (status === 200) {
        check((response.headers["content-encoding"] ?? null) === encoding, `encoding for ${accept}`);
        check(Number(response.headers["content-length"]) === response.body.length, `length for ${accept}`);
        check(hash(encoding ? gunzipSync(response.body) : response.body) === expected.entry, `body for ${accept}`);
      }
      result.contract.push({ accept, status: response.status, encoding: response.headers["content-encoding"] ?? null, vary: response.headers.vary });
    }
    const full = await raw(urls.entry);
    const head = await raw(urls.entry, { "Accept-Encoding": "gzip" }, "HEAD");
    check(head.status === 200 && head.body.length === 0 && Number(head.headers["content-length"]) === full.body.length && head.headers["content-encoding"] === "gzip", "HEAD");
    result.contract.push({ kind: "HEAD", status: head.status, contentLength: head.headers["content-length"], encoding: head.headers["content-encoding"], bodyBytes: head.body.length });
    const range = await raw(urls.entry, { "Accept-Encoding": "gzip", Range: "bytes=0-9" });
    check(range.status === 206 && range.body.equals(full.body.subarray(0, 10)), "range");
    result.contract.push({ kind: "range", status: range.status, bodyBytes: range.body.length, matchesPrefix: true });
    for (const encoding of ["gzip", "identity"]) {
      const cached = await raw(urls.entry, { "Accept-Encoding": encoding, "If-Modified-Since": full.headers["last-modified"] });
      check(cached.status === 304 && (cached.headers.vary ?? "").toLowerCase().includes("accept-encoding"), `304/${encoding}`);
      result.contract.push({ kind: `304/${encoding}`, status: cached.status, vary: cached.headers.vary });
    }
    const missing = await raw(`${origin}${uiPath}/assets/missing-asset.js`);
    check(missing.status === 404, "missing asset 404");
    result.contract.push({ kind: "missing asset", status: missing.status });
    const page = await raw(`${origin}${uiPath}/jobs`);
    check(page.status === 200 && !page.headers["content-encoding"] && page.headers["cache-control"] === "no-store", "uncached identity HTML");
    check(page.body.toString().includes(`"apiBase":"${new URL(apiBase).pathname}"`) && page.body.toString().includes(`<base href="${uiPath}/">`), "host bootstrap paths");
    result.contract.push({ kind: "HTML", status: page.status, encoding: page.headers["content-encoding"] ?? null, cacheControl: page.headers["cache-control"], expectedApiBase: new URL(apiBase).pathname, expectedUiBase: uiPath });
    result.contractChecks = 14;
  };
  const stage = async (name, count, withJobs) => {
    const data = { name, count, rate: 50, startedAt: new Date().toISOString(), requests: [], scheduledJobs: [], saturation: 0 };
    result.stages.push(data);
    const start = performance.now(), pending = new Set();
    const jobs = withJobs ? (async () => {
      for (let index = 0; index < 40; index++) {
        await delay(Math.max(0, start + index * 500 - performance.now()));
        const sentAt = new Date().toISOString(), scheduledLagMs = performance.now() - start - index * 500;
        try { const receipt = await submit(`asset-probe-${randomUUID()}`); result.jobs.push(receipt); data.scheduledJobs.push({ index, sentAt, scheduledLagMs, receipt }); }
        catch (error) { result.errors.push(String(error)); }
      }
    })() : Promise.resolve();
    for (let index = 0; index < count; index++) {
      await delay(Math.max(0, start + index * 20 - performance.now()));
      if (pending.size >= 8) { data.saturation++; result.saturation++; await Promise.race(pending); }
      const kind = index % 20 < 16 ? "entry" : index % 20 < 18 ? "chart" : index % 20 === 18 ? "css" : "api";
      const record = { index, kind, sentAt: new Date().toISOString(), schedulingLagMs: performance.now() - start - index * 20 };
      data.requests.push(record);
      const task = (async () => {
        try {
          const response = await raw(urls[kind]);
          const encoding = response.headers["content-encoding"] ?? null;
          Object.assign(record, { endedAt: new Date().toISOString(), durationMs: response.durationMs, status: response.status,
            encoding, bodyBytes: response.body.length, contentLength: response.headers["content-length"] ?? null });
          if (response.status !== 200) throw new Error(`HTTP ${response.status}`);
          if (kind !== "api") {
            if (encoding !== (variant === "candidate" ? "gzip" : null)) throw new Error(`Wrong encoding: ${encoding}`);
            record.decodedHash = hash(encoding === "gzip" ? gunzipSync(response.body) : response.body);
            if (record.decodedHash !== expected[kind]) throw new Error("Decoded body mismatch");
          } else {
            if (encoding !== null) throw new Error("API encoding changed");
            JSON.parse(response.body);
          }
        } catch (error) { record.error = String(error); result.errors.push(String(error)); }
      })().finally(() => pending.delete(task));
      pending.add(task);
    }
    await Promise.all([...pending, jobs]);
    data.elapsedMs = performance.now() - start;
    data.endedAt = new Date().toISOString();
    data.throughput = data.requests.length / (data.elapsedMs / 1000);
    data.staticLatency = quantiles(data.requests.filter((item) => item.kind !== "api" && !item.error).map((item) => item.durationMs));
    data.apiLatency = quantiles(data.requests.filter((item) => item.kind === "api" && !item.error).map((item) => item.durationMs));
    data.schedulingLag = quantiles(data.requests.map((item) => item.schedulingLagMs));
  };
  try {
    if (variant === "candidate") await contract();
    await stage("warmup", 500, false);
    result.heapBefore = heapCheckpoint(java, pid);
    result.processBefore = processSnapshot(pid);
    await stage("measured", 1000, true);
    result.processAfter = processSnapshot(pid);
    result.heapAfter = heapCheckpoint(java, pid);
    const deadline = performance.now() + 30_000;
    while (performance.now() < deadline && !(await completed(fixtureSize + 40))) await delay(100);
    result.completedJobs = await completed(fixtureSize + 40);
    if (result.errors.length || !result.completedJobs || new Set(result.jobs.map((job) => job.executionId)).size !== 40) throw new Error("Asset probe correctness failed");
    result.completed = true;
    return result;
  } finally {
    agent.destroy();
    await writeFile(path.join(output, "asset-probe.json"), JSON.stringify(result, null, 2) + "\n");
  }
}
