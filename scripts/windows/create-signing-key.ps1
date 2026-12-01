<#
.SYNOPSIS  Creates the RSA token-signing keystore for identity-service (PKCS#12, alias tre-jwt).
           The keystore password you type must go into identity-service.yml (tre.identity.signing.keystore-password).
.NOTES     Key rotation: add a new alias to the same keystore and point key-alias at it; every key in the
           keystore is published in the JWK set, so tokens signed with the old key stay valid until they expire.
#>
param([string]$Alias = 'tre-jwt', [int]$Days = 730)
. "$PSScriptRoot\common.ps1"
$keytool = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\keytool.exe' } else { 'keytool' }
$keys = Join-Path $ConfigDir 'keys'
$store = Join-Path $keys 'jwt-signing.p12'
New-Item -ItemType Directory -Force -Path $keys | Out-Null
if (Test-Path $store) {
  Write-Host "$store exists. A new alias is added to it (keytool refuses an alias that is already there)." -ForegroundColor Yellow
}
$pw = Read-Secret 'Keystore password (at least 12 characters)'
if ($pw.Length -lt 12) { throw 'Use at least 12 characters.' }
$env:TRE_KS_PW = $pw
try {
  & $keytool -genkeypair -alias $Alias -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity $Days `
    -dname 'CN=TRE token signing' -storetype PKCS12 -keystore $store -storepass:env TRE_KS_PW -keypass:env TRE_KS_PW
  if ($LASTEXITCODE -ne 0) { throw "keytool failed (exit $LASTEXITCODE)." }
} finally { Remove-Item Env:\TRE_KS_PW -ErrorAction SilentlyContinue }
Write-Host "Created $store (alias $Alias). Put the password in $ConfigDir\identity-service.yml." -ForegroundColor Green
