param([Parameter(Mandatory)][string]$RunDirectory)
$ErrorActionPreference='Stop'
$captured=$false
while($true){
    try {
        $status=Get-Content -LiteralPath (Join-Path $RunDirectory 'status.json') -Raw | ConvertFrom-Json
        if($status.status -ne 'running'){break}
        $idsPath=Join-Path $RunDirectory 'pids.json'
        $at=[DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        $java=@(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | ForEach-Object {
            $proc=Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue
            @{pid=$_.ProcessId;parent=$_.ParentProcessId;started=$_.CreationDate;cpuSeconds=$proc.CPU;rss=$proc.WorkingSet64;
                role=if($_.CommandLine -match 'surefirebooter'){'target'}elseif($_.CommandLine -match 'classworlds'){'maven'}else{'other'}}
        })
        $system=Get-CimInstance Win32_PerfFormattedData_PerfOS_Processor -Filter "Name='_Total'"
        @{epochMs=$at;cpuPercent=$system.PercentProcessorTime;java=$java} | ConvertTo-Json -Depth 5 -Compress | Add-Content -LiteralPath (Join-Path $RunDirectory 'host-resources.jsonl')
        if(Test-Path -LiteralPath $idsPath){
            $ids=Get-Content -LiteralPath $idsPath -Raw | ConvertFrom-Json
            foreach($role in @('target','generator')){
                $processId=if($role -eq 'target'){$ids.targetPid}else{$ids.generatorPid}
                $proc=Get-Process -Id $processId -ErrorAction SilentlyContinue
                if($proc){@{epochMs=$at;role=$role;pid=$processId;cpuSeconds=$proc.CPU;rss=$proc.WorkingSet64;privateBytes=$proc.PrivateMemorySize64} | ConvertTo-Json -Compress | Add-Content -LiteralPath (Join-Path $RunDirectory 'process-resources.jsonl')}
            }
        }
    } catch { @{at=(Get-Date -Format o);error=$_.Exception.Message} | ConvertTo-Json -Compress | Add-Content -LiteralPath (Join-Path $RunDirectory 'monitor-errors.jsonl') }
    Start-Sleep -Seconds 2
}
