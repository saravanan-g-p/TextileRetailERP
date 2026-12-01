<#
.SYNOPSIS  Creates the 7 TRE schemas and their MySQL users with the passwords you type, and sets
           log_bin_trust_function_creators (needed for the triggers Flyway creates, DEC-T29).
.DESCRIPTION
  Asks for the MySQL root password and one password per service user and pipes the SQL straight into mysql.exe,
  so the service passwords are never written to disk. Nothing is written to the repository.
  Tables are created later by each service (Flyway) at its first start.
  Put the same passwords in C:\tre\config\<service>.yml.
#>
param([string]$MySqlHost = 'localhost', [int]$Port = 3306, [string]$Mysql = 'mysql')
. "$PSScriptRoot\common.ps1"
Require-Command $Mysql 'Add "C:\Program Files\MySQL\MySQL Server 8.4\bin" to PATH, or pass -Mysql <path to mysql.exe>.'

$sql = Get-Content (Join-Path $RepoRoot 'database\development\create-schemas-and-users.sql') -Raw
$names = [regex]::Matches($sql, "CHANGE_ME_[A-Z_]+") | ForEach-Object { $_.Value } | Sort-Object -Unique
foreach ($n in $names) {
  $label = ($n -replace '^CHANGE_ME_', '').ToLower().Replace('_', ' ')
  do { $pw = Read-Secret "Password for $label (min 12 chars, no single quote)" } while ($pw.Length -lt 12 -or $pw.Contains("'"))
  $sql = $sql.Replace("'$n'", "'$pw'")
}
$cnf = Join-Path $env:TEMP ("tre-root-" + [guid]::NewGuid() + '.cnf')
try {
  $root = Read-Secret 'MySQL root password'
  # Password in an option file readable only by you, so it never appears on a command line.
  Set-Content -Path $cnf -Value "[client]`nuser=root`npassword=`"$root`"`nhost=$MySqlHost`nport=$Port" -Encoding ascii
  icacls $cnf /inheritance:r /grant:r "$($env:USERNAME):R" | Out-Null
  $sql | & $Mysql "--defaults-extra-file=$cnf"
  if ($LASTEXITCODE -ne 0) { throw "mysql failed (exit $LASTEXITCODE)." }
} finally {
  Remove-Item $cnf -Force -ErrorAction SilentlyContinue
}
Write-Host 'Schemas and users created. Now fill the same passwords into C:\tre\config\*.yml.' -ForegroundColor Green
