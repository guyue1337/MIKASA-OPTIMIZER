[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Destination,
    [switch]$IncludeLocalCaches
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$destRoot = [System.IO.Path]::GetFullPath($Destination)
if ($destRoot.StartsWith($projectRoot, [System.StringComparison]::OrdinalIgnoreCase)) {
    throw "备份目录不能位于项目目录内，请选择其他磁盘或独立目录。"
}

$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$backupDir = Join-Path $destRoot "mikasa-optimizer-backup-$stamp"
New-Item -ItemType Directory -Path $backupDir -Force | Out-Null

Write-Host "Project: $projectRoot"
Write-Host "Backup:  $backupDir"

$git = Get-Command git -ErrorAction SilentlyContinue
$bundlePath = Join-Path $backupDir 'repo-all-refs.bundle'
if ($git) {
    Write-Host 'Creating git bundle (all branches/tags)...'
    & $git.Source -C $projectRoot bundle create $bundlePath --all
    if ($LASTEXITCODE -ne 0) {
        Write-Warning "git bundle 失败（退出码 $LASTEXITCODE）。请手动复制整个 .git 目录。"
    }
} else {
    Write-Warning '未找到 git，跳过提交历史备份。请手动复制整个 .git 目录。'
}

$excludeDirs = @('node_modules', 'target', '.gradle', '.kotlin', 'dist', 'build')
Write-Host 'Copying working tree (including .git, excluding build caches)...'
& robocopy $projectRoot $backupDir /E /R:1 /W:1 /NFL /NDL /NJH /NJS /NP /XD @excludeDirs
if ($LASTEXITCODE -ge 8) {
    throw "robocopy 复制失败，退出码 $LASTEXITCODE"
}

$appData = Join-Path $env:APPDATA 'com.mikasa.optimizer'
if (Test-Path -LiteralPath $appData) {
    Write-Host 'Copying Windows app data...'
    Copy-Item -LiteralPath $appData -Destination (Join-Path $backupDir 'appdata-roaming') -Recurse -Force
}

if ($IncludeLocalCaches) {
    $localAppData = Join-Path $env:LOCALAPPDATA 'com.mikasa.optimizer'
    if (Test-Path -LiteralPath $localAppData) {
        Write-Host 'Copying Windows local app data...'
        Copy-Item -LiteralPath $localAppData -Destination (Join-Path $backupDir 'appdata-local') -Recurse -Force
    }
}

$manifest = New-Object System.Collections.Generic.List[string]
$manifest.Add("Backup time : $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
$manifest.Add("Project     : $projectRoot")
if ($git) {
    $manifest.Add("Git branch  : $(& $git.Source -C $projectRoot rev-parse --abbrev-ref HEAD 2>$null)")
    $manifest.Add("Git HEAD    : $(& $git.Source -C $projectRoot rev-parse HEAD 2>$null)")
    $manifest.Add('Git status  :')
    $status = & $git.Source -C $projectRoot status --short 2>$null
    if ($status) {
        foreach ($line in $status) { $manifest.Add("  $line") }
    } else {
        $manifest.Add('  (clean)')
    }
}

$packageJson = Join-Path $projectRoot 'package.json'
if (Test-Path -LiteralPath $packageJson) {
    $manifest.Add("package.json version: $((Get-Content -Raw -Encoding utf8 -LiteralPath $packageJson | ConvertFrom-Json).version)")
}
$tauriConfig = Join-Path $projectRoot 'src-tauri\tauri.conf.json'
if (Test-Path -LiteralPath $tauriConfig) {
    $manifest.Add("tauri.conf version  : $((Get-Content -Raw -Encoding utf8 -LiteralPath $tauriConfig | ConvertFrom-Json).version)")
}

$manifest.Add('')
$manifest.Add('Restore checklist:')
$manifest.Add('  1. Install Git, Node.js, Rust, VS Build Tools, WebView2.')
$manifest.Add('  2. Copy this folder back, or clone repo then restore private/ and .env.donation.local.')
$manifest.Add('  3. Restore appdata-roaming to %APPDATA%\com.mikasa.optimizer.')
$manifest.Add('  4. Run npm ci, then the verification commands in docs/PROJECT_HANDOFF.md.')
$manifest.Add('  5. Rebuild Android .so with cargo ndk before building the APK.')
$manifest | Set-Content -LiteralPath (Join-Path $backupDir 'BACKUP-MANIFEST.txt') -Encoding utf8

$size = (Get-ChildItem -LiteralPath $backupDir -Recurse -File | Measure-Object -Property Length -Sum).Sum
Write-Host ''
Write-Host ("Backup complete: {0}" -f $backupDir)
Write-Host ("Total size     : {0:N1} MB" -f ($size / 1MB))
Write-Host 'Keep this folder on an external drive before reinstalling Windows.'
