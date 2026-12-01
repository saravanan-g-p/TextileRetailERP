<#
.SYNOPSIS  Builds and tests the backend and the frontend, then copies the release artifacts to C:\tre\app.
.EXAMPLE   powershell -ExecutionPolicy Bypass -File scripts\windows\build-all.ps1
.EXAMPLE   ... build-all.ps1 -SkipTests        (faster, for a rebuild you have already tested)
#>
param([switch]$SkipTests, [switch]$SkipFrontend)
. "$PSScriptRoot\common.ps1"
Require-Command java 'Install JDK 25 and set JAVA_HOME.'

Push-Location (Join-Path $RepoRoot 'backend')
try {
  $goal = if ($SkipTests) { @('-B', 'package', '-DskipTests') } else { @('-B', 'verify') }
  & .\mvnw.cmd @goal
  if ($LASTEXITCODE -ne 0) { throw "Backend build failed (exit $LASTEXITCODE)." }
} finally { Pop-Location }

if (-not $SkipFrontend) {
  Require-Command npm 'Install Node.js 22 LTS (or 24 LTS).'
  Push-Location (Join-Path $RepoRoot 'frontend')
  try {
    npm ci
    if ($LASTEXITCODE -ne 0) { throw 'npm ci failed.' }
    if (-not $SkipTests) { npm test; if ($LASTEXITCODE -ne 0) { throw 'Frontend unit tests failed.' } }
    npm run build:web
    if ($LASTEXITCODE -ne 0) { throw 'Frontend build failed.' }
  } finally { Pop-Location }
}

New-Item -ItemType Directory -Force -Path $AppDir | Out-Null
$backend = Join-Path $RepoRoot 'backend'
Copy-Item "$backend\service-discovery\target\service-discovery-*.jar" (Join-Path $AppDir 'service-discovery.jar') -Force
Copy-Item "$backend\api-gateway\target\api-gateway.jar" $AppDir -Force
foreach ($s in 'identity', 'organization', 'catalog', 'purchase', 'inventory', 'sales') {
  Copy-Item "$backend\$s-service\target\$s-service.war" $AppDir -Force
}
if (-not $SkipFrontend) {
  $web = Join-Path $TreHome 'web'
  if (Test-Path $web) { Remove-Item $web -Recurse -Force }
  Copy-Item (Join-Path $RepoRoot 'frontend\web') $web -Recurse
  Copy-Item (Join-Path $RepoRoot 'frontend\scripts\serve-web.mjs') (Join-Path $TreHome 'serve-web.mjs') -Force
}
Write-Host "Artifacts copied to $AppDir$(if (-not $SkipFrontend) { " and $TreHome\web" })." -ForegroundColor Green
