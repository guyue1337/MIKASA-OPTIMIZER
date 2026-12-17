# 跨平台构建与验证

本页只说明本地构建、验证和产物位置。所有流程只构建，不自动发布。当前工作目录为 `D:\Codex\mikasa-optimizer`，相关工具与缓存均放在 D 盘，避免占用 C 盘。

## 本地工具环境（当前机器）

| 工具 | 路径 / 版本 |
|---|---|
| Node.js / npm | `D:\Tools\node-v24.22.1`（v24.22.1 / npm 11.19.1） |
| Rust / Cargo / rustup | `D:\Tools\rust`（`CARGO_HOME=D:\Tools\rust\cargo`、`RUSTUP_HOME=D:\Tools\rust\rustup`） |
| JDK | `D:\Tools\android-install\jdk17\jdk-17.0.21.1+2` |
| Android SDK | `D:\Tools\android-sdk`（Platform 35、Build-Tools 35.0.0） |
| Android NDK | `D:\Tools\android-sdk\ndk\27.3.13750724` |
| Gradle 缓存 | `D:\Tools\gradle-home` |
| 临时目录 | `D:\Tools\tmp` |

PowerShell 会话可按需设置：

```powershell
$env:CARGO_HOME='D:\Tools\rust\cargo'
$env:RUSTUP_HOME='D:\Tools\rust\rustup'
$env:JAVA_HOME='D:\Tools\android-install\jdk17\jdk-17.0.21.1+2'
$env:ANDROID_HOME='D:\Tools\android-sdk'
$env:ANDROID_SDK_ROOT='D:\Tools\android-sdk'
$env:GRADLE_USER_HOME='D:\Tools\gradle-home'
$env:PATH="D:\Tools\rust\cargo\bin;D:\Tools\node-v24.22.1;$env:JAVA_HOME\bin;$env:PATH"
```

## Windows

准备环境：

```powershell
npm ci
```

前端与 Rust 回归：

```powershell
npm run build
cargo test --manifest-path src-tauri/Cargo.toml --locked
cargo test --manifest-path crates/mikasa-core/Cargo.toml --locked
cargo test --manifest-path crates/mikasa-ffi/Cargo.toml --locked
```

一键验证：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\verify-all.ps1
```

该脚本会检查版本、前端构建、桌面与共享核心测试、62 commands / 5 events 契约、禁止提交路径，并在 Android SDK 可用时执行 `assembleDebug`。没有 Git 环境时可显式使用 `-SkipGitCheck`。

构建 NSIS：

```powershell
npm run tauri build -- --bundles nsis
```

产物：

```text
src-tauri/target/release/mikasa-optimizer.exe
src-tauri/target/release/bundle/nsis/*.exe
```

收集本地 Windows 发布文件（默认只展示计划）：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1 -Build
```

实际收集输出：

```text
artifacts/local-release/MIKASA_OPTIMIZER_<version>_x64_portable.exe
artifacts/local-release/MIKASA_OPTIMIZER_<version>_x64_portable.zip
artifacts/local-release/MIKASA_OPTIMIZER_<version>_x64_setup.exe
artifacts/local-release/build-info.txt
```

`package-windows.ps1` **不会**单独生成最终 `SHA256SUMS.txt`，避免仅包含 Windows 资产时覆盖正式校验清单。

## Android

需要 JDK 17、Android SDK Platform 35、Build-Tools 35.0.0 与 NDK 27.3.13750724。本机均已安装在 D 盘。

### 1. 重建 Rust 原生库

```powershell
cd D:\Codex\mikasa-optimizer\crates\mikasa-ffi
$env:ANDROID_NDK_HOME='D:\Tools\android-sdk\ndk\27.3.13750724'
$env:ANDROID_NDK_ROOT=$env:ANDROID_NDK_HOME
cargo ndk -t arm64-v8a -t x86_64 -o ..\..\android\app\src\main\jniLibs build --release --locked
cd ..\..
```

### 2. 构建 Release APK

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\android-build.ps1 -Release
```

未签名 APK 位于 `android\app\build\outputs\apk\release\app-release-unsigned.apk`。也可运行 Gradle 单元测试：

```powershell
cd android
.\gradlew.bat testDebugUnitTest --no-daemon
```

### 3. 对齐、签名与验证

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\sign-android.ps1
```

该脚本读取本地 `private\keystore.properties` 与私钥库（均被 `.gitignore` 忽略），执行 `zipalign`、`apksigner sign`、签名校验与 `zipalign -c 4` 校验，输出：

```text
artifacts/local-release/MIKASA_OPTIMIZER_<version>_android.apk
```

签名脚本同样不会在三个正式资产未齐时生成最终 `SHA256SUMS.txt`。

## 最终校验清单（发布前必须执行）

只有在 Windows 安装版、Windows 便携 ZIP 与 Android APK 全部生成后，才运行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\write-release-checksums.ps1 -OutputDir .\artifacts\local-release -Version 1.1.3
```

脚本要求以下三个资产全部存在，缺任何一个会直接失败，不再静默生成残缺清单：

```text
MIKASA_OPTIMIZER_1.1.3_x64_setup.exe
MIKASA_OPTIMIZER_1.1.3_x64_portable.zip
MIKASA_OPTIMIZER_1.1.3_android.apk
```

推荐发布顺序：

```text
cargo ndk 重建 .so
→ android-build.ps1 -Release
→ sign-android.ps1
→ package-windows.ps1 -Build
→ write-release-checksums.ps1
→ verify-all.ps1
→ 本机静默安装与九页截图验收
→ 提交 / 推送 / tag / GitHub Release 上传四个资产
```

## macOS

构建机需要 macOS 13.5 或更新版本（Node 24 的官方最低要求），以及 Node、Rust 和 Xcode Command Line Tools；构建产物本身支持 macOS 11.0+ 运行。

```bash
rustup target add aarch64-apple-darwin x86_64-apple-darwin
export MACOSX_DEPLOYMENT_TARGET=11.0
npm ci
npm run build
cargo test --manifest-path src-tauri/Cargo.toml --locked
cargo test --manifest-path crates/mikasa-core/Cargo.toml --locked
cargo test --manifest-path crates/mikasa-ffi/Cargo.toml --locked
npm run tauri build -- --target universal-apple-darwin --bundles app,dmg
```

产物：

```text
src-tauri/target/universal-apple-darwin/release/bundle/macos/*.app
src-tauri/target/universal-apple-darwin/release/bundle/dmg/*.dmg
```

CI 的 macOS job 会执行前端构建、Rust 测试，并产出未签名、未公证的 `.app` / `.dmg` 供结构验证；不会发布。正式分发仍需 Developer ID Application 证书、Hardened Runtime 签名、Apple 公证和 stapling。当前尚未在真实 macOS 主机上验收，不要对外宣称已支持。

## 平台状态

- Windows：前端构建、桌面测试、共享核心测试、NSIS 打包与本地安装已验证。
- Android：本机 SDK / JDK / NDK 与 Gradle 缓存均可用；可本地重建 `.so`、编译 Release APK、对齐签名并运行单元测试。无连接设备时不执行真机安装。
- macOS：配置和 CI 已建立，真实签名、公证和安装体验仍待 macOS 主机验证。

## 签名与发布限制

- Windows 安装包当前不包含代码签名证书，SmartScreen 可能提示未知发布者。
- macOS 产物需要 Developer ID 和 Apple 公证后才能正式分发。
- Android 本地 Release APK 使用 `private/` 中的项目签名材料签名；签名材料不进入仓库，也不得在日志或文档中泄露。
- 所有 CI workflow 均不读取 secrets，不创建 Release，不自动上传到 GitHub Release。
