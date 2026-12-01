<#
.SYNOPSIS  Checks that every component answers: health endpoints, the gateway, the web host and the sign-in redirect.
           Exit code 0 when everything is up. Run after start-all.ps1 or after a deployment.
#>
param([string]$Gateway = 'http://localhost:8080', [string]$Web = 'http://localhost:8090')
. "$PSScriptRoot\common.ps1"
$failed = 0
function Check([string]$Name, [scriptblock]$Test) {
  try { if (& $Test) { Write-Host "PASS $Name" -ForegroundColor Green; return } } catch { }
  Write-Host "FAIL $Name" -ForegroundColor Red; $script:failed++
}
foreach ($s in $Services) { Check "$($s.Name) health" { Wait-Healthy $s.Health 5 } }
Check 'web host serves the shell' { (Invoke-WebRequest "$Web/" -UseBasicParsing -TimeoutSec 5).Content -match 'app-root' }
Check 'web host serves the remotes' { (Invoke-WebRequest "$Web/remotes/pos-app/remoteEntry.json" -UseBasicParsing -TimeoutSec 5).StatusCode -eq 200 }
Check 'gateway serves the shell' { (Invoke-WebRequest "$Gateway/" -UseBasicParsing -TimeoutSec 5 -MaximumRedirection 0 -ErrorAction SilentlyContinue).StatusCode -in 200, 302 }
Check 'API without a session is refused (401)' {
  try { Invoke-WebRequest "$Gateway/api/session/me" -UseBasicParsing -TimeoutSec 5 | Out-Null; $false } catch { $_.Exception.Response.StatusCode.value__ -eq 401 }
}
Check 'sign-in starts at the identity service' {
  try { Invoke-WebRequest "$Gateway/oauth2/authorization/tre" -UseBasicParsing -TimeoutSec 5 -MaximumRedirection 0 | Out-Null; $false }
  catch { "$($_.Exception.Response.Headers.Location)" -match '/oauth2/authorize' }
}
if ($failed) { Write-Host "$failed check(s) failed." -ForegroundColor Red; exit 1 }
Write-Host 'All checks passed.' -ForegroundColor Green
