# MIKASA OPTIMIZER v1.1.3

Windows、Android 与 iOS 三端同步更新：加入并完善自动更新，优化部分 UI 布局，修复若干测速与扫描问题。

## 本次更新

- 自动更新：Windows 启动时自动检测新版本并在状态栏提示，提供 GitHub Releases 下载入口；Android 支持应用内下载官方 APK 并交给系统安装器，首次更新需允许“安装未知应用”。Android 下载仅允许官方 GitHub Releases 地址，并使用发布清单的 SHA-256 校验安装包。
- iOS（IPA）：复用 Tauri 2 + Vue 界面并适配刘海/底部安全区、移动端抽屉导航、系统「文件」App 导出与数据库备份；GitHub Actions 的 `iOS IPA Build` 工作流可在 macOS runner 构建未签名 IPA，配置完整 Apple 签名 Secrets 后可生成签名 IPA。
- 真连接测速：延迟与稳定性参考 v2rayN RealPing 思路，使用固定候选 IP、正确 SNI 的真实 HTTPS GET 并读取完整响应；同一节点复用连接，采用节点级总超时预算，按多轮结果统计平均延迟、抖动与丢包，稳定性按真实 HTTPS 成功率计算。
- 扫描任务页：重排进度百分比位置，补齐 TCP、HTTPS / 真连接延迟、实际下载与稳定性复测阶段显示；加大日志区并让时间、级别与正文分列对齐；暂停/继续/取消状态更准确，取消时更快中断在途请求。
- 结果与设置修复：修复速度未达标参考结果被丢弃、未勾选首选地区候选分组不一致、阶段边界取消误记完成、设置保存覆盖已有值以及 Android 扫描状态不同步等问题；Windows 与 Android 统一设置校验范围和错误提示。
- 界面优化：仅保留固定深色主题，精简残留浅色样式，统一深色下拉、弹窗、表格和按钮状态；优化首页参数栏与下方对称栅格布局，保持高 DPI 与 2K / 4K 自适应。
- 打赏二维码：正式构建由 `MIKASA_DONATE_KEY` 注入官方微信/支付宝收款码；公开源码构建继续显示占位说明，不泄露收款码密钥。
- 修复快速重复启动优选时可能出现的扫描并发竞态，并修正设置页保存状态与提示文案。
- 优化更新检查失败提示、外部链接协议校验与 Windows 版本号解析。
- 版本号更新至 1.1.3（Android versionCode 5）。

## 下载

- `MIKASA_OPTIMIZER_1.1.3_x64_setup.exe`：Windows 安装版，双击安装，无需管理员权限。
- `MIKASA_OPTIMIZER_1.1.3_x64_portable.zip`：Windows 便携版，解压后运行 `三笠优选.exe`。
- `MIKASA_OPTIMIZER_1.1.3_android.apk`：Android 8.0 及以上，支持 arm64 手机与 x86_64 模拟器；安装时允许未知来源应用。
- `SHA256SUMS.txt`：Windows 与 Android 正式资产的 SHA-256 校验清单（Android 自动更新会读取）。

iOS IPA 通过 GitHub Actions 的 `iOS IPA Build` 工作流生成并作为 artifact 下载：未配置 Apple 签名 Secrets 时为 `MIKASA_OPTIMIZER_1.1.3_ios-unsigned.ipa`，配置证书、描述文件与 Team ID 后可生成 `MIKASA_OPTIMIZER_1.1.3_ios.ipa`。未签名 IPA 不能直接安装到非越狱设备，需要自签或使用 Apple 开发者签名重新分发。

## 系统要求

Windows 10 / 11 x64（需要 WebView2）；Android 8.0–15；iOS / iPadOS 15.0 及以上。

> Windows 安装包未配置代码签名证书，SmartScreen 可能提示“未知发布者”；请从本仓库 GitHub Releases 下载并核对 `SHA256SUMS.txt`。
> iOS IPA 需要 Apple 开发者证书与匹配 `com.mikasa.optimizer` 的 Provisioning Profile；未签名 IPA 仅用于签名服务或开发测试。

## 许可证

CC BY-NC-ND 4.0，禁止商用，转载需注明项目名称与来源。
