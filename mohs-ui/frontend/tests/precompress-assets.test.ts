import test from "node:test";
import assert from "node:assert/strict";
import { gunzipSync } from "node:zlib";
import { mkdtemp, mkdir, readFile, writeFile, readdir, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { precompressAssets } from "../precompress-assets.ts";

test("build compresses final written JS/CSS bytes after bundler rewrites, deterministically", async () => {
  const js = 'export const label = "Execuções — Olá";\n' + "// immutable content\n".repeat(100);
  const css = Buffer.from(".status { color: green; }\n".repeat(100));
  const bundle = {
    "assets/page-123.js": { type: "chunk", code: js },
    "assets/index-456.css": { type: "asset", source: css },
    "assets/tiny-789.js": { type: "chunk", code: "void 0;" },
    "assets/font.woff2": { type: "asset", source: css },
    "index.html": { type: "asset", source: js },
    "config.js": { type: "chunk", code: js },
  };
  const directory = await mkdtemp(path.join(tmpdir(), "mohs-precompress-test-"));
  const generate = async () => {
    const hook = precompressAssets().writeBundle;
    assert.ok(typeof hook === "function");
    await hook.call({} as never, { dir: directory }, bundle as never);
  };
  try {
    await mkdir(path.join(directory, "assets"));
    const finalJs = `const preload = ["./page-123.js"];\n${js}`;
    for (const [file, output] of Object.entries(bundle)) await writeFile(path.join(directory, file), "code" in output ? output.code! : output.source!);
    await writeFile(path.join(directory, "assets/page-123.js"), finalJs);
    await generate();
    assert.deepEqual((await readdir(path.join(directory, "assets"))).filter((file) => file.endsWith(".gz")).sort(), ["index-456.css.gz", "page-123.js.gz"]);
    const first = await readFile(path.join(directory, "assets/page-123.js.gz"));
    assert.deepEqual(gunzipSync(first), Buffer.from(finalJs));
    assert.deepEqual(gunzipSync(await readFile(path.join(directory, "assets/index-456.css.gz"))), css);
    assert.equal(first.readUInt32LE(4), 0); // No build timestamp in the gzip header.
    await generate();
    assert.deepEqual(await readFile(path.join(directory, "assets/page-123.js.gz")), first);
    assert.equal(await readFile(path.join(directory, "assets/page-123.js"), "utf8"), finalJs);
    assert.deepEqual(await readFile(path.join(directory, "assets/index-456.css")), css);
  } finally {
    assert.ok(path.resolve(directory).startsWith(path.resolve(tmpdir()) + path.sep));
    assert.ok(path.basename(directory).startsWith("mohs-precompress-test-"));
    await rm(directory, { recursive: true });
  }
});
