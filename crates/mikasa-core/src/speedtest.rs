use futures_util::StreamExt;
use rustls::{ClientConfig, RootCertStore};
use serde::{Deserialize, Serialize};
use std::net::{IpAddr, SocketAddr};
use std::str::FromStr;
use std::sync::{Arc, LazyLock};
use std::time::{Duration, Instant};
use tokio::net::TcpStream;

pub const TEST_HOST: &str = "speed.cloudflare.com";
pub const TRACE_URL: &str = "https://speed.cloudflare.com/cdn-cgi/trace";
pub const DEFAULT_DOWNLOAD_URL: &str = "https://speed.cloudflare.com/__down?bytes=99999999";
const CLOUDFLARE_SPEED_BYTE_LIMIT: u64 = 99_999_999;
const REAL_PING_INTERVAL: Duration = Duration::from_millis(100);
pub const MIN_PROBE_TIMEOUT_MS: u64 = 100;
pub const MAX_PROBE_TIMEOUT_MS: u64 = 60_000;

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct TcpProbe {
    pub ok: bool,
    pub connect_ms: f64,
    pub error: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct TraceProbe {
    pub ok: bool,
    pub status: u16,
    pub colo: String,
    pub loc: String,
    pub server_ip: String,
    pub elapsed_ms: f64,
    pub error: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct HttpsRealPingProbe {
    pub trace: TraceProbe,
    pub latency: LatencyProbe,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct LatencyProbe {
    pub ok: bool,
    pub avg_ms: f64,
    pub min_ms: f64,
    pub max_ms: f64,
    pub jitter_ms: f64,
    pub loss_pct: f64,
    pub success: usize,
    pub attempts: usize,
    pub samples: Vec<f64>,
    pub last_error: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct DownloadProbe {
    pub ok: bool,
    pub bytes: u64,
    pub seconds: f64,
    pub mb_s: f64,
    pub mbps: f64,
    pub status: u16,
    pub connected_ip: String,
    pub error: String,
}

/// 所有候选节点共享同一份 WebPKI 根证书与 TLS 配置；每个请求仍使用独立的
/// pinned Client 和连接，不共享会话或代理，避免逐候选重复构建根证书库。
fn shared_tls_config() -> &'static ClientConfig {
    static TLS_CONFIG: LazyLock<ClientConfig> = LazyLock::new(|| {
        let mut roots = RootCertStore::empty();
        roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
        let provider = rustls::crypto::CryptoProvider::get_default()
            .cloned()
            .unwrap_or_else(|| Arc::new(rustls::crypto::ring::default_provider()));
        let mut config = ClientConfig::builder_with_provider(provider)
            .with_safe_default_protocol_versions()
            .expect("rustls default protocol versions are valid")
            .with_root_certificates(roots)
            .with_no_client_auth();
        config.alpn_protocols = vec![b"http/1.1".to_vec()];
        config
    });
    &TLS_CONFIG
}

fn pinned_client(
    ip: IpAddr,
    port: u16,
    host: &str,
    request_timeout: Duration,
    connect_timeout: Duration,
) -> Result<reqwest::Client, String> {
    reqwest::Client::builder()
        .use_preconfigured_tls(shared_tls_config().clone())
        .no_proxy()
        .http1_only()
        .user_agent("MikasaOptimizer/1.0")
        .connect_timeout(connect_timeout)
        .timeout(request_timeout)
        .resolve(host, SocketAddr::new(ip, port))
        .build()
        .map_err(|error| format!("创建测速客户端失败: {error}"))
}

fn clamp_timeout_ms(timeout_ms: u64) -> u64 {
    timeout_ms.clamp(MIN_PROBE_TIMEOUT_MS, MAX_PROBE_TIMEOUT_MS)
}

fn endpoint_with_port(url: &str, port: u16) -> Result<reqwest::Url, String> {
    let mut parsed = reqwest::Url::parse(url).map_err(|error| format!("测速地址无效: {error}"))?;
    if parsed.scheme() != "https" {
        return Err("测速地址必须使用 HTTPS".to_string());
    }
    if port != 443 {
        parsed
            .set_port(Some(port))
            .map_err(|_| "设置测速端口失败".to_string())?;
    }
    Ok(parsed)
}

pub async fn tcp_probe(ip: IpAddr, port: u16, timeout_ms: u64) -> TcpProbe {
    let started = Instant::now();
    match tokio::time::timeout(
        Duration::from_millis(clamp_timeout_ms(timeout_ms)),
        TcpStream::connect(SocketAddr::new(ip, port)),
    )
    .await
    {
        Ok(Ok(stream)) => {
            drop(stream);
            TcpProbe {
                ok: true,
                connect_ms: started.elapsed().as_secs_f64() * 1000.0,
                error: String::new(),
            }
        }
        Ok(Err(error)) => TcpProbe {
            ok: false,
            connect_ms: 0.0,
            error: format!("TCP 连接失败: {error}"),
        },
        Err(_) => TcpProbe {
            ok: false,
            connect_ms: 0.0,
            error: "TCP 连接超时".to_string(),
        },
    }
}

pub async fn tcp_latency_probe(ip: IpAddr, port: u16, rounds: u8, timeout_ms: u64) -> LatencyProbe {
    let attempts = rounds.clamp(1, 10) as usize;
    let mut values = Vec::with_capacity(attempts);
    let mut errors = Vec::new();
    for _ in 0..attempts {
        let started = Instant::now();
        match tokio::time::timeout(
            Duration::from_millis(clamp_timeout_ms(timeout_ms)),
            TcpStream::connect(SocketAddr::new(ip, port)),
        )
        .await
        {
            Ok(Ok(stream)) => {
                drop(stream);
                values.push(started.elapsed().as_secs_f64() * 1000.0);
            }
            Ok(Err(error)) => errors.push(format!("TCP 连接失败: {error}")),
            Err(_) => errors.push("TCP 连接超时".to_string()),
        }
    }
    summarize_latency(attempts, values, errors, "TCP 延迟测试全部失败")
}

fn summarize_latency(
    attempts: usize,
    values: Vec<f64>,
    errors: Vec<String>,
    fallback_error: &str,
) -> LatencyProbe {
    if values.is_empty() {
        return LatencyProbe {
            ok: false,
            attempts,
            loss_pct: 100.0,
            last_error: errors
                .last()
                .cloned()
                .unwrap_or_else(|| fallback_error.to_string()),
            ..Default::default()
        };
    }
    let success = values.len();
    let average = values.iter().sum::<f64>() / success as f64;
    let minimum = values.iter().cloned().fold(f64::MAX, f64::min);
    let maximum = values.iter().cloned().fold(f64::MIN, f64::max);
    let variance = values
        .iter()
        .map(|value| (value - average).powi(2))
        .sum::<f64>()
        / success as f64;
    LatencyProbe {
        ok: success * 2 >= attempts,
        avg_ms: average,
        min_ms: minimum,
        max_ms: maximum,
        jitter_ms: variance.sqrt(),
        loss_pct: (attempts - success) as f64 / attempts as f64 * 100.0,
        success,
        attempts,
        samples: values,
        last_error: errors.last().cloned().unwrap_or_default(),
    }
}

pub async fn trace_probe(ip: IpAddr, port: u16, timeout_ms: u64) -> TraceProbe {
    trace_probe_within(
        ip,
        port,
        Duration::from_millis(clamp_timeout_ms(timeout_ms)),
    )
    .await
}

struct HttpsResponse {
    status: u16,
    body: String,
    elapsed_ms: f64,
    cf_ray_colo: Option<String>,
}

/// 从 Cloudflare 响应头 `CF-RAY: <ray-id>-<COLO>` 中提取尾部机房代码。
fn extract_cf_ray_colo(value: &str) -> Option<String> {
    let suffix = value.trim().rsplit('-').next()?.trim();
    let code = suffix.to_ascii_uppercase();
    if code.len() == 3 && code.bytes().all(|byte| byte.is_ascii_uppercase()) {
        Some(code)
    } else {
        None
    }
}

fn trace_body_colo(body: &str) -> String {
    body.lines()
        .find_map(|line| line.strip_prefix("colo="))
        .map(|value| value.trim().to_ascii_uppercase())
        .unwrap_or_default()
}

/// 严格地区校验：trace 响应体 colo 必须存在，且响应头 CF-RAY 必须存在并
/// 与响应体 colo 完全一致。只有真实 Cloudflare 边缘返回且两处一致的 colo
/// 才允许用于国家/地区归类，避免把错误页面、代理或路由变化误判成目标地区。
fn validated_response_colo(response: &HttpsResponse) -> Result<String, String> {
    let body_colo = trace_body_colo(&response.body);
    if body_colo.is_empty() {
        return Err("响应中未找到 Cloudflare colo 信息".to_string());
    }
    let header_colo = response.cf_ray_colo.clone().unwrap_or_default();
    if header_colo.is_empty() {
        return Err("响应缺少有效 CF-RAY 头，无法确认 Cloudflare 入口 colo".to_string());
    }
    if header_colo != body_colo {
        return Err(format!(
            "CF-RAY colo {header_colo} 与 trace colo {body_colo} 不一致，已判定地区不准确"
        ));
    }
    Ok(body_colo)
}

async fn https_get_complete_within(
    client: &reqwest::Client,
    url: reqwest::Url,
    deadline: tokio::time::Instant,
) -> Result<HttpsResponse, String> {
    let started = Instant::now();
    let response = match tokio::time::timeout_at(
        deadline,
        client.get(url).header("Cache-Control", "no-cache").send(),
    )
    .await
    {
        Ok(Ok(response)) => response,
        Ok(Err(error)) => return Err(format!("HTTPS 验证失败: {error}")),
        Err(_) => return Err("HTTPS 验证超时".to_string()),
    };
    let status = response.status().as_u16();
    if !response.status().is_success() {
        return Err(format!("HTTPS 状态码 {status}"));
    }
    let cf_ray_colo = response
        .headers()
        .get("cf-ray")
        .and_then(|value| value.to_str().ok())
        .and_then(extract_cf_ray_colo);
    let body = match tokio::time::timeout_at(deadline, response.text()).await {
        Ok(Ok(body)) => body,
        Ok(Err(error)) => return Err(format!("读取 HTTPS 响应失败: {error}")),
        Err(_) => return Err("HTTPS 验证超时".to_string()),
    };
    Ok(HttpsResponse {
        status,
        body,
        elapsed_ms: started.elapsed().as_secs_f64() * 1000.0,
        cf_ray_colo,
    })
}

async fn trace_probe_within(ip: IpAddr, port: u16, budget: Duration) -> TraceProbe {
    if budget.is_zero() {
        return TraceProbe {
            error: "HTTPS 验证超时".to_string(),
            ..Default::default()
        };
    }
    let connect_timeout = budget.min(Duration::from_secs(5));
    let client = match pinned_client(ip, port, TEST_HOST, budget, connect_timeout) {
        Ok(client) => client,
        Err(error) => {
            return TraceProbe {
                error,
                ..Default::default()
            }
        }
    };
    let url = match endpoint_with_port(TRACE_URL, port) {
        Ok(url) => url,
        Err(error) => {
            return TraceProbe {
                error,
                ..Default::default()
            }
        }
    };
    let deadline = tokio::time::Instant::now() + budget;
    let response = match https_get_complete_within(&client, url, deadline).await {
        Ok(response) => response,
        Err(error) => {
            return TraceProbe {
                error,
                ..Default::default()
            }
        }
    };
    build_trace_probe(&response)
}

fn build_trace_probe(response: &HttpsResponse) -> TraceProbe {
    let status = response.status;
    let mut loc = String::new();
    let mut server_ip = String::new();
    for line in response.body.lines() {
        if let Some(value) = line.strip_prefix("loc=") {
            loc = value.trim().to_ascii_uppercase();
        } else if let Some(value) = line.strip_prefix("ip=") {
            server_ip = value.trim().to_string();
        }
    }
    let elapsed_ms = response.elapsed_ms;
    match validated_response_colo(response) {
        Ok(colo) => TraceProbe {
            ok: true,
            status,
            colo,
            loc,
            server_ip,
            elapsed_ms,
            error: String::new(),
        },
        Err(error) => TraceProbe {
            status,
            elapsed_ms,
            error,
            ..Default::default()
        },
    }
}

/// 在同一 pinned HTTP/1.1 客户端与连接上完成 Cloudflare trace 校验和后续
/// RealPing 采样。trace 请求作为首轮完整响应样本，其余轮次继续复用连接，
/// 避免为同一节点重复进行 TCP/TLS 握手；所有轮次仍共享节点级总超时预算。
pub async fn trace_and_real_ping_probe(
    ip: IpAddr,
    port: u16,
    rounds: u8,
    timeout_ms: u64,
) -> HttpsRealPingProbe {
    let attempts = rounds.clamp(1, 10) as usize;
    let total_budget = Duration::from_millis(clamp_timeout_ms(timeout_ms));
    let deadline = tokio::time::Instant::now() + total_budget;
    let connect_timeout = total_budget.min(Duration::from_secs(5));
    let client = match pinned_client(ip, port, TEST_HOST, total_budget, connect_timeout) {
        Ok(client) => client,
        Err(error) => {
            return HttpsRealPingProbe {
                trace: TraceProbe {
                    error,
                    ..Default::default()
                },
                latency: LatencyProbe::default(),
            }
        }
    };
    let url = match endpoint_with_port(TRACE_URL, port) {
        Ok(url) => url,
        Err(error) => {
            return HttpsRealPingProbe {
                trace: TraceProbe {
                    error,
                    ..Default::default()
                },
                latency: LatencyProbe::default(),
            }
        }
    };
    let response = match https_get_complete_within(&client, url.clone(), deadline).await {
        Ok(response) => response,
        Err(error) => {
            return HttpsRealPingProbe {
                trace: TraceProbe {
                    error,
                    ..Default::default()
                },
                latency: LatencyProbe::default(),
            }
        }
    };
    let trace = build_trace_probe(&response);
    if !trace.ok {
        return HttpsRealPingProbe {
            trace,
            latency: LatencyProbe::default(),
        };
    }

    let mut values = Vec::with_capacity(attempts);
    let mut errors = Vec::new();
    let initial_duration = Duration::from_secs_f64((response.elapsed_ms / 1000.0).max(0.0));
    if response.elapsed_ms.is_finite()
        && response.elapsed_ms > 0.0
        && initial_duration < total_budget
    {
        values.push(response.elapsed_ms);
    }
    let remaining = attempts.saturating_sub(values.len());
    let mut route_change = String::new();
    for _ in 0..remaining {
        let now = tokio::time::Instant::now();
        if now >= deadline {
            errors.push(format!(
                "RealPing 总超时预算耗尽（{} ms）",
                total_budget.as_millis()
            ));
            break;
        }
        if !values.is_empty() {
            let remaining_budget = deadline.saturating_duration_since(now);
            tokio::time::sleep(REAL_PING_INTERVAL.min(remaining_budget)).await;
        }
        let now = tokio::time::Instant::now();
        let remaining_budget = deadline.saturating_duration_since(now);
        if remaining_budget.is_zero() {
            errors.push(format!(
                "RealPing 总超时预算耗尽（{} ms）",
                total_budget.as_millis()
            ));
            break;
        }
        match https_get_complete_within(&client, url.clone(), deadline).await {
            Ok(sample) => match validated_response_colo(&sample) {
                Ok(round_colo) if round_colo == trace.colo => {
                    if sample.elapsed_ms > 0.0 {
                        values.push(sample.elapsed_ms);
                    } else {
                        errors.push("HTTPS 真连接未产生有效耗时".to_string());
                    }
                }
                Ok(round_colo) => {
                    route_change = format!("{} → {}", trace.colo, round_colo);
                    errors.push(format!(
                        "RealPing 期间 Cloudflare 入口 colo 发生变化（{route_change}）"
                    ));
                }
                Err(error) => errors.push(error),
            },
            Err(error) => errors.push(error),
        }
    }
    let latency = summarize_latency(attempts, values, errors, "HTTPS 真连接延迟测试全部失败");
    if !route_change.is_empty() {
        let mut trace = trace;
        trace.ok = false;
        trace.colo = String::new();
        trace.error = format!(
            "RealPing 期间 Cloudflare 入口 colo 发生切换（{route_change}），地区结果不稳定已排除"
        );
        return HttpsRealPingProbe { trace, latency };
    }
    HttpsRealPingProbe { trace, latency }
}

/// 参考 v2rayN RealPing 的应用层测速思路：固定候选 IP 与正确 SNI，
/// 复用同一节点的 pinned HTTP 客户端完成真实 HTTPS GET（读取完整响应）。
/// 统计口径为本项目的多轮平均/抖动/丢包，而不是 v2rayN 的两次取样最小值。
pub async fn real_ping_probe(ip: IpAddr, port: u16, rounds: u8, timeout_ms: u64) -> LatencyProbe {
    real_ping_probe_inner(ip, port, rounds, timeout_ms, None, None).await
}

/// 与 `real_ping_probe` 相同，但每一轮响应都必须返回预期的 Cloudflare 入口
/// colo。线路切换的轮次计为失败，用于稳定性复测与手动复测时不把漂移节点
/// 误判为稳定节点。
pub async fn real_ping_probe_expecting_colo(
    ip: IpAddr,
    port: u16,
    rounds: u8,
    timeout_ms: u64,
    expected_colo: &str,
) -> LatencyProbe {
    let expected = expected_colo.trim().to_ascii_uppercase();
    let expected = if expected.is_empty() {
        None
    } else {
        Some(expected)
    };
    real_ping_probe_inner(ip, port, rounds, timeout_ms, None, expected).await
}

/// 可复用一次已经完成的真实 HTTPS 样本（例如 colo 校验请求），
/// 其余轮次复用同一 pinned 客户端（允许 HTTP/1.1 keep-alive），
/// 共享一个节点级总超时预算，按顺序采样并保留失败率。
pub async fn real_ping_probe_with_initial(
    ip: IpAddr,
    port: u16,
    rounds: u8,
    timeout_ms: u64,
    initial_ms: Option<f64>,
) -> LatencyProbe {
    real_ping_probe_inner(ip, port, rounds, timeout_ms, initial_ms, None).await
}

async fn real_ping_probe_inner(
    ip: IpAddr,
    port: u16,
    rounds: u8,
    timeout_ms: u64,
    initial_ms: Option<f64>,
    expected_colo: Option<String>,
) -> LatencyProbe {
    let attempts = rounds.clamp(1, 10) as usize;
    let total_budget = Duration::from_millis(clamp_timeout_ms(timeout_ms));
    let mut values = Vec::with_capacity(attempts);
    let mut errors = Vec::new();
    let initial_duration = initial_ms
        .filter(|value| value.is_finite() && *value > 0.0)
        .map(|value| Duration::from_secs_f64((value / 1000.0).min(total_budget.as_secs_f64())))
        .unwrap_or_default();
    if let Some(value) = initial_ms.filter(|value| value.is_finite() && *value > 0.0) {
        if initial_duration < total_budget {
            values.push(value);
        }
    }
    let remaining = attempts.saturating_sub(values.len());
    let deadline = tokio::time::Instant::now() + total_budget.saturating_sub(initial_duration);
    if remaining == 0 {
        return summarize_latency(attempts, values, errors, "HTTPS 真连接延迟测试全部失败");
    }
    let connect_timeout = total_budget.min(Duration::from_secs(5));
    let client = match pinned_client(ip, port, TEST_HOST, total_budget, connect_timeout) {
        Ok(client) => client,
        Err(error) => {
            errors.push(error);
            return summarize_latency(attempts, values, errors, "HTTPS 真连接延迟测试全部失败");
        }
    };
    let url = match endpoint_with_port(TRACE_URL, port) {
        Ok(url) => url,
        Err(error) => {
            errors.push(error);
            return summarize_latency(attempts, values, errors, "HTTPS 真连接延迟测试全部失败");
        }
    };
    for _ in 0..remaining {
        let now = tokio::time::Instant::now();
        if now >= deadline {
            errors.push(format!(
                "RealPing 总超时预算耗尽（{} ms）",
                total_budget.as_millis()
            ));
            break;
        }
        if !values.is_empty() {
            let remaining_budget = deadline.saturating_duration_since(now);
            tokio::time::sleep(REAL_PING_INTERVAL.min(remaining_budget)).await;
        }
        let now = tokio::time::Instant::now();
        let remaining_budget = deadline.saturating_duration_since(now);
        if remaining_budget.is_zero() {
            errors.push(format!(
                "RealPing 总超时预算耗尽（{} ms）",
                total_budget.as_millis()
            ));
            break;
        }
        match https_get_complete_within(&client, url.clone(), deadline).await {
            Ok(response) => match validated_response_colo(&response) {
                Ok(colo) => {
                    if let Some(ref expected) = expected_colo {
                        if &colo != expected {
                            errors.push(format!(
                                "线路切换：colo {expected} → {colo}（预期 {expected}），本轮计为失败"
                            ));
                            continue;
                        }
                    }
                    if response.elapsed_ms > 0.0 {
                        values.push(response.elapsed_ms);
                    } else {
                        errors.push("HTTPS 真连接未产生有效耗时".to_string());
                    }
                }
                Err(error) => errors.push(error),
            },
            Err(error) => errors.push(error),
        }
    }
    summarize_latency(attempts, values, errors, "HTTPS 真连接延迟测试全部失败")
}

pub async fn latency_probe(ip: IpAddr, port: u16, rounds: u8, timeout_ms: u64) -> LatencyProbe {
    real_ping_probe(ip, port, rounds, timeout_ms).await
}

pub async fn latency_probe_with_initial(
    ip: IpAddr,
    port: u16,
    rounds: u8,
    timeout_ms: u64,
    initial_ms: Option<f64>,
) -> LatencyProbe {
    real_ping_probe_with_initial(ip, port, rounds, timeout_ms, initial_ms).await
}

pub async fn download_probe(
    ip: IpAddr,
    port: u16,
    url: &str,
    duration_secs: u64,
    min_bytes: u64,
) -> DownloadProbe {
    let parsed = match normalize_download_url(url) {
        Ok(url) => url,
        Err(error) => {
            return DownloadProbe {
                error: format!("下载地址无效: {error}"),
                ..Default::default()
            }
        }
    };
    if parsed.scheme() != "https" {
        return DownloadProbe {
            error: "下载地址必须使用 HTTPS".to_string(),
            ..Default::default()
        };
    }
    let host = match parsed.host_str() {
        Some(host) => host.to_string(),
        None => {
            return DownloadProbe {
                error: "下载地址缺少主机名".to_string(),
                ..Default::default()
            }
        }
    };
    let client = match pinned_client(
        ip,
        port,
        &host,
        Duration::from_secs(duration_secs + 25),
        Duration::from_secs(4),
    ) {
        Ok(client) => client,
        Err(error) => {
            return DownloadProbe {
                error,
                ..Default::default()
            }
        }
    };
    let target = match endpoint_with_port(url, port) {
        Ok(url) => url,
        Err(error) => {
            return DownloadProbe {
                error,
                ..Default::default()
            }
        }
    };
    let request = client
        .get(target)
        .header("Cache-Control", "no-store")
        .header("Accept", "*/*");
    let response = match tokio::time::timeout(Duration::from_secs(15), request.send()).await {
        Ok(Ok(response)) => response,
        Ok(Err(error)) => {
            return DownloadProbe {
                error: format!("下载请求失败: {error}"),
                ..Default::default()
            }
        }
        Err(_) => {
            return DownloadProbe {
                error: "下载请求超时".to_string(),
                ..Default::default()
            }
        }
    };
    let status = response.status().as_u16();
    let connected_ip = response
        .remote_addr()
        .map(|address| address.ip().to_string())
        .unwrap_or_default();
    if !response.status().is_success() {
        return DownloadProbe {
            status,
            connected_ip,
            error: format!("下载接口返回 HTTP {status}"),
            ..Default::default()
        };
    }
    let declared = response.content_length().unwrap_or(0);
    let started = Instant::now();
    let deadline = tokio::time::Instant::now() + Duration::from_secs(duration_secs.max(1));
    let mut stream = response.bytes_stream();
    let mut received = 0u64;
    let mut last_error = String::new();
    loop {
        let remaining = deadline.saturating_duration_since(tokio::time::Instant::now());
        if remaining.is_zero() {
            break;
        }
        match tokio::time::timeout(remaining, stream.next()).await {
            Ok(Some(Ok(chunk))) => {
                received += chunk.len() as u64;
                if received >= 2 * 1024 * 1024 * 1024 {
                    break;
                }
            }
            Ok(Some(Err(error))) => {
                last_error = format!("下载流中断: {error}");
                break;
            }
            Ok(None) => break,
            Err(_) => break,
        }
    }
    let seconds = started.elapsed().as_secs_f64();
    finish_download_probe(
        status,
        connected_ip,
        declared,
        received,
        seconds,
        last_error,
        min_bytes,
    )
}

fn finish_download_probe(
    status: u16,
    connected_ip: String,
    declared: u64,
    received: u64,
    seconds: f64,
    last_error: String,
    min_bytes: u64,
) -> DownloadProbe {
    let mb_s = if seconds > 0.0 {
        received as f64 / 1_000_000.0 / seconds
    } else {
        0.0
    };
    let mbps = mb_s * 8.0;
    if received < min_bytes {
        return DownloadProbe {
            ok: false,
            bytes: received,
            seconds,
            mb_s,
            mbps,
            status,
            connected_ip,
            error: format!(
                "有效数据不足（{} 字节 < {} 字节，声明长度 {}）{}",
                received,
                min_bytes,
                declared,
                if last_error.is_empty() {
                    String::new()
                } else {
                    format!("；{last_error}")
                }
            ),
        };
    }
    if received == 0 {
        return DownloadProbe {
            ok: false,
            status,
            error: "下载 0 字节".to_string(),
            ..Default::default()
        };
    }
    if !last_error.trim().is_empty() {
        return DownloadProbe {
            ok: false,
            bytes: received,
            seconds,
            mb_s,
            mbps,
            status,
            connected_ip,
            error: last_error,
        };
    }
    DownloadProbe {
        ok: true,
        bytes: received,
        seconds,
        mb_s,
        mbps,
        status,
        connected_ip,
        error: String::new(),
    }
}

fn normalize_download_url(url: &str) -> Result<reqwest::Url, String> {
    let mut parsed = reqwest::Url::parse(url).map_err(|error| format!("下载地址无效: {error}"))?;
    if parsed.host_str() != Some("speed.cloudflare.com") {
        return Ok(parsed);
    }
    let pairs: Vec<(String, String)> = parsed
        .query_pairs()
        .map(|(key, value)| (key.into_owned(), value.into_owned()))
        .collect();
    if pairs.is_empty() {
        return Ok(parsed);
    }
    let mut changed = false;
    let normalized: Vec<(String, String)> = pairs
        .into_iter()
        .map(|(key, value)| {
            if key == "bytes" {
                if let Ok(bytes) = value.parse::<u64>() {
                    if bytes > CLOUDFLARE_SPEED_BYTE_LIMIT {
                        changed = true;
                        return (key, CLOUDFLARE_SPEED_BYTE_LIMIT.to_string());
                    }
                }
            }
            (key, value)
        })
        .collect();
    if changed {
        parsed.set_query(None);
        parsed.query_pairs_mut().extend_pairs(
            normalized
                .iter()
                .map(|(key, value)| (key.as_str(), value.as_str())),
        );
    }
    Ok(parsed)
}

pub fn parse_ip(value: &str) -> Result<IpAddr, String> {
    IpAddr::from_str(value).map_err(|_| format!("IP 地址无效: {value}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::net::TcpListener;

    #[test]
    fn cloudflare_speed_url_clamps_oversized_payload() {
        let normalized =
            normalize_download_url("https://speed.cloudflare.com/__down?bytes=104857600")
                .expect("normalize speed url");
        assert_eq!(
            normalized.as_str(),
            "https://speed.cloudflare.com/__down?bytes=99999999"
        );
    }

    #[test]
    fn cloudflare_speed_url_keeps_supported_payload() {
        let normalized =
            normalize_download_url("https://speed.cloudflare.com/__down?bytes=52428800")
                .expect("normalize speed url");
        assert_eq!(
            normalized.as_str(),
            "https://speed.cloudflare.com/__down?bytes=52428800"
        );
    }

    #[test]
    fn download_probe_rejects_midstream_error_after_minimum_bytes() {
        let probe = finish_download_probe(
            200,
            "104.16.0.1".to_string(),
            10_000_000,
            2_000_000,
            1.0,
            "下载流中断: connection reset".to_string(),
            64 * 1024,
        );
        assert!(!probe.ok);
        assert_eq!(probe.bytes, 2_000_000);
        assert!(probe.mb_s > 0.0);
        assert!(probe.error.contains("下载流中断"));
    }

    #[test]
    fn download_probe_accepts_clean_time_window_sample() {
        let probe = finish_download_probe(
            200,
            "104.16.0.1".to_string(),
            100_000_000,
            2_000_000,
            2.0,
            String::new(),
            64 * 1024,
        );
        assert!(probe.ok);
        assert_eq!(probe.bytes, 2_000_000);
        assert!((probe.mb_s - 1.0).abs() < 1e-9);
        assert!(probe.error.is_empty());
    }

    #[tokio::test]
    async fn tcp_latency_probe_measures_local_listener() {
        let listener = TcpListener::bind(("127.0.0.1", 0))
            .await
            .expect("bind local listener");
        let address = listener.local_addr().expect("read local listener address");
        let server = tokio::spawn(async move {
            loop {
                if listener.accept().await.is_err() {
                    break;
                }
            }
        });

        let probe = tcp_latency_probe(address.ip(), address.port(), 4, 1000).await;
        server.abort();

        assert!(probe.ok, "local probe should succeed: {}", probe.last_error);
        assert_eq!(probe.attempts, 4);
        assert_eq!(probe.success, 4);
        assert_eq!(probe.loss_pct, 0.0);
        assert_eq!(probe.samples.len(), 4);
        assert!(probe.avg_ms >= 0.0);
        assert!(probe.min_ms <= probe.max_ms);
    }

    #[test]
    fn latency_summary_keeps_average_jitter_and_loss() {
        let probe = summarize_latency(
            4,
            vec![100.0, 80.0],
            vec!["timeout 1".to_string(), "timeout 2".to_string()],
            "fallback",
        );

        assert!(probe.ok);
        assert_eq!(probe.attempts, 4);
        assert_eq!(probe.success, 2);
        assert!((probe.avg_ms - 90.0).abs() < 1e-9);
        assert_eq!(probe.min_ms, 80.0);
        assert_eq!(probe.max_ms, 100.0);
        assert!((probe.jitter_ms - 10.0).abs() < 1e-9);
        assert!((probe.loss_pct - 50.0).abs() < 1e-9);
        assert_eq!(probe.last_error, "timeout 2");
    }

    #[test]
    fn latency_summary_marks_all_failed_attempts() {
        let probe = summarize_latency(
            3,
            Vec::new(),
            vec!["HTTPS 验证超时".to_string()],
            "fallback",
        );

        assert!(!probe.ok);
        assert_eq!(probe.attempts, 3);
        assert_eq!(probe.success, 0);
        assert_eq!(probe.loss_pct, 100.0);
        assert_eq!(probe.last_error, "HTTPS 验证超时");
    }

    #[test]
    fn trace_response_parser_extracts_cloudflare_fields() {
        let response = HttpsResponse {
            status: 200,
            body: "fl=1f2\nip=104.16.0.1\nts=1\nloc=JP\ncolo=NRT\n".to_string(),
            elapsed_ms: 42.5,
            cf_ray_colo: Some("NRT".to_string()),
        };
        let probe = build_trace_probe(&response);
        assert!(probe.ok);
        assert_eq!(probe.status, 200);
        assert_eq!(probe.colo, "NRT");
        assert_eq!(probe.loc, "JP");
        assert_eq!(probe.server_ip, "104.16.0.1");
        assert_eq!(probe.elapsed_ms, 42.5);
    }

    #[test]
    fn trace_response_without_colo_is_rejected() {
        let response = HttpsResponse {
            status: 200,
            body: "loc=JP\n".to_string(),
            elapsed_ms: 20.0,
            cf_ray_colo: Some("NRT".to_string()),
        };
        let probe = build_trace_probe(&response);
        assert!(!probe.ok);
        assert!(probe.error.contains("colo"));
    }

    #[test]
    fn trace_response_requires_matching_cf_ray_header() {
        let mismatched = HttpsResponse {
            status: 200,
            body: "loc=JP\ncolo=NRT\n".to_string(),
            elapsed_ms: 20.0,
            cf_ray_colo: Some("KIX".to_string()),
        };
        let probe = build_trace_probe(&mismatched);
        assert!(!probe.ok);
        assert!(probe.colo.is_empty());
        assert!(probe.error.contains("CF-RAY"));
        assert!(probe.error.contains("NRT"));

        let missing = HttpsResponse {
            status: 200,
            body: "loc=JP\ncolo=NRT\n".to_string(),
            elapsed_ms: 20.0,
            cf_ray_colo: None,
        };
        let probe = build_trace_probe(&missing);
        assert!(!probe.ok);
        assert!(probe.colo.is_empty());
        assert!(probe.error.contains("CF-RAY"));
    }

    #[test]
    fn cf_ray_suffix_is_parsed_and_validated() {
        assert_eq!(
            extract_cf_ray_colo("8a1b2c3d4e5f6a7b-NRT"),
            Some("NRT".to_string())
        );
        assert_eq!(
            extract_cf_ray_colo(" 8a1b2c3d4e5f6a7b-kix "),
            Some("KIX".to_string())
        );
        assert_eq!(extract_cf_ray_colo("8a1b2c3d4e5f6a7b"), None);
        assert_eq!(extract_cf_ray_colo("8a1b2c3d4e5f6a7b-TOOLONG"), None);
        assert_eq!(extract_cf_ray_colo(""), None);
    }

    #[tokio::test]
    async fn real_ping_accepts_an_existing_full_response_sample() {
        let probe =
            real_ping_probe_with_initial(IpAddr::from([127, 0, 0, 1]), 443, 1, 1000, Some(123.4))
                .await;

        assert!(probe.ok);
        assert_eq!(probe.attempts, 1);
        assert_eq!(probe.success, 1);
        assert_eq!(probe.samples, vec![123.4]);
        assert_eq!(probe.loss_pct, 0.0);
    }

    #[tokio::test]
    async fn real_ping_budget_includes_the_initial_sample() {
        let probe =
            real_ping_probe_with_initial(IpAddr::from([127, 0, 0, 1]), 443, 3, 100, Some(150.0))
                .await;

        assert!(!probe.ok);
        assert_eq!(probe.attempts, 3);
        assert_eq!(probe.success, 0);
        assert_eq!(probe.loss_pct, 100.0);
        assert!(probe.last_error.contains("总超时预算耗尽"));
    }

    #[test]
    fn probe_timeout_is_bounded() {
        assert_eq!(clamp_timeout_ms(0), MIN_PROBE_TIMEOUT_MS);
        assert_eq!(clamp_timeout_ms(u64::MAX), MAX_PROBE_TIMEOUT_MS);
        assert_eq!(clamp_timeout_ms(8_000), 8_000);
    }

    #[test]
    fn parse_ip_accepts_valid_and_rejects_invalid_values() {
        assert_eq!(parse_ip("1.1.1.1").unwrap().to_string(), "1.1.1.1");
        assert_eq!(
            parse_ip("2606:4700:4700::1111").unwrap().to_string(),
            "2606:4700:4700::1111"
        );
        assert!(parse_ip("not-an-ip").is_err());
    }

    #[tokio::test]
    #[ignore = "需要真实访问 Cloudflare 边缘网络"]
    async fn live_trace_validates_cf_ray_and_multi_round_colo() {
        for ip in ["104.18.0.1", "162.159.135.42"] {
            let parsed: IpAddr = ip.parse().expect("valid public IP");
            let probe = trace_and_real_ping_probe(parsed, 443, 3, 12_000).await;
            assert!(
                probe.trace.ok,
                "live trace for {ip} should validate CF-RAY/colo: {}",
                probe.trace.error
            );
            assert_eq!(probe.trace.colo.len(), 3, "colo should be 3-letter code");
            assert!(
                probe.latency.success >= 1,
                "live RealPing for {ip} should get samples: {}",
                probe.latency.last_error
            );
        }
    }
}
