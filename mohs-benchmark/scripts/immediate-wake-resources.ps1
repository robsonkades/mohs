param([Parameter(Mandatory)][string]$RunDirectory)
$ErrorActionPreference='Stop'
$timer=[Diagnostics.Stopwatch]::StartNew()
$nextMs=0L
while($true){
    try {
        $status=Get-Content -LiteralPath (Join-Path $RunDirectory 'status.json') -Raw | ConvertFrom-Json
        if($status.status -ne 'running'){break}
        $sampleStart=$timer.ElapsedMilliseconds
        $at=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $idsPath=Join-Path $RunDirectory 'pids.json'
        if(Test-Path -LiteralPath $idsPath){
            $ids=Get-Content -LiteralPath $idsPath -Raw | ConvertFrom-Json
            foreach($role in @('target','generator')){
                $processId=if($role -eq 'target'){$ids.targetPid}else{$ids.generatorPid}
                $proc=Get-Process -Id $processId -ErrorAction SilentlyContinue
                if($proc){@{epochMs=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds();role=$role;pid=$processId;
                    cpuSeconds=$proc.CPU;rss=$proc.WorkingSet64;privateBytes=$proc.PrivateMemorySize64} |
                    ConvertTo-Json -Compress | Add-Content -LiteralPath (Join-Path $RunDirectory 'process-resources.jsonl')}
            }
        }
        $java=@(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | ForEach-Object {
            $proc=Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue
            @{pid=$_.ProcessId;parent=$_.ParentProcessId;started=$_.CreationDate;cpuSeconds=$proc.CPU;rss=$proc.WorkingSet64;
                role=if($_.CommandLine -match 'surefirebooter'){'target'}elseif($_.CommandLine -match 'classworlds'){'maven'}else{'other'}}
        })
        $system=Get-CimInstance Win32_PerfFormattedData_PerfOS_Processor -Filter "Name='_Total'"
        @{epochMs=$at;cpuPercent=$system.PercentProcessorTime;java=$java;lagMs=($sampleStart-$nextMs);
            sampleDurationMs=($timer.ElapsedMilliseconds-$sampleStart)} |
            ConvertTo-Json -Depth 5 -Compress | Add-Content -LiteralPath (Join-Path $RunDirectory 'host-resources.jsonl')
    } catch { @{at=(Get-Date -Format o);error=$_.Exception.Message} | ConvertTo-Json -Compress |
        Add-Content -LiteralPath (Join-Path $RunDirectory 'monitor-errors.jsonl') }
    $nextMs+=2000
    if($timer.ElapsedMilliseconds -ge $nextMs){
        $missed=1+[Math]::Floor(($timer.ElapsedMilliseconds-$nextMs)/2000)
        @{at=(Get-Date -Format o);missedDeadlines=$missed} | ConvertTo-Json -Compress |
            Add-Content -LiteralPath (Join-Path $RunDirectory 'monitor-overruns.jsonl')
        $nextMs+=$missed*2000
    }
    $remaining=$nextMs-$timer.ElapsedMilliseconds
    if($remaining -gt 0){Start-Sleep -Milliseconds $remaining}
}
