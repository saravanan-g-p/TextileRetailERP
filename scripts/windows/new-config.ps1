<#
.SYNOPSIS  Creates C:\tre\config from deployment\configuration-templates (never overwrites a file that exists).
           Then edit each file and replace every <...> placeholder.
#>
. "$PSScriptRoot\common.ps1"
New-Item -ItemType Directory -Force -Path $ConfigDir, (Join-Path $ConfigDir 'keys'), $LogDir | Out-Null
Get-ChildItem (Join-Path $RepoRoot 'deployment\configuration-templates') -Filter '*.example.yml' | ForEach-Object {
  $target = Join-Path $ConfigDir ($_.Name -replace '\.example\.yml$', '.yml')
  if (Test-Path $target) { Write-Host "kept     $target" }
  else { Copy-Item $_.FullName $target; Write-Host "created  $target" }
}
$left = Select-String -Path (Join-Path $ConfigDir '*.yml') -Pattern '<[A-Z0-9_]+>' -List
if ($left) {
  Write-Host "`nReplace the placeholders in:" -ForegroundColor Yellow
  $left | ForEach-Object { Write-Host "  $($_.Path)" }
  Write-Host 'Generate values with scripts\windows\new-secret.ps1.'
}
