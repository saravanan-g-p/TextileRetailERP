# Shared settings for the TRE Windows scripts. Dot-source it: . "$PSScriptRoot\common.ps1"
# Works in Windows PowerShell 5.1 and PowerShell 7.
$ErrorActionPreference = 'Stop'
$Script:RepoRoot  = (Resolve-Path "$PSScriptRoot\..\..").Path
$Script:TreHome   = if ($env:TRE_HOME) { $env:TRE_HOME } else { 'C:\tre' }
$Script:ConfigDir = if ($env:TRE_CONFIG_DIR) { $env:TRE_CONFIG_DIR } else { Join-Path $TreHome 'config' }
$Script:LogDir    = if ($env:TRE_LOG_DIR) { $env:TRE_LOG_DIR } else { Join-Path $TreHome 'logs' }
$Script:AppDir    = Join-Path $TreHome 'app'
$Script:RunDir    = Join-Path $TreHome 'run'

# Start order matters: discovery, then identity (issues tokens), organization (reference data), the gateway, then the rest.
$Script:Services = @(
  @{ Name = 'service-discovery';    File = 'service-discovery.jar';    Port = 8761; Health = 'http://localhost:8761/actuator/health' },
  @{ Name = 'identity-service';     File = 'identity-service.war';     Port = 9000; Health = 'http://localhost:9000/actuator/health' },
  @{ Name = 'organization-service'; File = 'organization-service.war'; Port = 8101; Health = 'http://localhost:8101/actuator/health' },
  @{ Name = 'api-gateway';          File = 'api-gateway.jar';          Port = 8080; Health = 'http://localhost:8080/actuator/health' },
  @{ Name = 'catalog-service';      File = 'catalog-service.war';      Port = 8102; Health = 'http://localhost:8102/actuator/health' },
  @{ Name = 'purchase-service';     File = 'purchase-service.war';     Port = 8103; Health = 'http://localhost:8103/actuator/health' },
  @{ Name = 'inventory-service';    File = 'inventory-service.war';    Port = 8104; Health = 'http://localhost:8104/actuator/health' },
  @{ Name = 'sales-service';        File = 'sales-service.war';        Port = 8105; Health = 'http://localhost:8105/actuator/health' }
)

function Wait-Healthy([string]$Url, [int]$TimeoutSeconds = 180) {
  $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
  while ((Get-Date) -lt $deadline) {
    try {
      $r = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 5
      if ($r.StatusCode -eq 200 -and $r.Content -match '"status"\s*:\s*"UP"') { return $true }
    } catch { }
    Start-Sleep -Seconds 3
  }
  return $false
}

function Read-Secret([string]$Prompt) {
  $s = Read-Host -Prompt $Prompt -AsSecureString
  $b = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($s)
  try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($b) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($b) }
}

function Require-Command([string]$Name, [string]$Hint) {
  if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) { throw "$Name not found on PATH. $Hint" }
}
