pub mod candidates;
pub mod db;
pub mod error;
pub mod export;
pub mod models;
pub mod platform;
pub mod region;
pub mod retest;
pub mod scan;
pub mod scoring;
pub mod speed_source;
pub mod speedtest;

pub const CORE_VERSION: &str = env!("CARGO_PKG_VERSION");

pub fn version() -> &'static str {
    CORE_VERSION
}

pub use error::CoreError;
pub use models::*;
pub use region::{
    all_region_options, colo_city, effective_region_group, global_region_for_colo,
    global_region_options, group_for_region, is_known_region, node_display_name, region_colos,
    region_flag, region_for_any_colo, region_for_colo, region_key_for_code, region_name,
    region_options, region_sort_position, RegionInfo, GLOBAL_REGION_ORDER, REGION_ORDER,
};
pub use scoring::score_for;
