import { readFile } from "node:fs/promises";
import path from "node:path";

// The first name is the full run. A pilot or reversed run shares its family's instruments.
const families = [
  ["runtime", "browser-runtime", ["baseline", "pilot", "lifecycle"]],
  ["factorial", "browser-factorial", ["factorial", "factorial-pilot"]],
  ["assets", "asset-compression", ["assets", "assets-pilot"]],
  ["route", "overview-route", ["route", "route-pilot"]],
  ["phase", "overview-phase", ["phase", "phase-pilot"]],
  ["lcp", "mobile-lcp", ["lcp", "lcp-pilot"]],
  ["preload", "route-preload", ["preload", "preload-pilot"]],
  ["preload", "dependency-preload", ["dependency-preload", "dependency-preload-pilot"]],
  ["packaged-executions", "packaged-executions-preload", ["packaged-executions"]],
  ["response-paint", "overview-response-paint", ["response-paint", "response-paint-reverse"]],
  ["activity-prefetch", "overview-activity-prefetch", ["activity-prefetch"]],
  ["activity-prefetch", "overview-interval-rows", ["interval-rows"]],
];

export function collectionMode(name) {
  for (const [family, directory, names] of families) {
    if (names.includes(name)) {
      return { family, protocol: `${directory}/experiment.md`, pilot: name.endsWith("pilot") };
    }
  }
  throw new Error(`Unknown collection mode: ${name}`);
}

export async function readProtocol(repo, protocol, override) {
  const source = override === undefined
    ? path.join(repo, "docs/reviews/performance", protocol)
    : path.resolve(override);
  try {
    const bytes = await readFile(source);
    return { source, bytes };
  } catch (cause) {
    throw new Error(`Cannot read campaign protocol at ${source}. Supply --protocol=<readable file>.`, { cause });
  }
}
