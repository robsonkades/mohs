param([Parameter(Mandatory)][string]$RunDirectory)
$ErrorActionPreference = 'Stop'
$destination = Join-Path $RunDirectory 'process-resources.csv'
$errorsPath = Join-Path $RunDirectory 'process-resource-errors.jsonl'
'epoch_ms,phase,role,process_id,working_set,private_bytes,cpu_seconds,threads' | Set-Content -LiteralPath $destination -Encoding utf8
while ($true) {
    $statusPath = Join-Path $RunDirectory 'status.json'
    try {
        $status = Get-Content -LiteralPath $statusPath -Raw | ConvertFrom-Json
        if ($status.status -ne 'running') { break }
        $idsPath = Join-Path $RunDirectory 'pids.json'
        if (Test-Path -LiteralPath $idsPath) {
            $ids = Get-Content -LiteralPath $idsPath -Raw | ConvertFrom-Json
            foreach ($role in @('target','generator')) {
                $processId = if ($role -eq 'target') { $ids.targetPid } else { $ids.generatorPid }
                $process = Get-Process -Id $processId -ErrorAction SilentlyContinue
                if ($process) {
                    $row = '{0},{1},{2},{3},{4},{5},{6},{7}' -f [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds(),$ids.phase,$role,
                        $processId,$process.WorkingSet64,$process.PrivateMemorySize64,$process.CPU.ToString([cultureinfo]::InvariantCulture),$process.Threads.Count
                    Add-Content -LiteralPath $destination -Value $row -Encoding utf8
                }
            }
        }
    } catch {
        @{at=(Get-Date -Format o);error=$_.Exception.Message} | ConvertTo-Json -Compress | Add-Content -LiteralPath $errorsPath -Encoding utf8
    }
    Start-Sleep -Seconds 2
}
