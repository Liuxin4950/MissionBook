[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
Set-StrictMode -Version Latest
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$cacheRoot = Join-Path $repoRoot '.cache\inno-setup-6.7.4'
$compilerDir = Join-Path $cacheRoot 'compiler'
$compilerPath = Join-Path $compilerDir 'ISCC.exe'
$manifestPath = Join-Path $cacheRoot 'compiler.sha256.json'
$url = 'https://github.com/jrsoftware/issrc/releases/download/is-6_7_4/innosetup-6.7.4.exe'
$expectedHash = 'a549929319f9120716677c685535ca4671e4b937b5fdc87e2585f32d8eb30e8c'
New-Item -ItemType Directory -Path $cacheRoot -Force | Out-Null
$downloadPath = Join-Path $cacheRoot 'innosetup-6.7.4.exe'
if (-not (Test-Path -LiteralPath $downloadPath -PathType Leaf)) {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -Uri $url -OutFile $downloadPath -UseBasicParsing -TimeoutSec 120
}
if ((Get-FileHash -LiteralPath $downloadPath -Algorithm SHA256).Hash -ne $expectedHash) {
    throw "Inno Setup 下载校验失败，请删除后重新下载：$downloadPath"
}
# Validate cached files too, so a missing/damaged compiler cannot silently pass.
if ((Test-Path -LiteralPath $compilerPath -PathType Leaf) -and (Test-Path -LiteralPath $manifestPath -PathType Leaf)) {
    $records = @(Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json | ForEach-Object { $_ })
    if ($records.Count -lt 5) { throw '编译器缓存清单无效，请删除 .cache\inno-setup-6.7.4 后重试。' }
    foreach ($record in $records) {
        $path = [IO.Path]::GetFullPath((Join-Path $compilerDir $record.path))
        if (-not $path.StartsWith($compilerDir + '\', [StringComparison]::OrdinalIgnoreCase) -or
            -not (Test-Path -LiteralPath $path -PathType Leaf) -or
            (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $record.sha256) {
            throw '编译器缓存校验失败，请删除 .cache\inno-setup-6.7.4 后重试。'
        }
    }
    return $compilerPath
}
# Official portable mode creates no system tool registration or shortcuts.
$arguments = @('/PORTABLE=1', '/CURRENTUSER', '/VERYSILENT', '/SUPPRESSMSGBOXES',
    '/NORESTART', '/SP-', '/NOICONS', '/TASKS=', "/DIR=`"$compilerDir`"",
    "/LOG=`"$(Join-Path $cacheRoot 'bootstrap.log')`"")
$startInfo = New-Object Diagnostics.ProcessStartInfo
$startInfo.FileName = $downloadPath
$startInfo.Arguments = $arguments -join ' '
$startInfo.WorkingDirectory = $cacheRoot
$startInfo.UseShellExecute = $false
$tempDir = Join-Path $cacheRoot 'temp'
New-Item -ItemType Directory -Path $tempDir -Force | Out-Null
$startInfo.EnvironmentVariables['TEMP'] = $tempDir
$startInfo.EnvironmentVariables['TMP'] = $tempDir
Write-Host '正在准备已校验的 Inno Setup 6.7.4 便携编译器...'
$process = [Diagnostics.Process]::Start($startInfo)
if (-not $process.WaitForExit(120000)) {
    $process.Kill()
    throw 'Inno Setup 工具准备超时，请查看 .cache/inno-setup-6.7.4/bootstrap.log。'
}
if ($process.ExitCode -ne 0 -or -not (Test-Path -LiteralPath $compilerPath -PathType Leaf)) {
    throw "Inno Setup 准备失败，退出码 $($process.ExitCode)，见 $cacheRoot\bootstrap.log"
}
$records = @(Get-ChildItem -LiteralPath $compilerDir -Recurse -File | Sort-Object FullName | ForEach-Object {
    [ordered]@{ path = $_.FullName.Substring($compilerDir.Length + 1);
        sha256 = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash }
})
[IO.File]::WriteAllText($manifestPath, ($records | ConvertTo-Json -Depth 4), (New-Object Text.UTF8Encoding($false)))
return $compilerPath
