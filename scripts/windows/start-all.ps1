<#
.SYNOPSIS  Starts the whole application (Option A: one process per service) in dependency order and waits for health.
.DESCRIPTION
  Prerequisites: MySQL and Kafka running, C:\tre\config filled in, artifacts in C:\tre\app (build-all.ps1).
  Each service runs as `java -jar` with its own log in C:\tre\logs\<service>.out; the PID goes to C:\tre\run.
  Profile: 'prod' needs HTTPS in front of the gateway (secure cookies); use -Profile dev for a local trial on http.
  For production, register each command as a Windows service instead (see docs\deployment\deployment-guide.md).
#>
param([ValidateSet('dev', 'prod')][string]$Profile = 'dev', [switch]$NoWeb)
. "$PSScriptRoot\common.ps1"
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java' }
New-Item -ItemType Directory -Force -Path $RunDir, $LogDir | Out-Null
$env:TRE_CONFIG_DIR = $ConfigDir
$env:TRE_LOG_DIR = $LogDir

$heap = @{ 'service-discovery' = '256m'; 'api-gateway' = '512m'; 'identity-service' = '384m' }
foreach ($s in $Services) {
  $pidFile = Join-Path $RunDir "$($s.Name).pid"
  if ((Test-Path $pidFile) -and (Get-Process -Id (Get-Content $pidFile) -ErrorAction SilentlyContinue)) {
    Write-Host "$($s.Name) already running"; continue
  }
  $jar = Join-Path $AppDir $s.File
  if (-not (Test-Path $jar)) { throw "$jar not found. Run build-all.ps1 first." }
  $xmx = if ($heap.ContainsKey($s.Name)) { $heap[$s.Name] } else { '512m' }
  $out = Join-Path $LogDir "$($s.Name).out"
  $p = Start-Process -FilePath $java -ArgumentList "-Xmx$xmx", '-jar', "`"$jar`"", "--spring.profiles.active=$Profile" `
        -RedirectStandardOutput $out -RedirectStandardError "$out.err" -WindowStyle Hidden -PassThru
  Set-Content $pidFile $p.Id
  Write-Host -NoNewline "starting $($s.Name) (pid $($p.Id)) ... "
  if (Wait-Healthy $s.Health 240) { Write-Host 'UP' -ForegroundColor Green }
  else { Write-Host 'NOT UP' -ForegroundColor Red; throw "$($s.Name) did not become healthy. See $out" }
}

if (-not $NoWeb) {
  Require-Command node 'Install Node.js, or serve C:\tre\web with Tomcat (see the deployment guide) and use -NoWeb.'
  $pidFile = Join-Path $RunDir 'web.pid'
  if (-not ((Test-Path $pidFile) -and (Get-Process -Id (Get-Content $pidFile) -ErrorAction SilentlyContinue))) {
    $p = Start-Process node -ArgumentList "`"$TreHome\serve-web.mjs`"", "`"$TreHome\web`"", '8090' `
          -RedirectStandardOutput (Join-Path $LogDir 'web.out') -RedirectStandardError (Join-Path $LogDir 'web.out.err') -WindowStyle Hidden -PassThru
    Set-Content $pidFile $p.Id
  }
}
Write-Host "`nTRE is running. Open http://localhost:8080 (sign in as admin with the first-administrator password)." -ForegroundColor Green
