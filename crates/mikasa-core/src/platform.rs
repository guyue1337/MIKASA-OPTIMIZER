use crate::scan::ScanLogEvent;
use crate::CoreError;
use std::path::{Path, PathBuf};
use std::sync::Arc;

pub trait PlatformPaths: Send + Sync {
    fn data_dir(&self) -> PathBuf;
    fn default_export_dir(&self) -> PathBuf;
    fn default_backup_dir(&self) -> PathBuf;
    fn scan_log_dir(&self) -> PathBuf;
}

pub trait SecretStore: Send + Sync {
    fn get(&self, account: &str) -> Result<Option<String>, CoreError>;
    fn set(&self, account: &str, value: &str) -> Result<(), CoreError>;
    fn delete(&self, account: &str) -> Result<(), CoreError>;
}

pub trait NetworkHintProvider: Send + Sync {
    fn proxy_hint(&self) -> String;
}

pub trait ExternalOpener: Send + Sync {
    fn open_url(&self, url: &str) -> Result<(), CoreError>;
    fn open_dir(&self, path: &Path) -> Result<(), CoreError>;
}

pub trait ScanLogger: Send + Sync {
    fn log(&self, event: &ScanLogEvent);
}

pub struct PlatformServices {
    pub paths: Arc<dyn PlatformPaths>,
    pub secrets: Arc<dyn SecretStore>,
    pub network_hints: Arc<dyn NetworkHintProvider>,
    pub opener: Arc<dyn ExternalOpener>,
    pub scan_logger: Arc<dyn ScanLogger>,
}
