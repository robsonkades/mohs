param([int]$TargetProcessId, [string]$OutputFile)
$ErrorActionPreference = 'Stop'
$writer = [IO.StreamWriter]::new($OutputFile, $false, [Text.UTF8Encoding]::new($false))
$writer.AutoFlush = $true
try {
    while ($true) {
        $observedProcess = Get-Process -Id $TargetProcessId -ErrorAction SilentlyContinue
        if ($null -eq $observedProcess) { break }
        try {
            $sample = [ordered]@{ at = [DateTime]::UtcNow.ToString('o'); cpuMs = $observedProcess.TotalProcessorTime.TotalMilliseconds;
                workingSet = $observedProcess.WorkingSet64; privateBytes = $observedProcess.PrivateMemorySize64; threads = $observedProcess.Threads.Count }
            $writer.WriteLine(($sample | ConvertTo-Json -Compress))
        } finally { $observedProcess.Dispose() }
        Start-Sleep -Milliseconds 2000
    }
} finally { $writer.Dispose() }
