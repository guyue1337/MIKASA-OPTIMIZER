# Phase 0 完成报告

- 日期：2026-11-30
- 项目：`D:\Ai\Cloudfalre\mikasa-optimizer`
- 版本：`1.0.9`
- 分支：`phase0-baseline`
- 基线标签：`phase0-pre-cross-platform`
- 基线 HEAD：`449c25f056bdb70c8832854d03ec1ee1e07eb081`

## 完成内容

| Phase 0 任务 | 状态 | 结果 |
|---|---|---|
| 检查 Git 状态 | 完成 | 起始为 `main`，30 个已修改文件，4 个历史 release 目录 |
| 保护现有修改 | 完成 | 未执行 reset/clean/stash；源码快照和补丁已保存 |
| 建立独立分支/回滚点 | 完成 | 新分支 `phase0-baseline`，标签 `phase0-pre-cross-platform` |
| 检查 Rust MSRV 和依赖 | 完成 | 声明 1.77.2 不满足锁定 Tauri 依赖，已修正为 1.90 |
| 固定 Node/Rust/构建工具链 | 完成 | Rust 1.100.0、Node 24.22.1、npm 11.19.1 |
| 建立 Windows 可复现构建 | 完成 | 本地脚本 + GitHub Actions workflow |
| 记录现有测速算法和默认参数 | 完成 | `docs/PHASE0_SPEEDTEST_BASELINE.md` |
| 建立测速基准档案 | 完成 | 参数、公式、地区规则、已知问题均已记录 |
| 补充核心单元测试 | 完成 | 新增 2 个测试；总计 25 个测试全部通过 |
| 建立 Windows 九页回归清单 | 完成 | `docs/PHASE0_WINDOWS_REGRESSION.md` |
| 建立 Windows CI | 完成 | `.github/workflows/windows-build.yml` |
| 验证 NSIS/MSI 构建 | 完成 | 两个安装包均成功生成 |

## 修改文件

新增：

- `.nvmrc`
- `rust-toolchain.toml`
- `.github/workflows/windows-build.yml`
- `scripts/verify-windows.ps1`
- `docs/PHASE0_BASELINE.md`
- `docs/PHASE0_SPEEDTEST_BASELINE.md`
- `docs/PHASE0_WINDOWS_REGRESSION.md`
- `docs/PHASE0_REPORT.md`

修改：

- `src-tauri/Cargo.toml`：`rust-version` 从 `1.77.2` 改为 `1.90`
- `src-tauri/tauri.conf.json`：增加 `bundle.windows.wix.language = "zh-CN"`
- `src-tauri/src/speedtest.rs`：只追加单元测试，未修改测速逻辑

未修改：

- 现有 Vue UI
- 测速算法、评分公式、排序规则
- `scanner.rs`、`models.rs`、`sources.rs`、`db.rs`、`export.rs`、`github.rs`
- Android/macOS 工程
- 现有依赖版本

## 新增依赖

无新增 Rust crate、npm 包或运行时依赖。

`rust-toolchain.toml` 只增加工具链组件：

- `rustfmt`
- `clippy`
- `x86_64-pc-windows-msvc` target

## 构建结果

### 前端

```text
npm ci
added 87 packages, audited 88 packages
found 0 vulnerabilities
```

`npm ci` 通过，但 npm 提示 `esbuild@0.28.2` 的 postinstall 脚本未在 allowScripts 白名单中；随后 `npm run build` 仍然成功。

```text
npm run build
vite v8.3.8
5434 modules transformed
built in 1.40s
```

构建成功，只有 chunk 大小警告：

- `dist/assets/index-CC-BIMU1.js`：1,677.26 kB
- `dist/assets/index-B8tF1_dD.css`：569.42 kB

这不是 Phase 0 的阻断项，后续可做代码分割。

### Rust 测试

```text
cargo test --manifest-path src-tauri/Cargo.toml --locked
running 25 tests
test result: ok. 25 passed; 0 failed
```

新增测试：

- `speedtest::tests::tcp_latency_probe_measures_local_listener`
- `speedtest::tests::parse_ip_accepts_valid_and_rejects_invalid_values`

### NSIS / MSI

第一次完整构建结果：

- NSIS 成功
- MSI 失败：`LGHT0311`，WiX 默认代码页 1252 无法写入中文产品名

修复方式：

- 在 `src-tauri/tauri.conf.json` 增加 `bundle.windows.wix.language = "zh-CN"`
- 重新构建后 MSI 成功

最终完整构建：

```text
npm run tauri build -- --bundles nsis,msi
Finished 2 bundles
```

| 产物 | 大小 | SHA256 |
|---|---:|---|
| `src-tauri/target/release/bundle/nsis/三笠优选_1.0.9_x64-setup.exe` | 5,487,177 字节（5.23 MiB） | `F64F4EB2091ACF9148785EA288B6BB49D67CADEB389CDF568E768A1894D0ABBA` |
| `src-tauri/target/release/bundle/msi/三笠优选_1.0.9_x64_zh-CN.msi` | 7,462,912 字节（7.12 MiB） | `D26BB2335009F8ACC5F8C4A834117F706B88141727D56FA86DADA8E092227396` |

### 可复现构建脚本

```text
powershell -ExecutionPolicy Bypass -File scripts\verify-windows.ps1 -SkipInstall -SkipBundle
```

脚本通过，日志：

`artifacts/phase0-build-20261130-012333/build.log`

摘要：

```text
Node: v24.22.1
npm: 11.19.1
rustc: rustc 1.100.0
cargo: cargo 1.100.0
NSIS: 4（含历史版本，最新 1.0.9 已确认）
MSI: 1（1.0.9 zh-CN）
```

## Windows 回归结果

- 九页回归清单已建立，覆盖总览、IP 来源、扫描任务、地区排名、结果导出、GitHub 上传、历史记录、设置、关于软件。
- 清单同时覆盖深色/浅色主题、窗口缩放、DPI、任务栏图标和打赏入口。
- 本次 Phase 0 **未执行逐页人工 UI 验收**，因为 Phase 0 只建立基线，且禁止修改现有 UI。
- 未把“编译成功”当成“九页功能通过”；清单中的未执行项保持未测状态。

## 回滚点

| 项目 | 路径/值 |
|---|---|
| 分支 | `phase0-baseline` |
| 标签 | `phase0-pre-cross-platform` |
| 源码快照 | `artifacts/phase0-baseline-20261130-010521/source-snapshot.tar.gz` |
| 工作区补丁 | `artifacts/phase0-baseline-20261130-010521/working-tree.patch` |
| Git 状态 | `artifacts/phase0-baseline-20261130-010521/git-status.txt` |

## 遗留问题

| 优先级 | 问题 | 状态 |
|---|---|---|
| P0 | 下载流中断仍可能被判定成功 | 未修复，Phase 0 禁止修改算法 |
| P0 | 暂停/取消不能及时中止已派发请求 | 未修复 |
| P0 | `start_scan` 互斥检查存在竞态 | 未修复 |
| P1 | 取消时 `tested` 统计不准确 | 未修复 |
| P1 | CM JSON 未过滤私网 IP | 未修复 |
| P1 | CM `auto` 格式和缓存回读问题 | 未修复 |
| P1 | `proxy` 设置未生效 | 未修复 |
| P1 | `custom_colo_map` 等设置未接线 | 未修复 |
| P1 | 来源响应体先整包读取再限制大小 | 未修复 |
| P1 | GitHub 上传缺少重试/取消，旧地区文件可能残留 | 未修复 |
| P1 | 复测和正式扫描参数可能不一致 | 未修复 |
| 构建 | 仓库未配置 Git remote | CI 文件已添加，但当前无法推送触发 |
| 构建 | MSI 已改为 zh-CN | 需要在真实 Windows 10/11 上验证安装/升级界面 |
| 构建 | 安装包未签名 | SmartScreen 可能提示未知发布者 |
| 构建 | `esbuild` postinstall 警告 | 当前不影响构建，CI 首跑时继续观察 |
| 构建 | Vite chunk 较大 | 非阻断，后续优化 |

## 下一阶段建议

1. 审阅本报告和 `phase0-baseline` 工作区改动。
2. 确认后提交 Phase 0 基线，保留 `phase0-pre-cross-platform` 标签。
3. 确认进入 Phase 1 后，再开始 `mikasa-core` 解耦；Phase 1 仍然不得修改测速算法。
4. 配置 Git remote 后运行 Windows CI，验证 GitHub Actions 能产出同样的 NSIS/MSI。

本阶段到此停止，未进入 Phase 1，未创建 Android 工程，未修改 macOS 配置。
