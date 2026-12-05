param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$')][string]$WslAddress,
    [switch]$Pilot
)
$ErrorActionPreference='Stop'
$candidate=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$outputPath=(Resolve-Path -LiteralPath $OutputRoot).Path
$baseline=(Resolve-Path -LiteralPath (Join-Path $outputPath 'baseline-measured')).Path
$shellPath=(Get-Process -Id $PID).Path
$node=Join-Path $candidate 'mohs-ui/target/frontend/v22.23.5/node/node.exe'
$client=Join-Path $PSScriptRoot 'dashboard-http-client.mjs'
$oldHost=$env:TESTCONTAINERS_HOST_OVERRIDE
try {
    $env:TESTCONTAINERS_HOST_OVERRIDE=$WslAddress
    $backends=if($Pilot){@('h2')}else{@('h2','postgres','mysql','sqlserver')}
    $arms=if($Pilot){@('candidate-1')}else{@('baseline-1','candidate-1','candidate-2','baseline-2')}
    foreach($backend in $backends) {
        foreach($arm in $arms) {
            $treatment=$arm.Split('-')[0]
            $checkout=if($treatment -eq 'baseline'){$baseline}else{$candidate}
            $manifest=Get-Content -LiteralPath (Join-Path $outputPath 'measured-source-sha256.json') -Raw | ConvertFrom-Json
            foreach($entry in $manifest) {
                if((Get-FileHash -LiteralPath (Join-Path $checkout $entry.path)).Hash -ne $entry.$treatment){
                    throw "Changed input: $treatment/$($entry.path)"
                }
            }
            $runnerManifest=Get-Content -LiteralPath (Join-Path $outputPath 'runner-sha256.json') -Raw | ConvertFrom-Json
            foreach($entry in $runnerManifest) {
                if((Get-FileHash -LiteralPath (Join-Path $candidate $entry.path)).Hash -ne $entry.sha256){throw "Changed runner: $($entry.path)"}
            }
            $label=if($Pilot){"pilot-01-$backend-$arm"}else{"wake-$backend-$arm"}
            $directory=Join-Path $outputPath $label
            if(Test-Path -LiteralPath $directory){
                $completed=Get-Content -LiteralPath (Join-Path $directory 'status.json') -Raw | ConvertFrom-Json
                if($completed.status -in @('passed','completed-recovered')){
                    Write-Output "Preserved completed run $label"
                    continue
                }
                throw "Existing run needs recovery; never overwrite: $label"
            }
            New-Item -ItemType Directory -Path $directory | Out-Null
            $recording=(Join-Path $directory 'recording.jfr').Replace('\','/')
            $jvm="-Xms256m -Xmx512m -XX:+UseG1GC -XX:ActiveProcessorCount=4 -XX:StartFlightRecording=filename=$recording,settings=profile,dumponexit=true -Xlog:gc*:file=target/gc-$label.log:time,uptime,level,tags"
            $arguments=@('-q','-pl','mohs-benchmark','-am','package','-Dtest=DashboardHttpPerformanceScenario',
                '-Dsurefire.failIfNoSpecifiedTests=false','-Dskip.frontend=true','-Djacoco.skip=true',
                "-Dmohs.scenario.backend=$backend",'-Dmohs.metadata.jobs=200',"-Dmohs.perf.label=$label",
                "-Dmohs.perf.output=$outputPath","-Dmohs.metadata.jvmArgs=$jvm","-Dmohs.http.node=$node",
                "-Dmohs.http.client=$client",'-Dmohs.http.order=dashboard','-Dmohs.http.singlePhase=true',
                '-Dmohs.http.attribution=false',"-Dmohs.http.pilot=$($Pilot.IsPresent.ToString().ToLowerInvariant())",'-Dmohs.http.wakePlans=true')
            $arguments | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'arguments.json')
            @{hostOverride=$env:TESTCONTAINERS_HOST_OVERRIDE;scope='process only'} | ConvertTo-Json |
                Set-Content -LiteralPath (Join-Path $directory 'routing.json')
            $status=[ordered]@{run=$label;backend=$backend;arm=$arm;treatment=$treatment;checkout=$checkout;pilot=$Pilot.IsPresent;
                startedAt=(Get-Date -Format o);status='running'}
            $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json')
            $monitor=Start-Process -FilePath $shellPath -WindowStyle Hidden -PassThru -ArgumentList @('-NoProfile','-File',
                ('"'+(Join-Path $PSScriptRoot 'immediate-wake-resources.ps1')+'"'),'-RunDirectory',('"'+$directory+'"'))
            Write-Output "Measuring $label"
            Push-Location $checkout
            try {
                & mvn @arguments *> (Join-Path $directory 'build.log')
                $code=$LASTEXITCODE
                $status.exitCode=$code; $status.endedAt=(Get-Date -Format o); $status.status=if($code -eq 0){'passed'}else{'failed'}
                $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json')
                Copy-Item -LiteralPath 'mohs-benchmark/target/surefire-reports/TEST-io.mohs.store.jdbc.DashboardHttpPerformanceScenario.xml' -Destination (Join-Path $directory 'test-result.xml') -ErrorAction SilentlyContinue
                Copy-Item -LiteralPath "mohs-benchmark/target/gc-$label.log" -Destination (Join-Path $directory 'gc.log') -ErrorAction SilentlyContinue
                if(Test-Path -LiteralPath $recording){
                    & jfr summary $recording | Set-Content -LiteralPath (Join-Path $directory 'jfr-summary.txt')
                    if($LASTEXITCODE -ne 0){throw 'JFR summary failed'}
                }
                if($code -ne 0){Get-Content -LiteralPath (Join-Path $directory 'build.log') -Tail 45; throw "Run failed: $label"}
            } finally {
                Pop-Location
                if($status.status -eq 'running'){$status.status='interrupted'; $status | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'status.json')}
                if(-not $monitor.WaitForExit(5000)){Stop-Process -Id $monitor.Id}
            }
            Write-Output "Completed $label"
        }
    }
} finally { $env:TESTCONTAINERS_HOST_OVERRIDE=$oldHost }
