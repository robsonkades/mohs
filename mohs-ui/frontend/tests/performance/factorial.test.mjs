import test from "node:test";
import assert from "node:assert/strict";
import { FACTORIAL_PROFILES, FACTORIAL_BLOCKS, factorialOrder, pairedContrasts } from "./factorial.mjs";

test("four cells isolate CPU/network while sharing mobile layout and budgets", () => {
  for (const profile of Object.values(FACTORIAL_PROFILES)) {
    assert.deepEqual(profile.viewport, { width: 390, height: 844 });
    assert.equal(profile.budgetClass, "constrained");
  }
  assert.deepEqual(Object.values(FACTORIAL_PROFILES).map(({ cpu, latency, download, upload }) => [cpu, latency, download, upload]),
    [[1, 0, -1, -1], [4, 0, -1, -1], [1, 150, 200000, 93750], [4, 150, 200000, 93750]]);
});

test("Williams sequence balances positions and all twelve predecessor pairs", () => {
  for (let position = 0; position < 4; position++) assert.equal(new Set(FACTORIAL_BLOCKS.map((cells) => cells[position])).size, 4);
  const pairs = FACTORIAL_BLOCKS.flatMap((cells) => cells.slice(1).map((cell, index) => `${cells[index]}${cell}`));
  assert.equal(new Set(pairs).size, 12);
  assert.equal(new Set(factorialOrder().map(([, name]) => name)).size, 16);
  assert.equal(factorialOrder(true).length, 4);
});

function samples(values) {
  return factorialOrder().map(([profile, name]) => ({ name, completed: true, loads: [{ name: "test-cold", summary: { readyMs: values[profile.cell] } }] }));
}

test("known effects retain interaction and can falsify network dominance", () => {
  const network = pairedContrasts(samples({ U: 100, C: 300, N: 2100, B: 2500 }), "test-cold");
  assert.equal(network.predictionSupported, true);
  assert.equal(network.contrasts[0].interaction, 200);
  assert.equal(network.contrasts[0].cpuEffectUnderNetwork, 400);
  const cpu = pairedContrasts(samples({ U: 100, C: 2200, N: 200, B: 2500 }), "test-cold");
  assert.equal(cpu.predictionSupported, false);
  assert.equal(cpu.predictionMetBlocks, 0);
  assert.equal(pairedContrasts(samples({ U: 100, C: 120, N: 200, B: 300 }), "test-cold").contrasts[0].networkRatio, null);
  assert.throws(() => pairedContrasts(samples({ U: 100, C: 200, N: 2000, B: 2300 }).slice(1), "test-cold"), /Incomplete/);
});
