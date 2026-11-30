# Phase 0 构建基线与回滚点

- 日期：2026-11-30
- 项目：`D:\Ai\Cloudfalre\mikasa-optimizer`
- 版本：`1.0.9`
- 阶段：Phase 0（只做构建基线，不修改测速算法、评分规则、现有 UI、Android/macOS 工程）

## 回滚资产

| 项目 | 值 |
|---|---|
| 工作分支 | `phase0-baseline` |
| 基线标签 | `phase0-pre-cross-platform` |
| 基线 HEAD | `449c25f056bdb70c8832854d03ec1ee1e07eb081` |
| 基线提交 | `449c25f Merge remote-tracking branch 'origin/main'` |
| 源码快照 | `artifacts/phase0-baseline-20261130-010521/source-snapshot.tar.gz` |
| 工作区补丁 | `artifacts/phase0-baseline-20261130-010521/working-tree.patch` |
| 暂存区补丁 | `artifacts/phase0-baseline-20261130-010521/index.patch` |
| 未跟踪清单 | `artifacts/phase0-baseline-20261130-010521/untracked-files.txt` |
| Git 状态 | `artifacts/phase0-baseline-20261130-010521/git-status.txt` |

快照包含当前工作区源码，不包含：

- `node_modules`
- `src-tauri/target`
- `artifacts`
- `dist`
- `release-newrepo-106` 至 `release-newrepo-109`
- `private`
- `.env.donation.local`
- `.git`

恢复源码时，把快照解压到空目录，再对照 `working-tree.patch` 检查未提交修改。不要执行 `git reset`、`git clean` 或删除 release 目录。

## 工具链基线

| 工具 | 锁定值 | 当前机器 |
|---|---|---|
| Rust | `1.100.0` | `rustc 1.100.0` |
| Cargo | 随 Rust 1.100.0 | `cargo 1.100.0` |
| Node.js | `24.22.1` | `v24.22.1` |
| npm | `11.19.1` | `11.19.1` |
| Windows target | `x86_64-pc-windows-msvc` | 已安装 |

新增/修改：

- 新增 `rust-toolchain.toml`，锁定 Rust `1.100.0`，包含 `rustfmt`、`clippy`，并声明 Windows MSVC target。
- 新增 `.nvmrc`，锁定 Node `24.22.1`。
- `src-tauri/Cargo.toml` 的 `rust-version` 从 `1.77.2` 修正为 `1.90`。

原因：`Cargo.lock` 锁定的 Tauri 2.12.7、tauri-plugin-dialog 2.8.4、tauri-plugin-opener 2.7.3 元数据要求 Rust 1.90 / edition 2024。原声明 `1.77.2` 无法满足锁定依赖；本机 1.100.0 可构建。

## 当前 Git 状态

- 起始分支：`main`
- 已跟踪修改：30 个文件
- 未跟踪：`NOTICE.md`、`RELEASE_NOTES_1.0.8.md`、`RELEASE_NOTES_1.0.9.md`、`release-newrepo-106` 至 `release-newrepo-109`
- 未配置 Git remote：`git remote -v` 为空
- 未执行 `git reset`、`git clean`、`git stash`，未覆盖用户未提交代码

Phase 0 的改动位于 `phase0-baseline` 工作区，未自动提交，等待审阅。

## 可复现构建命令

```powershell
cd D:\Ai\Cloudfalre\mikasa-optimizer
npm ci
npm run build
cargo test --manifest-path src-tauri/Cargo.toml --locked
npm run tauri build -- --bundles nsis,msi
```

也可以运行：

```powershell
powershell -ExecutionPolicy Bypass -File scripts\verify-windows.ps1
```

构建产物位置：

- NSIS：`src-tauri/target/release/bundle/nsis/`
- MSI：`src-tauri/target/release/bundle/msi/`

MSI 说明：WiX 默认 `en-US` 代码页 1252 无法写入中文产品名，`tauri.conf.json` 已增加
`bundle.windows.wix.language = "zh-CN"`，否则 MSI 链接阶段会报 `LGHT0311`。

## Phase 0 允许与禁止

允许：

- 工具链和构建配置
- 测速算法与默认参数记录
- 单元测试
- Windows 回归清单
- Windows CI
- 可复现构建脚本

禁止且未执行：

- 修改 TCP / HTTPS / 下载测速算法
- 修改评分公式和权重
- 修改排序、地区识别、候选筛选规则
- 修改现有 Vue UI
- 创建 Android 工程
- 修改 macOS 配置
- 抽离或重写大量业务代码
- 自动进入 Phase 1

## 回滚方法

```powershell
git switch main
git checkout phase0-pre-cross-platform
```

如果需要恢复工作区源码：

```powershell
tar -xzf artifacts\phase0-baseline-20261130-010521\source-snapshot.tar.gz -C <空目录>
```

回滚前先确认目标目录，不要把快照解压到现有项目根目录覆盖文件。
