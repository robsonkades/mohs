param(
    [Parameter(Mandatory)][string]$ApplicationJar,
    [Parameter(Mandatory)][string]$FrontendDist
)
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$jarPath=Resolve-Path -LiteralPath $ApplicationJar
$outer=[IO.Compression.ZipFile]::OpenRead($jarPath)
try {
  $ui=@($outer.Entries|Where-Object FullName -match '^BOOT-INF/lib/mohs-ui-[^/]+\.jar$')
  if($ui.Count -ne 1){throw 'Expected one dashboard JAR'}
  $buffer=[IO.MemoryStream]::new()
  $stream=$ui[0].Open()
  try {$stream.CopyTo($buffer)}finally{$stream.Dispose()}
  $buffer.Position=0
  $inner=[IO.Compression.ZipArchive]::new($buffer,[IO.Compression.ZipArchiveMode]::Read)
  try {
    $dist=(Resolve-Path -LiteralPath $FrontendDist).Path
    $want=[Collections.Generic.Dictionary[string,string]]::new([StringComparer]::Ordinal)
    Get-ChildItem -LiteralPath $dist -Recurse -File -Force |ForEach-Object {
      $key=[IO.Path]::GetRelativePath($dist,$_.FullName).Replace('\','/')
      $want[$key]=(Get-FileHash -LiteralPath $_.FullName).Hash
    }
    $seen=[Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    foreach($entry in $inner.Entries){
      if(-not $entry.FullName.StartsWith('mohs-ui-webapp/') -or -not $entry.Name){continue}
      $key=$entry.FullName.Substring('mohs-ui-webapp/'.Length)
      $s=$entry.Open()
      try {$hash=(Get-FileHash -InputStream $s).Hash} finally {$s.Dispose()}
      if((-not $seen.Add($key)) -or (-not $want.ContainsKey($key)) -or $want[$key] -ne $hash){throw "Duplicate, obsolete or altered asset $key"}
    }
    if($seen.Count -ne $want.Count){throw "Missing assets: expected $($want.Count) found $($seen.Count)"}
    [PSCustomObject]@{files=$seen.Count;sha256=(Get-FileHash $jarPath).Hash;obsolete=0;missing=0}|ConvertTo-Json
  } finally {$inner.Dispose();$buffer.Dispose()}
}finally{$outer.Dispose()}
