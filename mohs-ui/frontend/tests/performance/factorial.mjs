import { distribution } from "./metrics.mjs";

export const FACTORIAL_PROFILES = Object.fromEntries([
  ["U", 1, false], ["C", 4, false], ["N", 1, true], ["B", 4, true],
].map(([cell, cpu, limited]) => [cell, {
  name: `factorial-${cell}`, cell, budgetClass: "constrained", viewport: { width: 390, height: 844 }, cpu,
  latency: limited ? 150 : 0, download: limited ? 200_000 : -1, upload: limited ? 93_750 : -1,
}]));

export const FACTORIAL_BLOCKS = [["U", "C", "B", "N"], ["C", "N", "U", "B"], ["N", "B", "C", "U"], ["B", "U", "N", "C"]];

export function factorialOrder(pilot = false) {
  return (pilot ? FACTORIAL_BLOCKS.slice(0, 1) : FACTORIAL_BLOCKS).flatMap((cells, block) => cells.map((cell) => [FACTORIAL_PROFILES[cell], `${pilot ? "pilot-" : ""}F${block + 1}-${cell}`]));
}

export function pairedContrasts(blocks, loadName, metric = "readyMs") {
  const contrasts = FACTORIAL_BLOCKS.map((_cells, index) => {
    const values = Object.fromEntries(Object.keys(FACTORIAL_PROFILES).map((cell) => {
      const block = blocks.find((block) => block.name === `F${index + 1}-${cell}`);
      const value = block?.loads.find((load) => load.name === loadName)?.summary[metric];
      if (!block?.completed || !Number.isFinite(value)) throw new Error(`Incomplete factorial observation: F${index + 1}-${cell}/${loadName}/${metric}`);
      return [cell, value];
    }));
    const { U, C, N, B } = values;
    const excess = B - U;
    const eligible = excess > 1000;
    const networkRatio = eligible ? (N - U) / excess : null;
    const cpuRatio = eligible ? (C - U) / excess : null;
    return { block: index + 1, values, combinedExcess: excess, cpuOnlyExcess: C - U, networkOnlyExcess: N - U,
      cpuEffectUnderNetwork: B - N, networkEffectUnderCpu: B - C, interaction: B - C - N + U,
      eligible, networkRatio, cpuRatio, predictionMet: eligible && networkRatio >= 0.8 && cpuRatio < 0.5 };
  });
  const observed = contrasts.filter((block) => block.predictionMet).length;
  return { loadName, metric, contrasts, predictionMetBlocks: observed, predictionSupported: observed >= 3,
    distributions: Object.fromEntries(["combinedExcess", "cpuOnlyExcess", "networkOnlyExcess", "cpuEffectUnderNetwork", "networkEffectUnderCpu", "interaction"].map((key) => [key, distribution(contrasts.map((block) => block[key]))])) };
}
