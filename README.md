# MIKASA OPTIMIZER · 三笠优选

Windows 桌面端、Android 移动端与 iOS（IPA）Cloudflare 多地区 IP 优选工具。

真实 TCP、HTTPS、CF-RAY 严格 colo 校验、真连接延迟与下载测速，支持全球 136 个国家和地区 / 357 个 Cloudflare colo 识别、结果导出、GitHub 订阅上传和降速复测。

> 当前发布：`v1.2.0`
> 授权方式：非商业使用，禁止商用。

## 界面预览

**Windows · 九页总览**

![Windows 九页界面](docs/screenshots/00-overview-nine.png)

## 已实现功能

- 九页界面：总览、IP 来源、扫描任务、地区排名、结果导出、GitHub 上传、历史记录、设置、关于。
- 七地区优选：香港、台湾、日本、新加坡、韩国、法国、美国；其余全球 129 个国家和地区按真实入口 colo 自动识别并独立排列，未知 colo 单独归入「未知地区」，不再被一律折叠成「全球其他地区」。
- 真实测速：TCP → HTTPS / colo → 多轮真连接延迟 → 实际下载 → 稳定性复测，全部使用真实测速数据。
- 真连接延迟：参考 v2rayN RealPing 的应用层测速思路，固定候选 IP 与正确 SNI，在同一节点复用持久连接执行多轮真实 HTTPS GET 并读取完整响应；每个节点使用统一总超时预算，统计平均延迟、最小/最大、抖动与丢包，稳定性复测同样以真实 HTTPS 成功率为准。
- 地区准确性：只有响应头 `CF-RAY` 尾部 colo 与 `/cdn-cgi/trace` 响应体 `colo=` 完全一致时才采信；多轮 RealPing 或稳定性复测中出现 colo 漂移会判定该节点不稳定并排除对应样本，避免把错误页面、代理或路由变化误归类到日本等地区。
- 性能优化：12,000 条候选导入约 0.1 秒（Rust 端线性去重 + SQLite 预编译批量写入）；HTTPS/colo/延迟阶段复用同一条 HTTP/1.1 连接并提高到 24 并发，稳定性阶段 12 并发，轮次、超时、完整响应读取与判定阈值保持不变；日志批量刷新、排名列表分段渲染、Tauri 重 I/O 命令异步执行，扫描与复测互斥，万级来源下界面不再卡死。
- 降速复测：地区排名支持单条或批量复测，执行两次完整下载并取均值，两次一致率需 ≥ 60%；较上次下降 ≥ 30% 标记「降速」并提醒复测，提升 ≥ 20% 标记「提速」，超过 24 小时未复测标记「过期」并提示复测；复测后重新应用每地区正式配额，未达标或两次下载不一致的节点降级为参考结果。
- 多来源导入：TXT / CSV、粘贴、URL 订阅、FOFA、Cloudflare 官方段、CM、GitHub Raw、Censys 与社区源。
- 每地区测速数量可选前 20 / 30 / 50 / 100 / 全部。
- 结果导出：TXT / CSV、按地区 / 速度 / 延迟筛选、每地区前 5 / 前 10 / 前 30 / 全部，备注字段自由组合。
- GitHub 上传：支持覆盖全部或追加更新，自动生成 raw / jsDelivr 直链。
- 地区排名：真实 colo、城市、延迟、下载速度、丢包率，支持排序与复测。
- 三笠蓝紫深色主题 UI（固定深色，不再提供浅色切换），重做总览参数栏、自绘下拉菜单、统一卡片栅格；扫描任务页补齐 TCP、HTTPS / 真连接延迟、实际下载与稳定性复测阶段显示，独立进度百分比与对齐日志区，高 DPI 字体显示和 2K / 4K 屏幕自动适配。
- 自动检查更新：Windows、Android 与 iOS 启动后静默比对 GitHub Releases，状态栏提示新版本，设置页支持手动检查、关闭自动检测与打开发布页；Android 支持应用内下载官方 APK 并交给系统安装器，使用 `SHA256SUMS.txt` 校验完整性；iOS 受系统限制不应用内安装 IPA，提供 Releases 入口。
- iOS 适配：复用 Vue + Tauri 2 界面，提供安全的移动端抽屉导航、刘海/底部安全区适配；结果导出与数据库备份写入系统「文件」App 的「三笠优选」目录；`.github/workflows/ios-build.yml` 在 GitHub-hosted macOS runner 上生成 IPA，配置完整 Apple 签名 Secrets 后可使用 Tauri 原生签名流程。

## 下载与安装

前往 [Releases](../../releases/latest) 下载：

- `MIKASA_OPTIMIZER_1.2.0_x64_setup.exe`：Windows 安装版，安装到当前用户目录，不需要管理员权限。
- `MIKASA_OPTIMIZER_1.2.0_x64_portable.zip`：Windows 便携版，解压后双击 `三笠优选.exe`。
- `MIKASA_OPTIMIZER_1.2.0_android.apk`：Android 安装包。
- `MIKASA_OPTIMIZER_1.2.0_ios-unsigned.ipa`：未签名 iOS IPA，需要自行签名或通过签名服务安装。
- `SHA256SUMS.txt`：全部正式资产的 SHA-256 校验清单。

iOS IPA 通过 GitHub Actions 的 `iOS IPA Build` 工作流构建并下载 artifact。当前仓库未配置 Apple Developer 签名身份，本版本发布与 artifact 为 `MIKASA_OPTIMIZER_<version>_ios-unsigned.ipa`。未签名 IPA 无法直接安装到普通设备，需要自行签名或用 Apple 开发者证书重新分发。工作流已接入 Tauri 2.12 的 `IOS_CERTIFICATE`、`IOS_CERTIFICATE_PASSWORD`、`IOS_MOBILE_PROVISION` 与 `APPLE_DEVELOPMENT_TEAM` 原生签名环境变量，配置完整 Apple Secrets 后可构建签名 IPA（本版本未提供已签名 IPA）。

## 软件更新

- Windows、Android 与 iOS 启动时都会检查 GitHub Releases；可在设置页关闭“启动时自动检测更新”。
- Windows 发现新版本后会显示提示并提供 GitHub Releases 下载入口。
- Android 发现新版本后可在应用内下载官方 APK，并交给系统安装器确认安装；首次安装未知来源更新时需要在系统设置中允许。
- iOS 发现新版本后会提供 GitHub Releases 入口，不尝试在应用内安装 IPA（iOS 系统限制）。
- 更新检查只读取公开的版本信息，不上传本地配置、测速结果或凭据。

**Windows 系统要求**

- Windows 10 x64 1809 及以上，或 Windows 11 x64
- WebView2 Runtime（安装版会自动引导）
- 首次启动和测速需要网络连接

**Android 系统要求**

- Android 8.0 至 Android 15（API 26–35）
- arm64-v8a 手机；x86_64 模拟器同样可用
- 安装时需要在系统中允许“安装未知应用”

**iOS 系统要求**

- iOS / iPadOS 15.0 及以上
- 签名 IPA 需要 Apple 开发者证书与匹配 `com.mikasa.optimizer` 的 Provisioning Profile
- 未签名 IPA 仅用于签名服务或开发测试，不能直接安装到非越狱设备

Windows 数据库位置：

```text
%APPDATA%\com.mikasa.optimizer\mikasa-optimizer.sqlite
```

## 快速开始

1. 启动软件，等待顶部显示省份与运营商；识别失败可点「重新检测」。
2. 进入「IP 来源」，导入本地 TXT、CM IP 库、Cloudflare 官方段、GitHub Raw、FOFA 或社区公开源。
3. 回到「总览」，在顶部参数栏选择每地区保留、测速数量、端口、并发、真连接延迟上限和测速地址。
4. 点击「开始优选」，在「扫描任务」查看 TCP、HTTPS / colo、真连接延迟、实际下载、稳定性复测与对齐的实时日志；支持暂停、继续和更快响应的取消。
5. 扫描结束后进入「地区排名」查看结果，再到「结果导出」筛选并导出。

## 结果导出

- 选择「全部地区」时合并为一个文件；选择单个地区时只导出该地区。
- 速度筛选示例：`5 MB/s 以上`；延迟筛选示例：`500 ms 以内`。
- 每地区可只导出前 5 / 前 10 / 前 30 或全部达标 IP。
- TXT 备注字段可以只保留城市和下载速度，也可以追加延迟、colo、来源。

示例行：

```text
54.250.164.93:443#三笠优选 | 日本东京 | 下载 7.86MB/s
```

关闭全部备注字段时只输出 `IP:端口#三笠优选`，方便客户端直接导入。

## GitHub 订阅直链

在「GitHub 上传」点击「开始上传」后，可以选择：

- 合并全部地区：生成一个 `all.txt`
- 按地区拆分：生成 `HK/all.txt`、`JP/all.txt`、`US/all.txt` 等，并额外生成 `all.txt`
- 最低下载速度、最高延迟、TXT 备注字段
- 覆盖全部内容或追加更新 IP
- TXT 或 CSV

上传完成后可直接复制 raw 直链，例如：

```text
https://raw.githubusercontent.com/xxx/xxx/main/mikasa-results/all.txt
https://raw.githubusercontent.com/xxx/xxx/main/mikasa-results/JP/all.txt
```

把 `xxx/xxx` 替换成你自己的 GitHub 用户名和仓库名。

如果希望脚本匿名读取：

1. 把目标仓库改成 **Public**。
2. 确认文件在 `main` 分支。
3. 直接使用 raw 直链，或使用 jsDelivr 加速：

```text
https://cdn.jsdelivr.net/gh/xxx/xxx@main/mikasa-results/all.txt
```

私有仓库的 raw 链接需要登录或 Token，脚本无法匿名访问。公开仓库不需要 Token，路径也不需要放在根目录。

## 速度说明

- 软件显示十进制 `MB/s`，`1 MB/s = 8 Mbps`。
- v2rayN 等客户端通常显示 `Mbps`，同一个节点会看到约为软件数值的 8 倍。
- 多个 IP 同时下载会争抢本机出口带宽，速度会低于客户端单连接测速。
- 设置页「下载测速并发」改为 `1` 时最接近客户端单连接结果；默认 `4` 更适合批量筛选。

## 常见问题

**某个地区没有结果？**
Cloudflare Anycast 受本地网络、时段和线路影响，软件只展示真实测速结果。

**怎样判断优选出来的 IP 地区准不准？**
- 软件判定的「地区」是当前这台电脑直连该候选 IP 时，Cloudflare 实际把你接进去的**入口机房**：响应头 `CF-RAY` 尾部 colo 与 `/cdn-cgi/trace` 响应体 `colo=` 必须一致，例如 `NRT` / `HND` 为日本东京，`KIX` / `ITM` 为日本大阪。
- `/cdn-cgi/trace` 里的 `loc=` 表示你自己的网络出口所在地，不是候选 IP 的地区，软件不会用 `loc` 做归类。
- 在「地区排名」点「复测」可核对同一 IP 当前 colo、延迟与两次下载速度；若复测期间 colo 发生变化会被标记为不稳定并排除。
- 手动核验：Windows PowerShell 可执行 `curl.exe --resolve speed.cloudflare.com:443:<候选IP> https://speed.cloudflare.com/cdn-cgi/trace`，把响应头 `CF-RAY` 的最后 3 位与响应体 `colo=` 对比；两者一致且属于日本 colo 列表（NRT/HND/KIX/ITM/FUK/OKA/UKB/CTS）时，才说明从你当前网络进入的是日本机房。
- 入口 colo 不等于目标网站的最终出口。更换网络、代理或 Cloudflare 线路后，同一个 IP 可能落到其他机房，建议在实际使用网络下复测。

**为什么深度测试默认是 1024 个候选？**
候选窗口按历史成绩、地区配额和新节点探索综合选取。首次导入且没有历史成绩的 IP，无法在测速前预知绝对最优；软件不会伪造测速结果。

**为什么打赏弹窗显示「收款码未随源码公开」？**
公开仓库不包含收款码解密密钥，直接克隆源码自行构建会显示占位说明，这是刻意的保护措施。正式构建由维护者在构建环境中提供 `MIKASA_DONATE_KEY`（或本地 `.env.donation.local`），Windows、Android 与 iOS 正式安装包会内置加密后的官方收款码并正常显示微信/支付宝二维码；密钥本身不会进入 Git 仓库或日志。

**GitHub 上传 401 / 403？**
检查 Token 是否过期、是否具有目标仓库 Contents 读写权限，以及分支是否受保护。

## 数据与隐私

- 顶部只显示省份和运营商，不显示公网 IP、街道、坐标或城市级位置。
- FOFA、GitHub、Censys 凭据保存在系统凭据存储中。
- 历史记录保存在本地数据库，不上传服务器。
- GitHub 上传只上传你确认的测速结果文件。

## 开发与交接

构建环境、目录结构、扫描流水线、重装系统前的备份清单和恢复步骤见 [项目交接与重装恢复手册](docs/PROJECT_HANDOFF.md)。

## 许可证

本项目采用 **CC BY-NC-ND 4.0** 协议：

- 允许下载、使用和分享，但必须注明项目名称与来源。
- 禁止商业使用。
- 禁止二次开发或修改后发布衍生版本。
- 禁止删除品牌、署名和许可证声明。

完整条款见 [LICENSE](LICENSE)，品牌与署名说明见 [NOTICE.md](NOTICE.md)。

## 鸣谢

感谢使用 MIKASA OPTIMIZER。
