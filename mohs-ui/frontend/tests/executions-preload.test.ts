import assert from "node:assert/strict";
import test from "node:test";
import { executionsPreload } from "../executions-preload.ts";

test("execution hints use the emitted filenames and omit shell, dynamic and unrelated chunks", () => {
  function chunk(name: string, id: string, imports: string[]) {
    const fileName = `assets/${name}-example.js`;
    return [fileName, { type: "chunk", fileName, isEntry: name === "shell", facadeModuleId: id,
      moduleIds: [id], imports, dynamicImports: ["assets/calendar-example.js"] }] as const;
  }
  const bundle = Object.fromEntries([
    chunk("shell", "/project/index.html", ["assets/common-example.js"]),
    chunk("common", "/project/common.ts", []),
    chunk("history", "/project/src/pages/ExecutionsPage.tsx", ["assets/common-example.js", "assets/table-example.js"]),
    chunk("table", "/project/table.tsx", ["assets/history-example.js", "assets/icons-example.js"]),
    chunk("icons", "/project/icons.ts", []),
    chunk("calendar", "/project/calendar.ts", []),
    chunk("jobs", "/project/jobs.ts", []),
  ]);
  const emitted: { type: "asset"; fileName: string; source: string }[] = [];
  const hook = executionsPreload().generateBundle;
  assert.ok(typeof hook === "function");
  hook.call({ emitFile: (file: typeof emitted[number]) => emitted.push(file) } as never, {} as never, bundle as never, true);
  assert.deepEqual(emitted, [{ type: "asset", fileName: "executions-preload.txt", source: ["history", "table", "icons"]
    .map(name => `<link rel="modulepreload" crossorigin href="./assets/${name}-example.js">`).join("\n") }]);
});
