param(
    [string]$Version = '',
    [string]$InputApk = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
if (-not $Version) {
    $Version = (Get-Content -Raw -Encoding utf8 -LiteralPath (Join-Path $root 'android\app\build.gradle.kts'))
    if ($Version -notmatch 'versionName\s*=\s*"([^"]+)"') {
        throw 'Could not read versionName from android/app/build.gradle.kts.'
    }
    $Version = $Matches[1]
}
if (-not $InputApk) {
    $InputApk = Join-Path $root 'android\app\build\outputs\apk\release\app-release-unsigned.apk'
}

$properties = @{}
Get-Content -Encoding utf8 -LiteralPath (Join-Path $root 'private\keystore.properties') | ForEach-Object {
    $parts = $_ -split '=', 2
    if ($parts.Count -eq 2) {
        $properties[$parts[0].Trim()] = $parts[1].Trim()
    }
}

$buildTools = 'D:\Tools\android-sdk\build-tools\35.0.0'
$zipalign = Join-Path $buildTools 'zipalign.exe'
$apksigner = Join-Path $buildTools 'apksigner.bat'
$localJdk17 = 'D:\Tools\android-install\jdk17\jdk-17.0.21.1+2'
if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath (Join-Path $localJdk17 'bin\java.exe'))) {
    $env:JAVA_HOME = $localJdk17
}
$keystore = Join-Path $root "private\$($properties['storeFile'])"
$outDir = Join-Path $root 'artifacts\local-release'
$aligned = Join-Path $outDir "MIKASA_OPTIMIZER_${Version}_android-aligned.apk"
$output = Join-Path $outDir "MIKASA_OPTIMIZER_${Version}_android.apk"

New-Item -ItemType Directory -Path $outDir -Force | Out-Null
& $zipalign -p -f 4 $InputApk $aligned
if ($LASTEXITCODE -ne 0) {
    throw "zipalign failed with exit code $LASTEXITCODE."
}

$env:MIKASA_KS_PASS = $properties['storePassword']
$env:MIKASA_KEY_PASS = $properties['keyPassword']
try {
    & $apksigner sign `
        --ks $keystore `
        --ks-key-alias $properties['keyAlias'] `
        --ks-pass env:MIKASA_KS_PASS `
        --key-pass env:MIKASA_KEY_PASS `
        --out $output `
        $aligned
    if ($LASTEXITCODE -ne 0) {
        throw "apksigner failed with exit code $LASTEXITCODE."
    }
} finally {
    Remove-Item Env:MIKASA_KS_PASS -ErrorAction SilentlyContinue
    Remove-Item Env:MIKASA_KEY_PASS -ErrorAction SilentlyContinue
}

if (Test-Path -LiteralPath $aligned) {
    Remove-Item -LiteralPath $aligned -Force
}
& $apksigner verify --verbose --print-certs $output
if ($LASTEXITCODE -ne 0) {
    throw "APK signature verification failed with exit code $LASTEXITCODE."
}

& $zipalign -c 4 $output
if ($LASTEXITCODE -ne 0) {
    throw "APK zipalign verification failed with exit code $LASTEXITCODE."
}

Write-Output "Signed APK: $output"
Write-Output "SIZE: $([math]::Round((Get-Item -LiteralPath $output).Length / 1MB, 2)) MiB"
Write-Output "After the Windows assets are rebuilt, generate the final manifest with:"
Write-Output "  powershell -ExecutionPolicy Bypass -File `"$(Join-Path $PSScriptRoot 'write-release-checksums.ps1')`" -OutputDir `"$outDir`" -Version $Version"
