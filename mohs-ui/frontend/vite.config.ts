import path from "node:path";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";
import { precompressAssets } from "./precompress-assets.ts";
import { executionsPreload } from "./executions-preload.ts";

// Dashboard for Mohs' operational REST API (default mohs.api.base-path = "/api/mohs/v1").
// The build output is copied onto mohs-ui's classpath by Maven (see mohs-ui/pom.xml), and Spring
// Boot serves it as a static resource under /mohs-ui, on the same origin as the API.
export default defineConfig({
  // The host supplies <base href="{context}/mohs-ui/"> for deep links and custom contexts.
  base: "./",
  plugins: [react(), tailwindcss(), executionsPreload(), precompressAssets()],
  resolve: {
    alias: [
      // find must require the trailing slash — a bare "@" key prefix-matches Vite's own internal
      // specifiers ("@vite/client", "@react-refresh"), which breaks HMR.
      { find: /^@\//, replacement: path.resolve(import.meta.dirname, "./src") + "/" },
    ],
  },
  server: {
    proxy: {
      // Covers /overview/stream too: Vite's proxy forwards SSE without buffering, so a dashboard
      // running under `npm run dev` receives frames exactly as it would when served from the jar.
      "/api/mohs": "http://localhost:8080",
    },
  },
  build: {
    outDir: "dist",
    emptyOutDir: true,
    // Keep unicode-range font subsets on demand, including the small ones.
    assetsInlineLimit: file => /\.woff2?$/i.test(file) ? false : undefined,
    // assetsDir stays at Vite's default "assets/": the starter serves /mohs-ui/assets/** as immutable
    // (a missing one is a 404) and everything else as no-cache with the SPA fallback — moving the
    // hashed files out of it would silently hand them to the fallback again.
  },
});
