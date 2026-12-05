// Resource and action timestamps share performance.timeOrigin. Do not add overlapping intervals.
export function routeWaterfall(action, performance, network) {
  if (action.timeOrigin !== performance.timeOrigin) throw new Error("Route/action document clocks differ");
  const select = (name) => {
    const found = performance.resources.filter((entry) => new RegExp(`/assets/${name}-[^/]+\\.js$`).test(new URL(entry.name).pathname));
    if (found.length !== 1 || !Number.isFinite(found[0].responseEnd) || found[0].responseEnd < found[0].startTime) {
      throw new Error(`Expected one completed ${name} resource, found ${found.length}`);
    }
    const { name: url, startTime, responseStart, responseEnd, transferSize, encodedBodySize, decodedBodySize } = found[0];
    return { url, start: startTime - action.start, response: responseStart - action.start, end: responseEnd - action.start,
      duration: responseEnd - startTime, transferSize, encodedBodySize, decodedBodySize };
  };
  const page = select("OverviewPage"), chart = select("ExecutionActivityChart");
  const api = performance.resources.filter((entry) => entry.initiatorType === "fetch" && entry.startTime <= action.end && entry.responseEnd >= action.start)
    .map((entry) => ({ url: entry.name, start: entry.startTime - action.start, end: entry.responseEnd - action.start }));
  let overviewReadingsBeforeClick = null;
  if (network?.sseEvents) {
    const readings = network.sseEvents.flatMap((event) => {
      const stream = network.requests.find((request) => request.id === event.requestId && request.loaderId === network.currentLoaderId);
      if (!stream || !Number.isFinite(Date.parse(event.asOf))) return [];
      const relative = (event.timestamp - stream.start) * 1000 + stream.wallTime * 1000 - action.timeOrigin;
      return relative < action.start ? [event.asOf] : [];
    });
    overviewReadingsBeforeClick = new Set(readings).size;
  }
  return { durationMs: action.durationMs, page, chart, startGapMs: chart.start - page.start,
    chartStartsBeforePageEnds: chart.start < page.end, noEarlyImport: page.start >= 0 && chart.start >= 0,
    afterChartMs: action.durationMs - chart.end, api, overviewReadingsBeforeClick,
    longTasks: performance.entries.filter((entry) => entry.entryType === "longtask" && entry.startTime < action.end && entry.startTime + entry.duration > action.start)
      .map((entry) => ({ start: entry.startTime - action.start, duration: entry.duration })) };
}
