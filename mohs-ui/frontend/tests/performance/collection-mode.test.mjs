import assert from "node:assert/strict";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import test from "node:test";
import { collectionMode, readProtocol } from "./collection-mode.mjs";

test("each campaign selects its instruments, protocol and sample size", () => {
  const cases = [
    ["pilot baseline lifecycle", "runtime", "browser-runtime"],
    ["factorial factorial-pilot", "factorial", "browser-factorial"],
    ["assets assets-pilot", "assets", "asset-compression"],
    ["route route-pilot", "route", "overview-route"],
    ["phase phase-pilot", "phase", "overview-phase"],
    ["lcp lcp-pilot", "lcp", "mobile-lcp"],
    ["preload preload-pilot", "preload", "route-preload"],
    ["dependency-preload dependency-preload-pilot", "preload", "dependency-preload"],
    ["packaged-executions", "packaged-executions", "packaged-executions-preload"],
    ["response-paint response-paint-reverse", "response-paint", "overview-response-paint"],
    ["activity-prefetch", "activity-prefetch", "overview-activity-prefetch"],
    ["interval-rows", "activity-prefetch", "overview-interval-rows"],
  ];
  for (const [names, family, directory] of cases) {
    for (const name of names.split(" ")) {
      assert.deepEqual(collectionMode(name), {
        family, protocol: directory + "/experiment.md", pilot: name === "pilot" || name.endsWith("-pilot"),
      }, name);
    }
  }
  assert.throws(() => collectionMode("phase-unknown"), /Unknown collection mode/);
});

test("a checkout without local reviews accepts a supplied protocol", async (context) => {
  const checkout = await mkdtemp(path.join(tmpdir(), "mohs-protocol-"));
  context.after(() => rm(checkout, { recursive: true, force: true }));
  const { protocol } = collectionMode("pilot");
  await assert.rejects(readProtocol(checkout, protocol), /Supply --protocol/);

  const source = path.join(checkout, "pilot-plan.md");
  await writeFile(source, "32 receipts\n");
  const captured = await readProtocol(checkout, protocol, source);
  assert.equal(captured.source, source);
  assert.equal(captured.bytes.toString(), "32 receipts\n");
});
