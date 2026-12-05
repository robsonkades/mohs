# Browser runtime measurements

This opt-in laboratory runner uses the real demo JAR and REST API. It starts and
owns a loopback JVM on port 8087, creates a fresh H2 database, seeds the existing
log-only `every-job2` handler, runs Chromium, and stops its own JVM in `finally`.
It refuses an occupied port and an existing output directory. It does not use the
developer's preview, mock API responses, or write application code.

Prepare a protocol file recording the mode, JAR, sample sizes, profile order, clocks and budgets
before collection. Pass its path with `--protocol`. The collector checks that the file is readable
before creating the output, copies it to `tools/experiment.md` and records its SHA-256 in
`tool-manifest.json`. For existing local campaigns it defaults to the family's registered protocol
under `docs/reviews/performance/`. Existing output roots
are evidence, including incomplete attempts. Never run `mvn clean` to prepare a
measurement in this workspace.

From `mohs-ui/frontend`, using the repository's Node 22.23.5 and installed
Playwright 1.65.1/Chromium:

```powershell
$runtimeNode = 'C:\git\mohs\mohs-ui\target\frontend\v22.23.5\node\node.exe'
npm run test:collector
& $runtimeNode tests/performance/collector-control.mjs 'C:\path\to\new-control.json'
& $runtimeNode tests/performance/browser-runtime.mjs `
  '--mode=pilot' `
  '--protocol=C:\lab\pilot-plan.md' `
  '--output=C:\git\mohs\target\browser-runtime-new\pilot-01' `
  '--jar=C:\git\mohs\mohs-demo\target\mohs-demo-0.0.1-SNAPSHOT.jar' `
  '--java=C:\Users\robso\.jdks\temurin-25.0.3\bin\java.exe'
```

Build the current package first from the repository root with
`mvn -q -pl mohs-demo -am package -DskipTests`; this command skips Java tests and
must not be reported as a passing Java suite. Verify the current frontend files
inside the nested `mohs-ui` JAR against `frontend/dist`, and record unexpected old
assets separately. A successful package command alone is not that verification.

Modes, each requiring a fresh output directory:

- `pilot`: 32 receipts, desktop and constrained launches, 16 accumulated rows.
- `baseline`: 512 receipts, six launches D1/M1/M2/D2/D3/M3, 128 accumulated rows.
- `lifecycle`: 512 receipts, route warmup, twenty cycles over five minutes followed
  by 330 seconds on the same Jobs route to observe cache expiry and retention.
- `factorial-pilot`: 32 receipts, four mobile launches U/C/B/N, 16 rows.
- `factorial`: 512 receipts, sixteen mobile launches in the registered Williams
  order, 128 rows. U is unrestricted, C limits CPU only, N limits network only,
  and B combines both. All four cells use the same constrained budgets.
- `assets-pilot`: 32 receipts, desktop/constrained browsers with 16 rows, then
  the backend asset probe; permits `--context-path` and `--api-path` for the
  packaged custom-path check.
- `assets`: 512 receipts, one desktop and one constrained browser with 128 rows,
  then 500 warmup and 1,000 measured asset/API requests, 40 more jobs and a live
  dashboard. Adds JFR, GC logs, process samples and heap checkpoints.
- `route-pilot`: 32 receipts and two browser profiles, with custom context/API
  paths allowed; no server cost probe.
- `route`: 512 receipts and the full desktop/constrained browser workload.
  Records overview SSE timestamps and the existing resource/action clocks for
  the overview route comparison.

The factorial modes use the profile order defined in [factorial.mjs](factorial.mjs).
Use the same frozen JAR for every cell; do not rebuild between conditions. They
also record content-encoding/content-length headers, exact profile settings and
block start/end timestamps. Missing Content-Encoding is stored as `null`, which
is distinct from a missing observation. The pilot's latencies are excluded from
the main matrix. The comparison is descriptive, with four launches per cell.

The asset modes compare the compressed responses using the [asset probe](asset-probe.mjs).
They require `--variant=control|candidate` and `--application-manifest=<file>` in
addition to the JAR/output/Java arguments. The application manifest describes
the frozen JAR's build inputs; `production-source-manifest.json` separately
records the current checkout, which can differ when running the old control.
For a six-run comparison, label the control A and the candidate B. Run fresh output directories in
the fixed A1/B1/B2/A2/A3/B3 order and stop on a failed attempt.

Route comparisons require the same variant/application-manifest arguments.
Specify the run order in the supplied route protocol before starting.
They retain the original readiness and budget checks. `route-waterfall.mjs`
requires matching document time origins and one completed page/chart resource;
it reports overlap instead of adding resource intervals. The production-source
classifier is anchored to module roots, so archived source copies in review
documents cannot become application inputs.

JFR is dumped before stopping the owned backend. The asset probe records raw
response bytes and verifies decoded hashes; it does not silently treat the
client's gzip decoding as network transfer. Its fixed-rate schedule retains
actual send offsets and saturation. CPU checkpoints cover a slightly wider
interval than the request window; JFR analysis selects the recorded measurement
window. Warmup is bounded, and compilation during measurement remains a reported
limitation. These modes do not enable diagnostic or compression settings on the
developer's preview.

Run the modes sequentially so they do not compete with each other. Incomplete
loads/guardrail failures return a nonzero exit and preserve results. Budget flags
do not abort subsequent planned blocks: `completed: true` means collection
completed, not that every budget passed. Inspect `summary.json` and `result.json`.

The raw files retain browser timing entries, per-request status/bytes/cache
observations, canceled requests, SSE families, process arguments, source and tool
hashes, host CPU samples, checkpoints, screenshots and exceptions. Sources of the
measurement tools are copied before startup. No payload bodies or cookies are
recorded in network telemetry. Fixture IDs and the demo payload are synthetic.

Each document has a distinct timing origin. Action duration starts at a captured
input/click (Radix options use pointerup) and includes the wait until the expected
DOM state plus two frames. It is not INP. Reload cache hits must be observed, not
assumed. CDP can omit a terminal event for an EventSource when its document is
destroyed; active counts refer to the current loader, with old raw records kept.
That does not prove the server released a subscription after a tab closed.

SPA route actions tagged `browser-frames` end on the third consecutive
animation frame with the expected heading and content and loaded fonts.
The accessible heading assertion runs after that timestamp. Compare these
durations across packages using the same collector revision.

Forced GC occurs only at memory checkpoints, outside timed operations. Compare
retained heap on the same route after query-cache expiry, and keep natural heap
separate. The lifecycle probe is bounded; it cannot establish an absence of leaks
over arbitrary usage. CPU throttling is synthetic, the host is shared, and the
small number of launches per profile provides descriptive ranges, not field
percentiles.
