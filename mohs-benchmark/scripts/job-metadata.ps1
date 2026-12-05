param(
    [Parameter(Mandatory)][string]$Checkout,
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^(baseline|candidate)[a-z0-9-]*$')][string]$Label,
    [ValidateSet('h2', 'postgres', 'mysql', 'sqlserver')][string[]]$Backends = @('h2', 'postgres', 'mysql', 'sqlserver'),
    [ValidateSet('JobMetadataPerformanceScenario', 'AttemptStartPerformanceScenario', 'ExecutionContextPerformanceScenario')][string]$Scenario = 'JobMetadataPerformanceScenario',
    [switch]$ExecutionReads
)
$ErrorActionPreference = 'Stop'
$checkoutPath = (Resolve-Path -LiteralPath $Checkout).Path
$outputPath = [IO.Path]::GetFullPath($OutputRoot)
Push-Location $checkoutPath
try {
    foreach ($backend in $Backends) {
        $runLabel = "$Label-$backend"
        $runDirectory = Join-Path $outputPath $runLabel
        New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
        $recording = (Join-Path $runDirectory 'recording.jfr').Replace('\', '/')
        $jvm = "-Xms256m -Xmx512m -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=profile,dumponexit=true -Xlog:gc*:file=target/gc-$runLabel.log:time,uptime,level,tags"
        $arguments = @('-q', '-pl', 'mohs-benchmark', '-am', 'package', "-Dtest=$Scenario",
            '-Dsurefire.failIfNoSpecifiedTests=false', '-Dskip.frontend=true', '-Djacoco.skip=true',
            "-Dmohs.scenario.backend=$backend", '-Dmohs.metadata.jobs=1000', '-Dmohs.perf.samples=200', '-Dmohs.perf.blocks=3',
            "-Dmohs.perf.label=$runLabel", "-Dmohs.perf.output=$outputPath", "-Dmohs.metadata.jvmArgs=$jvm")
        if ($ExecutionReads) { $arguments += '-Dmohs.perf.executionReads=true' }
        Write-Output "Measuring $runLabel"
        & mvn @arguments *> (Join-Path $runDirectory 'build.log')
        if ($LASTEXITCODE -ne 0) {
            Get-Content (Join-Path $runDirectory 'build.log') -Tail 55
            throw "Measurement failed: $runLabel"
        }
        Copy-Item -LiteralPath "mohs-benchmark/target/gc-$runLabel.log" -Destination (Join-Path $runDirectory 'gc.log')
        & jfr summary $recording | Set-Content -LiteralPath (Join-Path $runDirectory 'jfr-summary.txt') -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw "JFR summary failed: $runLabel" }
        Write-Output "Completed $runLabel"
    }
} finally { Pop-Location }
