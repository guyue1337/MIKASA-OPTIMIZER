use futures_util::StreamExt;
use serde::{Deserialize, Serialize};
use std::time::{Duration, Instant};

pub const CLOUDFLARE_SPEED_URL: &str = "https://speed.cloudflare.com/__down?bytes=99999999";
pub const CM_SPEED_URL: &str = "https://cf.090227.xyz/__down?bytes=99999999";
pub const MOBILE_SPEED_URL: &str = "https://speed.okl.abrdns.com";
pub const ISP_PROBE_URL: &str = "https://cf.090227.xyz/cf.json";

pub const SOURCE_AUTO: &str = "auto";
pub const SOURCE_CLOUDFLARE: &str = "cloudflare";
pub const SOURCE_CM: &str = "cm";
pub const SOURCE_MOBILE: &str = "mobile";
pub const SOURCE_CUSTOM: &str = "custom";

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SpeedSourceProbe {
    pub key: String,
    pub label: String,
    pub url: String,
    pub ok: bool,
    pub status: u16,
    pub first_chunk_bytes: u64,
    pub elapsed_ms: u64,
    pub connected_ip: String,
    pub error: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct IspInfo {
    pub asn: i64,
    pub org: String,
    pub isp: String,
    pub is_china_mobile: bool,
    pub probe_ok: bool,
    pub error: String,
}

pub fn label_for(key: &str) -> String {
    match key {
        SOURCE_AUTO => "自动选择".to_string(),
        SOURCE_CLOUDFLARE => "Cloudflare".to_string(),
        SOURCE_CM => "CM 提供".to_string(),
        SOURCE_MOBILE => "移动专属".to_string(),
        SOURCE_CUSTOM => "手动输入".to_string(),
        other => other.to_string(),
    }
}

pub fn url_for(key: &str, custom: &str) -> Option<String> {
    match key {
        SOURCE_CLOUDFLARE => Some(CLOUDFLARE_SPEED_URL.to_string()),
        SOURCE_CM => Some(CM_SPEED_URL.to_string()),
        SOURCE_MOBILE => Some(MOBILE_SPEED_URL.to_string()),
        SOURCE_CUSTOM => {
            let value = custom.trim();
            if value.is_empty() {
                None
            } else if value.starts_with("http://") || value.starts_with("https://") {
                Some(value.to_string())
            } else {
                Some(format!("https://{value}"))
            }
        }
        _ => None,
    }
}

fn probe_target(url: &str) -> String {
    match url.find("bytes=") {
        Some(index) => {
            let rest = &url[index + 6..];
            let end = rest
                .find(|c: char| !c.is_ascii_digit())
                .unwrap_or(rest.len());
            format!("{}bytes=1024{}", &url[..index], &rest[end..])
        }
        None => url.to_string(),
    }
}

async fn resolve_host(host: &str) -> (bool, String) {
    match tokio::net::lookup_host((host, 443)).await {
        Ok(mut addresses) => match addresses.next() {
            Some(address) => (true, address.ip().to_string()),
            None => (false, String::new()),
        },
        Err(_) => (false, String::new()),
    }
}

pub async fn probe_url(key: &str, url: &str) -> SpeedSourceProbe {
    let started = Instant::now();
    let parsed = match reqwest::Url::parse(url) {
        Ok(parsed) => parsed,
        Err(error) => {
            return failed_probe(key, url, format!("测速地址无效: {error}"), started);
        }
    };
    let host = parsed.host_str().unwrap_or_default().to_string();
    let (dns_ok, resolved_ip) = resolve_host(&host).await;
    if !dns_ok {
        return failed_probe(key, url, format!("DNS 解析失败: {host}"), started);
    }
    let client = match reqwest::Client::builder()
        .use_rustls_tls()
        .user_agent("MikasaOptimizer/1.0")
        .connect_timeout(Duration::from_secs(5))
        .timeout(Duration::from_secs(10))
        .build()
    {
        Ok(client) => client,
        Err(error) => {
            return failed_probe(key, url, format!("创建预检客户端失败: {error}"), started);
        }
    };
    let response = match client
        .get(probe_target(url))
        .header("Cache-Control", "no-store")
        .send()
        .await
    {
        Ok(response) => response,
        Err(error) => {
            return failed_probe(key, url, format!("HTTPS 请求失败: {error}"), started);
        }
    };
    let status = response.status().as_u16();
    let connected_ip = response
        .remote_addr()
        .map(|address| address.ip().to_string())
        .unwrap_or(resolved_ip);
    let mut first_chunk_bytes = 0;
    let mut error = String::new();
    if response.status().is_success() {
        let mut stream = response.bytes_stream();
        match tokio::time::timeout(Duration::from_secs(8), stream.next()).await {
            Ok(Some(Ok(chunk))) => first_chunk_bytes = chunk.len() as u64,
            Ok(Some(Err(err))) => error = format!("读取数据失败: {err}"),
            Ok(None) => error = "响应体为空".to_string(),
            Err(_) => error = "首个数据块读取超时".to_string(),
        }
    } else {
        error = format!("HTTP {status}");
    }
    SpeedSourceProbe {
        key: key.to_string(),
        label: label_for(key),
        url: url.to_string(),
        ok: (200..300).contains(&status) && first_chunk_bytes > 0,
        status,
        first_chunk_bytes,
        elapsed_ms: started.elapsed().as_millis() as u64,
        connected_ip,
        error,
    }
}

fn failed_probe(key: &str, url: &str, error: String, started: Instant) -> SpeedSourceProbe {
    SpeedSourceProbe {
        key: key.to_string(),
        label: label_for(key),
        url: url.to_string(),
        ok: false,
        status: 0,
        first_chunk_bytes: 0,
        elapsed_ms: started.elapsed().as_millis() as u64,
        connected_ip: String::new(),
        error,
    }
}

pub async fn detect_isp() -> IspInfo {
    let client = match reqwest::Client::builder()
        .use_rustls_tls()
        .timeout(Duration::from_secs(6))
        .build()
    {
        Ok(client) => client,
        Err(error) => {
            return IspInfo {
                asn: 0,
                org: String::new(),
                isp: "网络环境未知".to_string(),
                is_china_mobile: false,
                probe_ok: false,
                error: error.to_string(),
            };
        }
    };
    let body = match client
        .get(ISP_PROBE_URL)
        .header(reqwest::header::ACCEPT_ENCODING, "identity")
        .send()
        .await
    {
        Ok(response) => response.text().await.unwrap_or_default(),
        Err(error) => {
            return IspInfo {
                asn: 0,
                org: String::new(),
                isp: "网络环境未知".to_string(),
                is_china_mobile: false,
                probe_ok: false,
                error: error.to_string(),
            };
        }
    };
    let value: serde_json::Value = serde_json::from_str(&body).unwrap_or_default();
    let asn = value
        .get("asn")
        .and_then(|value| {
            value
                .as_i64()
                .or_else(|| value.as_str().and_then(|text| text.parse().ok()))
        })
        .unwrap_or(0);
    let org = value
        .get("asOrganization")
        .and_then(|value| value.as_str())
        .unwrap_or_default()
        .to_string();
    let probe_ok = !org.is_empty() || asn != 0;
    IspInfo {
        asn,
        isp: classify_isp(&org, asn),
        is_china_mobile: is_china_mobile(&org, asn),
        org,
        probe_ok,
        error: if probe_ok {
            String::new()
        } else {
            "cf.json 未返回 ASN 信息".to_string()
        },
    }
}

pub fn classify_isp(org: &str, asn: i64) -> String {
    let lower = org.to_lowercase();
    if is_china_mobile(org, asn) {
        return "中国移动".to_string();
    }
    if lower.contains("unicom") || lower.contains("cucc") || org.contains("联通") {
        return "中国联通".to_string();
    }
    if lower.contains("chinanet")
        || lower.contains("telecom")
        || lower.contains("chinatelecom")
        || org.contains("电信")
    {
        return "中国电信".to_string();
    }
    if lower.contains("cernet") || org.contains("教育") {
        return "中国教育网".to_string();
    }
    if org.is_empty() {
        "网络环境未知".to_string()
    } else {
        org.to_string()
    }
}

pub fn is_china_mobile(org: &str, asn: i64) -> bool {
    let lower = org.to_lowercase();
    const KEYWORDS: [&str; 7] = [
        "cmi",
        "cmnet",
        "chinamobile",
        "china mobile",
        "cmcc",
        "mobile communications",
        "移动",
    ];
    if KEYWORDS.iter().any(|keyword| lower.contains(keyword)) {
        return true;
    }
    matches!(asn, 9808 | 24400 | 56040 | 56041 | 56044)
}

pub async fn resolve_auto(custom: &str) -> (String, String, Vec<SpeedSourceProbe>) {
    let mut probes = Vec::new();
    let isp = detect_isp().await;
    for key in [SOURCE_CLOUDFLARE, SOURCE_CM, SOURCE_MOBILE] {
        if let Some(url) = url_for(key, custom) {
            probes.push(probe_url(key, &url).await);
        }
    }
    let available = |key: &str| {
        probes
            .iter()
            .find(|probe| probe.key == key)
            .map(|probe| probe.ok)
            .unwrap_or(false)
    };
    let chosen = if isp.is_china_mobile {
        if available(SOURCE_MOBILE) {
            SOURCE_MOBILE
        } else if available(SOURCE_CM) {
            SOURCE_CM
        } else {
            SOURCE_CLOUDFLARE
        }
    } else if available(SOURCE_CLOUDFLARE) {
        SOURCE_CLOUDFLARE
    } else if available(SOURCE_CM) {
        SOURCE_CM
    } else if available(SOURCE_MOBILE) {
        SOURCE_MOBILE
    } else {
        SOURCE_CLOUDFLARE
    };
    let url = url_for(chosen, custom).unwrap_or_else(|| CLOUDFLARE_SPEED_URL.to_string());
    (chosen.to_string(), url, probes)
}

pub async fn resolve_backup(
    primary: &str,
    preferred: &str,
    custom: &str,
) -> Option<(String, String)> {
    let mut order: Vec<&str> = Vec::new();
    if !preferred.is_empty() && preferred != SOURCE_AUTO {
        order.push(match preferred {
            SOURCE_CM => SOURCE_CM,
            SOURCE_MOBILE => SOURCE_MOBILE,
            SOURCE_CUSTOM => SOURCE_CUSTOM,
            _ => SOURCE_CLOUDFLARE,
        });
    }
    for key in [SOURCE_CLOUDFLARE, SOURCE_CM, SOURCE_MOBILE, SOURCE_CUSTOM] {
        if !order.contains(&key) {
            order.push(key);
        }
    }
    for key in order {
        if key == primary {
            continue;
        }
        if let Some(url) = url_for(key, custom) {
            if probe_url(key, &url).await.ok {
                return Some((key.to_string(), url));
            }
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn custom_url_gets_https_scheme() {
        assert_eq!(
            url_for(SOURCE_CUSTOM, "speed.example.com/file"),
            Some("https://speed.example.com/file".to_string())
        );
    }

    #[test]
    fn probe_target_replaces_byte_count() {
        assert_eq!(
            probe_target("https://speed.example.com/__down?bytes=99999999&x=1"),
            "https://speed.example.com/__down?bytes=1024&x=1"
        );
    }

    #[test]
    fn mobile_asn_is_classified_as_china_mobile() {
        assert!(is_china_mobile("China Mobile Communications", 9808));
        assert_eq!(classify_isp("China Unicom", 4837), "中国联通");
    }
}
