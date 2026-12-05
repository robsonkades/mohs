import type { Plugin } from "vite";

export function executionsPreload(): Plugin {
  return {
    name: "mohs-executions-preload",
    apply: "build",
    generateBundle(_, bundle) {
      const chunks = Object.values(bundle).filter(output => output.type === "chunk");
      const entry = chunks.find(chunk => chunk.isEntry && chunk.facadeModuleId?.endsWith("/index.html"));
      const page = chunks.find(chunk => chunk.moduleIds.some(id => id.replaceAll("\\", "/").endsWith("/src/pages/ExecutionsPage.tsx")));
      if (!entry || !page) throw new Error("Missing dashboard entry or ExecutionsPage in build output");

      const seen = new Set<string>();
      function visit(file: string, files: string[]) {
        const chunk = bundle[file];
        if (seen.has(file) || chunk?.type !== "chunk") return;
        seen.add(file);
        files.push(file);
        for (const dependency of chunk.imports) visit(dependency, files);
      }
      // Seed the visited set with the modules already loaded by the shell.
      visit(entry.fileName, []);
      const files: string[] = [];
      visit(page.fileName, files);
      const links = files.map(file => {
        if (!/^assets\/[\w.-]+\.js$/.test(file)) throw new Error("Unexpected dashboard chunk path: " + file);
        return `<link rel="modulepreload" crossorigin href="./${file}">`;
      });
      this.emitFile({ type: "asset", fileName: "executions-preload.txt", source: links.join("\n") });
    },
  };
}
