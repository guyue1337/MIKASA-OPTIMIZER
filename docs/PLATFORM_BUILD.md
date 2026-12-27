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
powershell -ExecutionPolicy Bypass -File .\scripts\write-release-checksums.ps1 -OutputDir .\artifacts\local-release -Version 1.2.0
```

脚本要求以下三个资产全部存在，缺任何一个会直接失败，不再静默生成残缺清单：

```text
MIKASA_OPTIMIZER_1.2.0_x64_setup.exe
MIKASA_OPTIMIZER_1.2.0_x64_portable.zip
MIKASA_OPTIMIZER_1.2.0_android.apk
```

推荐发布顺序：

```text
cargo ndk 重建 .so
→ android-build.ps1 -Release
→ sign-android.ps1
→ package-windows.ps1 -Build
→ 推送并触发 iOS IPA Build 工作流并下载 IPA（可选）
→ write-release-checksums.ps1（IPA 在目录中时自动一并计算校验值）
→ verify-all.ps1
→ 本机静默安装与九页截图验收
→ 提交 / 推送 / tag / GitHub Release 上传 Windows、Android、iOS 与 SHA256SUMS.txt
```

## iOS（IPA）

iOS 构建必须在 macOS + Xcode 环境执行；当前 Windows 构建机不能在本地生成 IPA。仓库提供手动触发的 GitHub Actions 工作流 `.github/workflows/ios-build.yml`（`macos-15` arm64 runner）：

1. 安装 Node 24.22.1、Rust `1.100.0` 与 iOS Rust targets。
2. 执行 `npm ci`、`npm run build`。
3. 执行 `npm run tauri -- ios init --ci --skip-targets-install` 生成 Xcode 工程。
4. 将 `src-tauri/icons/ios/*.png` 复制到生成的 AppIcon 资源目录。
5. 执行 `npm run tauri -- ios build --ci --no-sign` 生成未签名 IPA；配置完整 Apple 签名 Secrets 时改用 `--export-method`，由 Tauri 2.12 原生的 `IOS_CERTIFICATE` / `IOS_CERTIFICATE_PASSWORD` / `IOS_MOBILE_PROVISION` 环境变量完成证书、描述文件与手动签名配置。本版本未配置 Apple 签名身份，因此发布的是 unsigned IPA；签名分支需自备凭据，尚未在本次发布中实测。

签名 Secrets（全部配置后才启用签名构建；unsigned 构建不需要）：

| Secret | 含义 |
|---|---|
| `APPLE_DEVELOPMENT_TEAM` | Apple Developer Team ID |
| `IOS_CERTIFICATE` | Apple 签名 `.p12` 证书的 Base64 文本 |
| `IOS_CERTIFICATE_PASSWORD` | `.p12` 导出密码 |
| `IOS_MOBILE_PROVISION` | 与 `com.mikasa.optimizer` 匹配的 `.mobileprovision` Base64 文本 |
| `MIKASA_DONATE_KEY` | 可选；构建时注入打赏收款码数据，未配置则显示公开版占位说明 |

工作流手动输入 `export_method`：`development` 映射 Tauri 的 `debugging`，`ad-hoc` 映射 `release-testing`，`app-store-connect` 保持同名。产物上传为 artifact：

```text
artifacts/ios/MIKASA_OPTIMIZER_<version>_ios-unsigned.ipa
artifacts/ios/MIKASA_OPTIMIZER_<version>_ios.ipa
```

`src-tauri/Info.ios.plist` 开启 `UIFileSharingEnabled` 与 `LSSupportsOpeningDocumentsInPlace`，使应用导出的 TXT/CSV 与数据库备份出现在系统「文件」App 的「三笠优选」目录。iOS 端不使用目录选择器，默认写入该目录。

当前 Windows 构建机没有 Xcode，无法本地生成 IPA；`iOS IPA Build` 通过 GitHub Actions `macos-15` arm64 runner 编译并产出未签名 IPA。尚未进行真机安装验收；未签名 IPA 只能通过自签/签名服务安装，不能直接侧载到普通设备。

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
- iOS：Vue 移动端适配、Tauri iOS 配置、Files App 导出/备份和 IPA CI 工作流已接入；共享 `mobile` cfg 已通过 Android target 编译检查，IPA 实际编译与签名仍待 macOS runner 验证。
- macOS：配置和 CI 已建立，真实签名、公证和安装体验仍待 macOS 主机验证。

## 签名与发布限制

- Windows 安装包当前不包含代码签名证书，SmartScreen 可能提示未知发布者。
- iOS 未签名 IPA 不能直接安装到非越狱设备；签名 IPA 需要用户自备 Apple Developer 证书与 Provisioning Profile。iOS 系统也不允许应用内下载并自动安装 IPA。
- macOS 产物需要 Developer ID 和 Apple 公证后才能正式分发。
- Android 本地 Release APK 使用 `private/` 中的项目签名材料签名；签名材料不进入仓库，也不得在日志或文档中泄露。
- `MIKASA_DONATE_KEY`、Apple 签名 Secrets 与 Android 签名材料只在对应构建流程中使用，不写入仓库或日志；CI workflow 不自动创建 GitHub Release。
