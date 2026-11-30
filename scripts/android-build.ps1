param(
    [switch]$Release
)

$ErrorActionPreference = "Stop"
$ProjectRoot = Split-Path -Parent $PSScriptRoot
$AndroidRoot = Join-Path $ProjectRoot "android"

$LocalJdk17 = "D:\tools\android-install\jdk17\jdk-17.0.21.1+2"
$LocalAndroidSdk = "D:\tools\android-sdk"

$JdkCandidates = @($env:MIKASA_JAVA_HOME, $LocalJdk17) | Where-Object { $_ }
foreach ($candidate in $JdkCandidates) {
    if (Test-Path (Join-Path $candidate "bin\java.exe")) {
        $env:JAVA_HOME = $candidate
        break
    }
}
if (-not $env:ANDROID_HOME -and (Test-Path $LocalAndroidSdk)) {
    $env:ANDROID_HOME = $LocalAndroidSdk
}
if (-not $env:ANDROID_SDK_ROOT -and $env:ANDROID_HOME) {
    $env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
}

if (-not $env:ANDROID_HOME -and -not $env:ANDROID_SDK_ROOT) {
    throw "ANDROID_HOME / ANDROID_SDK_ROOT 未设置，且未找到本地 Android SDK。"
}

if (-not (Test-Path (Join-Path $AndroidRoot "gradlew.bat"))) {
    throw "Gradle Wrapper 不存在：$AndroidRoot\gradlew.bat"
}

Push-Location $AndroidRoot
try {
    $Task = if ($Release) { "assembleRelease" } else { "assembleDebug" }
    & .\gradlew.bat $Task --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle 构建失败，退出码 $LASTEXITCODE"
    }

    $Variant = if ($Release) { "release" } else { "debug" }
    $ApkDir = Join-Path $AndroidRoot "app\build\outputs\apk\$Variant"
    $Apk = Get-ChildItem $ApkDir -Filter "*.apk" -ErrorAction Stop | Select-Object -First 1
    Write-Output "APK: $($Apk.FullName)"
    Write-Output "SIZE: $([math]::Round($Apk.Length / 1MB, 2)) MiB"
} finally {
    Pop-Location
}
