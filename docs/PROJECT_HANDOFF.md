# MIKASA OPTIMIZER 项目交接与恢复手册

> 更新时间：2026-12-27
> 仓库：`https://github.com/guyue1337/MIKASA-OPTIMIZER`
> 本地目录：`D:\Codex\mikasa-optimizer`
> 当前分支：`main`
> 当前版本：`v1.2.0`（Android `versionCode = 6`）
> 上一已发布版本：`v1.1.3`

本文档用于换机/重装前备份、恢复开发环境，以及后续接手的开发者快速理解项目。代码是唯一事实来源；`docs/` 下部分早期文档（如 `ANDROID_ARCHITECTURE.md`、`CORE_MIGRATION.md`）写于核心接入之前，内容可能过时，遇到冲突以源码和本文档为准。

## 1. 一页结论

- 这是一个 Windows + Android + iOS 三端 Cloudflare 多地区 IP 优选工具：Vue 3 + Tauri 2（Windows / iOS）、Kotlin + Jetpack Compose（Android）、共享 Rust 核心。
- 当前开发/发布版本为 `v1.2.0`：万级候选性能优化、136 国家/地区与 357 个真实 colo 目录、CF-RAY 与 trace 双重严格校验、多轮 RealPing colo 漂移检测、两次完整下载降速复测、iOS IPA 构建与三端自动更新。
- 固定使用单套深色主题（三笠蓝紫深色主题），已移除 Windows 端浅色主题与主题切换入口；不要恢复浅色 UI。
- 重装前必须备份：整个项目目录（含 `.git` 与未提交改动）、`private/`、`.env.donation.local`、`artifacts/local-release/`、`android/app/src/main/jniLibs/`、Windows 业务数据目录 `%APPDATA%\com.mikasa.optimizer`。
- 重装后恢复：准备 Git/Node/Rust/VS Build Tools/WebView2；Android 另装 JDK 17、Android SDK 35、NDK 27.3、Rust Android targets 与 `cargo-ndk`；还原 `private/` 与数据目录；`npm ci` 后按本文命令构建与验证。
- 当前机器工具与缓存全部放在 D 盘，避免占用 C 盘（详见第 5 节）。

## 2. 项目定位与功能

MIKASA OPTIMIZER（三笠优选）用于从多个公开来源收集 Cloudflare 边缘 IP，经过真实网络探测后按地区筛选、测速、排名并导出。

核心功能：

- 九页界面：总览、IP 来源、扫描任务、地区排名、结果导出、GitHub 上传、历史记录、设置、关于。
- 七地区优选：香港、台湾、日本、新加坡、韩国、法国、美国；其余 129 个全球国家和地区按真实 colo 自动识别并独立排列；未勾选地区的首选地区按 `global` 处理并保留展示，未知地区单独分组。
- 真实测速链路：TCP 连通性 → HTTPS / colo 探测 + 多轮真连接延迟 → 实际下载测速 → 可选真连接稳定性复测。
- 地区准确性：响应头 `CF-RAY` 尾部 colo 必须与 `/cdn-cgi/trace` 响应体 `colo=` 一致才采信；多轮 RealPing / 稳定性复测期间出现 colo 漂移的轮次计为失败，扫描阶段会排除该节点。`loc=` 只是本机出口位置，不参与地区归类。
- 真连接延迟：参考 v2rayN RealPing，固定候选 IP 与正确 SNI，同一节点复用 pinned HTTPS 连接执行多轮真实 HTTPS GET 并读取完整响应；每个节点使用统一总超时预算（包含首轮 colo 样本与轮间间隔），统计平均延迟、最小/最大、抖动与丢包率。
- 稳定性复测：对下载成功候选按地区短名单追加真实 HTTPS 请求，以成功率计算稳定性百分比；未进入短名单的节点沿用延迟阶段真实 HTTPS 成功率，不再默认 100%。
- 多来源：本地 TXT/CSV/粘贴、URL 订阅、Cloudflare 官方 CIDR、CM、GitHub Raw、FOFA、Censys、七个社区聚合源。
- 结果导出：TXT/CSV、按地区/速度/延迟过滤、每地区前 N、备注字段组合。
- GitHub 上传：覆盖或追加，生成 raw / jsDelivr 直链。
- 历史记录、降速复测、数据库备份、高 DPI 缩放与 2K/4K 自适应。
- 降速复测：每次复测执行两次完整下载并取均值，要求两次均达标且一致率 ≥ 60%；较上次下降 ≥ 30% 标记 `degraded` 并提醒复测，提升 ≥ 20% 标记 `improved`；未达标或两次下载不一致才降级为参考结果；超过 24 小时未复测标记过期；复测后重新应用每地区配额。
- 性能：FFI / SQLite 万级导入线性化（实测 12,000 条约 0.1 秒）；HTTPS 阶段复用连接并上限 24 并发、稳定性阶段 12 并发；桌面重 I/O 命令异步执行；日志批量刷新、排名列表分段渲染、Android 日志批量刷新；扫描与复测互斥。
- 自动更新：Windows、Android 与 iOS 启动静默检查 GitHub Releases；Windows/iOS 提供 Releases 下载入口；Android 支持应用内下载官方 APK（域名白名单、大小与 `SHA256SUMS.txt` SHA-256 校验）并交给系统安装器。

平台状态：

- Windows：主发布平台，功能完整；安装包当前未配置代码签名，SmartScreen 可能提示未知发布者。
- Android：Kotlin + Compose 原生界面，通过 UniFFI 调用 Rust 核心；本机可构建、签名和验证 Release APK，无连接设备时不做真机安装。
- iOS：复用 Vue + Tauri 2 界面与移动端抽屉/安全区适配；`.github/workflows/ios-build.yml` 在 `macos-15`（arm64）runner 构建 unsigned IPA，本机无 Xcode 无法本地编译；未签名 IPA 不能直接装入普通设备，需自行签名或配置完整 Apple 签名 Secrets 使用工作流的 Tauri 原生签名分支。
- macOS：存在跨平台代码与 CI，但未在真实 macOS 环境验收，也未发布；不要宣称已支持。

## 3. 技术架构

```text
Windows
  Vue 3 + TypeScript + Naive UI + Lucide + ECharts 封装
        │ Tauri invoke / event
        ▼
  src-tauri (Tauri 2, Rust)
        ├─ commands.rs       Tauri 命令、设置校验、外部链接白名单
        ├─ scanner.rs        Windows 扫描流水线（阶段进度/取消/暂停）
        ├─ db.rs             SQLite schema、迁移、候选/结果/历史
        ├─ sources.rs        URL/社区/FOFA/Censys/官方段解析
        ├─ cm_source.rs      CM IP 库
        ├─ export.rs         TXT/CSV 生成
        ├─ github.rs         GitHub Contents API 上传
        ├─ network.rs        本机省份/运营商检测
        ├─ updater.rs        GitHub Releases 版本检查
        ├─ vault.rs          Windows 凭据管理器（keyring）
        └─ donation.rs       本地加密收款码（不进入公开文档）
        │
        ├─ crates/mikasa-core 平台无关：模型、地区、评分、候选选择、测速原语、导出、设置校验
        └─ SQLite             候选池、扫描、结果、历史、设置

Android
  Jetpack Compose（九页）
        │ MikasaEngineBridge
        ▼
  MikasaFfiEngineBridge.kt
        ├─ AndroidSourceFetcher.kt   Android 侧来源抓取
        ├─ ScanForegroundService.kt  前台服务
        ├─ AndroidUpdateManager.kt   GitHub Release 检查/下载/安装
        ├─ SecureCredentialStore.kt  Android Keystore
        └─ UniFFI generated Kotlin
                │ JNI
                ▼
          libmikasa_ffi.so
                │
          crates/mikasa-ffi/engine.rs（Android 扫描执行器）
                │
          crates/mikasa-core（共享规则与测速原语）
```

### 3.1 关键注意：两套扫描执行器

Windows 的扫描流水线在 `src-tauri/src/scanner.rs`；Android 的扫描流水线在 `crates/mikasa-ffi/src/engine.rs`。两者共享 `mikasa-core` 的模型、地区映射、评分、候选选择、设置校验与测速函数，但阶段编排是两份代码。

因此：

- 修改测速阶段、候选筛选、排序或结果字段时，必须同时检查两处。
- 评分公式、地区映射、设置校验、导出命名等共享规则应改 `mikasa-core`，不要在两端各写一份。
- 修改后至少跑 `mikasa-core` / `mikasa-ffi` 测试 + Windows 测试；Android 还需重建 `.so` 与 APK。

### 3.2 目录说明

| 路径 | 作用 |
|---|---|
| `src/` | Vue 前端：`App.vue`、`store.ts`、`types.ts`、`api.ts`、`views/` 九页、`components/AppSelect.vue`、`style.css` |
| `src-tauri/` | Tauri 2 桌面后端与 Windows 业务实现 |
| `src-tauri/src/scanner.rs` | Windows 扫描主流程（TCP/HTTPS/延迟/下载/稳定性/进度/取消） |
| `src-tauri/src/db.rs` | SQLite 初始化、迁移、候选合并/替换、结果与历史查询 |
| `src-tauri/src/commands.rs` | 全部 Tauri 命令；设置校验、扫描控制、导出、上传、外部链接 |
| `src-tauri/src/updater.rs` | Windows GitHub Releases 更新检查与安全校验 |
| `crates/mikasa-core/` | 平台无关核心：`models.rs`、`region.rs`、`scoring.rs`、`scan.rs`、`speedtest.rs`、`candidates.rs`、`export.rs` |
| `crates/mikasa-ffi/` | UniFFI 边界与 Android 扫描执行器；`src/engine.rs`、`src/lib.rs` |
| `android/` | Kotlin + Compose 工程；`ui/screens/` 九页、`core/` 桥接、来源抓取、自动更新 |
| `android/app/src/main/java/com/mikasa/optimizer/core/generated/mikasa_ffi.kt` | UniFFI 生成的 Kotlin 绑定（不要手改） |
| `android/app/src/main/jniLibs/` | Android 原生库 `.so`（gitignored，必须本地构建或备份） |
| `scripts/` | Windows 打包、Android 构建/签名、校验清单、全量验证脚本 |
| `docs/` | 架构、平台构建、验收记录、截图 |
| `private/` | 签名 keystore、`keystore.properties`、收款码原图（gitignored，禁止公开） |
| `artifacts/` | 本地构建产物（gitignored，禁止提交） |

## 4. 业务流水线与冻结规则

### 4.1 扫描流水线

1. 来源导入：解析为 `CandidateSeed { ip, port, source, region }`，写入候选池并按 `ip:port` 去重。
2. 候选选择：`select_candidates_for_scan` 按地区配额 + 全局/未知探索名额，最多取 `max_candidates`（默认 1024）。
3. TCP 探测：并发建立 TCP 连接，淘汰不可达；取消时立即放弃在途探测。
4. HTTPS / colo + 多轮真连接延迟：请求 Cloudflare trace，严格校验 `CF-RAY` 与响应体 `colo` 一致；复用节点级 pinned HTTP 客户端执行真实 HTTPS GET；统一总超时预算；多轮 colo 需保持一致；延迟上限只标记、不在此阶段淘汰。
5. 下载测速：每地区按真连接延迟选出前 `download_top_per_region` 个候选，执行真实下载得到 MB/s 与 Mbps；速度未达标的成功下载保留为 `speed_below` 参考结果；取消可中断在途下载与备用地址重试。
6. 稳定性复测：对下载成功候选按地区取前 N+4 个，追加真实 HTTPS 请求（每轮 2 次，且每轮必须返回与 trace 一致的 colo），按成功率得到稳定性百分比；只展示参考，不参与正式 pass 判定。
7. 评分与排序：速度 60% + 延迟 30% + 丢包 10%；正式通过结果排在参考结果之前。
8. 落库与导出：保存 `results`；导出按地区/速度/延迟/每地区前 N/备注字段生成 TXT/CSV。

### 4.2 不允许随意改动的规则

- 评分公式与权重（速度 60% / 延迟 30% / 丢包 10%）。
- 地区识别以真实 `colo` 为准，不按 IP 段猜测；未勾选的首选地区归入 `global`，`unknown` 单独保留。
- 国家/城市显示：香港、台湾、新加坡只显示自身；日本显示东京/大阪；美国显示洛杉矶/圣何塞等机房城市。
- 导出命名格式与字段含义。
- “正式结果”判定：TCP + HTTPS/colo + 延迟上限 + 下载速度阈值；稳定性不参与。
- 不使用假数据填充图表、日志、统计或空状态。

修改以上规则必须先补 golden test，并同时验证 Windows 与 Android。

## 5. 当前机器开发环境

| 工具 | 路径 / 版本 |
|---|---|
| Windows | Windows 10/11 x64 |
| 工作目录 | `D:\Codex\mikasa-optimizer` |
| Node.js | `D:\Tools\node-v24.22.1`（v24.22.1） |
| npm | 11.19.1 |
| Rust / Cargo / rustup | `D:\Tools\rust`（`CARGO_HOME=D:\Tools\rust\cargo`、`RUSTUP_HOME=D:\Tools\rust\rustup`） |
| Rust targets | `x86_64-pc-windows-msvc`、`aarch64-linux-android`、`x86_64-linux-android` |
| JDK 17 | `D:\Tools\android-install\jdk17\jdk-17.0.21.1+2` |
| Android SDK | `D:\Tools\android-sdk`（Platform 35、Build-Tools 35.0.0） |
| Android NDK | `D:\Tools\android-sdk\ndk\27.3.13750724` |
| cargo-ndk | 4.1.2 |
| Gradle 缓存 | `D:\Tools\gradle-home` |
| 临时目录 | `D:\Tools\tmp` |
| 本地安装目录 | `D:\Tools\三笠优选` |

PowerShell 会话变量参考：

```powershell
$env:CARGO_HOME='D:\Tools\rust\cargo'
$env:RUSTUP_HOME='D:\Tools\rust\rustup'
$env:JAVA_HOME='D:\Tools\android-install\jdk17\jdk-17.0.21.1+2'
$env:ANDROID_HOME='D:\Tools\android-sdk'
$env:ANDROID_SDK_ROOT='D:\Tools\android-sdk'
$env:GRADLE_USER_HOME='D:\Tools\gradle-home'
$env:PATH="D:\Tools\rust\cargo\bin;D:\Tools\node-v24.22.1;$env:JAVA_HOME\bin;$env:PATH"
```

## 6. 数据与凭据

### 6.1 Windows

- 数据库：`%APPDATA%\com.mikasa.optimizer\mikasa-optimizer.sqlite`
- 日志：同目录下 `logs/`
- WebView2 缓存：`%LOCALAPPDATA%\com.mikasa.optimizer`（可删，不影响业务数据）
- 凭据：Windows 凭据管理器，服务名 `com.mikasa.optimizer`（FOFA Key、Censys Token、GitHub Token 等）；重装后需重新填写。
- 主要表：`meta`、`candidates`、`scans`、`results`、`url_sources`、`cm_records`、`source_stats`、`github_history`。

### 6.2 Android

- 应用 ID：`com.mikasa.optimizer`
- 数据：应用私有目录（设置/结果/历史），普通方式无法直接导出；卸载会丢失。
- 凭据：Android Keystore + 加密存储，不随 APK 迁移。
- 自动更新下载的 APK 保存于应用私有目录，通过 `FileProvider` 交给系统安装器；更新需允许“安装未知应用”。

### 6.3 安全边界

- `private/mikasa-release.jks` 与 `private/keystore.properties` 是 Android 签名材料，泄露会被冒名发布；只放本地/私密备份，不进入 Git、Release、日志或聊天记录。
- `.env.donation.local` 是本地解密密钥，不得提交、不得写入文档或截图。
- 公开 README / Release / 截图 / 视频中不要出现收款码、打赏说明或作者个人收款信息。
- `artifacts/`、`private/`、`.env*.local`、`jniLibs` 等均在 `.gitignore` 中；提交前仍需人工 `git status` 检查。

## 7. 构建、验证与发布

### 7.1 每次改动后的最小验证

```powershell
$env:CARGO_HOME='D:\Tools\rust\cargo'
$env:RUSTUP_HOME='D:\Tools\rust\rustup'
$env:PATH="D:\Tools\rust\cargo\bin;D:\Tools\node-v24.22.1;$env:PATH"
npm run build
cargo test --manifest-path crates/mikasa-core/Cargo.toml --locked
cargo test --manifest-path crates/mikasa-ffi/Cargo.toml --locked
cargo test --manifest-path src-tauri/Cargo.toml --locked
```

涉及 Android 时还要运行 `android\gradlew.bat testDebugUnitTest`，并重建 `.so`、`assembleRelease`、签名与真机/模拟器冒烟（有设备时）。

### 7.2 Android 原生库与 APK

```powershell
cd D:\Codex\mikasa-optimizer\crates\mikasa-ffi
$env:ANDROID_NDK_HOME='D:\Tools\android-sdk\ndk\27.3.13750724'
$env:ANDROID_NDK_ROOT=$env:ANDROID_NDK_HOME
cargo ndk -t arm64-v8a -t x86_64 -o ..\..\android\app\src\main\jniLibs build --release --locked
cd D:\Codex\mikasa-optimizer
powershell -ExecutionPolicy Bypass -File .\scripts\android-build.ps1 -Release
powershell -ExecutionPolicy Bypass -File .\scripts\sign-android.ps1
```

签名脚本读取 `private\keystore.properties`，执行 `zipalign`、`apksigner sign`、签名验证与 `zipalign -c 4`；产物：

```text
artifacts/local-release/MIKASA_OPTIMIZER_<version>_android.apk
```

### 7.3 Windows 打包

```powershell
$env:CARGO_HOME='D:\Tools\rust\cargo'
$env:RUSTUP_HOME='D:\Tools\rust\rustup'
$env:PATH="D:\Tools\rust\cargo\bin;D:\Tools\node-v24.22.1;$env:PATH"
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1 -Build
```

输出 Setup EXE、Portable ZIP、Portable EXE 与 `build-info.txt`；首次打包 Tauri 需要下载 NSIS 工具，确保网络可用。`package-windows.ps1` 不单独生成最终 `SHA256SUMS.txt`。

### 7.4 最终校验清单与全量验证

三个正式资产（Setup EXE、Portable ZIP、Android APK）全部就绪后：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\write-release-checksums.ps1 -OutputDir .\artifacts\local-release -Version 1.2.0
powershell -ExecutionPolicy Bypass -File .\scripts\verify-all.ps1
```

`write-release-checksums.ps1` 会强制要求三个资产全部存在，缺一直接失败，避免生成 Android 更新无法校验的残缺 `SHA256SUMS.txt`。

### 7.5 版本发布清单

1. 确认 `package.json`、`package-lock.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml`、`crates/*/Cargo.toml`、`android/app/build.gradle.kts` 版本一致（当前 1.2.0 / versionCode 6）。
2. 更新 `RELEASE_NOTES_<version>.md`、`README.md`、`使用说明.txt`、本交接文档与截图。
3. 依次重建 Android `.so` → Release APK → 签名 → Windows 打包 → 推送并触发 iOS workflow 获取 IPA → 最终 `SHA256SUMS.txt` → `verify-all`。
4. 最终构建上重新采集九页截图与拼图，检查 `docs/screenshots/00`–`09`。
5. 在 D 盘安装目录静默安装并启动验证版本号，例如：

```powershell
Start-Process artifacts\local-release\MIKASA_OPTIMIZER_1.2.0_x64_setup.exe `
  -ArgumentList @('/S','/D=D:\Tools\三笠优选') -WindowStyle Hidden -Wait
```

6. 检查 `git status` / `git diff --check`，确认无 `private/`、`artifacts/`、keystore、Token、数据库被跟踪。
7. 提交并推送 `main`，创建并推送 `v1.2.0` tag。
8. 创建 GitHub Release（最新、非草稿、非预发布），上传 `setup.exe`、`portable.zip`、`android.apk`、`ios-unsigned.ipa`（本版本发布未签名 IPA）与 `SHA256SUMS.txt`。

## 8. 重装/换机备份与恢复

### 8.1 必须备份

1. 整个项目目录 `D:\Codex\mikasa-optimizer`，尤其是 `.git/`、未提交改动、`private/`、`.env.donation.local`、`artifacts/local-release/`、`android/app/src/main/jniLibs/`。
2. Windows 业务数据 `%APPDATA%\com.mikasa.optimizer\`（数据库、设置、日志、历史）。
3. 凭据：FOFA、Censys、GitHub Token 记录在安全位置，重装后重新填入。
4. 项目外工具/缓存只要体积可控可按需备份（Node、Rust、Android SDK 建议重装到 D 盘）。

### 8.2 恢复步骤

1. 将 Node、Rust、JDK 17、Android SDK/NDK、Gradle 缓存安装或恢复到 D 盘（路径参考第 5 节）。
2. 还原项目目录（或 `git clone` 后单独还原 `private/`、`.env.donation.local`、`artifacts/`、`jniLibs/`、`%APPDATA%` 数据）。
3. `npm ci` 后运行 `npm run build` 与三组 `cargo test`。
4. 按第 7 节重建 Android `.so`、APK 与 Windows 包；`verify-all` 通过后再发布。

仓库提供 `scripts/backup-before-reinstall.ps1` 可用 `git bundle`、复制工作区与 `%APPDATA%` 数据并生成清单，不会删除源文件。

## 9. 当前版本（v1.2.0）重点改动

- 性能：FFI / SQLite 万级导入线性化（12,000 条约 0.1 秒）；共享 rustls 配置，HTTPS/colo/延迟同连接复用（上限 24 并发）、稳定性阶段 12 并发，轮次/超时/完整响应/阈值不变；Tauri 重 I/O 命令异步化；桌面日志 60ms/120 条批量刷新、Android 日志 120ms 批量刷新；排名列表分段渲染（桌面 80 条/页、Android 40 条/页）；扫描与复测共享互斥槽位。
- 地区：`crates/mikasa-core/data/cloudflare-colos.tsv` 收录 357 个 colo、136 个国家和地区；`region_options` 优先地区 colo 完整派生（含 HND、CTS、BOD、LYS 等）；`candidate_region_for_scheduling` 对 unknown/global 用上一真实 colo 恢复国家并公平轮转。
- 严格 colo 校验：`CF-RAY` 尾部 colo 必须与 trace 响应体 `colo=` 完全一致；多轮 RealPing 中出现 colo 漂移时排除该节点；稳定性阶段与手动复测逐轮要求预期 colo，漂移轮次计失败；`loc=` 不用于归类。
- 降速复测：`crates/mikasa-core/src/retest.rs` 实现两次完整下载取均值、一致率 ≥ 60%、降速 ≥ 30% / 提速 ≥ 20% 判定、24 小时过期提示、复测后重新应用每地区配额；桌面与 Android 排名页均支持单条/批量复测并展示降速、一致率、复测次数。
- iOS：新增 `.github/workflows/ios-build.yml`、`src-tauri/Info.ios.plist`、`src-tauri/tauri.ios.conf.json` 与 18 个 iOS 图标；Tauri iOS 适配导出/备份到「文件」App；当前 macOS runner 已验证产出未签名 IPA，签名分发需自备 Apple 身份重签。
- 自动更新与打赏：Windows / Android / iOS 均检查 GitHub Releases；Android 应用内下载 APK 并校验 `SHA256SUMS.txt`；正式构建通过 `.env.donation.local` 或 `MIKASA_DONATE_KEY` 注入加密收款码，公开源码无密钥时显示占位。
- 延续 v1.1.3 修复：取消可中断在途请求、四阶段进度与对齐日志、共享设置校验、Android 设置加载保护、暂停/失败/取消终态保护、`opener:default` 移除、签名与校验脚本加固。

## 10. 开发约定与常见坑

1. **Android 改了 Rust 但 APK 没变化**：`.so` 是 gitignored 的，必须重新 `cargo ndk ... build --release --locked`，再 `assembleRelease`。
2. **Gradle 找不到 JDK/SDK**：设置 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_SDK_ROOT`、`GRADLE_USER_HOME`；优先使用 D 盘路径。
3. **Windows 打包失败**：首次打包 Tauri 会下载 NSIS；确保网络与 `node_modules` 存在，缓存文件不要落到 C 盘。
4. **组件意外白底**：优先检查 `src/style.css`、Naive UI 固定深色主题与各页 scoped CSS 是否硬编码浅色值；本项目不再存在浅色主题分支。
5. **列表/表格截断**：`docs/screenshots` 的 01–09 截图必须来自最终构建；发布前用实际 release 程序在 1440×900 重新采集并重拼 `00-overview-nine.png`。
6. **Android 真机安装**：没有 `adb devices` 设备或可用模拟器时，只能验证编译/签名/单测，报告时应明确说明未做真机安装。
7. **私密文件**：不要把 `private/`、`artifacts/`、keystore、密码、Token、带本机用户名的截图提交或发到公开 Release。

## 11. 关键文件索引

| 主题 | 文件 |
|---|---|
| Windows 扫描 | `src-tauri/src/scanner.rs` |
| Android 扫描 | `crates/mikasa-ffi/src/engine.rs` |
| 共享测速 / RealPing | `crates/mikasa-core/src/speedtest.rs` |
| 复测 / 降速判定 | `crates/mikasa-core/src/retest.rs` |
| Cloudflare colo 目录 | `crates/mikasa-core/data/cloudflare-colos.tsv` |
| 共享设置校验 / 模型 | `crates/mikasa-core/src/models.rs`、`crates/mikasa-core/src/lib.rs` |
| 数据库/迁移/候选替换 | `src-tauri/src/db.rs` |
| Tauri 命令 | `src-tauri/src/commands.rs` |
| Windows 更新 | `src-tauri/src/updater.rs` |
| 导出 | `src-tauri/src/export.rs`、`crates/mikasa-core/src/export.rs` |
| GitHub 上传 | `src-tauri/src/github.rs` |
| 评分/地区 | `crates/mikasa-core/src/scoring.rs`、`crates/mikasa-core/src/region.rs` |
| 前端状态 | `src/store.ts`、`src/types.ts`、`src/api.ts` |
| 九页视图 | `src/views/*.vue` |
| 自绘下拉 | `src/components/AppSelect.vue` |
| Android 桥接 | `android/app/src/main/java/com/mikasa/optimizer/core/MikasaFfiEngineBridge.kt` |
| Android 自动更新 | `android/app/src/main/java/com/mikasa/optimizer/core/AndroidUpdateManager.kt` |
| iOS 构建工作流 | `.github/workflows/ios-build.yml`、`src-tauri/Info.ios.plist`、`src-tauri/tauri.ios.conf.json` |
| Android 来源 | `android/app/src/main/java/com/mikasa/optimizer/core/AndroidSourceFetcher.kt` |
| Android 设置 | `android/app/src/main/java/com/mikasa/optimizer/ui/screens/SettingsScreen.kt` |
| Windows 打包 | `scripts/package-windows.ps1` |
| Android 构建 / 签名 | `scripts/android-build.ps1`、`scripts/sign-android.ps1` |
| 最终校验清单 | `scripts/write-release-checksums.ps1` |
| 全量验证 | `scripts/verify-all.ps1` |
| 平台构建说明 | `docs/PLATFORM_BUILD.md` |
| UI 验收 | `docs/UI_ACCEPTANCE.md`、`docs/VALIDATION.md` |

## 12. 交接检查表

- [ ] 已备份整个项目目录（含 `.git` 与未提交改动）
- [ ] 已备份 `private/`、`.env.donation.local`
- [ ] 已备份 `artifacts/local-release/` 与 `android/app/src/main/jniLibs/`
- [ ] 已备份 `%APPDATA%\com.mikasa.optimizer`
- [ ] 已记录 FOFA/Censys/GitHub Token（安全位置）
- [ ] 已确认 `git status` 没有敏感文件
- [ ] 重装后按第 5 节恢复 D 盘工具环境
- [ ] 重装后按第 7 节完成构建与全量验证
