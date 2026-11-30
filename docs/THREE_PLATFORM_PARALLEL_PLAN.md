# MIKASA OPTIMIZER 三平台并行开发总计划

> 文档状态：已获授权，正在执行  
> 日期：2026-11-30  
> 项目：`D:\Ai\Cloudfalre\mikasa-optimizer`  
> 基线分支：`phase0-baseline`  
> 基线提交：`449c25f056bdb70c8832854d03ec1ee1e07eb081`  
> 基线标签：`phase0-pre-cross-platform`

## 0. 文档边界

本文档记录三平台并行开发的总计划、冻结契约、文件所有权和验收门槛。用户已明确授权自动推进，不需要逐阶段等待确认。

- 不修改测速参数、评分公式、地区识别、筛选和排序逻辑。
- 不删除、覆盖、清理任何现有文件。
- 禁止 `git reset --hard`、`git clean`、`git stash`，禁止 `git add -A`、`git add .`、`git commit -a`。
- Windows 现有功能、UI、数据库、配置和测速流程全部视为冻结契约。
- 三个子 Agent 的只读报告已经收集；本文档是主 Agent 交叉审查后的统一版本。

## 1. 执行摘要

推荐路线：

| 平台 | 方案 |
|---|---|
| Windows | 保留现有 Vue 3 + Tauri 2 + Rust，逐步把业务逻辑收敛到共享核心 |
| macOS | 继续使用 Vue 3 + Tauri 2，新增 macOS 平台配置和适配层，共享 Rust 核心 |
| Android | Kotlin + Jetpack Compose 原生 UI，通过 UniFFI 调用共享 Rust 核心 |

关键决定：

1. **共享 Rust 核心是唯一业务事实来源。** Windows、macOS、Android 不各自复制扫描、评分、地区识别、筛选和导出逻辑。
2. **macOS 不做第二套 UI。** 继续复用现有 Vue 3 桌面界面，只做平台适配。
3. **Android 不采用 Tauri Android 作为主线。** 前台服务、通知、SAF、Keystore、网络状态和生命周期管理更适合原生 Compose。
4. **核心抽取必须 move-only。** 先迁移现有逻辑并保持行为完全一致，再做平台解耦。
5. **共享 Rust 文件不能并行编辑。** macOS 和 Android 可以并行做独立平台文件，但涉及 `src-tauri` 核心文件的修改必须等待 Rust Core 接口冻结。

关键路径：

```text
G0 基线保护
  -> M0 契约冻结与 golden tests
  -> M1 mikasa-core move-only 抽取
  -> M2 平台适配层
  -> M3 mikasa-ffi / UniFFI
  -> M4 macOS 与 Android 接入
  -> M5 三平台回归与发布
```

## 2. 当前基线与 Phase 0 状态

### 2.1 当前工作区

- 基线分支：`phase0-baseline`
- 开发分支：`feat/cross-platform`
- 基线标签：`phase0-pre-cross-platform`，仍指向 `449c25f056bdb70c8832854d03ec1ee1e07eb081`。
- 原有开发修改已提交为 `9e04e29`，Phase 0 验证文件已提交为 `b376a83`。
- 本文档在开发分支上单独提交，不与基线保护文件混合。

### 2.2 Windows 基线

Phase 0 报告记录的结果：

- Rust 测试：25 项通过。
- 前端构建：`npm run build` 通过。
- Windows 打包：NSIS 与 MSI 构建成功。

本轮没有重新执行构建或测试。正式开发前必须重新执行一次完整回归。

### 2.3 回滚资产

- 源码快照：`artifacts/phase0-baseline-20261130-010521/source-snapshot.tar.gz`
- 快照大小：14,770,406 字节
- 快照 SHA256：`A435A81018A8C5F3A9D65092A8C645751FA78986E2D7F70A33FFDE57FFB9FC6C`
- 快照包含核心源码，不包含 `release-newrepo-*` 目录。
- `working-tree.patch` 当前带有 UTF-8 BOM 和 CRLF；原样 `git apply --check --cached` 会失败，内存规范化后才能通过校验。**不能把该 patch 当作唯一恢复手段。**
- 最可靠的源码恢复方式是源码快照；标签只保护已提交的 HEAD，不保护未提交工作区。

### 2.4 Phase 0 保护项

以下内容必须继续保留，不得删除、覆盖或清理：

- `NOTICE.md`
- `RELEASE_NOTES_1.0.8.md`
- `RELEASE_NOTES_1.0.9.md`
- `release-newrepo-106/` 至 `release-newrepo-109/`
- 当前 `phase0-baseline` 分支
- `phase0-pre-cross-platform` 标签
- 源码快照和恢复记录

`release-newrepo-*` 不在源码快照中；如果要清理磁盘，必须先单独备份。

## 3. Windows 不可变契约

以下规则在未获得用户明确批准前不得改变。任何平台适配都不得修改这些语义。

### 3.1 评分公式

当前公式位于 `src-tauri/src/scanner.rs`：

```text
speed_norm  = min(speed / max(speed_limit, 0.1), 3.0) / 3.0 * 100
latency_norm = clamp(100 - avg_latency_ms / 4, 0, 100)
loss_norm    = clamp(100 - loss_pct, 0, 100)

score = speed_norm * 0.60
      + latency_norm * 0.30
      + loss_norm * 0.10
```

禁止修改权重、归一化方式、上限、下限或排序比较规则。

### 3.2 默认参数

当前 `AppSettings::default()` 的关键默认值：

| 参数 | 默认值 |
|---|---:|
| 端口 | 443 |
| 并发 | 64 |
| 每地区最终保留 | 20 |
| 每地区下载测速候选 | 30 |
| 延迟上限 | 1500 ms |
| 速度下限 | 1.0 MB/s |
| 下载测速时长 | 10 秒 |
| 最小下载数据量 | 3 MiB |
| TCP 超时 | 2500 ms |
| HTTPS 超时 | 8000 ms |
| TCP 延迟轮数 | 4 |
| 稳定性轮数 | 0 |
| 下载线程 | 4 |
| 智能补充 | 开启 |
| 深度测试候选 | 1024 |
| 来源自动刷新 | 开启，60 分钟 |

这些是默认值；UI 可选范围可以继续保留，但默认值和业务语义不能改。

### 3.3 地区与排序

- `REGION_ORDER` 固定为 `hk, tw, jp, sg, kr, fr, us`。
- `global` 和 `unknown` 分组规则不得改变。
- 地区名称、国旗、colo 城市映射不得复制或重写。
- 每地区先按 TCP 延迟排序，取前 N 个进入下载测速。
- 最终结果按综合评分从高到低排序。
- 七个首选地区按 `per_region_top` 保留；`global` 和 `unknown` 达标节点全部保留。
- 下载候选默认按 TCP 延迟取每地区前 30 个；`0` 表示不限制。

### 3.4 Tauri 命令、事件与 JSON

当前 `commands.rs` 注册了 **62 个 Tauri command**。命令名称、参数名、返回 JSON 字段全部视为兼容契约。主要分组：

- bootstrap、dashboard、settings
- candidates、import、preview
- community、registry、Cloudflare、CM、FOFA、Censys、URL sources
- scan start/pause/resume/cancel/current
- results、retest、history、delete、clear
- export、backup、open data dir
- GitHub status/config/check/upload/history
- app info、speed source info/probe/compare

当前事件名：

- `cm-source-updated`
- `url-sources-updated`
- `scan-log`
- `scan-progress`
- `scan-finished`

事件 payload 的字段和触发时机不得改变。核心抽取时由适配层把核心观察者事件转换为这些 Tauri 事件。

### 3.5 数据库

- Windows 数据库路径：`app_data_dir/mikasa-optimizer.sqlite`
- 当前表：`meta`、`candidates`、`scans`、`results`、`url_sources`、`cm_records`、`source_stats`、`github_history`
- 当前使用 `Arc<Mutex<rusqlite::Connection>>` 串行化访问。
- 不允许破坏性迁移；新增字段必须使用向后兼容的 `ensure_column` 或版本化迁移。
- Windows 数据库路径、备份内容和历史记录不能被平台改造改变。
- Android 可以使用相同 schema 的独立数据库，但不要求与桌面数据库同步。

### 3.6 凭据

- 服务名：`com.mikasa.optimizer`
- 账号名：`fofa_api_key`、`github_token`、`censys_api_token`
- Windows 继续使用现有 `keyring` Windows Credential Manager 后端。
- macOS 使用 Apple Keychain。
- Android 使用 Android Keystore/Encrypted storage。
- Token 不得写入 SQLite、日志、导出文件或明文配置。

### 3.7 导出与 GitHub

- TXT/CSV 文件名、内容格式、地区顺序、候选筛选和排序不得改变。
- “每地区前 5 / 前 10 / 全部过测 IP”等选项语义不得改变。
- GitHub 文件内容、目录结构、追加/覆盖行为不得改变。
- 任何格式变化都必须单独审批，并建立 golden 文件对比。

### 3.8 Windows UI 与窗口

- 九个页面保持：总览、IP 来源、扫描任务、地区排名、结果导出、GitHub 上传、历史记录、设置、关于。
- 当前窗口：1360×860，最小 1280×800，`decorations:false`，`transparent:false`。
- 当前 `TitleBar.vue` 的 Windows 风格按钮和拖拽区域不得被 macOS 适配破坏。
- 当前 Sidebar、StatusStrip、BrandMark、ChartBox 等共享组件不得无故重写。
- Windows 打包目标继续包含 NSIS 和 MSI。

## 4. 三份子 Agent 报告的共识与冲突裁决

### 4.1 共识

- 共享 Rust 核心是唯一业务事实来源。
- Windows 现有测速、评分、地区识别、筛选和排序必须冻结。
- macOS 继续使用 Tauri 2 + Vue 3。
- Android 使用 Kotlin + Jetpack Compose 原生 UI。
- Android 通过 UniFFI/JNI 接入 Rust 核心，不复制业务逻辑。
- 核心抽取必须先于平台接入，且必须先建立 Windows golden tests。

### 4.2 冲突裁决

| 冲突点 | 子 Agent 观点 | 统一决定 |
|---|---|---|
| 核心拆分粒度 | Rust Core 建议先模块化单体；Android 建议直接新建 core/ffi 两个 crate | 采用 `mikasa-core` + `mikasa-ffi` 两个 crate；core 内部先保持模块化单体，不继续细拆 |
| Android UI 技术 | 原生 Compose 与 Tauri Android 两种可能 | 原生 Compose 为主线；Tauri Android 只保留实验可能性，不进入主计划 |
| macOS 标题栏 | 保留 Windows 自定义标题栏或使用 macOS 原生交通灯 | 使用 macOS 原生窗口装饰/Overlay；通过平台分支隐藏 Windows 按钮；Windows 不变 |
| 九页范围 | 完整九页与 MVP 两种意见 | 最终目标保持九页；按波次交付，不删除页面 |
| 共享 Rust 文件并行 | 三个平台都需要改 `lib.rs`、`commands.rs` 等 | 共享 Rust 文件串行修改；平台 Agent 只改独立平台文件，接口冻结后再接入 |
| 密钥存储 | 共用 keyring 或各平台独立实现 | 核心定义 `SecretStore` trait；Windows Keychain/凭据管理器、macOS Keychain、Android Keystore 各自实现 |
| 数据库锁模型 | 有人建议重构并发访问 | 本轮不改锁模型；先保持 `Arc<Mutex<Connection>>`，有性能证据后再单独审批 |
| FFI 异步模型 | 回调、Future、阻塞调用多种可能 | 长任务立即返回 handle；通过线程安全回调推送进度/日志/完成；禁止阻塞 UI 线程 |
| macOS 最低版本 | 建议 11.0 | 暂定 11.0，必须在真实 Mac/CI 验证 `set_zoom` 和 WebKit 行为后再确认 |

### 4.3 统一接口原则

- `mikasa-core` 不依赖 Tauri、`AppHandle`、`AppState`、窗口、Vue 或 Kotlin。
- `mikasa-ffi` 只做 DTO、错误映射、回调适配，不承载业务规则。
- 核心不暴露 `rusqlite::Connection`、`reqwest::Error` 等实现细节。
- FFI 返回稳定错误码/错误枚举，不把底层错误字符串直接暴露给 Kotlin。
- 所有平台使用同一套评分、地区、筛选、排序和导出函数。

## 5. 目标架构

### 5.1 目录拓扑

```text
crates/
  mikasa-core/
    src/
      lib.rs
      error.rs
      models.rs
      region.rs
      scoring.rs
      speedtest.rs
      sources.rs
      speed_source.rs
      registry.rs
      github.rs
      db.rs
      export.rs
      scan.rs
      platform.rs

  mikasa-ffi/
    src/lib.rs

src-tauri/                 # Windows + macOS Tauri 外壳
android/                   # Kotlin + Jetpack Compose
docs/
.github/workflows/
```

说明：

- `mikasa-core` 是平台无关业务核心。
- `mikasa-ffi` 是 UniFFI 边界，Android 通过它生成 Kotlin bindings；未来 iOS 可复用。
- `src-tauri` 继续作为 Windows/macOS 的 Tauri 外壳，只保留平台适配和命令层。
- `android/` 是独立原生客户端，不复用 Vue 页面代码。

### 5.2 核心模块职责

| 模块 | 职责 | 平台依赖 |
|---|---|---|
| `models` | DTO、设置、扫描请求/结果、地区统计 | 无 |
| `region` | `REGION_ORDER`、地区名称、国旗、colo/城市映射 | 无 |
| `scoring` | 评分、排序、配额、筛选 | 无 |
| `speedtest` | TCP/HTTPS/下载测速 | 网络，无 UI |
| `sources` / `speed_source` / `registry` | IP 来源、测速源、来源质量 | 网络，无 UI |
| `db` | SQLite schema、迁移、查询、历史 | 文件路径由平台注入 |
| `export` | 生成 TXT/CSV/GitHub 文件内容 | 写入由平台适配 |
| `github` | GitHub API、预览、上传 | 网络，无 UI |
| `scan` | 扫描阶段、并发、取消、进度、结果持久化 | 观察者接口 |
| `platform` | `PlatformPaths`、`SecretStore`、`NetworkHintProvider`、`ExternalOpener`、`ScanObserver` | 平台 trait |

### 5.3 平台适配层

| 平台 | UI | 系统适配 | Rust 接入 |
|---|---|---|---|
| Windows | Vue 3 + Tauri 2 | Explorer、`USERPROFILE`、Windows 凭据、`reg`/`ipconfig`、NSIS/MSI | 直接依赖 `mikasa-core`，Tauri command 作为薄适配 |
| macOS | Vue 3 + Tauri 2 | 原生窗口/交通灯、Keychain、Finder、工作区尺寸、`.app/.dmg`、签名/公证 | 直接依赖 `mikasa-core`，平台 cfg + 新配置文件 |
| Android | Kotlin + Compose | 前台服务、通知、SAF、Keystore、ConnectivityManager、APK/AAB | 通过 `mikasa-ffi` 生成 Kotlin bindings |

### 5.4 UniFFI 接口草案

建议暴露一个 `MikasaEngine` 和一组只读 DTO：

```text
MikasaEngine
  bootstrap()
  detect_network(force)
  get_dashboard()
  get_settings()
  save_settings(settings)

  import_text(text, port, region, source)
  list_candidates(query)
  list_sources()
  refresh_source(source_id)
  refresh_all_sources()

  start_scan(request, observer) -> ScanHandle
  pause_scan()
  resume_scan()
  cancel_scan()
  get_current_scan()

  get_results(scan_id, region)
  retest_ip(ip, port)
  get_history(limit)
  delete_scan(scan_id)
  clear_history(scope)

  build_export_files(options)
  github_check(repo, branch)
  github_upload(request)
  github_history()

  app_info()
  speed_source_info()
  speed_source_probe()
  speed_source_compare(ip, port)
```

`ScanObserver`：

```text
on_progress(ScanProgress)
on_log(ScanLogEntry)
on_finished(ScanFinished)
```

设计要求：

- 文件选择、文件写入、打开目录、通知由平台层负责；核心只返回内容/路径建议。
- 长扫描立即返回 `ScanHandle`，不阻塞 Kotlin 主线程。
- `on_finished` 必须且只能触发一次。
- 回调必须线程安全；日志需要节流，进度可以合并。
- 取消是幂等的；暂停/继续保持现有“阶段边界检查”语义。
- 核心内部继续使用 `AtomicBool` 管理取消/暂停，不改变现有扫描时序。
- FFI 边界考虑 `catch_unwind`；但不擅自改变 Windows release 的 `panic = "abort"` 策略，具体方案在 G1 验证。

### 5.5 数据与安全

- Windows：保持 `app_data_dir/mikasa-optimizer.sqlite`。
- macOS：使用 Tauri `app_data_dir`，文件名保持 `mikasa-optimizer.sqlite`。
- Android：应用私有目录中的独立数据库，使用相同 schema 版本策略。
- 共享核心只接收平台注入的数据目录和 secret store。
- SQLite 迁移必须可回滚/可备份；正式迁移前自动备份。
- Token 只通过平台 secret store 读写，不进入日志、数据库、导出文件。

## 6. 工作流、文件所有权与冲突规则

### 6.1 任务边界

| Agent | 负责范围 | 输入 | 输出 | 禁止 |
|---|---|---|---|---|
| Agent 01 Rust Core | 共享核心、平台解耦、UniFFI、核心测试 | 冻结契约、现有 Rust 代码、golden fixtures | `mikasa-core`、`mikasa-ffi`、平台 trait、Windows 回归报告 | 不修改 Vue UI；不改变测速/评分/地区/排序语义 |
| Agent 02 macOS | Tauri macOS 配置、窗口、Keychain、路径、打包、签名 | Core API、macOS 环境、Apple 凭据 | macOS app/dmg、平台适配、九页截图、签名报告 | 不修改核心业务规则；不复制扫描逻辑 |
| Agent 03 Android | Compose 架构、九页移动端、系统能力、Rust 接入 | UniFFI bindings、设计规范、设备矩阵 | Android APK/AAB、页面截图、设备测试报告 | 不修改 `src-tauri` 或 Vue；不复制评分/排序 |
| 主 Agent / 集成 | 契约、合并顺序、冲突裁决、Windows 回归、发布门槛 | 三份报告、各分支产出 | 总计划、集成检查、发布检查 | 不在未验收时合并共享文件 |

### 6.2 文件所有权矩阵

| 范围 | 主责 | 文件/目录 | 规则 |
|---|---|---|---|
| 共享 Rust 核心 | Agent 01 | `crates/mikasa-core/**`、`crates/mikasa-ffi/**`、`src-tauri/src/platform/**` | 先建新 crate；旧文件 move-only；其他 Agent 只读 |
| 共享 Rust 边界 | Agent 01 首责，Agent 02 后续 macOS hunk | `src-tauri/src/lib.rs`、`commands.rs`、`scanner.rs`、`cm_source.rs`、`vault.rs`、`network.rs`、`export.rs` | 一次只允许一个 Agent 修改；macOS 只能在接口冻结后改平台分支 |
| 数据库 | Agent 01 | `src-tauri/src/db.rs`、schema/migration | 不改锁模型；不做破坏性迁移；Android 不直接改桌面 schema |
| Windows 配置 | 主 Agent / Agent 01 | `src-tauri/tauri.conf.json`、`Cargo.toml`、`Cargo.lock`、`windows-build.yml` | Windows 配置冻结；macOS 用新配置文件；依赖变更需审批 |
| 桌面 UI | Agent 02 | `src/components/TitleBar.vue`、`AppShell.vue`、`Sidebar.vue`、`style.css`、`App.vue` | macOS 分支必须通过 Windows 九页截图回归 |
| macOS 平台 | Agent 02 | `src-tauri/tauri.macos.conf.json`、`Entitlements.plist`、`src-tauri/icons/icon.icns`、`.github/workflows/macos-build.yml` | 只新增平台文件；不改 Windows 打包目标 |
| Android | Agent 03 | `android/**`、`.github/workflows/android-build.yml`、`docs/ANDROID_*.md` | 不修改 `src-tauri`、Vue、Windows CI |
| CI | 各平台 Agent | 新增各自的 workflow 文件 | `windows-build.yml` 冻结；不得自动发布 Release |
| 文档 | 各 Agent / 主 Agent | `docs/*` | 主 Agent 拥有总计划；平台 Agent 拥有各自平台文档 |

### 6.3 冲突规则

1. **一个文件同一时间只能有一个所有者。** 不允许两个 Agent 同时编辑同一个文件。
2. **优先新增平台文件，不修改共享文件。** macOS 用 `tauri.macos.conf.json`，Android 用独立 `android/` 目录。
3. **共享 Rust 文件串行。** 只有 Agent 01 可以在 M1/M2 阶段修改 `scanner.rs`、`commands.rs`、`lib.rs` 等文件。
4. **平台 Agent 只能改平台 hunk。** macOS 在接口冻结后修改 `#[cfg(target_os = "macos")]` 或平台配置；不得重写核心函数。
5. **每次共享文件变更都必须跑 Windows 回归。** 包括 Rust 测试、前端构建、NSIS/MSI 和九页截图。
6. **不允许为了跨平台复制业务规则。** 评分、地区、筛选、排序、导出只能存在一份实现。
7. **不允许修改冻结默认值。** 如确需修改，必须先获得用户批准并单独建立行为变更任务。

## 7. 并行与串行依赖

### 7.1 关键路径

```text
G0 基线保护
  -> M0 契约冻结 / golden tests
  -> M1 mikasa-core move-only
  -> M2 平台适配层
  -> M3 mikasa-ffi / UniFFI
  -> M4 macOS 与 Android 接入
  -> M5 三平台回归与发布
```

### 7.2 并行矩阵

| 工作项 | 何时可以开始 | 是否可并行 | 必须等待 |
|---|---|---|---|
| macOS 设备/环境审计、Keychain 验证 | G0 后 | 可与 core 并行 | 不改共享文件 |
| macOS `tauri.macos.conf.json` 原型 | G0 后 | 可与 core 并行 | 不合并到 Windows 配置 |
| macOS 标题栏/九页 WebKit 适配 | G0 后 | 可与 core 并行 | Windows 截图回归后才能合并 |
| Android Gradle/Compose 壳、主题、导航 | G0 后 | 可与 core 并行 | 使用 mock repository，不接真实核心 |
| Android CI/NDK/UniFFI 工具链验证 | G0 后 | 可与 core 并行 | 不改 Windows CI |
| Rust 核心抽取 | G0 后 | 不可与共享 Rust 修改并行 | 契约冻结、golden tests |
| 平台适配层（路径/secret/network） | M1 后 | 可与 macOS UI 并行 | 核心接口稳定 |
| `mikasa-ffi` / UniFFI | M1 后 | 可与 macOS 适配并行 | 核心 API 冻结 |
| Android 接真实核心 | M3 后 | 可与 macOS 接核心并行 | UniFFI bindings、设备测试 |
| macOS 接真实核心 | M1 后 | 可与 FFI 并行 | 核心 API 冻结 |
| Windows 回归 | 每次共享文件合并前 | 串行门槛 | 无 |
| 发布打包 | M4 后 | macOS/Android 可并行准备 | 三平台回归通过 |

### 7.3 阶段与验收

| 里程碑 | 内容 | 验收 |
|---|---|---|
| M0 契约冻结 | 记录 62 个命令、5 个事件、DTO、评分、地区、排序、导出样例 | 机器可读 inventory；golden fixtures 建立 |
| M1 核心抽取 | `mikasa-core` move-only；Windows 仍走原命令 | Windows 25 项测试、前端构建、NSIS/MSI 通过 |
| M2 平台适配 | 路径、secret、network、opener、logging trait | Windows 行为不变；新增单元测试 |
| M3 FFI | `mikasa-ffi`、Kotlin bindings、Android debug 库加载 | Android 最小 demo 能调用核心；Windows 不受影响 |
| M4 macOS 接入 | 配置、Keychain、窗口、路径、九页截图 | macOS 可启动、可扫描、可导出；Windows 回归 |
| M5 Android 接入 | Compose 九页、前台服务、SAF、Keystore、GitHub | 真机扫描/导出/上传；无重复业务逻辑 |
| M6 发布 | 签名、安装包、CI、校验和 | 三平台安装包和验收报告 |

## 8. 各平台实施方案

### 8.1 Rust Core（Agent 01）

实施顺序：

1. 建立命令/事件/DTO inventory 和 golden fixtures。
2. 新建 `mikasa-core`，先迁移纯函数和只读逻辑。
3. 建立 `PlatformPaths`、`SecretStore`、`NetworkHintProvider`、`ExternalOpener`、`ScanObserver`。
4. 把 `run_scan` 从 `AppHandle/AppState` 解耦为 `ScanContext + ScanObserver`。
5. 把 `commands.rs` 改为薄适配层；保持命令名、参数、事件 payload 不变。
6. 建立 `mikasa-ffi`，暴露 UniFFI 对象和回调。
7. 每个阶段运行 Windows 回归。

验收：

- `cargo test --manifest-path src-tauri/Cargo.toml --locked` 通过。
- `npm run build` 通过。
- NSIS/MSI 构建通过。
- 评分、地区、排序、导出、GitHub 文件内容 golden 对比通过。
- 不改变 `score_for`、`REGION_ORDER`、`ExportOptions` 的语义。

### 8.2 macOS（Agent 02）

阻塞点优先验证：

1. `keyring` 的 Apple Keychain feature 是否能编译。
2. `set_zoom` 在 macOS 11+ 和当前 Tauri 版本的实际行为。
3. `1360×860` / `1280×800` 在 13 英寸 MacBook 工作区是否可用。
4. `TitleBar.vue` 与 macOS 交通灯是否重叠。
5. `100vh`、`backdrop-filter`、`mask-image` 在 WKWebView 的表现。

实施顺序：

1. 新增 `tauri.macos.conf.json`，不改 Windows 主配置。
2. 增加 Keychain 后端和平台路径解析。
3. macOS 窗口工作区、标题栏、菜单快捷键。
4. 九页逐页截图，重点浅色主题、IPv6 长文本、图表和表格。
5. `.app`、`.dmg`、Universal Binary。
6. Developer ID 签名、Hardened Runtime、公证、stapling。
7. macOS CI 和发布校验。

验收：

- macOS 可启动、联网、读写数据库。
- Keychain 能保存/读取/删除现有账号名。
- 九页可用，浅色主题无对比度问题。
- 关闭窗口/退出行为不会留下不可见扫描任务。
- Windows 构建、UI、测速、导出不受影响。

### 8.3 Android（Agent 03）

推荐架构：

```text
Compose UI
  -> ViewModel / StateFlow
  -> Repository
  -> UniFFI bindings
  -> mikasa-core
  -> SQLite / HTTP / TCP / HTTPS / download
```

页面波次：

1. 总览、IP 来源、扫描任务、地区排名。
2. 结果导出、GitHub 上传、历史记录。
3. 设置、关于。

系统能力：

- 长扫描使用前台服务 + 常驻通知；不用 WorkManager 承担长扫描。
- Android 13+ 处理通知权限。
- 导出使用 SAF/FileProvider，不申请 `MANAGE_EXTERNAL_STORAGE`。
- Token 使用 Android Keystore，不落明文。
- 网络状态使用 ConnectivityManager；不使用 Windows `reg`/`ipconfig`。
- 大日志使用节流 + `LazyColumn`；大结果使用分页。
- 手机使用底部导航；平板/横屏使用 NavigationRail 或双栏。

验收：

- 九页可用，深色默认、浅色可选。
- 前台扫描可暂停/继续/取消，进程被杀后标记中断。
- 导出、GitHub 上传、历史记录可用。
- 评分/地区/排序与 Windows 一致。
- 真机/模拟器测试通过；无重复业务逻辑。

### 8.4 Windows（主 Agent 守护）

- Windows 在 M1/M2 期间保持原行为。
- `src-tauri/src/scanner.rs`、`speedtest.rs`、`models.rs` 不因平台适配而改业务逻辑。
- `tauri.conf.json`、NSIS/MSI、窗口尺寸、图标保持现有行为。
- 每次合并共享 Rust 文件后执行完整 Windows 回归。

## 9. 九页兼容矩阵

| 页面 | 关键功能 | 主要风险 | macOS 适配 | Android 适配 | 验收 |
|---|---|---|---|---|---|
| 总览 | 网络检测、七地区、扫描控制、图表、日志 | 工作区尺寸、`100vh`、WebKit 图表 | 工作区尺寸、`dvh`、截图 | 可滚动、Compose 图表、底部导航 | 功能 + 截图 |
| IP 来源 | 官方/CM/FOFA/GitHub/Censys/自定义、一键刷新 | 路径、网络权限、并发刷新 | 路径、网络诊断 | 前台刷新、状态保持 | 单源/全部刷新 |
| 扫描任务 | 阶段、TCP/HTTPS/colo、延迟/下载、暂停/继续/取消 | 事件兼容、窗口关闭、后台限制 | 关闭窗口策略 | 前台服务、通知、恢复 | 事件 payload 一致 |
| 地区排名 | 七地区、colo/IP/延迟/速度/丢包/稳定性、IPv6 | 表格列宽、IPv6 遮挡、排序 | WebKit 表格、滚动 | 卡片/展开、IPv6 换行 | 排序 golden |
| 结果导出 | 七地区 TXT、全部 TXT、CSV、预览、前 5/10/全部 | 路径、文件写入、格式 | Documents/Finder | SAF/分享 | 内容字节级对比 |
| GitHub 上传 | 仓库/分支/目录、预览、校验、追加/覆盖、历史 | Token、私有仓库 raw、网络 | Keychain、Finder | Keystore、分享 | 预览/上传/错误处理 |
| 历史记录 | 扫描、IP、网络档案、复测、对比 | DB 迁移、分页 | 同 DB schema | 独立 DB、分页 | 数据不丢失 |
| 设置 | 网络档案、IPv4/IPv6、代理、策略、并发、预算、来源 | 配置兼容、`ui_scale` | 桌面缩放差异 | 移动端忽略桌面缩放 | 设置往返一致 |
| 关于 | 品牌、版本、功能、许可证、更新 | 图标/版本/许可证 | `.app` 信息 | APK 信息 | 文案与版本一致 |

Shell 组件：

- `TitleBar.vue`：Windows 保持；macOS 原生交通灯；Android 不使用。
- `Sidebar.vue`：Windows/macOS 保持；Android 使用底部导航/rail。
- `StatusStrip.vue`：桌面保持；Android 使用顶部状态区。
- 侧栏底部现有入口：Windows 保持现有行为；移动端是否提供由用户单独决定。

## 10. 数据库、配置与测速流程兼容

### 10.1 数据库

- Windows 路径和 schema 不变。
- 表结构：`meta`、`candidates`、`scans`、`results`、`url_sources`、`cm_records`、`source_stats`、`github_history`。
- 平台改造不得改变列名、JSON 字段、历史记录查询语义。
- 迁移必须向后兼容；迁移前备份；失败可恢复。
- Android 数据库独立，不要求与 Windows 同步。

### 10.2 配置

- Windows `tauri.conf.json` 不因 macOS 改造而改变。
- macOS 使用独立配置；Tauri 合并数组时会整体替换，必须写完整窗口数组。
- Tauri command 名称、参数、返回字段保持兼容。
- 当前 `capabilities/default.json` 使用 `desktop-schema`；macOS 沿用前需验证；Android 不使用 Tauri。

### 10.3 测速流程

冻结阶段顺序：

```text
candidates
  -> TCP 可达性
  -> HTTPS/trace/colo
  -> TCP 延迟多轮
  -> 按地区按延迟筛选下载候选
  -> 下载测速
  -> 评分
  -> 地区配额/排序
  -> 持久化/事件/导出
```

不得改变：

- 并发上限与阶段并发计算。
- 超时、轮数、下载窗口、最小下载量。
- 延迟上限、速度下限、智能补充语义。
- 取消/暂停/继续的阶段边界。
- 结果排序与地区配额。

## 11. 粗略工作量

以下为粗略单人工作量，仅用于排期，不是承诺；不含审核、等待 Apple/Google 账号、真机采购和反复返工。

| 工作包 | 粗略人日 |
|---|---:|
| M0 契约冻结、inventory、golden tests | 3–5 |
| M1 `mikasa-core` move-only 抽取 | 10–18 |
| M2 平台适配层 | 4–7 |
| M3 `mikasa-ffi` / UniFFI | 5–8 |
| macOS 适配 | 8–15 |
| Android Compose 九页与系统能力 | 25–40 |
| 三平台集成与回归 | 8–12 |
| CI、签名、发布 | 4–6 |
| 合计 | 67–111 |

关键路径是 Agent 01 的核心抽取；Android 工作量最大；macOS 的签名/公证受账号和外部流程影响。

## 12. 风险登记

| 风险 | 等级 | 影响 | 缓解 | 主责 |
|---|---|---|---|---|
| 核心抽取导致 Windows 扫描/排序回归 | 高 | 现有用户结果变化 | move-only；golden tests；每步 Windows 回归 | Agent 01 |
| `run_scan` 解耦导致事件丢失/死锁 | 高 | 进度、暂停、取消异常 | `ScanObserver`、单次 finish、线程安全、压力测试 | Agent 01 |
| UniFFI 回调重入/线程问题 | 高 | Android 崩溃或卡死 | 不在回调重入核心；队列/节流；边界 `catch_unwind` | Agent 01/03 |
| `panic = "abort"` 与 FFI 稳定性 | 高 | 无法捕获 panic | G1 验证；不擅自改 Windows release；FFI 最小化 | Agent 01 |
| Android 后台扫描被系统杀死 | 高 | 长任务中断 | 前台服务、通知、持久化、恢复 | Agent 03 |
| macOS Keychain feature 编译失败 | 高 | macOS 无法构建 | G1 最小工程验证；target-specific 依赖 | Agent 02 |
| macOS 窗口/标题栏/WebKit 差异 | 中高 | UI 错位、遮挡 | 平台配置、`dvh`、九页截图、真实 Mac 验证 | Agent 02 |
| macOS 签名/公证失败 | 中高 | 无法正式分发 | Developer ID、Hardened Runtime、notarytool、CI Secrets | Agent 02 |
| 依赖版本冲突（reqwest/rustls/NDK） | 中 | 构建不稳定 | 锁定 lockfile；最小 spike；不盲目升级 | Agent 01 |
| SQLite 锁竞争 | 中 | UI 卡顿/扫描等待 | 保持现有锁模型；避免长事务；有证据再改 | Agent 01 |
| Android 15000 IP 的流量/电量 | 中 | 用户体验差 | 预算提示、前台服务、可配置上限；不改核心默认 | Agent 03 |
| 二进制体积/性能 | 中 | 安装包过大 | 现有 LTO/strip；Android ABI splits；按需裁剪 | 各 Agent |
| 密钥泄露 | 高 | 凭据风险 | Keychain/Keystore；日志脱敏；禁止写入 DB/导出 | 各 Agent |
| 品牌/许可证文件被误改 | 中 | 合规风险 | 保留 LICENSE/NOTICE；发布检查 | 主 Agent |

## 13. 需要用户决策的事项

1. macOS 最低版本是否确定为 11.0；是否正式提供 Universal Binary。
2. macOS 是否首版就做 Developer ID 签名和公证；是否有 Apple Developer 账号。
3. 13 英寸 MacBook 上允许的 macOS 最小窗口尺寸。
4. Android 发行方式：官网 APK、Google Play AAB，或两者都支持。
5. Android `minSdk` 和最低设备范围；建议从 API 26 评估，但需确认。
6. Android 是否首版支持平板/折叠屏双栏。
7. Android 是否必须支持后台长扫描，以及允许的最大候选预算。
8. Android 首版是否完整九页，还是先做“总览 + 来源 + 扫描 + 排名”再补其余页面。
9. Android 是否复用现有动漫品牌视觉，还是做更轻量的移动端品牌表达。
10. 是否保留 Tauri Android 作为实验分支；当前建议不作为主线。
11. 是否有 iOS 规划；若有，应从第一版就考虑 Swift/UniFFI 和 Apple Keychain。
12. 是否批准新增 UniFFI、Gradle/NDK、macOS 签名相关依赖；所有新增依赖需单独列出并锁定版本。

## 14. 正式开发前的门槛

### G0：基线保护门槛

- 用户已确认并授权自动推进。
- 原有开发修改和 Phase 0 文件已分别提交为 `9e04e29`、`b376a83`。
- `phase0-pre-cross-platform` 标签仍指向 `449c25f...`。
- 源码快照保留，并建议额外复制到仓库外。
- 开发工作在新分支 `feat/cross-platform` 上进行，基线分支保持不变。
- Windows Rust 测试、前端构建、NSIS/MSI 构建在跨平台改动前重新验证。
- 九页 Windows 截图基线建立。
- 冻结参数、评分、地区、排序、导出格式清单确认。

### G1：核心抽取前门槛

- 62 个 Tauri command、5 个事件、关键 DTO 的 machine-readable inventory 完成。
- 评分、地区、排序、扫描候选、导出内容的 golden tests 建立。
- `mikasa-core` 空壳/最小模块可编译，Windows 仍走原路径。
- 不改变任何测速参数和评分公式。

### G2：平台接入前门槛

- 核心 API 冻结，Windows 回归通过。
- `mikasa-ffi` 最小闭环可在 Android 加载。
- macOS Keychain/窗口/路径最小验证通过。
- 平台 Agent 的文件所有权和合并顺序确认。

### G3：发布前门槛

- Windows、macOS、Android 九页验收完成。
- 签名、公证、安装包校验完成。
- 三平台回归报告和回滚方案完成。
- 许可证、品牌、版本号、发布说明检查完成。

## 15. 下一步

1. 完成 Windows 基线回归并记录结果。
2. 建立命令、事件、DTO、评分、地区、排序和导出的 machine-readable inventory 与 golden tests。
3. 由 Agent 01 执行 `mikasa-core` move-only 抽取和平台 trait；核心接口冻结后再并行接入 macOS 与 Android。
4. 由 Agent 02 完成 macOS 配置、系统适配、Keychain、路径和 CI；无真实 macOS 环境的构建结果必须标记待验证。
5. 由 Agent 03 完成 Android Compose 工程、UniFFI 绑定、前台服务和设备适配；无 SDK/真机环境的部分必须标记待验证。
6. 每阶段执行测试、修复、文档更新和独立提交，不自动推送或公开发布。

本计划的最高原则：

> **先冻结 Windows 行为，再共享核心；先验证接口，再并行平台；宁可慢一步，也不让三端业务规则分叉。**
