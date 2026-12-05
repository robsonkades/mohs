import path from "node:path";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// A separate entry and build: the design study never replaces the operational dashboard.
export default defineConfig({
  base: "./",
  plugins: [react()],
  build: {
    outDir: "dist-prototype",
    emptyOutDir: true,
    rolldownOptions: { input: path.resolve(import.meta.dirname, "prototype/index.html") },
  },
});
