<#
.SYNOPSIS  Stops what start-all.ps1 started, in reverse order (business services first, discovery last).
#>
. "$PSScriptRoot\common.ps1"
$names = @('web') + ($Services | ForEach-Object { $_.Name } | Sort-Object { [array]::IndexOf(($Services | ForEach-Object { $_.Name }), $_) } -Descending)
foreach ($n in $names) {
  $pidFile = Join-Path $RunDir "$n.pid"
  if (-not (Test-Path $pidFile)) { continue }
  $p = Get-Process -Id (Get-Content $pidFile) -ErrorAction SilentlyContinue
  if ($p) {
    # Spring Boot shuts down gracefully on CTRL+C, which Windows cannot send to a hidden process; Stop-Process is a hard stop.
    # In-flight requests fail and are retried by clients (all posting endpoints are idempotent). Use Windows services in production.
    Stop-Process -Id $p.Id -Force
    Write-Host "stopped $n (pid $($p.Id))"
  }
  Remove-Item $pidFile -Force
}
