import { createHash } from "node:crypto";
import { readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { test, expect } from "@playwright/test";
import { prototypePage, viewports } from "./fixtures";

const frontendRoot = resolve(import.meta.dirname, "../..");
test.beforeAll(async () => {
  const manifest = JSON.parse(await readFile(resolve(import.meta.dirname, "reference/source.json"), "utf8")) as { files: Record<string, string> };
  for (const [file, expected] of Object.entries(manifest.files)) {
    const source = (await readFile(resolve(frontendRoot, file), "utf8")).replaceAll("\r\n", "\n");
    expect(createHash("sha256").update(source).digest("hex"), `Frozen reference changed: ${file}`).toBe(expected);
  }
});

for (const viewport of viewports) {
  test.describe(`${viewport.width}x${viewport.height}`, () => {
    test.use({ viewport });
    for (const [id, view] of [["overview", "Visão geral"], ["jobs", "Jobs"], ["executions", "Execuções"], ["capacity", "Capacidade"]] as const) {
      test(`reference ${id}`, async ({ page }) => {
        await prototypePage(page, view);
        await expect(page).toHaveScreenshot(`${id}-${viewport.width}x${viewport.height}.png`, { fullPage: true });
      });
    }
    if (viewport.width !== 1440 && viewport.width !== 390) return;
    for (const scenario of ["job-inspector", "execution-inspector", "run-dialog", "search", "empty", "toast"] as const) {
      test(`reference ${scenario}`, async ({ page }) => {
        await prototypePage(page, scenario === "execution-inspector" ? "Execuções" : "Jobs");
        if (scenario === "job-inspector") await page.getByRole("button", { name: /^Conciliar faturas/ }).click();
        if (scenario === "execution-inspector") await page.getByRole("button", { name: /^Consultar parceiros exec_/ }).click();
        if (scenario === "run-dialog") await page.getByRole("button", { name: "Executar job", exact: true }).click();
        if (scenario === "search") {
          await page.getByRole("button", { name: "Buscar páginas e jobs" }).click();
          await page.getByRole("textbox", { name: "Buscar páginas e jobs" }).fill("faturas");
        }
        if (scenario === "empty") await page.getByRole("textbox", { name: "Buscar jobs" }).fill("sem-correspondencia");
        if (scenario === "toast") await page.getByRole("button", { name: "Pausar agendamento de Conciliar faturas" }).click();
        if (["job-inspector", "execution-inspector", "run-dialog", "search"].includes(scenario)) await expect(page.getByRole("dialog")).toBeVisible();
        await expect(page).toHaveScreenshot(`${scenario}-${viewport.width}x${viewport.height}.png`, { fullPage: true });
      });
    }
    if (viewport.width === 390) {
      test("reference mobile menu", async ({ page }) => {
        await prototypePage(page);
        await page.getByRole("button", { name: "Abrir navegação" }).click();
        await expect(page.getByRole("dialog", { name: "Navegação", exact: true })).toBeVisible();
        await expect(page).toHaveScreenshot("mobile-menu-390x844.png", { fullPage: true });
      });
    }
  });
}
