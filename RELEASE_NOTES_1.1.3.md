# MIKASA OPTIMIZER v1.1.3

Windows 与 Android 同步更新：加入并完善自动更新，优化部分 UI 布局，修复若干测速与扫描问题。

## 本次更新

- 自动更新：Windows 启动时自动检测新版本并在状态栏提示，提供 GitHub Releases 下载入口；Android 支持应用内下载官方 APK 并交给系统安装器，首次更新需允许“安装未知应用”。Android 下载仅允许官方 GitHub Releases 地址，并使用发布清单的 SHA-256 校验安装包。
- 真连接测速：延迟与稳定性参考 v2rayN RealPing 思路，使用固定候选 IP、正确 SNI 的真实 HTTPS GET 并读取完整响应；同一节点复用连接，采用节点级总超时预算，按多轮结果统计平均延迟、抖动与丢包，稳定性按真实 HTTPS 成功率计算。
- 扫描任务页：重排进度百分比位置，补齐 TCP、HTTPS / colo、真连接延迟、实际下载与稳定性复测阶段显示；加大日志区并让时间、级别与正文分列对齐；暂停/继续/取消状态更准确，取消时更快中断在途请求。
- 结果与设置修复：修复速度未达标参考结果被丢弃、未勾选首选地区候选分组不一致、阶段边界取消误记完成、设置保存覆盖已有值以及 Android 扫描状态不同步等问题；Windows 与 Android 统一设置校验范围和错误提示。
- 界面优化：仅保留固定深色主题，精简残留浅色样式，统一深色下拉、弹窗、表格和按钮状态；优化首页参数栏与下方对称栅格布局，保持高 DPI 与 2K / 4K 自适应。
- 修复快速重复启动优选时可能出现的扫描并发竞态，并修正设置页保存状态与提示文案。
- 优化更新检查失败提示、外部链接协议校验与 Windows 版本号解析。
- 版本号更新至 1.1.3（Android versionCode 5）。

## 下载

- `MIKASA_OPTIMIZER_1.1.3_x64_setup.exe`：Windows 安装版，双击安装，无需管理员权限。
- `MIKASA_OPTIMIZER_1.1.3_x64_portable.zip`：Windows 便携版，解压后运行 `三笠优选.exe`。
- `MIKASA_OPTIMIZER_1.1.3_android.apk`：Android 8.0 及以上，支持 arm64 手机与 x86_64 模拟器；安装时允许未知来源应用。
- `SHA256SUMS.txt`：Windows 与 Android 正式资产的 SHA-256 校验清单（Android 自动更新会读取）。

## 系统要求

Windows 10 / 11 x64（需要 WebView2）；Android 8.0–15。

> Windows 安装包未配置代码签名证书，SmartScreen 可能提示“未知发布者”；请从本仓库 GitHub Releases 下载并核对 `SHA256SUMS.txt`。

## 许可证

CC BY-NC-ND 4.0，禁止商用，转载需注明项目名称与来源。
