# MIKASA OPTIMIZER Android Build

## Toolchain

- JDK 17
- Gradle 8.9 (wrapper pinned)
- Android Gradle Plugin 8.7.3
- Kotlin 2.0.21
- Compose BOM 2024.12.01
- compileSdk 35, targetSdk 35, minSdk 26

The local build was performed with:

- JDK: `D:\tools\android-install\jdk17\jdk-17.0.21.1+2`
- Android SDK: `D:\tools\android-sdk`
- Build tools: `35.0.0`

These paths are local build inputs and are not part of the application.

## Local build

```powershell
$env:JAVA_HOME = "D:\tools\android-install\jdk17\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "D:\tools\android-sdk"
$env:ANDROID_SDK_ROOT = "D:\tools\android-sdk"
cd D:\Ai\Cloudfalre\mikasa-optimizer\android
.\gradlew.bat assembleDebug --no-daemon --console=plain
```

Or:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\android-build.ps1
```

Debug output:

```text
android\app\build\outputs\apk\debug\app-debug.apk
```

## CI

`.github/workflows/android-build.yml` runs on JDK 17, installs the Android SDK
packages, executes `./gradlew assembleDebug`, and uploads the debug APK as an
artifact. It does not publish releases, sign production builds or use
repository secrets.

## SDK packages

```text
platform-tools
platforms;android-35
build-tools;35.0.0
```

NDK and Rust Android targets are not required for this UI-only debug build.
They become necessary when the UniFFI native library is added.
