param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$')][string]$WslAddress,
    [ValidateSet('h2','postgres','mysql','sqlserver')][string[]]$Backends = @('h2','postgres','mysql','sqlserver'),
    [ValidateSet('ab','ba')][string[]]$Orders = @('ab','ba'),
    [switch]$Pilot,
    [string]$PilotId = '01'
)
$ErrorActionPreference = 'Stop'
$outputPath = (Resolve-Path -LiteralPath $OutputRoot).Path
$checkout = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$node = Join-Path $checkout 'mohs-ui/target/frontend/v22.23.5/node/node.exe'
$client = Join-Path $PSScriptRoot 'dashboard-http-client.mjs'
$shellPath = (Get-Process -Id $PID).Path
$previousHost = $env:TESTCONTAINERS_HOST_OVERRIDE

function Measure-Run([string]$Backend, [string]$Order) {
    $baseline = @(Get-Content -LiteralPath (Join-Path $outputPath 'baseline-source-sha256.json') -Raw | ConvertFrom-Json)
    foreach ($entry in $baseline | Where-Object { $_.path -notmatch '^(docs/|mohs-benchmark/|CONTINUAR.md$)' }) {
        if ((Get-FileHash -LiteralPath (Join-Path $checkout $entry.path) -Algorithm SHA256).Hash -ne $entry.sha256) {
            throw "Production input changed: $($entry.path)"
        }
    }
    if (-not $Pilot) {
        $manifest = Get-Content -LiteralPath (Join-Path $outputPath 'measured-source-sha256.json') -Raw | ConvertFrom-Json
        foreach ($entry in $manifest) {
            if ((Get-FileHash -LiteralPath (Join-Path $checkout $entry.path) -Algorithm SHA256).Hash -ne $entry.sha256) {
                throw "Measured input changed: $($entry.path)"
            }
        }
    }
    $label = if ($Pilot) { "pilot-$PilotId-$Backend-$Order" } else { "http-$Backend-$Order" }
    $directory = Join-Path $outputPath $label
    if (Test-Path -LiteralPath $directory) { throw "Preserve existing run: $label" }
    New-Item -ItemType Directory -Path $directory | Out-Null
    $recording = (Join-Path $directory 'recording.jfr').Replace('\','/')
    $jvm = "-Xms256m -Xmx512m -XX:+UseG1GC -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=profile,dumponexit=true -Xlog:gc*:file=target/gc-$label.log:time,uptime,level,tags"
    $phaseOrder = if ($Order -eq 'ab') { 'scheduler,dashboard' } else { 'dashboard,scheduler' }
    $arguments = @('-q','-pl','mohs-benchmark','-am','package','-Dtest=DashboardHttpPerformanceScenario','-Dsurefire.failIfNoSpecifiedTests=false',
        '-Dskip.frontend=true','-Djacoco.skip=true',"-Dmohs.scenario.backend=$Backend",'-Dmohs.metadata.jobs=200',
        "-Dmohs.perf.label=$label","-Dmohs.perf.output=$outputPath","-Dmohs.metadata.jvmArgs=$jvm",
        "-Dmohs.http.node=$node","-Dmohs.http.client=$client","-Dmohs.http.order=$phaseOrder","-Dmohs.http.pilot=$($Pilot.IsPresent.ToString().ToLowerInvariant())")
    $arguments | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'arguments.json') -Encoding utf8
    @{hostOverride=$env:TESTCONTAINERS_HOST_OVERRIDE;scope='process environment only'} | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $directory 'routing.json') -Encoding utf8
    $status = [ordered]@{run=$label;backend=$Backend;order=$Order;pilot=$Pilot.IsPresent;checkout=$checkout;startedAt=(Get-Date -Format o);status='running'}
    $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
    $monitor = Start-Process -FilePath $shellPath -ArgumentList @('-NoProfile','-File',('"' + (Join-Path $PSScriptRoot 'dashboard-http-resources.ps1') + '"'),'-RunDirectory',('"' + $directory + '"')) -PassThru -WindowStyle Hidden
    Write-Output "Measuring $label"
    Push-Location $checkout
    try {
        & mvn @arguments *> (Join-Path $directory 'build.log')
        $code = $LASTEXITCODE
        $status.endedAt = Get-Date -Format o
        $status.exitCode = $code
        $status.status = if ($code -eq 0) { 'passed' } else { 'failed' }
        $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
        $report = 'mohs-benchmark/target/surefire-reports/TEST-io.mohs.store.jdbc.DashboardHttpPerformanceScenario.xml'
        if (Test-Path -LiteralPath $report) { Copy-Item -LiteralPath $report -Destination (Join-Path $directory 'test-result.xml') }
        $gc = "mohs-benchmark/target/gc-$label.log"
        if (Test-Path -LiteralPath $gc) { Copy-Item -LiteralPath $gc -Destination (Join-Path $directory 'gc.log') }
        if (Test-Path -LiteralPath $recording) {
            & jfr summary $recording | Set-Content -LiteralPath (Join-Path $directory 'jfr-summary.txt') -Encoding utf8
            if ($LASTEXITCODE -ne 0) { throw "JFR summary failed: $label" }
        }
        if ($code -ne 0) { Get-Content -LiteralPath (Join-Path $directory 'build.log') -Tail 45; throw "Measurement failed: $label" }
    } finally {
        if ($status.status -eq 'running') {
            $status.status = 'interrupted'
            $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
        }
        Pop-Location
        if (-not $monitor.WaitForExit(5000)) { Stop-Process -Id $monitor.Id }
    }
    Write-Output "Completed $label"
}
try {
    $env:TESTCONTAINERS_HOST_OVERRIDE = $WslAddress
    foreach ($backend in $Backends) { foreach ($order in $Orders) { Measure-Run $backend $order } }
} finally { $env:TESTCONTAINERS_HOST_OVERRIDE = $previousHost }
