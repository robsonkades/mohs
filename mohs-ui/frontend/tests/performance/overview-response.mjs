export function measureRecentResponse({ endpoint, delayMs }) {
  const json = Response.prototype.json;
  Response.prototype.json = function (...args) {
    const result = json.apply(this, args);
    if (this.url !== endpoint) return result;
    return result.then(async value => {
      performance.mark("mohs-recent-parsed");
      if (delayMs) await new Promise(resolve => setTimeout(resolve, delayMs));
      performance.mark("mohs-recent-delivered", { detail: value.items.length });
      return value;
    });
  };
}

export function responseOpenings(reverse) {
  const order = ["normal", "separated", "separated", "normal", "normal", "separated"];
  return (reverse ? order.reverse() : order).map((arm, i) => ({
    label: `R${i + 1}-${arm}`, route: "overview", delayMs: arm === "separated" ? 120 : 0,
  }));
}
