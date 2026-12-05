// Runs in Chromium via waitForFunction. Supplying a title requests a timed SPA navigation.
export function readRouteFrame({ route, title }) {
  const action = window.__mohsAction;
  if (title && action?.start == null) return false;

  function visible(element) {
    if (!element || getComputedStyle(element).visibility !== "visible") return false;
    const bounds = element.getBoundingClientRect();
    return bounds.width > 0 && bounds.height > 0;
  }

  function hasContent() {
    if (document.querySelector('[aria-busy="true"]')) return false;
    if ([...document.querySelectorAll('[role="status"]')].some(element => /Carregando|Consultando|Verificando/.test(element.textContent ?? ""))) return false;
    if (route === "executions" || route === "jobs") {
      const label = route === "jobs" ? "Jobs" : "Histórico de execuções";
      const row = document.querySelector(`table[aria-label="${label}"] tbody tr`);
      return title ? visible(row) : !!row;
    }
    if (route === "overview") {
      // Historical builds used the live chart. Current builds require the historical plot and recent rows.
      if (document.querySelector(".workspace-overview")) return !!document.querySelector('[aria-label="Concluídas e falhas por intervalo"]')
        && !!document.querySelector('table[aria-label="Últimas execuções"] tbody tr');
      return !!document.querySelector('[aria-label="Atividade de execuções nos últimos cinco minutos"]');
    }
    return !!document.querySelector("main");
  }

  if (!title) return hasContent();
  const heading = document.querySelector("h1");
  if (heading?.textContent.trim() !== title || !visible(heading) || !hasContent() || document.fonts.status !== "loaded") {
    action.readyFrames = 0;
    return false;
  }
  // The first match establishes readiness. The next two animation frames must still match.
  action.readyFrames = (action.readyFrames ?? 0) + 1;
  if (action.readyFrames < 3) return false;
  return { start: action.start, end: performance.now(), timeOrigin: performance.timeOrigin };
}
