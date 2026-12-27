uniffi::setup_scaffolding!();

mod engine;

pub use engine::{
    ExportFileDto, ExportOptionsDto, HistoryDto, ImportResultDto, MikasaEngine, RetestOutcomeDto,
    ScanResultDto, ScanSession, TestRoundDto,
};

use mikasa_core::models::{ExportOptions, ScanRequest};
use mikasa_core::platform::PlatformPaths;
use mikasa_core::region::{region_for_any_colo, REGION_ORDER};
use mikasa_core::{score_for, AppSettings, CoreError};
use std::path::PathBuf;
use std::sync::Arc;

#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum FfiError {
    #[error("{detail}")]
    Validation { detail: String },
    #[error("{detail}")]
    NotFound { detail: String },
    #[error("{detail}")]
    NotImplemented { detail: String },
    #[error("{detail}")]
    Internal { detail: String },
}

impl From<CoreError> for FfiError {
    fn from(error: CoreError) -> Self {
        match error {
            CoreError::Validation(detail) => Self::Validation { detail },
            CoreError::NotFound(detail) => Self::NotFound { detail },
            CoreError::Io(detail) | CoreError::Internal(detail) => Self::Internal { detail },
            CoreError::NotImplemented(detail) => Self::NotImplemented { detail },
        }
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct CoreInfo {
    pub version: String,
    pub region_order: Vec<String>,
    pub scan_executor_wired: bool,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ScanConfigDto {
    pub regions: Vec<String>,
    pub per_region_top: u32,
    pub download_top_per_region: u32,
    pub port: u16,
    pub concurrency: u32,
    pub latency_limit_ms: f64,
    pub speed_limit_mb_s: f64,
    pub download_seconds: u64,
    pub min_download_bytes: u64,
    pub latency_rounds: u32,
    pub stability_rounds: u32,
    pub download_threads: u32,
    pub smart_supplement: bool,
    pub max_candidates: u32,
    pub source_filter: Vec<String>,
    pub download_url: Option<String>,
}

impl ScanConfigDto {
    fn into_core_request(self) -> Result<ScanRequest, FfiError> {
        if self.port == 0 {
            return Err(FfiError::Validation {
                detail: "测试端口必须大于 0".to_string(),
            });
        }
        if self.concurrency == 0 {
            return Err(FfiError::Validation {
                detail: "并发数量必须大于 0".to_string(),
            });
        }
        Ok(ScanRequest {
            regions: self.regions,
            per_region_top: self.per_region_top as usize,
            download_top_per_region: self.download_top_per_region as usize,
            port: self.port,
            concurrency: self.concurrency as usize,
            latency_limit_ms: self.latency_limit_ms,
            speed_limit_mb_s: self.speed_limit_mb_s,
            download_seconds: self.download_seconds,
            min_download_bytes: self.min_download_bytes,
            latency_rounds: self.latency_rounds.clamp(1, 255) as u8,
            stability_rounds: self.stability_rounds.clamp(0, 255) as u8,
            download_threads: self.download_threads as usize,
            smart_supplement: self.smart_supplement,
            max_candidates: self.max_candidates as usize,
            source_filter: self.source_filter,
            download_url: self.download_url,
        })
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ProgressEventDto {
    pub scan_id: String,
    pub status: String,
    pub phase: String,
    pub message: String,
    pub tested: u64,
    pub total: u64,
    pub passed: u64,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct LogEventDto {
    pub scan_id: String,
    pub time: String,
    pub level: String,
    pub message: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct FinishedEventDto {
    pub scan_id: String,
    pub status: String,
    pub count: u64,
    pub reference_count: u64,
    pub message: String,
}

#[uniffi::export(callback_interface)]
pub trait FfiScanObserver: Send + Sync {
    fn on_progress(&self, progress: ProgressEventDto);
    fn on_log(&self, event: LogEventDto);
    fn on_finished(&self, outcome: FinishedEventDto);
}

#[derive(uniffi::Object)]
pub struct UnixPlatformPathsContract;

#[uniffi::export]
impl UnixPlatformPathsContract {
    #[uniffi::constructor]
    pub fn new() -> Arc<Self> {
        Arc::new(Self)
    }

    pub fn data_dir(&self) -> String {
        self.paths().data_dir().to_string_lossy().to_string()
    }

    pub fn default_export_dir(&self) -> String {
        self.paths()
            .default_export_dir()
            .to_string_lossy()
            .to_string()
    }

    pub fn default_backup_dir(&self) -> String {
        self.paths()
            .default_backup_dir()
            .to_string_lossy()
            .to_string()
    }

    pub fn scan_log_dir(&self) -> String {
        self.paths().scan_log_dir().to_string_lossy().to_string()
    }
}

impl UnixPlatformPathsContract {
    fn paths(&self) -> UnixPaths {
        UnixPaths
    }
}

struct UnixPaths;

impl PlatformPaths for UnixPaths {
    fn data_dir(&self) -> PathBuf {
        PathBuf::from(".mikasa-optimizer")
    }

    fn default_export_dir(&self) -> PathBuf {
        PathBuf::from("exports")
    }

    fn default_backup_dir(&self) -> PathBuf {
        PathBuf::from("backups")
    }

    fn scan_log_dir(&self) -> PathBuf {
        self.data_dir().join("logs")
    }
}

#[uniffi::export]
pub fn core_info() -> CoreInfo {
    CoreInfo {
        version: mikasa_core::version().to_string(),
        region_order: REGION_ORDER
            .iter()
            .map(|value| (*value).to_string())
            .collect(),
        scan_executor_wired: true,
    }
}

#[uniffi::export]
pub fn default_scan_config() -> ScanConfigDto {
    let settings = AppSettings::default();
    ScanConfigDto {
        regions: REGION_ORDER
            .iter()
            .map(|value| (*value).to_string())
            .collect(),
        per_region_top: settings.per_region_top as u32,
        download_top_per_region: settings.download_top_per_region as u32,
        port: settings.default_port,
        concurrency: settings.concurrency as u32,
        latency_limit_ms: settings.latency_limit_ms,
        speed_limit_mb_s: settings.speed_limit_mb_s,
        download_seconds: settings.download_seconds,
        min_download_bytes: settings.min_download_bytes,
        latency_rounds: settings.latency_rounds as u32,
        stability_rounds: settings.stability_rounds as u32,
        download_threads: settings.download_threads as u32,
        smart_supplement: settings.smart_supplement,
        max_candidates: settings.max_candidates as u32,
        source_filter: Vec::new(),
        download_url: Some(settings.download_url),
    }
}

#[uniffi::export]
pub fn score_node(speed_mb_s: f64, latency_ms: f64, loss_pct: f64, speed_limit_mb_s: f64) -> f64 {
    score_for(speed_mb_s, latency_ms, loss_pct, speed_limit_mb_s)
}

#[uniffi::export]
pub fn region_for_colo_code(colo: String) -> Option<String> {
    region_for_any_colo(&colo).map(str::to_string)
}

#[uniffi::export]
pub fn region_catalog() -> Vec<String> {
    engine::region_catalog()
}

#[uniffi::export]
pub fn default_export_options() -> ExportOptionsDto {
    let options = ExportOptions::default();
    ExportOptionsDto {
        format: options.format,
        region: options.region,
        per_region_limit: options.per_region_limit as u32,
        min_speed_mb_s: options.min_speed_mb_s,
        max_latency_ms: options.max_latency_ms,
        include_speed: options.include_speed,
        include_latency: options.include_latency,
        include_city: options.include_city,
        include_colo: options.include_colo,
        include_source: options.include_source,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ffi_exposes_the_frozen_version_and_region_order() {
        let info = core_info();
        assert_eq!(info.version, "1.2.0");
        assert_eq!(
            info.region_order,
            vec!["hk", "tw", "jp", "sg", "kr", "fr", "us"]
        );
        assert!(info.scan_executor_wired);
    }

    #[test]
    fn ffi_score_uses_the_same_formula() {
        assert!((score_node(10.0, 100.0, 0.0, 1.0) - 92.5).abs() < 1e-9);
    }

    #[test]
    fn ffi_exposes_full_region_catalog_in_canonical_order() {
        let catalog = region_catalog();
        assert_eq!(catalog.len(), 136);
        assert!(catalog[0].starts_with("hk|香港|"));
        assert!(catalog.iter().any(|item| item.starts_with("de|德国|")));
        assert!(catalog.iter().any(|item| item.starts_with("bd|孟加拉国|")));
    }

    #[test]
    fn imported_candidates_persist_and_deduplicate() {
        let dir = std::env::temp_dir().join(format!(
            "mikasa-ffi-test-{}",
            std::process::id() as u64 + 17
        ));
        let _ = std::fs::remove_dir_all(&dir);
        let engine = MikasaEngine::new(dir.to_string_lossy().to_string());
        let first = engine
            .import_text("1.1.1.1:443\n1.1.1.1:443\n".to_string(), 443, None, "test".to_string())
            .unwrap();
        assert_eq!(first.added, 1);
        assert_eq!(first.duplicates, 0);
        let second = engine
            .import_text("1.1.1.1:443\n".to_string(), 443, None, "other".to_string())
            .unwrap();
        assert_eq!(second.added, 0);
        assert_eq!(second.duplicates, 1);
        assert_eq!(second.total, 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn engine_settings_validation_matches_shared_rules() {
        let dir = std::env::temp_dir().join(format!(
            "mikasa-ffi-settings-test-{}",
            std::process::id() as u64 + 31
        ));
        let _ = std::fs::remove_dir_all(&dir);
        let engine = MikasaEngine::new(dir.to_string_lossy().to_string());

        let mut settings: AppSettings =
            serde_json::from_str(&engine.get_settings_json().unwrap()).unwrap();
        settings.concurrency = 0;
        let error = engine
            .set_settings_json(serde_json::to_string(&settings).unwrap())
            .unwrap_err();
        assert!(error.to_string().contains("并发"));

        let mut settings: AppSettings =
            serde_json::from_str(&engine.get_settings_json().unwrap()).unwrap();
        settings.download_seconds = 61;
        assert!(engine
            .set_settings_json(serde_json::to_string(&settings).unwrap())
            .is_err());

        let mut settings: AppSettings =
            serde_json::from_str(&engine.get_settings_json().unwrap()).unwrap();
        settings.download_url = " http://speed.cloudflare.com/__down ".to_string();
        assert!(engine
            .set_settings_json(serde_json::to_string(&settings).unwrap())
            .is_err());

        let mut settings: AppSettings =
            serde_json::from_str(&engine.get_settings_json().unwrap()).unwrap();
        settings.download_url = " https://speed.cloudflare.com/__down ".to_string();
        settings.download_seconds = 60;
        settings.download_threads = 32;
        engine
            .set_settings_json(serde_json::to_string(&settings).unwrap())
            .expect("valid settings should save");
        let stored: AppSettings =
            serde_json::from_str(&engine.get_settings_json().unwrap()).unwrap();
        assert_eq!(
            stored.download_url,
            "https://speed.cloudflare.com/__down"
        );
        assert_eq!(stored.download_seconds, 60);
        assert_eq!(stored.download_threads, 32);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
