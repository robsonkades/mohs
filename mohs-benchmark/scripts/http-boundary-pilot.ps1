param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$')][string]$WslAddress,
    [ValidateRange(1,99)][int]$Attempt=1
)
$ErrorActionPreference='Stop'
$checkout=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$rootPath=(Resolve-Path -LiteralPath $OutputRoot).Path
foreach($entry in Get-Content -LiteralPath (Join-Path $rootPath 'pilot-inputs-sha256.json') -Raw|ConvertFrom-Json){
    if((Get-FileHash -LiteralPath (Join-Path $checkout $entry.path)).Hash -ne $entry.sha256){throw "Pilot input changed: $($entry.path)"}
}
$label='boundary-pilot-{0:d2}-postgres' -f $Attempt
$directory=Join-Path $rootPath $label
if(Test-Path -LiteralPath $directory){throw "Preserve existing attempt: $label"}
New-Item -ItemType Directory -Path $directory|Out-Null
$recording=(Join-Path $directory 'recording.jfr').Replace('\','/')
$jvm="-Xms256m -Xmx512m -XX:+UseG1GC -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=profile,maxsize=1g,dumponexit=true -Xlog:gc*:file=target/gc-$label.log:time,uptime,level,tags"
$arguments=@('-q','-pl','mohs-benchmark','-am','package','-Dtest=DashboardHttpPerformanceScenario',
    '-Dsurefire.failIfNoSpecifiedTests=false','-Dskip.frontend=true','-Djacoco.skip=true','-Dmohs.scenario.backend=postgres',
    "-Dmohs.perf.label=$label","-Dmohs.perf.output=$rootPath","-Dmohs.metadata.jvmArgs=$jvm",
    ('-Dmohs.http.node='+ (Join-Path $checkout 'mohs-ui/target/frontend/v22.23.5/node/node.exe')),
    ('-Dmohs.http.client='+ (Join-Path $PSScriptRoot 'dashboard-http-client.mjs')),
    '-Dmohs.http.order=dashboard','-Dmohs.http.singlePhase=true','-Dmohs.http.pilot=true',
    '-Dmohs.http.attribution=true','-Dmohs.http.clientTimings=true','-Dmohs.http.boundaryTrace=true')
$arguments|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $directory 'arguments.json')
$status=[ordered]@{run=$label;startedAt=(Get-Date -Format o);status='running';scope='collection readiness pilot';warmSeconds=4;measureSeconds=8}
$status|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $directory 'status.json')
$oldHost=$env:TESTCONTAINERS_HOST_OVERRIDE
$monitor=$null
try {
    $env:TESTCONTAINERS_HOST_OVERRIDE=$WslAddress
    @{hostOverride=$WslAddress;scope='process only'}|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $directory 'routing.json')
    $shellPath=(Get-Process -Id $PID).Path
    $monitor=Start-Process -FilePath $shellPath -WindowStyle Hidden -PassThru -ArgumentList @('-NoProfile','-File',
        ('"'+(Join-Path $PSScriptRoot 'immediate-wake-resources.ps1')+'"'),'-RunDirectory',('"'+$directory+'"'))
    Push-Location $checkout
    try { & mvn @arguments *> (Join-Path $directory 'build.log'); $code=$LASTEXITCODE } finally { Pop-Location }
    $status.exitCode=$code; $status.endedAt=(Get-Date -Format o); $status.status=if($code -eq 0){'passed'}else{'failed'}
    $status|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $directory 'status.json')
    Copy-Item -LiteralPath (Join-Path $checkout 'mohs-benchmark/target/surefire-reports/TEST-io.mohs.store.jdbc.DashboardHttpPerformanceScenario.xml') -Destination (Join-Path $directory 'test-result.xml') -ErrorAction SilentlyContinue
    Copy-Item -LiteralPath (Join-Path $checkout "mohs-benchmark/target/gc-$label.log") -Destination (Join-Path $directory 'gc.log') -ErrorAction SilentlyContinue
    if($code -ne 0){Get-Content -LiteralPath (Join-Path $directory 'build.log') -Tail 40; throw "Pilot failed: $label"}
    & jfr summary $recording|Set-Content -LiteralPath (Join-Path $directory 'jfr-summary.txt')
    if($LASTEXITCODE -ne 0){throw 'JFR summary failed'}
    $status|ConvertTo-Json
} finally {
    $env:TESTCONTAINERS_HOST_OVERRIDE=$oldHost
    if($status.status -eq 'running'){$status.status='interrupted';$status|ConvertTo-Json|Set-Content -LiteralPath (Join-Path $directory 'status.json')}
    if($monitor -and -not $monitor.WaitForExit(5000)){Stop-Process -Id $monitor.Id}
}
