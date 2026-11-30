use crate::models::{ScanHistoryRow, ScanResult};
use crate::CoreError;

pub trait ResultRepository: Send + Sync {
    fn latest_scan_id(&self) -> Result<Option<String>, CoreError>;
    fn list_results(&self, scan_id: &str, region: &str) -> Result<Vec<ScanResult>, CoreError>;
    fn get_scan(&self, scan_id: &str) -> Result<Option<ScanHistoryRow>, CoreError>;
}
