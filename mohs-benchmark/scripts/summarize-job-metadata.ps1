param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [ValidatePattern('^(baseline|candidate)[a-z0-9-]*$')][string[]]$Labels = @('baseline-instrumented', 'candidate', 'baseline-control', 'candidate-repeat')
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $OutputRoot).Path
function Median($values) {
    $sorted = @($values | ForEach-Object { [double]$_ } | Sort-Object)
    if ($sorted.Count -eq 0) { throw 'No measured samples' }
    return $sorted[[int][math]::Floor($sorted.Count / 2)]
}
$summary = foreach ($label in $Labels) {
    foreach ($backend in @('h2', 'postgres', 'mysql', 'sqlserver')) {
        $directory = Join-Path $root "$label-$backend"
        if ($label -eq 'candidate-repeat' -and !(Test-Path -LiteralPath $directory)) { continue }
        $rows = Import-Csv -LiteralPath (Join-Path $directory 'measurements.csv') | Where-Object { [int]$_.block -gt 0 }
        foreach ($group in ($rows | Group-Object cell,callers)) {
            $first = $group.Group[0]
            [pscustomobject]@{
                label=$label; backend=$backend; cell=$first.cell; callers=[int]$first.callers; blocks=$group.Count
                samples_per_block=[int]$first.samples
                p50_ms=(Median $group.Group.p50_ms); p95_ms=(Median $group.Group.p95_ms); p99_ms=(Median $group.Group.p99_ms)
                max_block_p99_ms=($group.Group.p99_ms | ForEach-Object { [double]$_ } | Measure-Object -Maximum).Maximum
                ops_s=(Median $group.Group.ops_s); statements_op=(Median $group.Group.jdbc_exec_op)
                borrows_op=(Median $group.Group.borrows_op); borrow_us_op=(Median $group.Group.borrow_us_op)
                caller_alloc_bytes_op=(Median $group.Group.caller_alloc_bytes_op)
                process_cpu_ms=(Median $group.Group.process_cpu_ms)
                gc_count=(Median $group.Group.gc_count); gc_ms=(Median $group.Group.gc_ms)
            }
        }
        $recording = Join-Path $directory 'recording.jfr'
        foreach ($view in @('gc-pauses', 'cpu-load', 'thread-count', 'allocation-by-class', 'allocation-by-site', 'hot-methods', 'contention-by-site', 'heap-configuration')) {
            $viewFile = Join-Path $directory "jfr-$view.txt"
            if ((Test-Path -LiteralPath $viewFile) -and (Get-Item -LiteralPath $viewFile).LastWriteTime -gt (Get-Item -LiteralPath $recording).LastWriteTime) { continue }
            & jfr view $view $recording | Set-Content -LiteralPath $viewFile -Encoding utf8
            if ($LASTEXITCODE -ne 0) { throw "JFR view failed: $view $directory" }
        }
    }
}
$summary | Export-Csv -LiteralPath (Join-Path $root 'summary.csv')
$summary | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $root 'summary.json') -Encoding utf8
Write-Output "Summarized $($summary.Count) workload cells"
