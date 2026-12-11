# Creates an ECDSA P-256 key pair for signing development runtime manifests.
[CmdletBinding()]
param(
    [string]$OutDir = (Get-Location).Path,
    [string]$Name = 'manifest',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

function Fail([string]$Message) {
    Write-Host "error: $Message" -ForegroundColor Red
    exit 2
}

if (-not (Get-Command openssl -ErrorAction SilentlyContinue)) {
    Fail ("openssl was not found on PATH. Install OpenSSL (Git for Windows also ships openssl.exe) " +
        "before creating the manifest key pair.")
}

if (-not (Test-Path -LiteralPath $OutDir -PathType Container)) {
    New-Item -ItemType Directory -Path $OutDir | Out-Null
}

$privateKey = Join-Path $OutDir "$Name-private.pem"
$publicKey = Join-Path $OutDir "$Name-public.pem"
if (-not $Force) {
    if (Test-Path -LiteralPath $privateKey) { Fail "refusing to overwrite existing $privateKey (use -Force)" }
    if (Test-Path -LiteralPath $publicKey) { Fail "refusing to overwrite existing $publicKey (use -Force)" }
}

& openssl ecparam -name prime256v1 -genkey -noout -out $privateKey
if ($LASTEXITCODE -ne 0) { Fail 'openssl failed to generate the EC private key' }

& openssl pkey -in $privateKey -pubout -out $publicKey
if ($LASTEXITCODE -ne 0) { Fail 'openssl failed to export the public key' }

$derFile = Join-Path $OutDir "$Name-public.der"
try {
    & openssl pkey -pubin -in $publicKey -outform DER -out $derFile
    if ($LASTEXITCODE -ne 0) { Fail 'openssl failed to export the public key as DER' }
    $keyId = (Get-FileHash -LiteralPath $derFile -Algorithm SHA256).Hash.ToLowerInvariant().Substring(0, 16)
} finally {
    Remove-Item -LiteralPath $derFile -Force -ErrorAction SilentlyContinue
}

Write-Host "private key: $privateKey"
Write-Host "public key:  $publicKey"
Write-Host "keyId:       $keyId"
Write-Host 'Keep the private key out of git; copy only the public PEM into assets/development_runtime/manifest-public.pem.'