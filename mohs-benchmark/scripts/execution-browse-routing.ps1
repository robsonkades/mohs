param(
    [Parameter(Mandatory)][string]$OutputRoot,
    [Parameter(Mandatory)][ValidatePattern('^\d{1,3}(\.\d{1,3}){3}$')][string]$WslAddress
)
$ErrorActionPreference='Stop'
$previousHost=$env:TESTCONTAINERS_HOST_OVERRIDE
$outputPath=[IO.Path]::GetFullPath($OutputRoot)
try {
    foreach($run in @('routing-direct-1','routing-localhost-control','routing-direct-2')) {
        $directory=Join-Path $outputPath $run
        if(Test-Path -LiteralPath $directory) { throw "Preserve existing routing run: $run" }
        New-Item -ItemType Directory -Path $directory | Out-Null
        $env:TESTCONTAINERS_HOST_OVERRIDE=if($run -eq 'routing-localhost-control') {$null} else {$WslAddress}
        [pscustomobject]@{run=$run;hostOverride=$env:TESTCONTAINERS_HOST_OVERRIDE;startedAt=(Get-Date -Format o)} |
            ConvertTo-Json | Set-Content -LiteralPath (Join-Path $directory 'routing.json') -Encoding utf8
        & (Join-Path $PSScriptRoot 'execution-browse-diagnostics.ps1') -OutputRoot $directory -Runs trace
    }
} finally { $env:TESTCONTAINERS_HOST_OVERRIDE=$previousHost }
