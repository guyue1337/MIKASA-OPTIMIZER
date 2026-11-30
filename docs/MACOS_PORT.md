# macOS Port

## 当前范围

本轮完成 macOS 运行时平台识别、标题栏适配、网络诊断降级、系统凭据错误文案、Tauri macOS 覆盖配置、Hardened Runtime entitlements 和只读 CI 构建任务。

Windows 默认窗口、安装器、图标、版本、许可证、测速参数、评分、地区识别和排序逻辑均未修改。

## 已实现

### 运行时平台识别

新增 `src/platform.ts`，根据 Tauri WebView 的运行时 User-Agent 设置：

- `html[data-platform="macos"]`
- `.platform-macos`
- `.platform-windows`

该识别只在渲染层用于窗口外观，不参与业务逻辑。

### 标题栏

`src/components/TitleBar.vue` 在 macOS 下：

- 隐藏 Windows 风格的最小化、最大化、关闭按钮。
- 使用 macOS 原生交通灯。
- 为交通灯预留左侧空间。
- 保留品牌、版本和说明文字。

Windows 下仍显示原三按钮，布局和行为不变。

### macOS 网络提示

`src-tauri/src/network.rs` 保持 Windows 的 `reg`、`ipconfig` 分支不变，并新增 macOS 只读诊断：

- `scutil --proxy` 检测 HTTP、HTTPS、SOCKS、PAC 系统代理。
- `netstat -rn -f inet` 仅在默认路由经过 `utun`、`ppp` 或 `tun` 设备时报告 TUN/虚拟网卡提示。
- 命令不存在或执行失败时安全降级为“未检测到代理”。

不改变测速网络请求、超时、轮数、并发或结果评分。

### 系统凭据

`src-tauri/src/vault.rs` 的提示从 Windows 专用文案改为“系统凭据存储”，账号名和服务名保持不变。

`src-tauri/Cargo.toml` 已同时启用 `windows-native` 与 `apple-native`：Windows 继续使用 Credential Manager，macOS 使用 Keychain。Windows 锁文件和测试已重新验证。

### Tauri macOS 配置

新增 `src-tauri/tauri.macos.conf.json`：

- `.app` 和 `.dmg` 打包目标。
- macOS 11.0 最低系统版本。
- 原生窗口装饰、Overlay 标题栏、隐藏标题、交通灯位置。
- Hardened Runtime 和 entitlements 引用。
- DMG 窗口布局。

新增 `src-tauri/entitlements.plist`，当前保持最小权限，不启用 App Sandbox。

平台配置中的 `app.windows` 数组会整体替换主配置数组，因此已写完整的 main 窗口配置。

## 平台行为审计

- 应用数据目录：现有 `lib.rs` 使用 Tauri `app_data_dir()`，该 API 本身跨平台；macOS 实际路径和备份/导出目录仍待真实 Mac 验证。
- 菜单：项目没有自定义原生菜单；Tauri 默认 macOS 应用菜单、Command+Q、Command+W、复制粘贴和全屏行为待真实 Mac 验证。
- 文件打开：主目录解析已改为 Windows 使用 `USERPROFILE`、macOS/Linux 使用 `HOME`，Windows 默认路径不变；`open_data_dir` 在 macOS 调用 Finder 的 `open`，在 Linux 调用 `xdg-open`。
- UI 缩放：现有 `set_zoom()` 依赖 macOS 11+ 的 WKWebView API；已把最低系统版本设为 11.0，实际缩放比例和九页布局待真实 Mac 验证。
- 窗口 resize：macOS 配置使用原生装饰和 Overlay 标题栏，但 `lib.rs` 仍会在运行时强制最小 `1280×800`；该行为需要在 Mac 上重新评估。
- 快捷键：没有新增或覆盖业务快捷键，避免影响现有 Windows 行为。

### macOS CI

新增 `.github/workflows/macos-build.yml`：

- `macos-latest`
- 安装前端依赖。
- 前端构建。
- Rust 测试。
- 安装 `aarch64-apple-darwin` 与 `x86_64-apple-darwin`，构建 Universal `.app` 和 `.dmg`。
- 上传只读构建产物。

CI 不自动发布 Release，不包含证书、Apple ID、Token 或个人账号凭据。

## 凭据后端配置

当前依赖为：

```toml
keyring = { version = "3", default-features = false, features = ["windows-native", "apple-native"] }
```

理由：

- `keyring 3.6.3` 的 `apple-native` feature 启用 `security-framework`。
- `keyring 3.6.3` 的 `security-framework` 依赖位于 macOS target 表，不会在 Windows 编译。
- `windows-native` 依赖位于 Windows target 表，macOS 不会链接 Windows Credential Manager。
- 同时声明两个 feature 可让同一份 `vault.rs` 在 Windows 使用 Credential Manager、在 macOS 使用 Keychain。

锁文件已同步，需分别在 Windows 和 macOS 执行：

```text
cargo test --manifest-path src-tauri/Cargo.toml --locked
```

## 本地 Windows 回归

在项目根目录执行：

```powershell
npm run build
cargo test --manifest-path src-tauri/Cargo.toml --locked
```

## macOS 构建步骤

在真实 macOS 或 CI runner 上执行：

```bash
rustup target add aarch64-apple-darwin x86_64-apple-darwin
export MACOSX_DEPLOYMENT_TARGET=11.0
npm ci
npm run build
cargo test --manifest-path src-tauri/Cargo.toml --locked
npm run tauri build -- --target universal-apple-darwin --bundles app,dmg
```

构建机需要 macOS 13.5+（Node 24 官方要求）；应用运行最低版本仍为 macOS 11.0。

产物位置：

```text
src-tauri/target/universal-apple-darwin/release/bundle/macos/*.app
src-tauri/target/universal-apple-darwin/release/bundle/dmg/*.dmg
```

正式分发还需要：

1. Developer ID Application 证书。
2. Hardened Runtime 签名验证。
3. Apple 公证和 stapling。
4. 在 Intel 与 Apple Silicon Mac 上验证 Universal 产物。

## 待真实 macOS 验证

- Overlay 标题栏与交通灯位置是否与 38px 标题栏完全对齐。
- macOS 11、12、13、14、15 的 WebKit 玻璃拟态、遮罩和滚动条表现。
- `set_zoom()` 在 macOS 11+ 的实际缩放行为。
- Command+Q、Command+W、复制、粘贴、全屏和窗口缩放快捷键。
- `.app` 首次启动、Gatekeeper、Keychain 授权和公证结果。

## 仍需主 Agent 处理

- `src-tauri/src/lib.rs`：仍使用 `monitor.size()`，并在运行时强制最小窗口 `1280×800`；13 英寸 MacBook 上需真实设备验证，但不得改变 Windows 的窗口契约。
- macOS `.app` 默认未签名、未公证；正式对外分发必须由用户提供 Apple 开发者证书和账号凭据。
