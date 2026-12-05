param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [ValidateSet('trace','observe','trace-control')][string[]]$Runs = @('trace','observe','trace-control')
)
$ErrorActionPreference = 'Stop'
$outputPath = [IO.Path]::GetFullPath($OutputRoot)
New-Item -ItemType Directory -Force -Path $outputPath | Out-Null
$configuration = Join-Path $outputPath 'diagnostic.jfc'
if (-not (Test-Path -LiteralPath $configuration)) {
    & jfr configure --input profile --output $configuration 'jdk.SocketRead#threshold=20ms' 'jdk.SocketRead#throttle=off'
    if ($LASTEXITCODE -ne 0) { throw 'Could not configure JFR' }
}
foreach ($run in $Runs) {
    $label = "diagnostic-$run-postgres"
    $directory = Join-Path $outputPath $label
    if (Test-Path -LiteralPath $directory) { throw "Preserve existing run: $label" }
    New-Item -ItemType Directory -Path $directory | Out-Null
    $recording = (Join-Path $directory 'recording.jfr').Replace('\','/')
    $jfc = $configuration.Replace('\','/')
    $mode = if ($run -eq 'observe') { 'observe' } else { 'trace' }
    $jvm = "-Xms256m -Xmx512m -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=$jfc,dumponexit=true -Xlog:gc*:file=target/gc-$label.log:time,uptime,level,tags"
    $arguments = @('-q','-pl','mohs-benchmark','-am','package','-Dtest=ExecutionBrowsePerformanceScenario',
        '-Dsurefire.failIfNoSpecifiedTests=false','-Dskip.frontend=true','-Djacoco.skip=true','-Dmohs.scenario.backend=postgres',
        '-Dmohs.metadata.jobs=200','-Dmohs.perf.samples=100','-Dmohs.perf.blocks=3',"-Dmohs.perf.label=$label", "-Dmohs.perf.output=$outputPath",
        "-Dmohs.metadata.jvmArgs=$jvm", "-Dmohs.perf.diagnostics=$mode", '-Dmohs.perf.capturePlans=false',
        '-Dmohs.perf.cells=legacy-page-json,browse-desc,browse-name,browse-id')
    $arguments | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'arguments.json') -Encoding utf8
    [pscustomobject]@{run=$label;startedAt=(Get-Date -Format o);status='running'} | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
    Write-Output "Measuring $label"
    & mvn @arguments *> (Join-Path $directory 'build.log')
    $code = $LASTEXITCODE
    [pscustomobject]@{run=$label;endedAt=(Get-Date -Format o);exitCode=$code;status=$(if ($code -eq 0) {'passed'} else {'failed'})} | ConvertTo-Json |
        Set-Content -LiteralPath (Join-Path $directory 'status.json') -Encoding utf8
    if ($code -ne 0) { Get-Content -LiteralPath (Join-Path $directory 'build.log') -Tail 45; throw "Diagnostic run failed: $label" }
    Copy-Item -LiteralPath "mohs-benchmark/target/gc-$label.log" -Destination (Join-Path $directory 'gc.log')
    & jfr summary $recording | Set-Content -LiteralPath (Join-Path $directory 'jfr-summary.txt') -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw "JFR summary failed: $label" }
    Write-Output "Completed $label"
}
