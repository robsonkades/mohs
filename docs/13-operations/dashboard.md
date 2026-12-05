# Dashboard

Status: Active · Last Reviewed: 2026-12-05 · Source of Truth: Repository

Open the dashboard at `/mohs-ui/` on the host application's HTTP server. It reads and
mutates the operational REST API at `/api/mohs/v1`; `mohs.api.enabled=true` and the `mohs-ui`
dependency are both required.

## Pages

| Sidebar page | Use it for |
| --- | --- |
| Visão geral | Select 1h, 6h or 24h of recorded activity. Follow attention items to paused jobs or failed executions. |
| Jobs | Search definitions, filter by active or paused state and open a job's configuration. |
| Execuções | Filter execution history and open an attempt to inspect its runner, outcome and timeline. |
| Capacidade | Inspect runner occupancy on the responding node and cluster-wide throughput limits. Open **Diagnóstico** for runner details. |

**Visão geral** marks the history as partially covered when the database has records for only
part of the selected window. Expand **Contagens por intervalo** for the exact counts and
coverage of each interval.

![One hour of H2 demo execution history with partial coverage and two paused jobs](../assets/dashboard/overview.png)

On **Jobs**, combine the search box with **Estado do job**. A filtered URL can be bookmarked or
shared with another operator who has access. The example below selects **Ativos** and searches
for `example`.

![Jobs filtered to active definitions matching example](../assets/dashboard/jobs.png)

## Deployment paths and bootstrap

The starter injects `apiBase` (servlet context plus `mohs.api.base-path`), `uiBase`, the configured
node lease TTL and optional CSRF token into `#mohs-config`. Assets are relative to the injected
`<base>`; nested routes work under a servlet context without rebuilding the bundle.
The HTML response is `Cache-Control: no-store` because configuration and tokens belong to its
request. Do not override this with a shared proxy cache. The bootstrap is JSON, not executable
inline JavaScript, and does not require allowing inline script execution in CSP.

## Live data and refresh

The header shows the connection state. The dashboard subscribes to
`/overview/stream?executionMode=invalidation`. On **Visão geral**, expand **Diagnóstico operacional**
below **Últimas execuções** to see samples collected in the current browser session. The plot
retains up to five minutes. Hover to read the rate on the left axis and the cluster counts on the
right. Use the legend to toggle series with observations.

![Live diagnostic chart during a burst of demo jobs, with the tooltip open](../assets/dashboard/activity-chart.png)

On **Execuções**, **Carregar mais** continues the current query and **Atualizar lista** starts a
fresh one. Open a row for the execution's current state. In this demo, the invoice job finished
on its first attempt. Its timeline shows when it was scheduled, admitted and completed.

![Completed invoice execution with runner and attempt timeline](../assets/dashboard/execution-details.png)

## Operational actions

Mutating actions show a confirmation dialog with their consequence:

- Pausing stops automatic firing; manual scheduling and work already in flight continue.
- Resuming may materialise occurrences that became due during the pause according to the job's
  misfire policy.
- Cancelling running work is cooperative; the handler must observe cancellation.
- Manual retry rearms a standalone `MANUAL` execution in `FAILED` state for an active job. Scheduled occurrences and batch members are ineligible.
- Runtime schedule and rate-limit changes are cluster-wide but may be replaced at the next boot by
  the configured definition conflict policy. Read the notice returned by the action.

The UI enables actions only for compatible states, while the server remains the authority and can
reject a race with a 409 or 503.

## Navigation and accessibility

Press `/` outside an input or use `Ctrl+K` or `Command+K` to open the command palette
and navigate to a page or job. The sidebar collapses on smaller screens, dialogs trap focus,
and tables expose labelled controls for keyboard and assistive-technology users.

## Security

The dashboard has no login or permission model. Protect `/mohs-ui`, `/mohs-ui/**` and
`/api/mohs/**` with the host's Spring Security chain or an upstream gateway. Its requests do not add
an `X-Mohs-Actor` header, so the default resolver records mutations as `anonymous`; replace
`ActorResolver` with authenticated identity for an accountable audit trail.

The HTML bootstrap reads the host-provided Spring Security CSRF request attribute and includes
its token/header name in inert JSON (`<script type="application/json" id="mohs-config">`).
The bundled client sends that header on mutations when present. The host still owns authentication,
authorization and CSRF configuration. Reload the dashboard after login/logout or session changes
so it obtains the current token. See the
[security guide](../08-security/security-overview.md) for a complete example.

## Troubleshooting

| Symptom | Check |
| --- | --- |
| Dashboard returns 404 | Confirm the `mohs-ui` dependency is present and open `/mohs-ui/` |
| Data requests return 404 | Confirm `mohs.api.enabled=true` and that the proxy forwards the servlet context path and configured API base path |
| Mutations return 403 | Check host authorization and CSRF configuration |
| Live indicator is interrupted | Check the `/api/mohs/v1/overview/stream` response and proxy buffering/timeouts |
| Values look stale | Use refresh, check the live indicator and confirm the browser tab is visible |

For server-side symptoms, continue with [troubleshooting](troubleshooting.md) and
[health and diagnostics](../09-observability/health-and-diagnostics.md).
