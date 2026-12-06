# MIKASA OPTIMIZER 项目交接与重装恢复手册

> 更新时间：2026-12-06
> 仓库：`https://github.com/guyue1337/MIKASA-OPTIMIZER`
> 本地目录：`D:\Ai\Cloudfalre\mikasa-optimizer`
> 当前分支：`main`（HEAD `79a2435`）
> 最新已发布版本：`v1.1.0`
> 当前工作区版本：`1.1.1`（开发中，尚未构建/发布/提交）

本文档用于系统重装前备份、重装后恢复开发环境，以及后续接手的开发者快速理解项目。代码是唯一事实来源；`docs/` 下部分早期文档（如 `ANDROID_ARCHITECTURE.md`、`CORE_MIGRATION.md`）写于核心接入之前，内容可能过时，遇到冲突以源码为准。

---

## 1. 一页结论

- 这是一个 Windows + Android 双端 Cloudflare 多地区 IP 优选工具：Vue 3 + Tauri 2（Windows）、Kotlin + Jetpack Compose（Android）、共享 Rust 核心。
- 当前 `main` 已发布 `v1.1.0`；工作区有 1.1.1 的未提交改动：恢复稳定性复测、来源全量刷新改为替换式写入、Android 同步。
- 1.1.1 已完成构建与回归：Windows 安装包/便携版/MSI、Android `.so` 与签名 APK 均已生成；Windows 实机扫描 1024 个候选、33 个正式通过，并观察到 100% / 50% 两种真实稳定性结果。
- 已验证：`mikasa-core` 30 项、`mikasa-ffi` 3 项、Windows 后端 31 项测试通过，`npm run build` 通过。
- 发布状态：`v1.1.1` 已构建、验证并发布；Release 资产为 `setup.exe`、`portable.zip`、`android.apk` 与 `SHA256SUMS.txt`。
- 重装前必须备份：整个项目目录（含 `.git` 与未提交改动）、`private/`、`.env.donation.local`、`artifacts/local-release/`、`android/app/src/main/jniLibs/`、Windows 数据目录 `%APPDATA%\com.mikasa.optimizer`。
- 重装后恢复：安装 Git/Node/Rust/VS Build Tools/WebView2；Android 另装 JDK 17、Android SDK 35、NDK 27.3、Rust Android targets；还原 `private/` 与数据目录；`npm ci` 后按本文命令构建。

---

## 2. 项目定位与功能

MIKASA OPTIMIZER（三笠优选）用于从多个公开来源收集 Cloudflare 边缘 IP，经过真实网络探测后按地区筛选、测速、排名并导出。

核心功能：

- 九页界面：总览、IP 来源、扫描任务、地区排名、结果导出、GitHub 上传、历史记录、设置、关于。
- 七地区优选：香港、台湾、日本、新加坡、韩国、法国、美国；其他地区达标节点也会识别、展示和导出。
- 真实测速链路：TCP 连通性 → HTTPS / colo 探测 → 多轮 TCP 延迟 → 实际下载测速 → 可选稳定性复测。
- 多来源：本地 TXT/CSV/粘贴、URL 订阅、Cloudflare 官方 CIDR、CM、GitHub Raw、FOFA、Censys、七个社区聚合源。
- 结果导出：TXT/CSV、按地区/速度/延迟过滤、每地区前 N、备注字段组合。
- GitHub 上传：覆盖或追加，生成 raw / jsDelivr 直链。
- 历史记录、结果复测、数据库备份、深色/浅色主题、高 DPI 缩放。

平台状态：

- Windows：主发布平台，功能完整。
- Android：Kotlin + Compose 原生界面，通过 UniFFI 调用 Rust 核心；已发布 1.1.0。
- macOS：存在跨平台代码与规划，但未在真实 macOS 环境验收，也未发布；不要宣称已支持。

---

## 3. 技术架构

### 3.1 总览

```text
Windows
  Vue 3 + TypeScript + Naive UI + Lucide
        │ Tauri invoke / event
        ▼
  src-tauri (Tauri 2, Rust)
        ├─ commands.rs       Tauri 命令与参数校验
        ├─ scanner.rs        Windows 扫描流水线
        ├─ db.rs             SQLite schema、迁移、候选/结果/历史
        ├─ sources.rs        URL/社区/FOFA/Censys/官方段解析
        ├─ cm_source.rs      CM IP 库
        ├─ export.rs         TXT/CSV 生成
        ├─ github.rs         GitHub Contents API 上传
        ├─ network.rs        本机省份/运营商检测
        ├─ vault.rs          Windows 凭据管理器（keyring）
        └─ donation.rs       本地加密收款码（不进入公开文档）
        │
        ├─ mikasa-core      平台无关：模型、地区、评分、候选选择、测速原语、导出
        └─ SQLite           候选池、扫描、结果、历史、设置

Android
  Jetpack Compose（九页）
        │ MikasaEngineBridge
        ▼
  MikasaFfiEngineBridge.kt
        ├─ AndroidSourceFetcher.kt   Android 侧来源抓取
        ├─ ScanForegroundService.kt  前台服务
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

### 3.2 关键注意：两套扫描执行器

Windows 的扫描流水线在 `src-tauri/src/scanner.rs`；Android 的扫描流水线在 `crates/mikasa-ffi/src/engine.rs`。两者共享 `mikasa-core` 的模型、地区映射、评分、候选选择和测速函数，但阶段编排是两份代码。

因此：

- 修改测速阶段、候选筛选、排序或结果字段时，必须同时检查两处。
- 评分公式、地区映射、导出命名等冻结规则只能改 `mikasa-core`，不要在两端各写一份。
- 修改后至少跑 `mikasa-core` / `mikasa-ffi` 测试 + Windows `cargo check`；Android 还需重建 `.so`。

### 3.3 目录说明

| 路径 | 作用 |
|---|---|
| `src/` | Vue 前端：`App.vue`、`store.ts`、`types.ts`、`api.ts`、`views/` 九页、`style.css`、`theme.ts` |
| `src-tauri/` | Tauri 2 桌面后端与 Windows 业务实现 |
| `src-tauri/src/scanner.rs` | Windows 扫描主流程（TCP/HTTPS/延迟/下载/稳定性/落库） |
| `src-tauri/src/db.rs` | SQLite 初始化、迁移、候选合并/替换、结果与历史查询 |
| `src-tauri/src/commands.rs` | 全部 Tauri 命令；设置校验、导入、扫描控制、导出、上传 |
| `src-tauri/src/sources.rs` | 候选文本解析、URL 抓取、社区源、FOFA、Censys、Cloudflare 官方段 |
| `src-tauri/src/export.rs` | 导出文件生成与命名 |
| `src-tauri/src/github.rs` | GitHub 仓库/分支/目录上传 |
| `crates/mikasa-core/` | 平台无关核心：`models.rs`、`region.rs`、`scoring.rs`、`scan.rs`、`speedtest.rs`、`candidates.rs`、`export.rs` |
| `crates/mikasa-ffi/` | UniFFI 边界与 Android 扫描执行器；`src/engine.rs`、`src/lib.rs` |
| `android/` | Kotlin + Compose 工程；`ui/screens/` 九页、`core/` 桥接与来源抓取 |
| `android/app/src/main/java/com/mikasa/optimizer/core/generated/mikasa_ffi.kt` | UniFFI 生成的 Kotlin 绑定（不要手改） |
| `android/app/src/main/jniLibs/` | Android 原生库 `.so`（gitignored，必须本地构建或备份） |
| `scripts/` | Windows 打包、Android 构建、校验脚本 |
| `docs/` | 设计、阶段报告、截图、平台说明 |
| `private/` | 签名 keystore、`keystore.properties`、收款码原图（gitignored，禁止公开） |
| `artifacts/` | 本地构建产物（gitignored） |
| `release-newrepo-106~109/` | 历史本地发布目录（gitignored，用户要求保留） |

---

## 4. 业务流水线与冻结规则

### 4.1 扫描流水线

1. 来源导入：解析为 `CandidateSeed { ip, port, source, region }`，写入 `candidates`，按 `ip:port` 去重，`sources` 为 JSON 数组。
2. 候选选择：`select_candidates_for_scan` 按地区配额 + 全局/未知探索名额，最多取 `max_candidates`（默认 1024）。
3. TCP 探测：并发建立 TCP 连接，淘汰不可达。
4. HTTPS / colo：请求 Cloudflare trace，读取真实 `colo`，映射国家/城市。
5. 多轮延迟：TCP 握手 RTT 多轮采样，得到平均延迟、抖动、丢包率。
6. 下载测速：每地区按延迟选出前 `download_top_per_region` 个候选，执行真实下载，得到 MB/s 与 Mbps。
7. 稳定性复测（1.1.1 恢复）：对下载通过的每地区前 N+4 个候选，追加 TCP + 短下载探针，得到稳定性百分比。稳定性只展示参考，不参与 pass 判定。
8. 评分与排序：速度 60% + 延迟 30% + 丢包 10%；正式通过的结果排在参考结果之前。
9. 落库与导出：`results` 表保存；导出按地区/速度/延迟/每地区前 N/备注字段生成 TXT/CSV。

### 4.2 不允许随意改动的规则

- 评分公式与权重（速度 60% / 延迟 30% / 丢包 10%）。
- 地区识别：以真实 `colo` 为准，不按 IP 段猜测。
- 国家/城市显示：香港、台湾、新加坡只显示自身；日本显示东京/大阪；美国显示洛杉矶/圣何塞等机房城市。
- 导出命名格式与字段含义。
- “正式结果”判定：TCP + HTTPS/colo + 延迟上限 + 下载速度阈值；稳定性不参与。
- 不使用假数据填充图表、日志、统计或空状态。

修改以上规则必须先补 golden test，并同时验证 Windows 与 Android。

---

## 5. 数据与凭据

### 5.1 Windows

- 数据库：`%APPDATA%\com.mikasa.optimizer\mikasa-optimizer.sqlite`
- 日志：同目录下 `logs/`
- WebView2 缓存：`%LOCALAPPDATA%\com.mikasa.optimizer`（可删，不影响业务数据）
- 凭据：Windows 凭据管理器，服务名 `com.mikasa.optimizer`（FOFA Key、Censys Token、GitHub Token 等）。重装系统后需要重新填写。
- 数据库主要表：`meta`（设置 JSON）、`candidates`、`scans`、`results`、`url_sources`、`cm_records`、`source_stats`、`github_history`。

### 5.2 Android

- 应用 ID：`com.mikasa.optimizer`
- 数据：应用私有目录（数据库/设置/日志），普通方式无法直接导出；重装应用会丢失，需重新配置。
- 凭据：Android Keystore + 加密偏好，不随 APK 迁移。

### 5.3 安全边界

- `private/mikasa-release.jks` 与 `private/keystore.properties` 是 Android 签名材料，泄露会导致他人可冒名发布；只放本地/私密备份。
- `.env.donation.local` 是本地解密密钥，不得提交、不得写入文档或截图。
- 公开 README / Release / 截图 / 视频中不要出现收款码、打赏说明或作者个人收款信息。

---

## 6. 当前 1.1.1 改动（未提交）

### 6.1 稳定性复测恢复

- `src-tauri/src/db.rs`：移除“强制归零”迁移，新增 `migrate.stability_reenable_v1`，把旧用户默认值从 0 恢复为 1。
- `src-tauri/src/models.rs`、`crates/mikasa-core/src/models.rs`、`src/store.ts`：默认 `stability_rounds = 1`。
- `src/views/SettingsView.vue`：设置页新增“稳定性复测轮数（0=关闭）”，范围 0–5。
- `src/views/RankingsView.vue`：地区排名详情新增稳定性指标。
- `crates/mikasa-ffi/src/engine.rs`：Android 扫描执行器新增 Phase 3.5 稳定性复测，结果写入 `stability`。
- Android `CoreModels.kt`、`MikasaFfiEngineBridge.kt`、`SettingsScreen.kt`：设置字段、JSON 读写、扫描参数、设置 UI 同步。

### 6.2 来源全量刷新改为替换式

- `src-tauri/src/db.rs`：新增 `insert_candidates_replacing` / `delete_candidates_scoped`；只删除“完全由本次刷新来源贡献”的旧行，多个来源共享的 IP 会保留并合并。
- 社区源、CM、Cloudflare、FOFA、Censys：单源刷新即替换该源旧候选。
- `fetch_all_url_sources`：先收集全部订阅结果，再一次性替换 `url` 来源候选；全部失败时保留旧数据。
- 自动订阅刷新：当本轮所有启用链接都到期时整体替换；否则按单链接合并，避免误删未到期订阅。
- Android `refreshAllSources`：至少一个来源成功时先 `clearCandidates()`，再导入本轮全部结果。

### 6.3 验证状态

| 项目 | 结果 |
|---|---|
| `cargo test --manifest-path crates/mikasa-core/Cargo.toml` | 30 passed |
| `cargo test --manifest-path crates/mikasa-ffi/Cargo.toml` | 3 passed |
| `cargo test --manifest-path src-tauri/Cargo.toml` | 31 passed（含候选替换回归测试） |
| `npm run build` | 通过 |
| Windows 安装包 / 便携版 / MSI | 已构建（2026-12-06 17:29） |
| Android `.so` / APK | 已构建并签名；APK 版本 1.1.1 / versionCode 3，v2+v3 签名验证通过 |
| Windows 稳定性复测验收 | 实机扫描通过，稳定性出现真实 100% / 50% 结果 |
| Android 页面验收 | 安装、扫描、排名页与稳定性展示已截图验证 |

### 6.4 版本号

已更新到 `1.1.1` 的位置：

- `package.json`、`package-lock.json`
- `src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml`
- `crates/mikasa-core/Cargo.toml`、`crates/mikasa-ffi/Cargo.toml`
- `android/app/build.gradle.kts`（`versionCode = 3`）
- 新增 `RELEASE_NOTES_1.1.1.md`

发布前还要检查 `使用说明.txt`、README 下载文件名是否需要同步。

---

## 7. 开发环境（当前机器）

| 工具 | 版本/路径 |
|---|---|
| Windows | Windows 10/11 x64 |
| Node.js | `v24.22.1`（`.nvmrc` 固定 24.22.1） |
| npm | `11.19.1` |
| Rust | `1.100.0`（`rust-toolchain.toml`） |
| 已安装 Rust target | `x86_64-pc-windows-msvc`、`aarch64-linux-android`、`x86_64-linux-android` |
| JDK | `D:\tools\android-install\jdk17\jdk-17.0.21.1+2` |
| Android SDK | `D:\tools\android-sdk`（platform 35、build-tools 34/35） |
| Android NDK | `D:\tools\android-sdk\ndk\27.3.13750724` |
| cargo-ndk | `4.1.2` |
| WebView2 | 系统需安装 WebView2 Runtime |
| VS Build Tools | 需安装“使用 C++ 的桌面开发”+ Windows SDK |

Android 编译还需要：

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
```

> 当前机器已安装 1.1.1 构建所需的 Android targets。

---

## 8. 重装系统：备份清单

### 8.0 本次实际备份位置（2026-12-06，已验证）

```text
D:\Ai\Cloudfalre-backup\mikasa-optimizer-backup-20261206-153716
```

该目录约 349 MB，已核对包含：

- `.git/` 完整仓库（HEAD `79a2435`，`main`），以及当前 1.1.1 的 26 个已跟踪修改；
- `repo-all-refs.bundle`（`git bundle verify` 通过，包含 13 个分支/标签引用）；
- `private/mikasa-release.jks`、`private/keystore.properties`、`private/donation/`；
- `.env.donation.local`；
- `android/app/src/main/jniLibs/arm64-v8a/libmikasa_ffi.so` 与 `x86_64/libmikasa_ffi.so`；
- `artifacts/local-release/` 下的 1.1.0 Windows 安装包、便携版、Android APK 和 SHA256；
- `release-newrepo-106~109/`；
- `docs/screenshots/` 共 25 张界面截图；
- `appdata-roaming/`（Windows 数据库、日志、CM 缓存）；
- `working-tree-1.1.1.patch`（1.1.1 已跟踪文件差异，作为 `.git` 之外的双保险）；
- `BACKUP-MANIFEST.txt`（备份时的版本、HEAD、git status 清单）。

注意：备份根目录下的 `appdata-roaming/`、`repo-all-refs.bundle`、`BACKUP-MANIFEST.txt`、`working-tree-1.1.1.patch`、`RESTORE-README.txt` 是备份附加物，不属于项目源码。恢复项目时不要把 `appdata-roaming/` 放进项目根目录，应还原到 `%APPDATA%\com.mikasa.optimizer`。

另一个目录 `mikasa-optimizer-backup-20261206-153655` 是首次失败留下的半成品（缺少 `.git` 与 manifest），已改名为 `INCOMPLETE-do-not-use-*`，不要用于恢复。

**最重要：1.1.1 尚未提交、未推送。GitHub 上只有 1.1.0。重装后仅 `git clone` 会丢失 1.1.1 的全部改动，必须使用上述备份。**

### 8.1 必须备份

1. **整个项目目录** `D:\Ai\Cloudfalre\mikasa-optimizer`，尤其包含：
   - `.git/`（提交历史、分支、标签）
   - 未提交的工作区改动（当前 25 个修改文件 + 新增文档）
   - `private/`（Android keystore、`keystore.properties`、收款码原图）
   - `.env.donation.local`
   - `artifacts/local-release/`（1.1.0 安装包、便携版、APK、SHA256）
   - `release-newrepo-106~109/`（历史发布，用户要求保留）
   - `android/app/src/main/jniLibs/`（gitignored 的 `.so`）
   - `docs/screenshots/`（已跟踪，但备份更稳）
2. **Windows 业务数据**：
   - `%APPDATA%\com.mikasa.optimizer\`（数据库、设置、日志、历史）
   - `%LOCALAPPDATA%\com.mikasa.optimizer\`（可选，WebView 缓存）
3. **凭据**：FOFA、Censys、GitHub Token 记录在安全的地方；重装后重新填入软件设置。
4. **外部脚本/工具**：如果你在项目外还有打包、签名、发布脚本，一并备份。

### 8.2 推荐做法（二选一）

**A. 直接复制整个目录到移动硬盘**（最稳，保留未提交改动）

```powershell
robocopy "D:\Ai\Cloudfalre\mikasa-optimizer" "E:\backup\mikasa-optimizer" /E /XD node_modules target .gradle .kotlin build dist
```

注意：上面的 `/XD` 会跳过所有名为 `target`、`build` 的目录（包括 Android 构建产物），但会保留 `.git`、`private`、`artifacts`、`release-newrepo-*`、`jniLibs`。

**B. 先提交并推送，再备份忽略文件**

```powershell
cd D:\Ai\Cloudfalre\mikasa-optimizer
git add -A
git commit -m "feat: restore stability retest and replace source candidates on full refresh"
git push origin main
```

提交前必须确认 `git status` 中没有 `private/`、`.env.donation.local`、数据库、Token。`.gitignore` 已覆盖这些路径，但仍要人工检查。

推送后，重装只需 `git clone`，再单独还原 `private/`、`.env.donation.local`、`jniLibs` 和 `%APPDATA%` 数据。

### 8.3 一键备份脚本

仓库提供 `scripts/backup-before-reinstall.ps1`：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\backup-before-reinstall.ps1 -Destination "E:\backup"
```

脚本会：

- 用 `git bundle` 打包所有分支/标签；
- 复制工作区（排除 `node_modules`、Rust `target`、Android 构建缓存）；
- 复制 `%APPDATA%\com.mikasa.optimizer`（存在时）；
- 生成 `BACKUP-MANIFEST.txt`（git 状态、版本、时间）。

它不会删除任何源文件，也不会修改仓库。

---

## 9. 重装后恢复步骤

### 9.1 Windows 桌面端

1. 安装 Git、Node.js 24.22.1、Rust 1.100.0（rustup）、VS Build Tools（C++ 桌面开发 + Windows SDK）、WebView2 Runtime。
2. 还原项目目录（或 `git clone` 后还原 `private/`、`.env.donation.local`、`artifacts/`、`jniLibs/`）。
3. 安装前端依赖：

```powershell
cd D:\Ai\Cloudfalre\mikasa-optimizer
npm ci
```

4. 编译检查：

```powershell
cargo check --manifest-path src-tauri/Cargo.toml
npm run build
```

5. 开发运行：

```powershell
npm run tauri dev
```

6. 打包 Windows：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1 -Build
```

输出在 `artifacts\local-release\`。

### 9.2 Android

1. 安装 JDK 17、Android SDK Platform 35、Build-Tools 35.0.0、NDK 27.3.13750724。
2. 安装 Rust Android targets：

```powershell
rustup target add aarch64-linux-android x86_64-linux-android
```

3. 安装 `cargo-ndk`（如果未安装）：

```powershell
cargo install cargo-ndk --locked
```

4. 构建 `.so`：

```powershell
$env:ANDROID_NDK_HOME = "D:\tools\android-sdk\ndk\27.3.13750724"
cd D:\Ai\Cloudfalre\mikasa-optimizer\crates\mikasa-ffi
cargo ndk -t arm64-v8a -t x86_64 -o ../../android/app/src/main/jniLibs build --release
```

5. 构建 APK：

```powershell
$env:JAVA_HOME = "D:\tools\android-install\jdk17\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "D:\tools\android-sdk"
$env:ANDROID_SDK_ROOT = "D:\tools\android-sdk"
cd D:\Ai\Cloudfalre\mikasa-optimizer
.\android\gradlew.bat -p android assembleRelease --no-daemon
```

未签名 APK 在 `android\app\build\outputs\apk\release\`。

6. 签名（keystore 在 `private\`）：

```powershell
$buildTools = "D:\tools\android-sdk\build-tools\35.0.0"
& "$buildTools\zipalign.exe" -p -f 4 app-release-unsigned.apk aligned.apk
& "$buildTools\apksigner.bat" sign --ks private\mikasa-release.jks --ks-key-alias mikasa --out MIKASA_OPTIMIZER_1.1.1_android.apk aligned.apk
```

签名密码在 `private\keystore.properties`，不要外传。

7. 真机安装（ADB）：

```powershell
& "D:\Ai\Claude Code\kuaishou_auto\platform-tools\adb.exe" install -r MIKASA_OPTIMIZER_1.1.1_android.apk
```

---

## 10. 测试与发布流程

### 10.1 每次改动后的最小验证

```powershell
cargo test --manifest-path crates/mikasa-core/Cargo.toml
cargo test --manifest-path crates/mikasa-ffi/Cargo.toml
cargo check --manifest-path src-tauri/Cargo.toml
npm run build
```

涉及 Android 时还要重建 `.so` + `assembleRelease` + 真机冒烟：

- 启动不崩溃；
- 来源刷新后候选数受控；
- 扫描阶段进度/日志/暂停/取消正常；
- 稳定性复测有真实百分比；
- 导出/上传使用真实结果。

### 10.2 版本发布清单

1. 确认 `package.json`、`package-lock.json`、`src-tauri/tauri.conf.json`、`src-tauri/Cargo.toml`、`crates/*/Cargo.toml`、`android/app/build.gradle.kts` 版本一致。
2. 更新 `RELEASE_NOTES_<version>.md`、`README.md`、`使用说明.txt` 中的版本与文件名。
3. 构建 Windows：`scripts\package-windows.ps1 -Build`。
4. 构建 Android `.so` + 签名 APK。
5. 验证产物 SHA256。
6. 提交并推送代码。
7. 在 GitHub Releases 上传：setup.exe、portable.zip、android.apk、SHA256SUMS.txt。
8. Release 文案保持简洁，只写本次修复/功能与下载说明；不出现打赏、收款码或作者私人信息。

当前 GitHub Release 最新为 `v1.1.1`；`v1.1.0` 保留为上一版。

---

## 11. 开发思路与后续路线

### 11.1 短期（恢复开发后优先）

1. ~~重新构建 1.1.1 的 Android `.so` 与 APK，验证稳定性复测和来源替换。~~
2. ~~重新构建 Windows 1.1.1 安装包/便携版，完成实机扫描与页面回归。~~
3. 已补 `insert_candidates_replacing` 的保留/删除语义回归测试；后续可继续补“稳定性只影响展示、不影响 pass”和“URL 全量刷新全失败时保留旧数据”的独立测试。
4. ~~提交、推送并发布 1.1.1。~~

### 11.2 中期

- 统一 Windows 与 Android 的扫描编排，减少两份 `scanner` 逻辑漂移；可以先抽“阶段接口/进度事件”而不是一次性重写。
- 给 URL 来源增加稳定身份（例如 `url:<id>` 或独立列），让单 URL 刷新也能精确替换，而不只是全量替换。
- 导出增加“稳定性”可选字段；排名表格在空间允许时增加稳定性列。
- Android 后台扫描恢复、断网重试、前台服务通知细化。
- macOS 真实环境构建、签名、公证与九页验收；未验证前不要发布。

### 11.3 长期

- 来源适配器插件化，新增来源不改主流程。
- 扫描任务可恢复、可排队、可定时。
- 更完整的性能基准（15,000 候选、不同并发/地区组合）。
- 诊断包导出（脱敏日志、环境信息），方便用户反馈。

### 11.4 开发约定

- UI 默认夜间主题；浅色主题必须可用，不能出现白底白字/头像背景错位。
- 品牌视觉：深海军蓝、蓝紫、青蓝、樱花粉；自由之翼图标；童年三笠插画只做装饰。
- 默认窗口 1360×860，最小 1280×800；总览尽量一屏显示。
- 公开文档/Release 不提打赏；收款码只在应用内加密展示。
- 许可证：CC BY-NC-ND 4.0；禁止商用；转载需注明项目名称与来源。
- 代码注释用中文或英文均可，保持现有风格；不要引入无关重构。

---

## 12. 常见问题与坑

1. **Android 改了 Rust 但 APK 没变化**：`.so` 是 gitignored 的，必须重新 `cargo ndk ... build --release`，再 `assembleRelease`。
2. **Gradle 找不到 JDK/SDK**：设置 `JAVA_HOME`、`ANDROID_HOME`、`ANDROID_SDK_ROOT`；`android/local.properties` 也可指定 `sdk.dir`。
3. **Windows 打包失败**：首次打包 Tauri 会下载 NSIS/WiX；确保网络与 `node_modules` 存在。
4. **候选池仍然增长**：单 URL 手动刷新仍是合并语义（共享 `url` 标签，避免误删其他订阅）；点“一键刷新”或等自动刷新全量到期才会整体替换。
5. **稳定性复测让扫描变慢**：默认 1 轮；可在设置改为 0 关闭。它只测每地区下载通过的前 N+4 个，不会全量复测。
6. **浅色主题异常**：优先检查 `src/style.css`、`theme.ts` 与各页 scoped CSS 中硬编码的深色值。
7. **文档过时**：`docs/ANDROID_ARCHITECTURE.md`、`docs/CORE_MIGRATION.md` 等早期文档仍写着“核心未接入”，实际已接入；以代码与本文为准。

---

## 13. 关键文件索引

| 主题 | 文件 |
|---|---|
| Windows 扫描 | `src-tauri/src/scanner.rs` |
| Android 扫描 | `crates/mikasa-ffi/src/engine.rs` |
| 数据库/迁移/候选替换 | `src-tauri/src/db.rs` |
| Tauri 命令 | `src-tauri/src/commands.rs` |
| 来源解析/抓取 | `src-tauri/src/sources.rs`、`src-tauri/src/cm_source.rs` |
| 导出 | `src-tauri/src/export.rs`、`crates/mikasa-core/src/export.rs` |
| GitHub 上传 | `src-tauri/src/github.rs` |
| 评分/地区 | `crates/mikasa-core/src/scoring.rs`、`crates/mikasa-core/src/region.rs` |
| 前端状态 | `src/store.ts`、`src/types.ts`、`src/api.ts` |
| 九页视图 | `src/views/*.vue` |
| Android 桥接 | `android/app/src/main/java/com/mikasa/optimizer/core/MikasaFfiEngineBridge.kt` |
| Android 来源 | `android/app/src/main/java/com/mikasa/optimizer/core/AndroidSourceFetcher.kt` |
| Android 设置 | `android/app/src/main/java/com/mikasa/optimizer/ui/screens/SettingsScreen.kt` |
| Windows 打包 | `scripts/package-windows.ps1` |
| Android 构建 | `scripts/android-build.ps1` |
| 备份脚本 | `scripts/backup-before-reinstall.ps1` |

---

## 14. 常用命令速查

```powershell
# 开发
cd D:\Ai\Cloudfalre\mikasa-optimizer
npm ci
npm run tauri dev

# 测试
cargo test --manifest-path crates/mikasa-core/Cargo.toml
cargo test --manifest-path crates/mikasa-ffi/Cargo.toml
cargo check --manifest-path src-tauri/Cargo.toml
npm run build

# Windows 打包
powershell -ExecutionPolicy Bypass -File .\scripts\package-windows.ps1 -Build

# Android 原生库
rustup target add aarch64-linux-android x86_64-linux-android
$env:ANDROID_NDK_HOME = "D:\tools\android-sdk\ndk\27.3.13750724"
cd crates\mikasa-ffi
cargo ndk -t arm64-v8a -t x86_64 -o ../../android/app/src/main/jniLibs build --release

# Android APK
$env:JAVA_HOME = "D:\tools\android-install\jdk17\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "D:\tools\android-sdk"
cd D:\Ai\Cloudfalre\mikasa-optimizer
.\android\gradlew.bat -p android assembleRelease --no-daemon

# 备份
powershell -ExecutionPolicy Bypass -File .\scripts\backup-before-reinstall.ps1 -Destination "E:\backup"
```

---

## 15. 交接检查表

- [ ] 已备份整个项目目录（含 `.git` 与未提交改动）
- [ ] 已备份 `private/`、`.env.donation.local`
- [ ] 已备份 `artifacts/local-release/` 与历史 `release-newrepo-*`
- [ ] 已备份 `android/app/src/main/jniLibs/`
- [ ] 已备份 `%APPDATA%\com.mikasa.optimizer`
- [ ] 已记录 FOFA/Censys/GitHub Token（安全位置）
- [ ] 已确认 `git status` 没有敏感文件
- [ ] 重装后按第 9 节恢复环境
- [ ] 重装后先跑第 10.1 节最小验证，再继续开发
