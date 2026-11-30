# 跨平台构建与验证

本页只说明本地构建、验证和产物位置。所有流程只构建，不自动发布。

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

该脚本会检查版本、前端构建、桌面与共享核心测试、62 commands / 5 events 契约、禁止提交路径，并在 Android SDK 可用时执行 `assembleDebug`。没有 Git 环境时可显式使用：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\verify-all.ps1 -SkipGitCheck
```

构建 NSIS + MSI：

```powershell
npm run tauri build -- --bundles nsis,msi
```

产物：

```text
src-tauri/target/release/mikasa-optimizer.exe
src-tauri/target/release/bundle/nsis/*.exe
src-tauri/target/release/bundle/msi/*.msi
```

收集本地发布文件（默认只展示计划）：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1 -Build
```

实际收集输出：

```text
artifacts/local-release/MIKASA_OPTIMIZER_<version>_x64_portable.exe
artifacts/local-release/MIKASA_OPTIMIZER_<version>_x64_setup.exe
artifacts/local-release/MIKASA_OPTIMIZER_<version>_x64.msi
artifacts/local-release/SHA256SUMS.txt
artifacts/local-release/build-info.txt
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

CI 的 macOS job 会执行前端构建、Rust 测试，并产出未签名、未公证的 `.app` / `.dmg` 供结构验证；不会发布。正式分发仍需 Developer ID Application 证书、Hardened Runtime 签名、Apple 公证和 stapling。

## Android

需要 JDK 17、Android SDK Platform 35 和 Build Tools 35.0.0。

Windows：

```powershell
cd android
.\gradlew.bat assembleDebug --no-daemon
```

macOS / Linux：

```bash
cd android
chmod +x gradlew
./gradlew assembleDebug --no-daemon
```

产物：

```text
android/app/build/outputs/apk/debug/*.apk
```

Android 的 CI job 是手动可选任务，只在 `workflow_dispatch` 勾选后运行。当前构建使用 debug 签名，不是正式发布签名。

## 平台状态

- Windows：前端构建、桌面测试和共享核心测试已在本地验证。
- macOS：配置和 CI 已建立，真实签名、公证和安装体验仍待 macOS 主机验证。
- Android：工程和可选 CI 已建立；本机没有 Android SDK，因此本地 `assembleDebug` 自动跳过。

## 签名与发布限制

- Windows 安装包当前不包含代码签名证书。
- macOS 产物需要 Developer ID 和 Apple 公证后才能正式分发。
- Android 当前只生成 debug APK。
- 所有 CI workflow 均不读取 secrets，不创建 Release，不自动上传到 GitHub Release。
