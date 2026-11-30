# Phase 0 测速基准档案

- 版本：`1.0.9`
- 日期：2026-11-30
- 用途：记录当前 Windows 版本的测速算法、默认参数、评分和地区规则，作为三平台共用基准
- 约束：本文件只记录现状；Phase 0 不修改任何测速算法或参数

## 基线声明

当前 Windows 版本的测速实现是三平台标准基线。后续迁移到 macOS/Android 时，只允许调整代码结构和平台适配层，不允许擅自改变测量方法、默认参数、计算公式、评分权重和排序规则。

如果发现算法问题，必须先报告：

1. 原始行为
2. 问题原因
3. 影响范围
4. 修复方案
5. 是否可能影响测速结果

未经确认，不得修改。

## 固定端点

| 项目 | 值 |
|---|---|
| 测试主机 | `speed.cloudflare.com` |
| trace 地址 | `https://speed.cloudflare.com/cdn-cgi/trace` |
| 默认下载地址 | `https://speed.cloudflare.com/__down?bytes=104857600` |
| 备用下载地址 | `https://speed.cloudflare.com/__down?bytes=52428800` |

## TCP 延迟

实现位置：`src-tauri/src/speedtest.rs`

| 项目 | 当前行为 |
|---|---|
| 探测方式 | `TcpStream::connect` 真实 TCP 握手 |
| 单次超时 | `tcp_timeout_ms`，默认 `2500ms` |
| 多轮次数 | `latency_rounds`，默认 `4`，代码限制 `1..=10` |
| 成功判定 | `success * 2 >= attempts`，即至少 50% 成功 |
| 延迟值 | 多次握手的平均值 `avg_ms` |
| 最小值/最大值 | `min_ms` / `max_ms` |
| 抖动 | 样本标准差 |
| 丢包率 | `(attempts - success) / attempts * 100` |
| 语义 | 只统计 TCP connect RTT，不含 TLS、HTTP 请求和响应体，接近 v2rayN / tcping 的延迟口径 |

## HTTPS / colo

| 项目 | 当前行为 |
|---|---|
| 客户端 | `reqwest` + `rustls` |
| 连接固定 | `.resolve(host, SocketAddr::new(ip, port))`，把域名固定到目标 IP |
| TLS SNI | 仍使用 `speed.cloudflare.com`，证书校验不绕过 |
| HTTP 版本 | 强制 HTTP/1.1 |
| 连接超时 | `4s` |
| 总超时 | `https_timeout_ms`，默认 `8000ms` |
| trace 解析 | 读取 `colo`、`loc`、`ip` |
| 注意 | `ip=` 是 Cloudflare 看到的客户端地址，不是目标服务器地址 |

## 下载测速

| 项目 | 当前行为 |
|---|---|
| 协议 | 仅允许 `https://` |
| 连接固定 | 与 HTTPS 相同，绑定目标 IP，保留域名 SNI |
| 客户端总超时 | `duration_secs + 25` 秒 |
| 请求头发送超时 | `15s` |
| 下载窗口 | `download_seconds`，默认 `10s`，代码下限 `1s` |
| 单次上限 | 最多读取 `2 GiB` |
| 有效数据 | `min_download_bytes`，默认 `3 MiB`，代码下限 `64 KiB` |
| MB/s | `received_bytes / 1_000_000 / elapsed_seconds` |
| Mbps | `MB/s * 8` |
| 失败 | 有效数据不足、HTTP 非 2xx、请求失败、0 字节 |

已知问题（Phase 0 只记录，不修复）：达到 `min_bytes` 后如果流中断并记录了 `last_error`，当前仍返回 `ok: true`。位置：`src-tauri/src/speedtest.rs:360-369`。

## 扫描流程

```text
TCP 连通性
  → HTTPS / colo 识别 + TCP 多轮延迟
  → 按地区选下载候选
  → 真实下载测速
  → 可选稳定性复测
  → 评分
  → 排序并持久化
```

## 默认参数

来源：`src-tauri/src/models.rs` 的 `AppSettings::default()`。

| 参数 | 默认值 |
|---|---:|
| 端口 | `443` |
| 并发 | `64` |
| 每地区最终保留 | `20` |
| 每地区下载候选 | `30` |
| 延迟上限 | `1500ms` |
| 速度基准 | `1.0 MB/s` |
| 下载时长 | `10s` |
| 最低下载数据 | `3 MiB` |
| TCP 超时 | `2500ms` |
| HTTPS 超时 | `8000ms` |
| 延迟轮数 | `4` |
| 稳定性复测轮数 | `0`（默认关闭） |
| 下载线程 | `4` |
| 最大候选数 | `1024` |
| 智能补充 | `true`（当前 UI/模型存在，扫描器尚未消费） |
| 测速源 | `cloudflare` |
| 备用测速源 | `cloudflare` |

## 并发上限

| 阶段 | 计算方式 | 实际上限 |
|---|---|---:|
| TCP 连通性 | `concurrency.clamp(1, 256)` | 256 |
| HTTPS / colo | `concurrency.clamp(4, 32)` | 32 |
| TCP 延迟 | `(concurrency / 8).clamp(4, 10)` | 10 |
| 下载 | `download_threads.clamp(1, 32)` | 32 |
| 稳定性复测 | `(concurrency / 10).clamp(2, 6)` | 6 |

## 下载候选规则

- 只对已通过延迟阶段的候选执行下载测速。
- 按组聚合：七个首选地区各自一组，全球其他为 `global`，未知为 `unknown`。
- 每组按 TCP 平均延迟升序排序。
- 每组取前 `download_top_per_region` 个，默认 `30`；`0` 表示全部。
- `global` 是所有非七地区国家共用一个 30 名额池，不是每个国家 30 个。

## 评分公式

实现位置：`src-tauri/src/scanner.rs:148-154`

```text
speed_norm   = min(speed / max(speed_limit, 0.1), 3.0) / 3.0 * 100
latency_norm = clamp(100 - avg_latency_ms / 4, 0, 100)
loss_norm    = clamp(100 - loss_pct, 0, 100)

score = speed_norm * 0.60
      + latency_norm * 0.30
      + loss_norm * 0.10
```

- 速度权重：60%
- 延迟权重：30%
- 丢包权重：10%
- 速度超过基准 3 倍后封顶。
- `stability` 会计算并写入结果，但当前不进入评分。
- 最终排序按 `score` 降序。

## 地区规则

- 地区识别依赖 Cloudflare `colo`，不使用 GeoIP。
- 七个首选地区：香港、台湾、日本、新加坡、韩国、法国、美国。
- 其他 colo 映射到 31 个国家。
- 无法识别但非空的 colo 归入 `unknown`。
- `all` 的真实语义是七个首选地区，不是全球 31 国。

## 已知问题清单

以下问题来自架构审计，Phase 0 不修复，留给后续阶段逐项确认：

| 优先级 | 问题 |
|---|---|
| P0 | 下载流中断仍可能返回 `ok: true` |
| P0 | 暂停/取消不能及时中止已派发请求 |
| P0 | `start_scan` 互斥检查存在竞态 |
| P1 | 取消时 `tested` 统计不准确 |
| P1 | CM JSON 未过滤私网 IP |
| P1 | CM `auto` 格式处理问题 |
| P1 | CM 缓存没有真正回读 |
| P1 | `proxy` 设置未生效 |
| P1 | `custom_colo_map` 等设置未接线 |
| P1 | 来源响应体先整包读取再限制大小 |
| P1 | GitHub 上传缺少重试和取消 |
| P1 | GitHub 旧地区文件可能残留 |
| P1 | 复测和正式扫描参数可能不一致 |

## 基准记录要求

- 只使用真实 IP、真实网络和真实测速结果，不写入模拟数据。
- 记录测试时间、地区、运营商、网络类型、软件版本。
- 不同操作系统、不同网络环境允许数值不同，但测量方法、参数、公式和评分规则必须一致。
