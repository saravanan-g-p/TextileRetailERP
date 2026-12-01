<#
.SYNOPSIS  Dumps every TRE schema with mysqldump into C:\tre\backups\<yyyy-MM-dd_HHmm>\ and keeps the last N runs.
.DESCRIPTION
  One consistent dump per schema (--single-transaction, InnoDB only), including triggers, plus a SHA-256 list so a
  copy can be checked before a restore. Point-in-time recovery additionally needs the MySQL binary logs, which this
  script does not copy (see docs/deployment/deployment-guide.md, "Backups").

  The account needs SELECT, SHOW VIEW, TRIGGER and LOCK TABLES on `tre\_%`.* and PROCESS globally (verified on
  MySQL 8.4.2). Use this dedicated backup account, not root, for scheduled runs. The password is read from the TRE_BACKUP_PASSWORD
  environment variable for scheduled tasks, or asked for when it is not set, and is passed to mysqldump in a
  temporary option file readable only by you.

  Restore one schema (stop the service that owns it first):
    mysql --defaults-extra-file=<option file> tre_sales < tre_sales.sql
.EXAMPLE
  .\backup-db.ps1 -User tre_backup -Keep 14
#>
param(
  [string]$User = 'tre_backup',
  [string]$MySqlHost = 'localhost',
  [int]$Port = 3306,
  [string]$MySqlDump = 'mysqldump',
  [string]$Target = '',
  [int]$Keep = 14
)
. "$PSScriptRoot\common.ps1"
Require-Command $MySqlDump 'Add "C:\Program Files\MySQL\MySQL Server 8.4\bin" to PATH, or pass -MySqlDump <path to mysqldump.exe>.'

$schemas = 'tre_identity', 'tre_organization', 'tre_catalog', 'tre_purchase', 'tre_inventory', 'tre_sales', 'tre_gateway'
if (-not $Target) { $Target = Join-Path $TreHome 'backups' }
$runDir = Join-Path $Target (Get-Date -Format 'yyyy-MM-dd_HHmm')
New-Item -ItemType Directory -Force -Path $runDir | Out-Null

$pw = if ($env:TRE_BACKUP_PASSWORD) { $env:TRE_BACKUP_PASSWORD } else { Read-Secret "MySQL password for $User" }
$cnf = Join-Path $env:TEMP ("tre-backup-" + [guid]::NewGuid() + '.cnf')
$failed = @()
try {
  New-Item -ItemType File -Path $cnf -Force | Out-Null
  icacls $cnf /inheritance:r /grant:r "$($env:USERNAME):F" | Out-Null
  Set-Content -Path $cnf -Value "[client]`nuser=$User`npassword=`"$pw`"`nhost=$MySqlHost`nport=$Port" -Encoding ascii
  foreach ($db in $schemas) {
    $out = Join-Path $runDir "$db.sql"
    Write-Host "Dumping $db ..."
    # --result-file keeps the dump byte-exact (PowerShell redirection would re-encode it as UTF-16).
    & $MySqlDump "--defaults-extra-file=$cnf" --single-transaction --quick --triggers `
      --set-gtid-purged=OFF --no-tablespaces --default-character-set=utf8mb4 "--result-file=$out" --databases $db
    if ($LASTEXITCODE -ne 0) { $failed += $db; Remove-Item $out -Force -ErrorAction SilentlyContinue }
  }
} finally {
  Remove-Item $cnf -Force -ErrorAction SilentlyContinue
}

Get-ChildItem $runDir -Filter *.sql | Get-FileHash -Algorithm SHA256 |
  ForEach-Object { "{0}  {1}" -f $_.Hash.ToLower(), (Split-Path $_.Path -Leaf) } |
  Set-Content -Path (Join-Path $runDir 'SHA256SUMS') -Encoding ascii

# Keep only the newest $Keep complete runs.
Get-ChildItem $Target -Directory | Sort-Object Name -Descending | Select-Object -Skip $Keep |
  ForEach-Object { Remove-Item $_.FullName -Recurse -Force }

if ($failed.Count -gt 0) {
  Write-Host "Backup FAILED for: $($failed -join ', '). Files are in $runDir" -ForegroundColor Red
  exit 1
}
Write-Host "Backup complete: $runDir" -ForegroundColor Green
