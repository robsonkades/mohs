import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { RouterProvider } from "@tanstack/react-router";
import { router } from "./router";
import { runtimeConfig } from "./lib/runtimeConfig";
import { preferenceKey } from "./lib/uiPreferences";
import "./index.css";

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 10_000,
      retry: 1,
      // Refetching on focus is React Query's answer to "the tab was away and the data may be
      // old". This app answers that itself, in useLiveUpdates: coming back to the tab reopens the
      // stream AND invalidates once. Leaving both on means every alt-tab fires two rounds of the
      // same requests — the second one against data the first is still fetching.
      refetchOnWindowFocus: false,
    },
  },
});

// Older dashboards persisted searches under a key shared by all accounts on this mount.
try {
  for (const list of ["jobs", "executions"]) {
    window.localStorage.removeItem(preferenceKey(runtimeConfig.apiBase, `saved-views:${list}`));
  }
} catch {
  // The host browser may disable local storage.
}

const root = createRoot(document.getElementById("root")!);
// A restored browser-history entry must obtain a new dashboard under the current session.
window.addEventListener("pagehide", (event) => {
  if (event.persisted) root.unmount();
});
window.addEventListener("pageshow", (event) => {
  if (event.persisted) window.location.reload();
});
root.render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
);
