import { gzipSync } from "node:zlib";
import { readFile, writeFile } from "node:fs/promises";
import path from "node:path";
import type { Plugin } from "vite";

// Add representations of the final hashed files without changing their identity bytes or names.
export function precompressAssets(): Plugin {
  return {
    name: "mohs-precompressed-assets",
    apply: "build",
    async writeBundle(options, bundle) {
      if (!options.dir) throw new Error("Mohs asset compression requires a directory output");
      const directory = path.resolve(options.dir);
      // Vite still rewrites preload tables and CSS in generateBundle. Read only after writing.
      for (const fileName of Object.keys(bundle)) {
        if (!/^assets\/.+\.(?:js|css)$/.test(fileName)) continue;
        const file = path.resolve(directory, fileName);
        if (!file.startsWith(directory + path.sep)) throw new Error("Asset escapes the build output");
        const original = await readFile(file);
        const encoded = gzipSync(original, { level: 6 });
        if (encoded.length < original.length) {
          await writeFile(`${file}.gz`, encoded);
        }
      }
    },
  };
}
