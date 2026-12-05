export function distribution(values) {
  const sorted = values.filter(Number.isFinite).toSorted((a, b) => a - b);
  const n = sorted.length;
  return n ? { n, min: sorted[0], median: n % 2 ? sorted[n >> 1] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2, max: sorted.at(-1) } : { n: 0, min: null, median: null, max: null };
}

export function clsSessionMaximum(entries) {
  let maximum = 0, sum = 0, first = -Infinity, last = -Infinity;
  for (const entry of entries.toSorted((a, b) => a.startTime - b.startTime)) {
    if (entry.hadRecentInput) continue;
    if (entry.startTime - last < 1000 && entry.startTime - first < 5000) sum += entry.value;
    else { first = entry.startTime; sum = entry.value; }
    last = entry.startTime;
    maximum = Math.max(maximum, sum);
  }
  return maximum;
}

export function performanceSummary(raw) {
  const supported = (type) => raw.supported.includes(type);
  const entries = (type) => raw.entries.filter((entry) => entry.entryType === type);
  return {
    lcpMs: supported("largest-contentful-paint") ? entries("largest-contentful-paint").at(-1)?.startTime ?? null : null,
    cls: supported("layout-shift") ? clsSessionMaximum(entries("layout-shift")) : null,
    longTasks: supported("longtask") ? entries("longtask").length : null,
    blockingMs: supported("longtask") ? entries("longtask").reduce((sum, entry) => sum + Math.max(0, entry.duration - 50), 0) : null,
    eventDurationMs: distribution(entries("event").map((entry) => entry.duration)),
    dropped: raw.dropped,
  };
}

// This function is serialized into a fresh document before application code starts.
export function installObservers() {
  const cap = 20_000;
  const state = { supported: [...PerformanceObserver.supportedEntryTypes], entries: [], dropped: 0, observerErrors: [], observers: [] };
  const receive = (list) => {
    for (const entry of list) {
      if (state.entries.length >= cap) { state.dropped++; continue; }
      state.entries.push({ entryType: entry.entryType, name: entry.name, startTime: entry.startTime, duration: entry.duration,
        ...(entry.entryType === "layout-shift" ? { value: entry.value, hadRecentInput: entry.hadRecentInput } : {}),
        ...(entry.entryType === "event" ? { interactionId: entry.interactionId, processingStart: entry.processingStart, processingEnd: entry.processingEnd } : {}) });
    }
  };
  for (const type of ["largest-contentful-paint", "layout-shift", "longtask", "event", "paint"]) {
    if (!state.supported.includes(type)) continue;
    try {
      const observer = new PerformanceObserver((list) => receive(list.getEntries()));
      observer.observe({ type, buffered: true, ...(type === "event" ? { durationThreshold: 16 } : {}) });
      state.observers.push(observer);
    } catch (error) { state.observerErrors.push(`${type}: ${error}`); }
  }
  window.__mohsPerformance = () => {
    for (const observer of state.observers) receive(observer.takeRecords());
    return { supported: state.supported, entries: state.entries, dropped: state.dropped, observerErrors: state.observerErrors,
      timeOrigin: performance.timeOrigin, observedAt: performance.now(), navigation: performance.getEntriesByType("navigation").map((entry) => entry.toJSON()),
      resources: performance.getEntriesByType("resource").map((entry) => entry.toJSON()) };
  };
  performance.setResourceTimingBufferSize(cap);
  performance.addEventListener("resourcetimingbufferfull", () => { state.dropped++; });
}

export function thresholdFlags(label, measurements, limits) {
  return Object.entries(limits).flatMap(([metric, limit]) => {
    const actual = measurements[metric];
    return actual === null || actual === undefined || !Number.isFinite(actual)
      ? [{ label, metric, actual: actual ?? null, limit, reason: "missing observation" }]
      : actual > limit ? [{ label, metric, actual, limit, reason: "budget exceeded" }] : [];
  });
}

export function retainedGrowth(baseline, final) {
  const limits = {
    heap: baseline.heap + Math.max(baseline.heap * 0.20, 5 * 1024 * 1024),
    elements: baseline.elements + Math.max(baseline.elements * 0.10, 50),
    listeners: baseline.listeners + Math.max(baseline.listeners * 0.20, 50),
    documents: baseline.documents,
  };
  return { baseline, final, limits, flags: thresholdFlags("lifecycle-settled", final, limits) };
}
