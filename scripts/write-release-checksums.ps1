[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$OutputDir,
    [Parameter(Mandatory = $true)]
    [string]$Version
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$directory = [System.IO.Path]::GetFullPath($OutputDir)
if (-not (Test-Path -LiteralPath $directory -PathType Container)) {
    throw "Release output directory does not exist: $directory"
}

$assetNames = @(
    "MIKASA_OPTIMIZER_${Version}_x64_setup.exe",
    "MIKASA_OPTIMIZER_${Version}_x64_portable.zip",
    "MIKASA_OPTIMIZER_${Version}_android.apk"
)
$files = @()
$missing = @()
foreach ($name in $assetNames) {
    $path = Join-Path $directory $name
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        $missing += $name
        continue
    }
    $item = Get-Item -LiteralPath $path
    if ($item.Length -le 0) {
        throw "Release asset is empty: $path"
    }
    $files += $item
}

if ($missing.Count -gt 0) {
    throw "Release assets for version $Version are incomplete in $directory. Missing: $($missing -join ', '). Build both Windows and Android assets before generating SHA256SUMS.txt."
}
if ($files.Count -ne $assetNames.Count) {
    throw "Expected $($assetNames.Count) release assets for version $Version, found $($files.Count)."
}

# iOS IPA is built on a macOS runner and may arrive later; include it when present.
$optionalIpaNames = @(
    "MIKASA_OPTIMIZER_${Version}_ios.ipa",
    "MIKASA_OPTIMIZER_${Version}_ios-unsigned.ipa"
)
foreach ($name in $optionalIpaNames) {
    $path = Join-Path $directory $name
    if (Test-Path -LiteralPath $path -PathType Leaf) {
        $item = Get-Item -LiteralPath $path
        if ($item.Length -le 0) {
            throw "Release asset is empty: $path"
        }
        $files += $item
    }
}

$lines = foreach ($file in $files) {
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $file.FullName).Hash.ToLowerInvariant()
    "$hash  $($file.Name)"
}

$hashPath = Join-Path $directory 'SHA256SUMS.txt'
$lines | Set-Content -LiteralPath $hashPath -Encoding ascii
Write-Host "Checksums: $hashPath ($($files.Count) files)"
