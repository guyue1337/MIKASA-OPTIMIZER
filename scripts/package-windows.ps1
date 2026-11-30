[CmdletBinding()]
param(
    [switch]$Build
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (Get-Variable PSNativeCommandUseErrorActionPreference -ErrorAction SilentlyContinue) {
    $PSNativeCommandUseErrorActionPreference = $false
}

$root = Split-Path -Parent $PSScriptRoot
$configPath = Join-Path $root 'src-tauri\tauri.conf.json'
$version = (Get-Content -Raw -Encoding utf8 -LiteralPath $configPath | ConvertFrom-Json).version
$outDir = Join-Path $root 'artifacts\local-release'
$portableSource = Join-Path $root 'src-tauri\target\release\mikasa-optimizer.exe'
$nsisDir = Join-Path $root 'src-tauri\target\release\bundle\nsis'
$msiDir = Join-Path $root 'src-tauri\target\release\bundle\msi'
$buildArguments = @('run', 'tauri', 'build', '--', '--bundles', 'nsis,msi')

Write-Host 'MIKASA OPTIMIZER Windows release collection'
Write-Host "Version: $version"
Write-Host "Output:  $outDir"
Write-Host "Build:   npm $($buildArguments -join ' ')"

if (-not $Build) {
    Write-Host ''
    Write-Host 'DRY RUN: no build and no file changes.'
    Write-Host 'Run with -Build to create the local release collection.'
    Write-Host "Portable source: $portableSource"
    Write-Host "NSIS source:     $nsisDir"
    Write-Host "MSI source:      $msiDir"
    exit 0
}

$npm = Get-Command npm.cmd -ErrorAction SilentlyContinue
if (-not $npm) {
    throw 'npm.cmd was not found on PATH.'
}
if (-not (Test-Path -LiteralPath (Join-Path $root 'node_modules'))) {
    throw 'node_modules is missing. Run npm ci manually before packaging.'
}

New-Item -ItemType Directory -Path $outDir -Force | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$logPath = Join-Path $outDir "package-$stamp.log"

Write-Host ''
Write-Host "Running: npm $($buildArguments -join ' ')"
Push-Location -LiteralPath $root
$previousErrorAction = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$exitCode = 1
try {
    $output = @(& $npm.Source @buildArguments 2>&1)
    $exitCode = $LASTEXITCODE
}
finally {
    $ErrorActionPreference = $previousErrorAction
    Pop-Location
}

$lines = @($output | ForEach-Object { "$_" })
foreach ($line in $lines) {
    Write-Host $line
}
$lines | Out-File -LiteralPath $logPath -Append -Encoding utf8
if ($exitCode -ne 0) {
    throw "Windows bundle build failed with exit code $exitCode"
}

if (-not (Test-Path -LiteralPath $portableSource)) {
    throw "Portable executable not found: $portableSource"
}

$nsis = Get-ChildItem -LiteralPath $nsisDir -Filter "*.exe" -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -like "*_${version}_*" } |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1
$msi = Get-ChildItem -LiteralPath $msiDir -Filter "*.msi" -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -like "*_${version}_*" } |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1

if (-not $nsis) {
    throw "NSIS installer for version $version not found under $nsisDir"
}
if (-not $msi) {
    throw "MSI installer for version $version not found under $msiDir"
}

$portableDest = Join-Path $outDir "MIKASA_OPTIMIZER_${version}_x64_portable.exe"
$setupDest = Join-Path $outDir "MIKASA_OPTIMIZER_${version}_x64_setup.exe"
$msiDest = Join-Path $outDir "MIKASA_OPTIMIZER_${version}_x64.msi"

Copy-Item -LiteralPath $portableSource -Destination $portableDest -Force
Copy-Item -LiteralPath $nsis.FullName -Destination $setupDest -Force
Copy-Item -LiteralPath $msi.FullName -Destination $msiDest -Force

$portableDir = Join-Path $outDir "MIKASA_OPTIMIZER_${version}_x64_portable"
New-Item -ItemType Directory -Path $portableDir -Force | Out-Null
Copy-Item -LiteralPath $portableSource -Destination (Join-Path $portableDir '三笠优选.exe') -Force
foreach ($portableDoc in @('README.md', '使用说明.txt', 'LICENSE', 'NOTICE.md', "RELEASE_NOTES_${version}.md")) {
    $sourceDoc = Join-Path $root $portableDoc
    if (Test-Path -LiteralPath $sourceDoc) {
        Copy-Item -LiteralPath $sourceDoc -Destination (Join-Path $portableDir $portableDoc) -Force
    }
}

$portableZip = Join-Path $outDir "MIKASA_OPTIMIZER_${version}_x64_portable.zip"
if (Test-Path -LiteralPath $portableZip) {
    Remove-Item -LiteralPath $portableZip -Force
}
Compress-Archive -Path (Join-Path $portableDir '*') -DestinationPath $portableZip -CompressionLevel Optimal

$artifacts = @($portableDest, $portableZip, $setupDest, $msiDest)
$hashLines = foreach ($artifact in $artifacts) {
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $artifact).Hash.ToLowerInvariant()
    "$hash  $([System.IO.Path]::GetFileName($artifact))"
}
$hashPath = Join-Path $outDir 'SHA256SUMS.txt'
$hashLines | Set-Content -LiteralPath $hashPath -Encoding ascii

$infoPath = Join-Path $outDir 'build-info.txt'
@(
    'MIKASA OPTIMIZER Windows local release',
    "Timestamp: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss K')",
    "Version: $version",
    "Node: $(& node --version)",
    "npm: $(& $npm.Source --version)",
    "rustc: $(& rustc --version)",
    "Portable: $([System.IO.Path]::GetFileName($portableDest))",
    "Portable ZIP: $([System.IO.Path]::GetFileName($portableZip))",
    "NSIS: $([System.IO.Path]::GetFileName($setupDest))",
    "MSI: $([System.IO.Path]::GetFileName($msiDest))"
) | Set-Content -LiteralPath $infoPath -Encoding utf8

Write-Host ''
Write-Host 'Release collection complete:'
$artifacts | ForEach-Object { Write-Host "  $_" }
Write-Host "  $hashPath"
Write-Host "  $infoPath"
