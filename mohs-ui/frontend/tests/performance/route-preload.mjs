// The hashed module names belong to the frozen artifact examined in mobile-lcp.
export const frozenPreloadJar = "0f494b518c0a758ed69d23dd5aac1687ca2dfbbd3d651f3869cef115450b55fe";
const pageModules = { executions: "ExecutionsPage-DdO7QkcF.js", overview: "OverviewPage-B1-INLLF.js" };

// Depth-first static imports of the frozen page, excluding the entrypoint's static closure.
const dependencies = {
  executions: ["jobSearch-DlBaefud.js", "DataFreshness-C283CFfD.js", "ConfirmDialog-D1fW_1ri.js", "check-BPdCUTWq.js",
    "ExecutionsTable-B3PYUyAd.js", "useDebouncedValue-BkB7XxR3.js", "command-B5Bjc0pJ.js", "Drawer-BeE_fLrQ.js"],
  overview: ["DataFreshness-C283CFfD.js", "RunnerDistribution-CYorv9sq.js", "UtilizationBar-C3LiWb2v.js",
    "useDebouncedValue-BkB7XxR3.js", "check-BPdCUTWq.js", "ExecutionsTable-B3PYUyAd.js", "StatCard-CILAHn1M.js"],
};
export const graphModules = route => [pageModules[route], ...dependencies[route]];

export function dependencyOpenings(pilot) {
  const arms = { C: "control", P: "preload", G: "graph" };
  const openings = [];
  for (const [i, order] of ["CPG", "PGC", "GCP", "GPC", "PCG", "CGP"].slice(0, pilot ? 1 : 6).entries()) {
    for (const route of i % 2 ? ["overview", "executions"] : ["executions", "overview"]) {
      for (const key of route === "overview" ? [...order].reverse() : order) {
        const arm = arms[key];
        openings.push({ route, arm, label: `T${i + 1}-${route}-${arm}` });
      }
    }
  }
  return openings;
}

export function preloadOpenings(pilot) {
  const openings = [];
  for (const [index, executionsFirst] of [false, true, true, false].slice(0, pilot ? 1 : 4).entries()) {
    for (const route of ["executions", "overview"]) {
      const first = route === "executions" ? executionsFirst : !executionsFirst;
      for (const hinted of [first, !first]) {
        const arm = hinted ? "preload" : "control";
        openings.push({ route, arm, pair: index + 1, label: `P${index + 1}-${route}-${arm}` });
      }
    }
  }
  return openings;
}

export async function installRouteHint(context, opening, uiPath) {
  const files = opening.arm === "graph" ? graphModules(opening.route) : [pageModules[opening.route]];
  const urls = opening.arm === "control" ? [] : files.map(file => uiPath + "/assets/" + file);
  await context.addInitScript(urls => {
    function onHead() {
      if (!document.head) return;
      observer.disconnect();
      for (const href of urls) {
        const link = document.createElement("link");
        link.rel = "modulepreload";
        link.crossOrigin = "anonymous";
        link.href = href;
        document.head.append(link);
      }
    }
    const observer = new MutationObserver(onHead);
    observer.observe(document, { subtree: true, childList: true });
    onHead();
  }, urls);
}
