param(
    [Parameter(Mandatory)][string]$Checkout,
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^(baseline|candidate)[a-z0-9-]*$')][string]$Label,
    [ValidateSet('h2','postgres','mysql','sqlserver')][string[]]$Backends = @('h2','postgres','mysql','sqlserver'),
    [ValidateSet('read','mixed','plans')][string]$Mode = 'read',
    [string]$HostOverride
)
$ErrorActionPreference = 'Stop'
$checkoutPath = (Resolve-Path -LiteralPath $Checkout).Path
$outputPath = [IO.Path]::GetFullPath($OutputRoot)
$previousHost = $env:TESTCONTAINERS_HOST_OVERRIDE
Push-Location $checkoutPath
try {
    if ($PSBoundParameters.ContainsKey('HostOverride')) { $env:TESTCONTAINERS_HOST_OVERRIDE = $HostOverride }
    foreach ($backend in $Backends) {
        $runLabel = "$Label-$backend"
        $runDirectory = Join-Path $outputPath $runLabel
        if (Test-Path -LiteralPath (Join-Path $runDirectory 'build.log')) { throw "Preserve existing run: $runLabel" }
        New-Item -ItemType Directory -Force -Path $runDirectory | Out-Null
        [pscustomobject]@{hostOverride=$env:TESTCONTAINERS_HOST_OVERRIDE;scope='process environment only'} |
            ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runDirectory 'routing.json') -Encoding utf8
        $recording = (Join-Path $runDirectory 'recording.jfr').Replace('\','/')
        $jvm = "-Xms256m -Xmx512m -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=profile,dumponexit=true -Xlog:gc*:file=target/gc-$runLabel.log:time,uptime,level,tags"
        $scenario = if ($Mode -eq 'mixed') { 'JobMetadataPerformanceScenario' } else { 'ExecutionBrowsePerformanceScenario' }
        $jobs = if ($Mode -eq 'mixed') { 1000 } else { 200 }
        $arguments = @('-q','-pl','mohs-benchmark','-am','package',"-Dtest=$scenario",'-Dsurefire.failIfNoSpecifiedTests=false',
            '-Dskip.frontend=true','-Djacoco.skip=true',"-Dmohs.scenario.backend=$backend", "-Dmohs.metadata.jobs=$jobs",
            '-Dmohs.perf.samples=100','-Dmohs.perf.blocks=3',"-Dmohs.perf.label=$runLabel", "-Dmohs.perf.output=$outputPath", "-Dmohs.metadata.jvmArgs=$jvm")
        if ($Mode -eq 'mixed') {
            $arguments += @('-Dmohs.perf.executionReads=true','-Dmohs.perf.retainedExecutions=10000')
            if ($Label.StartsWith('candidate')) { $arguments += '-Dmohs.perf.browseReads=true' }
        }
        if ($Mode -eq 'plans') { $arguments += '-Dmohs.perf.planOnly=true' }
        [pscustomobject]@{run=$runLabel;mode=$Mode;startedAt=(Get-Date -Format o);status='running'} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runDirectory 'status.json') -Encoding utf8
        Write-Output "Measuring $runLabel ($Mode)"
        & mvn @arguments *> (Join-Path $runDirectory 'build.log')
        $result = $LASTEXITCODE
        [pscustomobject]@{run=$runLabel;mode=$Mode;endedAt=(Get-Date -Format o);exitCode=$result;status=$(if ($result -eq 0) {'passed'} else {'failed'})} | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $runDirectory 'status.json') -Encoding utf8
        if ($result -ne 0) { Get-Content (Join-Path $runDirectory 'build.log') -Tail 45; throw "Measurement failed: $runLabel" }
        Copy-Item -LiteralPath "mohs-benchmark/target/gc-$runLabel.log" -Destination (Join-Path $runDirectory 'gc.log')
        & jfr summary $recording | Set-Content -LiteralPath (Join-Path $runDirectory 'jfr-summary.txt') -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw "JFR summary failed: $runLabel" }
        Write-Output "Completed $runLabel"
    }
} finally {
    $env:TESTCONTAINERS_HOST_OVERRIDE = $previousHost
    Pop-Location
}
