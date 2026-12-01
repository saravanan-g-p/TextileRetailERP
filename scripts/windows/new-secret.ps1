<#
.SYNOPSIS  Prints a cryptographically random secret (Base64) for passwords, client secrets and the bank-account key.
.EXAMPLE   powershell -File scripts\windows\new-secret.ps1 -Bytes 32
#>
param([int]$Bytes = 32)
$buf = New-Object byte[] $Bytes
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($buf) } finally { $rng.Dispose() }
[Convert]::ToBase64String($buf)
