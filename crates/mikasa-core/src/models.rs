use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

fn default_speed_source() -> String {
    "auto".to_string()
}

fn default_backup_speed_source() -> String {
    "cloudflare".to_string()
}

fn default_true_setting() -> bool {
    true
}

fn default_download_top_per_region() -> usize {
    30
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct AppSettings {
    pub default_port: u16,
    pub concurrency: usize,
    pub per_region_top: usize,
    pub download_top_per_region: usize,
    pub latency_limit_ms: f64,
    pub speed_limit_mb_s: f64,
    pub download_seconds: u64,
    pub min_download_bytes: u64,
    pub tcp_timeout_ms: u64,
    pub https_timeout_ms: u64,
    pub latency_rounds: u8,
    pub stability_rounds: u8,
    pub download_threads: usize,
    pub smart_supplement: bool,
    pub auto_detect_network: bool,
    pub auto_refresh_sources: bool,
    pub source_refresh_minutes: u64,
    pub download_url: String,
    pub backup_download_url: String,
    #[serde(default = "default_speed_source")]
    pub speed_source: String,
    #[serde(default = "default_backup_speed_source")]
    pub backup_speed_source: String,
    #[serde(default = "default_true_setting")]
    pub auto_switch_speed_source: bool,
    #[serde(default)]
    pub custom_speed_url: String,
    pub max_candidates: usize,
    pub export_dir: String,
    pub log_level: String,
    pub ui_scale: String,
    pub proxy: String,
    pub fofa_query_template: String,
    pub fofa_email: String,
    pub github_repo: String,
    pub github_default_branch: String,
    pub github_remote_dir: String,
    pub custom_colo_map: String,
    pub auto_upload_after_scan: bool,
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            default_port: 443,
            concurrency: 64,
            per_region_top: 20,
            download_top_per_region: 30,
            latency_limit_ms: 1500.0,
            speed_limit_mb_s: 1.0,
            download_seconds: 10,
            min_download_bytes: 3 * 1024 * 1024,
            tcp_timeout_ms: 2500,
            https_timeout_ms: 8000,
            latency_rounds: 4,
            stability_rounds: 1,
            download_threads: 4,
            smart_supplement: true,
            auto_detect_network: true,
            auto_refresh_sources: true,
            source_refresh_minutes: 60,
            download_url: "https://speed.cloudflare.com/__down?bytes=99999999".to_string(),
            backup_download_url: "https://speed.cloudflare.com/__down?bytes=52428800".to_string(),
            speed_source: default_speed_source(),
            backup_speed_source: default_backup_speed_source(),
            auto_switch_speed_source: true,
            custom_speed_url: String::new(),
            max_candidates: 1024,
            export_dir: String::new(),
            log_level: "info".to_string(),
            ui_scale: "auto".to_string(),
            proxy: String::new(),
            fofa_query_template:
                "country=\"{country}\" && port=\"{port}\" && org=\"Cloudflare, Inc.\"".to_string(),
            fofa_email: String::new(),
            github_repo: String::new(),
            github_default_branch: "main".to_string(),
            github_remote_dir: "mikasa-results".to_string(),
            custom_colo_map: String::new(),
            auto_upload_after_scan: false,
        }
    }
}

/// 统一归一化可编辑的设置文本字段，确保双端保存后的值一致。
pub fn normalize_settings(settings: &mut AppSettings) {
    settings.ui_scale = settings.ui_scale.trim().to_lowercase();
    settings.download_url = settings.download_url.trim().to_string();
    settings.backup_download_url = settings.backup_download_url.trim().to_string();
}

fn validate_https_url(field: &str, value: &str) -> Result<(), String> {
    let parsed = reqwest::Url::parse(value).map_err(|_| format!("{field}格式无效"))?;
    if parsed.scheme() != "https" {
        return Err(format!("{field}必须使用 HTTPS"));
    }
    if parsed.host_str().map(str::is_empty).unwrap_or(true) {
        return Err(format!("{field}缺少主机名"));
    }
    Ok(())
}

/// Tauri 与 UniFFI 共用的设置校验，避免 Android 出现“保存成功、扫描失败”。
pub fn validate_settings(settings: &AppSettings) -> Result<(), String> {
    if settings.default_port == 0 {
        return Err("默认端口必须在 1-65535 之间".to_string());
    }
    if settings.concurrency == 0 || settings.concurrency > 512 {
        return Err("并发数量必须在 1-512 之间".to_string());
    }
    if settings.per_region_top == 0 || settings.per_region_top > 500 {
        return Err("每地区保留数量必须在 1-500 之间".to_string());
    }
    if settings.download_top_per_region > 2000 {
        return Err("每地区测速数量不能超过 2000（0 表示全部）".to_string());
    }
    if settings.download_threads == 0 || settings.download_threads > 32 {
        return Err("下载测速并发必须在 1-32 之间".to_string());
    }
    if settings.download_seconds < 2 || settings.download_seconds > 60 {
        return Err("下载测速时长必须在 2-60 秒之间".to_string());
    }
    if settings.min_download_bytes < 65536 {
        return Err("最低有效下载数据量不能低于 65536 字节".to_string());
    }
    if !settings.latency_limit_ms.is_finite() || settings.latency_limit_ms <= 0.0 {
        return Err("延迟上限必须为大于 0 的有限数值".to_string());
    }
    if !settings.speed_limit_mb_s.is_finite() || settings.speed_limit_mb_s <= 0.0 {
        return Err("速度下限必须为大于 0 的有限数值".to_string());
    }
    if settings.tcp_timeout_ms < 100 || settings.tcp_timeout_ms > 60_000 {
        return Err("TCP 超时必须在 100-60000 ms 之间".to_string());
    }
    if settings.https_timeout_ms < 100 || settings.https_timeout_ms > 60_000 {
        return Err("HTTPS / RealPing 总超时必须在 100-60000 ms 之间".to_string());
    }
    if settings.latency_rounds == 0 || settings.latency_rounds > 10 {
        return Err("延迟测试轮数必须在 1-10 之间".to_string());
    }
    if settings.stability_rounds > 5 {
        return Err("稳定性复测轮数必须在 0-5 之间".to_string());
    }
    let ui_scale = settings.ui_scale.trim().to_lowercase();
    if ui_scale != "auto"
        && !ui_scale
            .parse::<f64>()
            .map(|value| value.is_finite() && (0.75..=2.5).contains(&value))
            .unwrap_or(false)
    {
        return Err("界面缩放必须为自动或 75%-250%".to_string());
    }
    validate_https_url("主测速地址", settings.download_url.trim())?;
    let backup = settings.backup_download_url.trim();
    if !backup.is_empty() {
        validate_https_url("备用测速地址", backup)?;
    }
    Ok(())
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NetworkInfo {
    pub province: String,
    pub carrier: String,
    pub display: String,
    pub proxy_hint: String,
    pub detected_at: String,
    pub source: String,
    pub ok: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq, Default)]
#[serde(rename_all = "camelCase")]
pub struct CandidateSeed {
    pub ip: String,
    pub port: u16,
    pub source: String,
    pub region: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Candidate {
    pub id: i64,
    pub ip: String,
    pub port: u16,
    pub sources: Vec<String>,
    pub initial_region: String,
    pub first_seen: String,
    pub last_seen: String,
    pub last_colo: String,
    pub last_latency: Option<f64>,
    pub last_download_mb_s: Option<f64>,
    pub last_loss: Option<f64>,
    pub last_stability: Option<f64>,
    pub last_status: String,
    pub last_tested: String,
    pub ip_type: String,
    pub ip_version: u8,
    pub success_count: usize,
    pub fail_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct CandidatePreview {
    pub ip: String,
    pub port: u16,
    pub region: String,
    pub source: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ImportResult {
    pub added: usize,
    pub updated: usize,
    pub total: usize,
    pub preview: Vec<CandidatePreview>,
    pub source_counts: BTreeMap<String, usize>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScanRequest {
    pub regions: Vec<String>,
    pub per_region_top: usize,
    #[serde(default = "default_download_top_per_region")]
    pub download_top_per_region: usize,
    pub port: u16,
    pub concurrency: usize,
    pub latency_limit_ms: f64,
    pub speed_limit_mb_s: f64,
    pub download_seconds: u64,
    pub min_download_bytes: u64,
    pub latency_rounds: u8,
    pub stability_rounds: u8,
    pub download_threads: usize,
    pub smart_supplement: bool,
    pub max_candidates: usize,
    #[serde(default)]
    pub source_filter: Vec<String>,
    pub download_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct RegionStats {
    pub key: String,
    pub name: String,
    pub flag: String,
    pub candidates: usize,
    pub tcp_ok: usize,
    pub https_ok: usize,
    pub colo_ok: usize,
    pub latency_ok: usize,
    pub download_ok: usize,
    pub speed_ok: usize,
    pub final_count: usize,
    pub avg_latency: f64,
    pub avg_speed: f64,
    #[serde(default)]
    pub latency_eliminated: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct ScanProgress {
    pub scan_id: String,
    pub status: String,
    pub phase: String,
    pub message: String,
    pub tested: usize,
    pub total: usize,
    pub tcp_ok: usize,
    pub https_ok: usize,
    pub colo_ok: usize,
    pub latency_ok: usize,
    pub download_ok: usize,
    pub speed_ok: usize,
    pub final_count: usize,
    pub region_stats: Vec<RegionStats>,
    pub started_at: String,
    pub finished_at: String,
    #[serde(default)]
    pub tcp_tested: usize,
    #[serde(default)]
    pub tcp_passed: usize,
    #[serde(default)]
    pub https_tested: usize,
    #[serde(default)]
    pub https_passed: usize,
    #[serde(default)]
    pub latency_tested: usize,
    #[serde(default)]
    pub latency_passed: usize,
    #[serde(default)]
    pub latency_eliminated: usize,
    #[serde(default)]
    pub download_tested: usize,
    #[serde(default)]
    pub download_passed: usize,
    #[serde(default)]
    pub final_selected: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScanResult {
    pub id: i64,
    pub scan_id: String,
    pub rank: usize,
    pub ip: String,
    pub port: u16,
    pub region: String,
    pub region_name: String,
    pub colo: String,
    pub latency: f64,
    pub jitter: f64,
    pub speed_mb_s: f64,
    pub speed_mbps: f64,
    pub loss: f64,
    pub stability: f64,
    pub source: String,
    pub status: String,
    pub tested_at: String,
    #[serde(default)]
    pub download_stability: f64,
    #[serde(default)]
    pub retested_at: String,
    #[serde(default)]
    pub previous_speed_mb_s: Option<f64>,
    #[serde(default)]
    pub speed_delta_pct: Option<f64>,
    #[serde(default)]
    pub retest_status: String,
    #[serde(default)]
    pub retest_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct TestRound {
    pub phase: String,
    pub round: usize,
    pub latency_ms: Option<f64>,
    pub speed_mb_s: Option<f64>,
    pub ok: bool,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct RetestOutcome {
    pub ok: bool,
    pub message: String,
    pub tcp_ok: bool,
    pub colo: String,
    pub result: Option<ScanResult>,
    pub rounds: Vec<TestRound>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ScanHistoryRow {
    pub scan_id: String,
    pub started_at: String,
    pub finished_at: String,
    pub status: String,
    pub tested: usize,
    pub final_count: usize,
    pub avg_latency: f64,
    pub avg_speed: f64,
    pub regions: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct FilePreview {
    pub name: String,
    pub content: String,
    pub bytes: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ExportOutcome {
    pub directory: String,
    pub files: Vec<String>,
    pub count: usize,
    pub format: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct ExportOptions {
    pub scan_id: String,
    pub directory: String,
    pub format: String,
    pub region: String,
    pub per_region_limit: usize,
    pub min_speed_mb_s: f64,
    pub max_latency_ms: f64,
    pub include_speed: bool,
    pub include_latency: bool,
    pub include_city: bool,
    pub include_colo: bool,
    pub include_source: bool,
}

impl Default for ExportOptions {
    fn default() -> Self {
        Self {
            scan_id: String::new(),
            directory: String::new(),
            format: "txt".to_string(),
            region: "all".to_string(),
            per_region_limit: 0,
            min_speed_mb_s: 0.0,
            max_latency_ms: 0.0,
            include_speed: true,
            include_latency: false,
            include_city: true,
            include_colo: false,
            include_source: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct GithubUploadOutcome {
    pub repo: String,
    pub branch: String,
    pub files: Vec<String>,
    pub commit_sha: String,
    pub verified: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_result() -> ScanResult {
        ScanResult {
            id: 1,
            scan_id: "scan-1".to_string(),
            rank: 1,
            ip: "54.250.164.93".to_string(),
            port: 443,
            region: "jp".to_string(),
            region_name: "日本".to_string(),
            colo: "NRT".to_string(),
            latency: 42.5,
            jitter: 1.2,
            speed_mb_s: 7.86,
            speed_mbps: 62.88,
            loss: 0.0,
            stability: 100.0,
            source: "cloudflare".to_string(),
            status: "passed".to_string(),
            tested_at: "2026-11-30 10:00:00".to_string(),
            download_stability: 0.0,
            retested_at: String::new(),
            previous_speed_mb_s: None,
            speed_delta_pct: None,
            retest_status: String::new(),
            retest_count: 0,
        }
    }

    #[test]
    fn scan_result_serde_camel_case_is_compatible() {
        let json = serde_json::to_value(sample_result()).unwrap();
        assert_eq!(json["scanId"], "scan-1");
        assert_eq!(json["regionName"], "日本");
        assert_eq!(json["speedMbS"], 7.86);
        assert_eq!(json["speedMbps"], 62.88);
        assert_eq!(json["testedAt"], "2026-11-30 10:00:00");
        assert!(json.get("speed_mb_s").is_none());
    }

    #[test]
    fn scan_request_defaults_download_top_to_thirty() {
        let json = serde_json::json!({
            "regions": ["jp"],
            "perRegionTop": 20,
            "port": 443,
            "concurrency": 64,
            "latencyLimitMs": 1500.0,
            "speedLimitMbS": 1.0,
            "downloadSeconds": 10,
            "minDownloadBytes": 3145728,
            "latencyRounds": 4,
            "stabilityRounds": 0,
            "downloadThreads": 4,
            "smartSupplement": true,
            "maxCandidates": 1024,
            "downloadUrl": null
        });
        let request: ScanRequest = serde_json::from_value(json).unwrap();
        assert_eq!(request.download_top_per_region, 30);
        assert!(request.source_filter.is_empty());
    }

    #[test]
    fn export_defaults_remain_windows_compatible() {
        let options = ExportOptions::default();
        assert_eq!(options.format, "txt");
        assert_eq!(options.region, "all");
        assert!(options.include_speed);
        assert!(!options.include_latency);
        assert!(options.include_city);
        assert!(!options.include_colo);
        assert!(!options.include_source);
    }

    #[test]
    fn default_settings_pass_shared_validation() {
        assert!(validate_settings(&AppSettings::default()).is_ok());
    }

    #[test]
    fn shared_settings_validation_rejects_out_of_range_values() {
        let cases: Vec<Box<dyn Fn(&mut AppSettings)>> = vec![
            Box::new(|settings| settings.default_port = 0),
            Box::new(|settings| settings.concurrency = 0),
            Box::new(|settings| settings.concurrency = 513),
            Box::new(|settings| settings.per_region_top = 0),
            Box::new(|settings| settings.per_region_top = 501),
            Box::new(|settings| settings.download_top_per_region = 2001),
            Box::new(|settings| settings.download_threads = 0),
            Box::new(|settings| settings.download_threads = 33),
            Box::new(|settings| settings.download_seconds = 1),
            Box::new(|settings| settings.download_seconds = 61),
            Box::new(|settings| settings.min_download_bytes = 65535),
            Box::new(|settings| settings.latency_limit_ms = 0.0),
            Box::new(|settings| settings.latency_limit_ms = f64::NAN),
            Box::new(|settings| settings.speed_limit_mb_s = f64::INFINITY),
            Box::new(|settings| settings.tcp_timeout_ms = 99),
            Box::new(|settings| settings.tcp_timeout_ms = 60_001),
            Box::new(|settings| settings.https_timeout_ms = 99),
            Box::new(|settings| settings.https_timeout_ms = 60_001),
            Box::new(|settings| settings.latency_rounds = 0),
            Box::new(|settings| settings.latency_rounds = 11),
            Box::new(|settings| settings.stability_rounds = 6),
            Box::new(|settings| settings.ui_scale = "2.6".to_string()),
            Box::new(|settings| settings.ui_scale = "nan".to_string()),
        ];
        for mutate in cases {
            let mut settings = AppSettings::default();
            mutate(&mut settings);
            assert!(
                validate_settings(&settings).is_err(),
                "invalid settings unexpectedly passed: {:?}",
                settings
            );
        }
    }

    #[test]
    fn shared_settings_validation_enforces_https_urls() {
        let mut settings = AppSettings::default();
        settings.download_url = "http://speed.cloudflare.com/__down".to_string();
        assert!(validate_settings(&settings)
            .unwrap_err()
            .contains("HTTPS"));

        settings.download_url = "  https://speed.cloudflare.com/__down  ".to_string();
        settings.backup_download_url = "  ".to_string();
        normalize_settings(&mut settings);
        assert_eq!(settings.download_url, "https://speed.cloudflare.com/__down");
        assert!(settings.backup_download_url.is_empty());
        assert!(validate_settings(&settings).is_ok());

        settings.backup_download_url = "ftp://example.com/file".to_string();
        assert!(validate_settings(&settings).is_err());
        settings.backup_download_url = "https://".to_string();
        assert!(validate_settings(&settings).is_err());
    }

    #[test]
    fn boundary_values_are_accepted() {
        let mut settings = AppSettings::default();
        settings.concurrency = 1;
        settings.per_region_top = 500;
        settings.download_top_per_region = 0;
        settings.download_threads = 32;
        settings.download_seconds = 60;
        settings.min_download_bytes = 65536;
        settings.tcp_timeout_ms = 100;
        settings.https_timeout_ms = 60_000;
        settings.latency_rounds = 10;
        settings.stability_rounds = 0;
        settings.ui_scale = "2.5".to_string();
        settings.backup_download_url.clear();
        assert!(validate_settings(&settings).is_ok());
    }
}
