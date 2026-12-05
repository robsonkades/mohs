param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$')][string]$WslAddress,
    [ValidateSet('postgres','mysql','sqlserver')][string[]]$Backends = @('postgres','mysql','sqlserver'),
    [ValidateSet('control-before','attribution','control-after')][string[]]$Runs = @('control-before','attribution','control-after')
)
$ErrorActionPreference = 'Stop'
$outputPath = [IO.Path]::GetFullPath($OutputRoot)
$checkoutPath = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$previousHost = $env:TESTCONTAINERS_HOST_OVERRIDE
$cells = @{postgres='browse-cursor';mysql='browse-none';sqlserver='browse-name'}
Push-Location $checkoutPath
try {
    $env:TESTCONTAINERS_HOST_OVERRIDE = $WslAddress
    New-Item -ItemType Directory -Force -Path $outputPath | Out-Null
    $configuration = Join-Path $outputPath 'attribution.jfc'
    if (-not (Test-Path -LiteralPath $configuration)) {
        & jfr configure --input profile --output $configuration 'jdk.SocketRead#threshold=1ms' 'jdk.SocketRead#throttle=off'
        if ($LASTEXITCODE -ne 0) { throw 'Could not configure JFR' }
    }
    foreach ($backend in $Backends) { foreach ($run in $Runs) {
        $label = "residual-$run-$backend"
        $directory = Join-Path $outputPath $label
        if (Test-Path -LiteralPath $directory) { throw "Preserve existing run: $label" }
        New-Item -ItemType Directory -Path $directory | Out-Null
        $recording = (Join-Path $directory 'recording.jfr').Replace('\','/')
        $jfc = $configuration.Replace('\','/')
        $mode = if ($run -eq 'attribution') { 'attribution' } else { 'none' }
        $jvm = "-Xms256m -Xmx512m -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=$jfc,dumponexit=true -Xlog:gc*:file=target/gc-$label.log:time,uptime,level,tags"
        $arguments = @('-q','-pl','mohs-benchmark','-am','package','-Dtest=ExecutionBrowsePerformanceScenario',
            '-Dsurefire.failIfNoSpecifiedTests=false','-Dskip.frontend=true','-Djacoco.skip=true',"-Dmohs.scenario.backend=$backend",
            '-Dmohs.metadata.jobs=200','-Dmohs.perf.samples=100','-Dmohs.perf.blocks=3',"-Dmohs.perf.label=$label", "-Dmohs.perf.output=$outputPath",
            "-Dmohs.metadata.jvmArgs=$jvm", "-Dmohs.perf.diagnostics=$mode", '-Dmohs.perf.capturePlans=false',
            "-Dmohs.perf.cells=legacy-page-json,$($cells[$backend])")
        $arguments | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'arguments.json') -Encoding utf8
        [pscustomobject]@{hostOverride=$env:TESTCONTAINERS_HOST_OVERRIDE;scope='process environment only'} |
            ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'routing.json') -Encoding utf8
        [pscustomobject]@{run=$label;startedAt=(Get-Date -Format o);status='running'} | ConvertTo-Json |
            Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
        Write-Output "Measuring $label"
        & mvn @arguments *> (Join-Path $directory 'build.log')
        $code = $LASTEXITCODE
        [pscustomobject]@{run=$label;endedAt=(Get-Date -Format o);exitCode=$code;status=$(if ($code -eq 0) {'passed'} else {'failed'})} | ConvertTo-Json |
            Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
        if ($code -ne 0) { Get-Content -LiteralPath (Join-Path $directory 'build.log') -Tail 45; throw "Attribution run failed: $label" }
        Copy-Item -LiteralPath "mohs-benchmark/target/gc-$label.log" -Destination (Join-Path $directory 'gc.log')
        & jfr summary $recording | Set-Content -LiteralPath (Join-Path $directory 'jfr-summary.txt') -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw "JFR summary failed: $label" }
        Write-Output "Completed $label"
    } }
} finally {
    $env:TESTCONTAINERS_HOST_OVERRIDE = $previousHost
    Pop-Location
}
