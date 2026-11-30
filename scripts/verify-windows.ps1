[CmdletBinding()]
param(
    [switch]$SkipInstall,
    [switch]$SkipBundle
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$outDir = Join-Path $root "artifacts\phase0-build-$stamp"
New-Item -ItemType Directory -Path $outDir -Force | Out-Null
$logPath = Join-Path $outDir 'build.log'

function Write-Section {
    param([string]$Text)
    $line = "`n==> $Text"
    Write-Host $line
    $line | Out-File -LiteralPath $logPath -Append -Encoding utf8
}

function Invoke-External {
    param(
        [string]$Name,
        [string]$FilePath,
        [string[]]$Arguments
    )

    Write-Section $Name
    $previousErrorAction = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $FilePath @Arguments 2>&1
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousErrorAction
    }
    $output | ForEach-Object { "$_" } | Tee-Object -FilePath $logPath -Append
    if ($exitCode -ne 0) {
        throw "$Name failed with exit code $exitCode"
    }
}

Write-Section 'Environment'
$versions = [ordered]@{
    Node = (& node --version).Trim()
    npm = (& npm --version).Trim()
    rustc = (& rustc --version).Trim()
    cargo = (& cargo --version).Trim()
}
$versions.GetEnumerator() | ForEach-Object {
    "{0}: {1}" -f $_.Key, $_.Value
} | Tee-Object -FilePath $logPath -Append

if ($versions.Node -ne 'v24.22.1') {
    Write-Warning "Node version is $($versions.Node); expected v24.22.1"
}
if ($versions.npm -ne '11.19.1') {
    Write-Warning "npm version is $($versions.npm); expected 11.19.1"
}
if ($versions.rustc -notmatch '^rustc 1\.100\.0') {
    Write-Warning "rustc version is $($versions.rustc); expected 1.100.0"
}

if (-not $SkipInstall) {
    Invoke-External 'npm ci' 'npm' @('ci')
}

Invoke-External 'npm run build' 'npm' @('run', 'build')
Invoke-External 'cargo test' 'cargo' @('test', '--manifest-path', 'src-tauri/Cargo.toml', '--locked')

if (-not $SkipBundle) {
    Invoke-External 'tauri build (nsis + msi)' 'npm' @(
        'run', 'tauri', 'build', '--', '--bundles', 'nsis,msi'
    )
}

$nsis = @(Get-ChildItem -LiteralPath 'src-tauri\target\release\bundle\nsis' -Filter '*.exe' -ErrorAction SilentlyContinue)
$msi = @(Get-ChildItem -LiteralPath 'src-tauri\target\release\bundle\msi' -Filter '*.msi' -ErrorAction SilentlyContinue)

if (-not $SkipBundle) {
    if ($nsis.Count -eq 0) {
        throw "No NSIS installer found under src-tauri\target\release\bundle\nsis"
    }
    if ($msi.Count -eq 0) {
        throw "No MSI installer found under src-tauri\target\release\bundle\msi"
    }
}

$summary = @(
    "Phase 0 Windows verification"
    "Timestamp: $stamp"
    "Node: $($versions.Node)"
    "npm: $($versions.npm)"
    "rustc: $($versions.rustc)"
    "cargo: $($versions.cargo)"
    "NSIS: $($nsis.Count)"
    "MSI: $($msi.Count)"
    "Log: $logPath"
)
$summary | Out-File -LiteralPath (Join-Path $outDir 'summary.txt') -Encoding utf8
$summary | ForEach-Object { Write-Host $_ }
