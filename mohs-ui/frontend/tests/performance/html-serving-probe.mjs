import { execFileSync } from "node:child_process";

export async function measureHtml(url, pid) {
  const cpuSeconds = () => Number(execFileSync("powershell.exe", ["-NoProfile", "-Command",
    `(Get-Process -Id ${pid}).TotalProcessorTime.TotalSeconds.ToString([cultureinfo]::InvariantCulture)`], { windowsHide: true }));
  async function request() {
    const start = performance.now();
    const response = await fetch(url);
    const html = await response.text();
    if (response.status !== 200 || !html.includes('id="mohs-config"') || !response.headers.get("cache-control")?.includes("no-store")) {
      throw new Error("Unexpected dashboard HTML");
    }
    return performance.now() - start;
  }
  for (let i = 0; i < 100; i++) await request();
  const startCpu = cpuSeconds(), samples = [];
  for (let i = 0; i < 500; i++) samples.push(await request());
  return { warmup: 100, samples, processCpuSeconds: cpuSeconds() - startCpu };
}
