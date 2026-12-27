# MIKASA OPTIMIZER v1.2.0

本次更新重点：万级候选优选提速、Cloudflare 地区识别更准确、下载速度复测、iOS / iPadOS（IPA）三端补齐，以及自动更新与打赏功能的发布完善。

## 性能优化（不降低测速质量）

- 万级候选导入改为线性去重与 SQLite 预编译批量写入：12,000 条候选导入实测约 0.1 秒，不再逐条查询。
- HTTPS / colo 校验与多轮 RealPing 复用同一节点 pinned HTTP/1.1 连接，减少重复 TLS 握手；HTTPS 阶段并发上限提升到 24，稳定性阶段提升到 12，轮次、总超时预算、完整响应读取、延迟/速度阈值保持不变。
- 桌面端重 I/O 命令改为线程池异步执行；扫描日志批量刷新、排名页与 Android 排名列表分段渲染，新增扫描/复测互斥保护，万级候选和大量结果下界面不再卡死或互相抢带宽。
- 全球地区候选按真实 colo 国家公平轮转，避免单一国家占满探索名额。

## 地区识别更准确

- 内置完整 Cloudflare colo 目录：357 个 colo、136 个国家和地区；7 个首选地区之外，其余 129 个全球国家和地区自动识别并独立排列，无法识别的 colo 单独保留为「未知地区」。
- 严格同时校验 HTTPS 响应头 `CF-RAY` 尾部 colo 与 `/cdn-cgi/trace` 响应体 `colo=`：两者缺失或不一致时不采信、不归类。
- 多轮 RealPing 与稳定性复测均校验入口 colo 是否一致；线路漂移的节点会判定不稳定并排除，避免把非日本节点误判为日本。
- 地区含义为「本机直连该候选 IP 时实际进入的 Cloudflare 入口机房」（例如 NRT/HND = 日本东京），trace 的 `loc=` 仅表示本机网络出口，不参与地区归类。

## 延迟稳定性与下载速度复测

- 「地区排名」支持单条复测与批量复测（每次最多 12 条，单线程顺序执行）。
- 每次复测执行完整流程：同连接 HTTPS trace + 多轮 RealPing、真实请求稳定性复测、两次完整时间窗的真实下载。
- 两次下载取均值，要求两次均达标且一致率 ≥ 60%；较上次速度下降 ≥ 30% 会醒目标记「降速」并纳入复测提醒，提升 ≥ 20% 标记「提速」；复测未达标或两次下载不一致的节点降级为参考结果，不进入正式导出。
- 超过 24 小时未复测的结果标记「过期」并可通过「复测降速/过期」一键批量处理；复测后重新应用每地区配额。

## 三端与功能完善

- 新增 iOS / iPadOS 适配与 `.github/workflows/ios-build.yml`：GitHub Actions `macos-15`（arm64）runner 已构建并产出 `MIKASA_OPTIMIZER_1.2.0_ios-unsigned.ipa`。本版本未配置 Apple Developer 签名身份，因此发布的是未签名 IPA；它不能直接安装到普通非越狱设备，需自行签名或用 Apple 开发者证书重签后安装。工作流已接入 Tauri 2.12 原生 Apple Secrets 签名变量，配置完整证书与描述文件后也可产出签名 IPA。
- Windows、Android、iOS 均支持启动时自动检查 GitHub Releases；Android 可在应用内下载官方 APK 并交给系统安装器，使用 `SHA256SUMS.txt` 校验完整性；iOS 受系统限制提供 Releases 入口。
- 修复/完善：扫描取消可立即中断在途请求、四阶段进度与百分比显示、日志列对齐、设置校验统一、失败/暂停/取消终态保护、复测后配额重排、Android 设置加载失败保护、Android FOFA/Censys 凭据键名统一与设置页同步、扫描期间减少 Android 重复结果查询、来源页并发刷新保护与真实状态展示。
- 正式 Release 安装包（Windows / Android / iOS）内置加密的官方打赏收款码，微信 / 支付宝打赏弹窗可正常显示；公开仓库源码因不包含解密密钥，自行构建时显示占位说明，这是预期的密钥隔离行为。

## 下载资产

- `MIKASA_OPTIMIZER_1.2.0_x64_setup.exe` — Windows 安装版（x64）
- `MIKASA_OPTIMIZER_1.2.0_x64_portable.zip` — Windows 便携版（x64）
- `MIKASA_OPTIMIZER_1.2.0_android.apk` — Android 安装包（arm64-v8a / x86_64）
- `MIKASA_OPTIMIZER_1.2.0_ios-unsigned.ipa` — iOS 未签名 IPA（需自行签名后安装）
- `SHA256SUMS.txt` — 全部正式资产 SHA-256 校验清单

## 注意事项

- Windows 安装包未做商业代码签名，SmartScreen 可能提示「未知发布者」，请核对 SHA-256 后安装。
- Android 首次通过应用内更新安装 APK 时，需要允许「安装未知应用」。
- 地区 colo 表示当前网络进入 Cloudflare 的入口机房，不等于目标网站的最终出口；更换网络或代理后建议在实际使用网络下重新复测。
