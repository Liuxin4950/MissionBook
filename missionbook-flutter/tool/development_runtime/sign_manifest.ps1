# Signs a development runtime manifest with an ECDSA P-256 key and writes
# "signature" (base64 DER) plus "keyId" into the manifest JSON.
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Manifest,
    [Parameter(Mandatory = $true)][string]$PrivateKey,
    # Optional public key PEM used to derive keyId; defaults to deriving it from the private key.
    [string]$PublicKey = '',
    # Optional explicit keyId; must equal the public key fingerprint.
    [string]$KeyId = ''
)

$ErrorActionPreference = 'Stop'

function Fail([string]$Message) {
    Write-Host "error: $Message" -ForegroundColor Red
    exit 2
}

if (-not (Get-Command openssl -ErrorAction SilentlyContinue)) {
    Fail ("openssl was not found on PATH. Install OpenSSL (Git for Windows also ships openssl.exe) " +
        "before signing the manifest; this script will not silently skip signing.")
}

$manifestFile = Get-Item -LiteralPath $Manifest -ErrorAction SilentlyContinue
if ($null -eq $manifestFile -or $manifestFile.PSIsContainer) { Fail "manifest not found: $Manifest" }
$keyFile = Get-Item -LiteralPath $PrivateKey -ErrorAction SilentlyContinue
if ($null -eq $keyFile -or $keyFile.PSIsContainer) { Fail "private key not found: $PrivateKey" }

$json = Get-Content -LiteralPath $manifestFile.FullName -Raw -Encoding UTF8 | ConvertFrom-Json
foreach ($field in @('abi', 'runtimeVersion', 'rootfsSha256', 'rootfsBytes')) {
    if (-not ($json.PSObject.Properties.Name -contains $field)) {
        Fail "manifest is missing required field '$field'; run build_manifest.ps1 first"
    }
}

$abi = [string]$json.abi
$version = [string]$json.runtimeVersion
$sha256 = [string]$json.rootfsSha256
$bytes = [string]$json.rootfsBytes
foreach ($value in @($abi, $version, $sha256)) {
    if ($value -match '[\r\n]') { Fail 'abi, runtimeVersion and rootfsSha256 must be single-line values' }
}

$tmpDir = Join-Path ([System.IO.Path]::GetTempPath()) ("missionbook-manifest-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $tmpDir | Out-Null
try {
    $payloadFile = Join-Path $tmpDir 'payload.txt'
    $signatureFile = Join-Path $tmpDir 'signature.der'
    $publicDerFile = Join-Path $tmpDir 'public.der'

    # Keep this exact format in sync with ManifestSignature.payload in the Android runtime.
    $payload = "dsh-runtime-v1`n$abi`n$version`n$sha256`n$bytes"
    [System.IO.File]::WriteAllText($payloadFile, $payload, (New-Object System.Text.UTF8Encoding($false)))

    & openssl dgst -sha256 -sign $keyFile.FullName -out $signatureFile $payloadFile | Out-Null
    if ($LASTEXITCODE -ne 0) { Fail 'openssl failed to sign the manifest payload' }

    if ([string]::IsNullOrWhiteSpace($PublicKey)) {
        & openssl pkey -in $keyFile.FullName -pubout -outform DER -out $publicDerFile | Out-Null
    } else {
        & openssl pkey -pubin -in $PublicKey -outform DER -out $publicDerFile | Out-Null
    }
    if ($LASTEXITCODE -ne 0) { Fail 'openssl failed to export the public key' }
    $publicDerHash = Get-FileHash -LiteralPath $publicDerFile -Algorithm SHA256
    $derivedKeyId = $publicDerHash.Hash.ToLowerInvariant().Substring(0, 16)

    if ([string]::IsNullOrWhiteSpace($KeyId)) {
        $KeyId = $derivedKeyId
    } elseif ($KeyId -ne $derivedKeyId) {
        Fail ("keyId '$KeyId' does not match the public key fingerprint '$derivedKeyId'; " +
            "the runtime derives keyId from the configured public key, so they must agree")
    }

    $signature = [Convert]::ToBase64String([System.IO.File]::ReadAllBytes($signatureFile))
    $json | Add-Member -NotePropertyName signature -NotePropertyValue $signature -Force
    $json | Add-Member -NotePropertyName keyId -NotePropertyValue $KeyId -Force
    $jsonText = $json | ConvertTo-Json -Depth 100
    [System.IO.File]::WriteAllText(
        $manifestFile.FullName,
        $jsonText,
        (New-Object System.Text.UTF8Encoding($false))
    )

    Write-Host "signed: $($manifestFile.FullName)"
    Write-Host "keyId:  $KeyId"
    Write-Host 'Copy the matching public key to assets/development_runtime/manifest-public.pem.'
} finally {
    Remove-Item -LiteralPath $tmpDir -Recurse -Force -ErrorAction SilentlyContinue
}