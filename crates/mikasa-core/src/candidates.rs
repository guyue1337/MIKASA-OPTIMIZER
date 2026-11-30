use crate::models::CandidateSeed;
use ipnet::IpNet;
use rand::Rng;
use serde_json::Value;
use std::collections::HashSet;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
use std::str::FromStr;

fn is_public_candidate(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(value) => {
            !(value.is_private()
                || value.is_loopback()
                || value.is_link_local()
                || value.is_broadcast()
                || value.is_unspecified()
                || value.is_documentation()
                || value.octets()[0] == 0)
        }
        IpAddr::V6(value) => {
            !(value.is_loopback()
                || value.is_unspecified()
                || (value.segments()[0] & 0xfe00) == 0xfc00
                || (value.segments()[0] & 0xffc0) == 0xfe80)
        }
    }
}

fn parse_host_port(value: &str, default_port: u16) -> Option<(String, u16)> {
    let token = value
        .trim()
        .trim_matches(|character| {
            character == '"' || character == '\'' || character == ';' || character == ','
        })
        .split_whitespace()
        .next()?
        .to_string();
    if token.is_empty() {
        return None;
    }
    if let Some(rest) = token.strip_prefix('[') {
        let (inside, after) = rest.split_once(']')?;
        let ip = IpAddr::from_str(inside).ok()?;
        if !is_public_candidate(&ip) {
            return None;
        }
        let port = after
            .strip_prefix(':')
            .and_then(|value| value.parse::<u16>().ok())
            .unwrap_or(default_port);
        return Some((ip.to_string(), port));
    }
    if let Ok(ip) = IpAddr::from_str(&token) {
        if !is_public_candidate(&ip) {
            return None;
        }
        return Some((ip.to_string(), default_port));
    }
    if let Some((host, port)) = token.rsplit_once(':') {
        if let (Ok(ip), Ok(parsed_port)) = (IpAddr::from_str(host), port.parse::<u16>()) {
            if !is_public_candidate(&ip) {
                return None;
            }
            return Some((ip.to_string(), parsed_port));
        }
    }
    None
}

fn push_seed(
    output: &mut Vec<CandidateSeed>,
    seen: &mut HashSet<String>,
    ip: &str,
    port: u16,
    source: &str,
    region: &str,
) {
    let Ok(address) = IpAddr::from_str(ip) else {
        return;
    };
    if !is_public_candidate(&address) {
        return;
    }
    let key = format!("{}:{}", address, port);
    if seen.insert(key) {
        output.push(CandidateSeed {
            ip: address.to_string(),
            port,
            source: source.to_string(),
            region: region.to_string(),
        });
    }
}

fn collect_json_value(
    value: &Value,
    default_port: u16,
    source: &str,
    region: &str,
    output: &mut Vec<CandidateSeed>,
    seen: &mut HashSet<String>,
) {
    match value {
        Value::Object(map) => {
            let ip_text = ["ip", "host", "address", "server", "ip_address"]
                .iter()
                .find_map(|key| map.get(*key).and_then(Value::as_str));
            if let Some(ip) = ip_text {
                let port = map
                    .get("port")
                    .and_then(Value::as_u64)
                    .map(|value| value as u16)
                    .or_else(|| {
                        map.get("port")
                            .and_then(Value::as_str)
                            .and_then(|value| value.parse().ok())
                    })
                    .unwrap_or(default_port);
                let token = if IpAddr::from_str(ip)
                    .map(|address| address.is_ipv6())
                    .unwrap_or(false)
                {
                    format!("[{ip}]:{port}")
                } else {
                    format!("{ip}:{port}")
                };
                if let Some((parsed_ip, parsed_port)) = parse_host_port(&token, default_port) {
                    push_seed(output, seen, &parsed_ip, parsed_port, source, region);
                }
            }
            for (key, child) in map {
                if ip_text.is_some()
                    && matches!(
                        key.as_str(),
                        "ip" | "host" | "address" | "server" | "ip_address" | "port"
                    )
                {
                    continue;
                }
                collect_json_value(child, default_port, source, region, output, seen);
            }
        }
        Value::Array(items) => {
            for item in items {
                collect_json_value(item, default_port, source, region, output, seen);
            }
        }
        Value::String(text) => {
            for token in text.split(|character: char| {
                character.is_whitespace() || matches!(character, ',' | ';' | '|')
            }) {
                if let Some((ip, port)) = parse_host_port(token, default_port) {
                    push_seed(output, seen, &ip, port, source, region);
                }
            }
        }
        _ => {}
    }
}

pub fn parse_candidate_text(
    text: &str,
    default_port: u16,
    source: &str,
    region: &str,
) -> Vec<CandidateSeed> {
    let mut seen = HashSet::new();
    let mut output = Vec::new();
    if let Ok(value) = serde_json::from_str::<Value>(text.trim()) {
        collect_json_value(&value, default_port, source, region, &mut output, &mut seen);
        return output;
    }
    for raw_line in text.replace('\u{feff}', "").lines() {
        let trimmed = raw_line.trim();
        if trimmed.is_empty() || trimmed.starts_with("//") || trimmed.starts_with('#') {
            continue;
        }
        if trimmed.starts_with('{') || trimmed.starts_with('[') {
            if let Ok(value) = serde_json::from_str::<Value>(trimmed) {
                collect_json_value(&value, default_port, source, region, &mut output, &mut seen);
                continue;
            }
        }
        let content = trimmed.split('#').next().unwrap_or("").trim();
        if content.is_empty() {
            continue;
        }
        let cells: Vec<&str> = content.split(',').map(str::trim).collect();
        let csv_port = cells
            .get(1)
            .and_then(|value| value.trim_matches('"').parse::<u16>().ok())
            .filter(|port| (80..=65535).contains(port));
        let primary = if let Some(port) = csv_port {
            format!("{}:{}", cells[0].trim_matches('"'), port)
        } else {
            cells[0].trim_matches('"').to_string()
        };
        if let Ok(network) = primary.parse::<IpNet>() {
            let samples: Vec<String> = match network {
                IpNet::V4(_) => sample_v4(&network, 1)
                    .into_iter()
                    .map(|ip| ip.to_string())
                    .collect(),
                IpNet::V6(_) => sample_v6(&network, 1)
                    .into_iter()
                    .map(|ip| ip.to_string())
                    .collect(),
            };
            for ip in samples {
                if IpAddr::from_str(&ip)
                    .map(|value| !is_public_candidate(&value))
                    .unwrap_or(true)
                {
                    continue;
                }
                let key = format!("{ip}:{default_port}");
                if seen.insert(key) {
                    output.push(CandidateSeed {
                        ip,
                        port: default_port,
                        source: source.to_string(),
                        region: region.to_string(),
                    });
                }
            }
            continue;
        }
        if let Some((ip, port)) = parse_host_port(&primary, default_port) {
            let key = format!("{ip}:{port}");
            if seen.insert(key) {
                output.push(CandidateSeed {
                    ip,
                    port,
                    source: source.to_string(),
                    region: region.to_string(),
                });
            }
        }
    }
    output
}

pub fn sample_v4(network: &IpNet, count: usize) -> Vec<Ipv4Addr> {
    let IpNet::V4(value) = network else {
        return Vec::new();
    };
    let base = u32::from(value.network());
    let host_bits = 32 - value.prefix_len() as u32;
    let host_count = if host_bits >= 32 {
        u32::MAX as u64
    } else {
        1u64 << host_bits
    };
    let usable = host_count.saturating_sub(2).max(1);
    let mut rng = rand::thread_rng();
    let mut seen = HashSet::new();
    let mut output = Vec::new();
    let attempts = (count * 8).max(32);
    for _ in 0..attempts {
        if output.len() >= count {
            break;
        }
        let offset = if usable > 1 {
            rng.gen_range(1..usable)
        } else {
            0
        };
        let value = base.wrapping_add(offset as u32);
        if seen.insert(value) {
            output.push(Ipv4Addr::from(value));
        }
    }
    output
}

pub fn sample_v6(network: &IpNet, count: usize) -> Vec<Ipv6Addr> {
    let IpNet::V6(value) = network else {
        return Vec::new();
    };
    let base = u128::from(value.network());
    let host_bits = 128 - value.prefix_len() as u32;
    let max_offset = if host_bits >= 64 {
        u64::MAX as u128
    } else {
        (1u128 << host_bits) - 1
    };
    let mut rng = rand::thread_rng();
    let mut seen = HashSet::new();
    let mut output = Vec::new();
    let attempts = (count * 8).max(32);
    for _ in 0..attempts {
        if output.len() >= count {
            break;
        }
        let offset = rng.gen_range(0..=max_offset.max(1));
        let value = base.wrapping_add(offset);
        if seen.insert(value) {
            output.push(Ipv6Addr::from(value));
        }
    }
    output
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_ipv4_ipv6_ports_csv_and_dedupes() {
        let text = "\u{feff}1.1.1.1\n1.1.1.1:443\n2606:4700:4700::1111\n[2606:4700:4700::1111]:8443\n\"8.8.8.8\",2053\n# comment\ninvalid-value\n1.1.1.1:443#remark\n";
        let rows = parse_candidate_text(text, 443, "local", "hk");
        assert_eq!(
            rows.len(),
            4,
            "expected 4 unique IP:port rows, got {rows:?}"
        );
        assert!(rows
            .iter()
            .any(|row| row.ip == "1.1.1.1" && row.port == 443));
        assert!(rows
            .iter()
            .any(|row| row.ip == "2606:4700:4700::1111" && row.port == 8443));
        assert!(rows
            .iter()
            .any(|row| row.ip == "8.8.8.8" && row.port == 2053));
        assert_eq!(
            rows.iter()
                .filter(|row| row.ip == "1.1.1.1" && row.port == 443)
                .count(),
            1
        );
    }

    #[test]
    fn rejects_sent_count_as_port_and_private_addresses() {
        let text = "IP 地址,已发送,已接收,丢包率,平均延迟,下载速度 (MB/s)\n104.18.14.114,4,4,0.00,0.00,0.00\n192.168.1.1:443\n127.0.0.1:443\n1.1.1.1:8443#US\n";
        let rows = parse_candidate_text(text, 443, "ipdb", "");
        assert_eq!(rows.len(), 2, "expected public IPs only, got {rows:?}");
        assert!(rows
            .iter()
            .any(|row| row.ip == "104.18.14.114" && row.port == 443));
        assert!(rows
            .iter()
            .any(|row| row.ip == "1.1.1.1" && row.port == 8443));
    }

    #[test]
    fn samples_one_candidate_per_cidr() {
        let text = "173.245.48.0/20\n2606:4700::/32\n173.245.48.0/20\n";
        let rows = parse_candidate_text(text, 443, "github", "us");
        assert_eq!(
            rows.len(),
            3,
            "expected one sample per CIDR line, got {rows:?}"
        );
        assert!(rows.iter().all(|row| row.port == 443));
        assert!(rows.iter().any(|row| row.ip.starts_with("173.245.")));
        assert!(rows.iter().any(|row| row.ip.contains(':')));
    }

    #[test]
    fn parses_json_and_jsonl_candidates() {
        let text = r#"[{"ip":"104.18.1.1","port":8443},{"host":"1.1.1.1"},{"address":"2606:4700::1111","port":"2053"}]"#;
        let rows = parse_candidate_text(text, 443, "ipdb", "");
        assert_eq!(rows.len(), 3, "expected three JSON rows, got {rows:?}");
        assert!(rows
            .iter()
            .any(|row| row.ip == "104.18.1.1" && row.port == 8443));
        assert!(rows
            .iter()
            .any(|row| row.ip == "1.1.1.1" && row.port == 443));
        assert!(rows
            .iter()
            .any(|row| row.ip == "2606:4700::1111" && row.port == 2053));

        let jsonl = "{\"ip\":\"104.18.2.2\",\"port\":2053}\n{\"ip\":\"104.18.3.3\"}\n";
        let rows = parse_candidate_text(jsonl, 443, "ipdb", "");
        assert_eq!(rows.len(), 2, "expected two JSONL rows, got {rows:?}");
        assert!(rows
            .iter()
            .any(|row| row.ip == "104.18.2.2" && row.port == 2053));
        assert!(rows
            .iter()
            .any(|row| row.ip == "104.18.3.3" && row.port == 443));
    }
}
