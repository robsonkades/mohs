import { createServer } from "node:http";
import { readFile } from "node:fs/promises";
import { resolve, extname, sep } from "node:path";

// Test-only host for the two production bundles. No proxy or connection to a real backend.
const root = resolve(import.meta.dirname, "../..");
const appRoot = resolve(root, "dist");
const prototypeRoot = resolve(root, "dist-prototype");
const appHtml = await readFile(resolve(appRoot, "index.html"), "utf8");
const prototypeHtml = await readFile(resolve(prototypeRoot, "prototype/index.html"), "utf8");
// Recharts caches tick widths on mount. Load the axis font before starting the reference app.
const referenceHtml = prototypeHtml.replace(
  /<script\b[^>]*\btype="module"[^>]*\bsrc="([^"]+)"[^>]*><\/script>/,
  (_, entry) => `<script type="module">
    await document.fonts.load('400 11px Geist');
    await import(${JSON.stringify(entry)});
  </script>`,
);
if (referenceHtml === prototypeHtml) throw new Error("Missing prototype module entry in the browser test build");
const mounts = [
  { uiBase: "/mohs-ui", apiBase: "/api/mohs/v1" },
  { uiBase: "/tenant/ops", apiBase: "/tenant/services/scheduler" },
];
const types = { ".js": "text/javascript", ".css": "text/css", ".html": "text/html", ".svg": "image/svg+xml", ".woff": "font/woff", ".woff2": "font/woff2", ".png": "image/png" };

createServer(async (req, res) => {
  try {
    const pathname = decodeURIComponent(new URL(req.url, "http://localhost").pathname);
    if (pathname === "/health") { res.end("browser-test-host"); return; }
    if (pathname === "/prototype/index.html") {
      res.writeHead(200, { "Content-Type": "text/html" });
      res.end(referenceHtml);
      return;
    }
    if (mounts.some((mount) => pathname === `${mount.apiBase}/overview/stream`)) {
      res.writeHead(200, { "Content-Type": "text/event-stream", "Cache-Control": "no-cache" });
      const send = () => res.write(`event: overview\ndata: ${JSON.stringify({ asOf: "2026-11-15T17:32:20Z", data: {
        executionCountsByStatus: { RUNNING: 1, ENQUEUED: 1, RETRY_WAITING: 0 },
        throughput: { window: "PT1M", succeeded: 8, failed: 1, ratePerSecond: 0.15 },
        recent: { window: "PT10S", succeeded: 1, failed: 0, ratePerSecond: 0.1 },
      } })}\n\n`);
      send();
      const timer = setInterval(send, 1000);
      res.on("close", () => clearInterval(timer));
      return;
    }
    const mount = mounts.find(({ uiBase }) => pathname === uiBase || pathname.startsWith(`${uiBase}/`));
    const isAsset = /\.[a-z0-9]+$/i.test(pathname);
    if (mount && !isAsset) {
      const config = { ...mount, csrfHeaderName: "X-CSRF-TEST", csrfToken: "browser-fixture", nodeLeaseTtlSeconds: 15 };
      res.setHeader("Content-Type", "text/html");
      res.end(appHtml.replace("<head>", `<head><base href="${mount.uiBase}/"><script id="mohs-config" type="application/json">${JSON.stringify(config)}</script>`));
      return;
    }
    const directory = mount ? appRoot : prototypeRoot;
    const relative = mount ? pathname.slice(mount.uiBase.length) : pathname;
    const file = resolve(directory, `.${relative}`);
    if (!file.startsWith(directory + sep)) { res.writeHead(403).end(); return; }
    const content = await readFile(file);
    res.setHeader("Content-Type", types[extname(file)] ?? "application/octet-stream");
    res.end(content);
  } catch { res.writeHead(404).end("Not found in the browser test host"); }
}).listen(4179, "127.0.0.1");
