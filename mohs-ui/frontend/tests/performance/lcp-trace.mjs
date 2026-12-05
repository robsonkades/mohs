// Installed before the application runs so even a superseded candidate can be identified.
function observeCandidates() {
  performance.mark("mohs-lcp-start");
  const candidates = [];
  function record(entries) {
    for (const entry of entries) {
      const element = entry.element;
      candidates.push({
        time: entry.startTime, size: entry.size, url: entry.url,
        tag: element?.localName, id: element?.id, classes: element?.getAttribute("class"),
        text: element?.textContent?.trim().slice(0, 200),
        parent: element?.parentElement?.getAttribute("class"),
      });
    }
  }
  const observer = new PerformanceObserver(list => record(list.getEntries()));
  observer.observe({ type: "largest-contentful-paint", buffered: true });
  window.__mohsLcpTrace = () => {
    record(observer.takeRecords());
    const end = performance.mark("mohs-lcp-end");
    return { candidates, start: performance.getEntriesByName("mohs-lcp-start")[0].startTime, end: end.startTime };
  };
}

export async function traceColdLoad(session, loadPage, save, label) {
  const { context, cdp, page } = session;
  await context.addInitScript(observeCandidates);
  const events = [];
  cdp.on("Tracing.dataCollected", batch => { for (const event of batch.value) events.push(event); });
  await cdp.send("Tracing.start", {
    categories: "devtools.timeline,v8,blink.user_timing,loading",
    transferMode: "ReportEvents",
  });
  let load, observation, traceEnd;
  try {
    load = await loadPage();
    observation = await page.evaluate(() => window.__mohsLcpTrace());
  } finally {
    const ended = new Promise(resolve => cdp.once("Tracing.tracingComplete", resolve));
    await cdp.send("Tracing.end");
    traceEnd = await ended;
    await save(label + "-trace.json", { traceEvents: events, dataLossOccurred: traceEnd.dataLossOccurred });
  }
  await save(label + "-load.json", { load, observation });
  if (traceEnd.dataLossOccurred || !observation.candidates.at(-1)?.tag ||
      observation.candidates.at(-1).time !== load.summary.lcpMs) {
    throw new Error(label + ": incomplete trace or LCP identity");
  }
  return { load, observation };
}
