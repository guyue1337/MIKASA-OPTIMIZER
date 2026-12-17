# MIKASA OPTIMIZER · 三笠优选

Windows 桌面端与 Android 移动端 Cloudflare 多地区 IP 优选工具。

真实 TCP、HTTPS、colo、真连接延迟与下载测速，支持七地区筛选、结果导出、GitHub 订阅上传和历史复测。

> 当前发布：`v1.1.3`
> 授权方式：非商业使用，禁止商用。

## 界面预览

**Windows · 九页总览**

![Windows 九页界面](docs/screenshots/00-overview-nine.png)

## 已实现功能

- 九页界面：总览、IP 来源、扫描任务、地区排名、结果导出、GitHub 上传、历史记录、设置、关于。
- 七地区优选：香港、台湾、日本、新加坡、韩国、法国、美国；全球其他地区达标节点同样识别并展示。
- 真实测速：TCP → HTTPS / colo → 多轮真连接延迟 → 实际下载 → 稳定性复测，全部使用真实测速数据。
- 真连接延迟：参考 v2rayN RealPing 的应用层测速思路，固定候选 IP 与正确 SNI，在同一节点复用持久连接执行多轮真实 HTTPS GET 并读取完整响应；每个节点使用统一总超时预算（首轮 colo 校验样本也计入），统计平均延迟、最小/最大、抖动与丢包，稳定性复测同样以真实 HTTPS 成功率为准。
- 多来源导入：TXT / CSV、粘贴、URL 订阅、FOFA、Cloudflare 官方段、CM、GitHub Raw、Censys 与社区源。
- 每地区测速数量可选前 20 / 30 / 50 / 100 / 全部。
- 结果导出：TXT / CSV、按地区 / 速度 / 延迟筛选、每地区前 5 / 前 10 / 前 30 / 全部，备注字段自由组合。
- GitHub 上传：支持覆盖全部或追加更新，自动生成 raw / jsDelivr 直链。
- 地区排名：真实 colo、城市、延迟、下载速度、丢包率，支持排序与复测。
- 三笠蓝紫深色主题 UI（固定深色，不再提供浅色切换），重做总览参数栏、自绘下拉菜单、统一卡片栅格；扫描任务页补齐 TCP、HTTPS / 真连接延迟、实际下载与稳定性复测阶段显示，独立进度百分比与对齐日志区，高 DPI 字体显示和 2K / 4K 屏幕自动适配。
- 自动检查更新：Windows 启动后静默比对 GitHub Releases，状态栏提示新版本，设置页支持手动检查、关闭自动检测与打开发布页；Android 支持应用内下载官方 APK 并交给系统安装器，使用 `SHA256SUMS.txt` 校验完整性。

## 下载与安装

前往 [Releases](../../releases/latest) 下载：

- `MIKASA_OPTIMIZER_1.1.3_x64_setup.exe`：Windows 安装版，安装到当前用户目录，不需要管理员权限。
- `MIKASA_OPTIMIZER_1.1.3_x64_portable.zip`：Windows 便携版，解压后双击 `三笠优选.exe`。
- `MIKASA_OPTIMIZER_1.1.3_android.apk`：Android 安装包。
- `SHA256SUMS.txt`：Windows 与 Android 三个正式资产的 SHA-256 校验清单。

## 软件更新

- Windows 与 Android 启动时都会检查 GitHub Releases；可在设置页关闭“启动时自动检测更新”。
- Windows 发现新版本后会显示提示并提供 GitHub Releases 下载入口。
- Android 发现新版本后可在应用内下载官方 APK，并交给系统安装器确认安装；首次安装未知来源更新时需要在系统设置中允许。
- 更新检查只读取公开的版本信息，不上传本地配置、测速结果或凭据。

**Windows 系统要求**

- Windows 10 x64 1809 及以上，或 Windows 11 x64
- WebView2 Runtime（安装版会自动引导）
- 首次启动和测速需要网络连接

**Android 系统要求**

- Android 8.0 至 Android 15（API 26–35）
- arm64-v8a 手机；x86_64 模拟器同样可用
- 安装时需要在系统中允许“安装未知应用”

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

**为什么深度测试默认是 1024 个候选？**
候选窗口按历史成绩、地区配额和新节点探索综合选取。首次导入且没有历史成绩的 IP，无法在测速前预知绝对最优；软件不会伪造测速结果。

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
