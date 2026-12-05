param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$')][string]$WslAddress,
    [ValidateSet('read','mixed','all')][string]$Mode = 'all'
)
$ErrorActionPreference = 'Stop'
$outputPath = (Resolve-Path -LiteralPath $OutputRoot).Path
$candidate = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$baseline = (Resolve-Path -LiteralPath (Join-Path $outputPath 'baseline-source')).Path
$manifest = @(Get-Content -LiteralPath (Join-Path $outputPath 'measured-source-sha256.json') -Raw | ConvertFrom-Json)
$previousHost = $env:TESTCONTAINERS_HOST_OVERRIDE

function Measure-Run([string]$Backend, [string]$Kind, [string]$Arm) {
    $treatment = if ($Arm.StartsWith('baseline')) { 'baseline' } else { 'candidate' }
    $checkout = if ($treatment -eq 'baseline') { $baseline } else { $candidate }
    foreach ($entry in $manifest) {
        $file = Join-Path $checkout $entry.path
        if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $entry.$treatment) {
            throw "Measured source changed: $treatment/$($entry.path)"
        }
    }
    $label = "normalization-$Kind-$Arm-$Backend"
    $directory = Join-Path $outputPath $label
    if (Test-Path -LiteralPath $directory) { throw "Preserve existing run: $label" }
    New-Item -ItemType Directory -Path $directory | Out-Null
    $recording = (Join-Path $directory 'recording.jfr').Replace('\','/')
    $jvm = "-Xms256m -Xmx512m -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=profile,dumponexit=true -Xlog:gc*:file=target/gc-$label.log:time,uptime,level,tags"
    $scenario = if ($Kind -eq 'mixed') { 'JobMetadataPerformanceScenario' } else { 'ExecutionBrowsePerformanceScenario' }
    $jobs = if ($Kind -eq 'mixed') { 1000 } else { 200 }
    $arguments = @('-q','-pl','mohs-benchmark','-am','package',"-Dtest=$scenario",'-Dsurefire.failIfNoSpecifiedTests=false',
        '-Dskip.frontend=true','-Djacoco.skip=true',"-Dmohs.scenario.backend=$Backend", "-Dmohs.metadata.jobs=$jobs",
        '-Dmohs.perf.samples=100','-Dmohs.perf.blocks=3',"-Dmohs.perf.label=$label", "-Dmohs.perf.output=$outputPath",
        "-Dmohs.metadata.jvmArgs=$jvm",'-Dmohs.perf.diagnostics=none')
    if ($Kind -eq 'mixed') {
        $arguments += @('-Dmohs.perf.browseReads=true','-Dmohs.perf.browseText=metadata','-Dmohs.perf.retainedExecutions=10000')
    } else {
        $arguments += '-Dmohs.perf.cells=legacy-page-json,legacy-detail-json,browse-name,browse-none,browse-cursor'
    }
    $arguments | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'arguments.json') -Encoding utf8
    [pscustomobject]@{hostOverride=$env:TESTCONTAINERS_HOST_OVERRIDE;scope='process environment only'} |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'routing.json') -Encoding utf8
    $status = [ordered]@{run=$label;mode=$Kind;backend=$Backend;arm=$Arm;treatment=$treatment;checkout=$checkout;
        startedAt=(Get-Date -Format o);status='running'}
    $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
    Write-Output "Measuring $label"
    Push-Location $checkout
    try {
        & mvn @arguments *> (Join-Path $directory 'build.log')
        $code = $LASTEXITCODE
        $status.endedAt = Get-Date -Format o
        $status.exitCode = $code
        $status.status = if ($code -eq 0) { 'passed' } else { 'failed' }
        $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
        $report = "mohs-benchmark/target/surefire-reports/TEST-io.mohs.store.jdbc.$scenario.xml"
        if (Test-Path -LiteralPath $report) { Copy-Item -LiteralPath $report -Destination (Join-Path $directory 'test-result.xml') }
        if ($code -ne 0) { Get-Content -LiteralPath (Join-Path $directory 'build.log') -Tail 35; throw "Measurement failed: $label" }
        Copy-Item -LiteralPath "mohs-benchmark/target/gc-$label.log" -Destination (Join-Path $directory 'gc.log')
        & jfr summary $recording | Set-Content -LiteralPath (Join-Path $directory 'jfr-summary.txt') -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw "JFR summary failed: $label" }
    } finally { Pop-Location }
    Write-Output "Completed $label"
}

try {
    $env:TESTCONTAINERS_HOST_OVERRIDE = $WslAddress
    $backends = @('h2','postgres','mysql','sqlserver')
    if ($Mode -in @('read','all')) {
        foreach ($backend in $backends) {
            foreach ($arm in @('baseline-before','candidate','baseline-after')) { Measure-Run $backend 'read' $arm }
        }
    }
    if ($Mode -in @('mixed','all')) {
        for ($index = 0; $index -lt $backends.Count; $index++) {
            $arms = if ($index % 2 -eq 0) { @('baseline','candidate') } else { @('candidate','baseline') }
            foreach ($arm in $arms) { Measure-Run $backends[$index] 'mixed' $arm }
        }
    }
} finally { $env:TESTCONTAINERS_HOST_OVERRIDE = $previousHost }
