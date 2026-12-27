use crate::models::{ScanProgress, ScanRequest, ScanResult};
use crate::region::REGION_ORDER;
use crate::scoring::score_for;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

const MAX_HTTPS_PROBE_CONCURRENCY: usize = 24;
const MAX_STABILITY_PROBE_CONCURRENCY: usize = 12;

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ScanLogEvent {
    pub scan_id: String,
    pub time: String,
    pub level: String,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct ScanOutcome {
    pub scan_id: String,
    pub status: String,
    pub count: usize,
    pub reference_count: usize,
    pub message: String,
}

pub trait ScanObserver: Send + Sync {
    fn on_progress(&self, progress: ScanProgress);
    fn on_log(&self, event: ScanLogEvent);
    fn on_finished(&self, outcome: ScanOutcome);
}

pub trait ScanHandle: Send + Sync {
    fn cancel(&self);
    fn pause(&self);
    fn resume(&self);
}

#[derive(Debug, Clone, Default)]
pub struct ScanControl {
    cancel: Arc<AtomicBool>,
    paused: Arc<AtomicBool>,
}

impl ScanControl {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn cancel(&self) {
        self.cancel.store(true, Ordering::Relaxed);
    }

    pub fn pause(&self) {
        self.paused.store(true, Ordering::Relaxed);
    }

    pub fn resume(&self) {
        self.paused.store(false, Ordering::Relaxed);
    }

    pub fn is_cancelled(&self) -> bool {
        self.cancel.load(Ordering::Relaxed)
    }

    pub fn is_paused(&self) -> bool {
        self.paused.load(Ordering::Relaxed)
    }

    pub fn cancellation_flag(&self) -> Arc<AtomicBool> {
        self.cancel.clone()
    }

    pub fn paused_flag(&self) -> Arc<AtomicBool> {
        self.paused.clone()
    }
}

impl ScanHandle for ScanControl {
    fn cancel(&self) {
        ScanControl::cancel(self);
    }

    fn pause(&self) {
        ScanControl::pause(self);
    }

    fn resume(&self) {
        ScanControl::resume(self);
    }
}

pub fn selected_regions(request: &ScanRequest) -> Vec<String> {
    if request.regions.iter().any(|region| region == "all") {
        REGION_ORDER
            .iter()
            .map(|region| (*region).to_string())
            .collect()
    } else {
        request
            .regions
            .iter()
            .filter(|region| REGION_ORDER.contains(&region.as_str()))
            .cloned()
            .collect()
    }
}

/// HTTPS/colo/延迟阶段的最大并发。
///
/// 该阶段复用同一节点 pinned 连接，请求体仅数百字节；在用户配置的并发范围
/// 内按一半扩展并设置上限，避免固定 10 并发让万级候选长时间排队，同时防止
/// 同时建立过多 TLS 连接干扰延迟采样。
pub fn https_probe_concurrency(configured: usize) -> usize {
    let configured = configured.max(1);
    (configured / 2)
        .clamp(1, MAX_HTTPS_PROBE_CONCURRENCY)
        .min(configured)
}

/// 稳定性复测阶段每个节点仅执行少量真实 HTTPS 请求，可按配置并发适度放大，
/// 不改变每轮请求次数、成功率口径或超时预算。
pub fn stability_probe_concurrency(configured: usize) -> usize {
    let configured = configured.max(1);
    (configured / 4)
        .clamp(1, MAX_STABILITY_PROBE_CONCURRENCY)
        .min(configured)
}

#[derive(Debug, Clone, PartialEq)]
pub struct DownloadCandidateRef {
    pub group: String,
    pub latency_ms: f64,
}

/// Pure move-only extraction of the Windows download-shortlist loop:
/// preferred regions in user order, then global, then unknown; each group is
/// sorted by TCP average latency and truncated to the configured limit.
pub fn select_download_candidates(
    candidates: &[DownloadCandidateRef],
    selected_regions: &[String],
    top_per_group: usize,
) -> Vec<usize> {
    let mut by_group: HashMap<String, Vec<usize>> = HashMap::new();
    for (index, candidate) in candidates.iter().enumerate() {
        by_group
            .entry(candidate.group.clone())
            .or_default()
            .push(index);
    }
    let mut group_keys = selected_regions.to_vec();
    if by_group.contains_key("global") {
        group_keys.push("global".to_string());
    }
    if by_group.contains_key("unknown") {
        group_keys.push("unknown".to_string());
    }
    let mut jobs = Vec::new();
    for key in group_keys {
        let Some(indices) = by_group.get_mut(&key) else {
            continue;
        };
        indices.sort_by(|left, right| {
            candidates[*left]
                .latency_ms
                .partial_cmp(&candidates[*right].latency_ms)
                .unwrap_or(std::cmp::Ordering::Equal)
        });
        let take = if top_per_group == 0 {
            indices.len()
        } else {
            indices.len().min(top_per_group)
        };
        jobs.extend(indices.iter().take(take).copied());
    }
    jobs
}

pub fn sort_by_score_desc<T>(items: &mut [T], score: impl Fn(&T) -> f64) {
    items.sort_by(|left, right| {
        score(right)
            .partial_cmp(&score(left))
            .unwrap_or(std::cmp::Ordering::Equal)
    });
}

#[derive(Debug, Clone, PartialEq)]
pub struct RankDecision {
    pub id: String,
    pub rank: usize,
}

pub fn rank_formal_results(
    results: &[ScanResult],
    per_region_top: usize,
    speed_limit_mb_s: f64,
) -> Vec<RankDecision> {
    let mut decisions = Vec::new();
    let mut keys = Vec::<String>::new();
    for result in results {
        if !keys.iter().any(|key| key == &result.region) {
            keys.push(result.region.clone());
        }
    }
    for key in keys {
        let mut group: Vec<&ScanResult> = results
            .iter()
            .filter(|result| result.region == key && result.status == "passed")
            .collect();
        sort_by_score_desc(&mut group, |result| {
            score_for(
                result.speed_mb_s,
                result.latency,
                result.loss,
                speed_limit_mb_s,
            )
        });
        let quota = if REGION_ORDER.contains(&key.as_str()) {
            per_region_top.max(1)
        } else {
            usize::MAX
        };
        for (index, result) in group.into_iter().take(quota).enumerate() {
            decisions.push(RankDecision {
                id: result.ip.clone(),
                rank: index + 1,
            });
        }
    }
    decisions
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::models::ScanResult;

    fn result(ip: &str, region: &str, speed: f64, latency: f64, loss: f64) -> ScanResult {
        ScanResult {
            id: 0,
            scan_id: "scan".to_string(),
            rank: 0,
            ip: ip.to_string(),
            port: 443,
            region: region.to_string(),
            region_name: region.to_string(),
            colo: String::new(),
            latency,
            jitter: 0.0,
            speed_mb_s: speed,
            speed_mbps: speed * 8.0,
            loss,
            stability: 100.0,
            source: "test".to_string(),
            status: "passed".to_string(),
            tested_at: String::new(),
            download_stability: 0.0,
            retested_at: String::new(),
            previous_speed_mb_s: None,
            speed_delta_pct: None,
            retest_status: String::new(),
            retest_count: 0,
        }
    }

    #[test]
    fn selected_regions_filters_all_to_the_frozen_order() {
        let request = ScanRequest {
            regions: vec!["all".to_string(), "de".to_string()],
            per_region_top: 20,
            download_top_per_region: 30,
            port: 443,
            concurrency: 64,
            latency_limit_ms: 1500.0,
            speed_limit_mb_s: 1.0,
            download_seconds: 10,
            min_download_bytes: 3 * 1024 * 1024,
            latency_rounds: 4,
            stability_rounds: 0,
            download_threads: 4,
            smart_supplement: true,
            max_candidates: 1024,
            source_filter: Vec::new(),
            download_url: None,
        };
        assert_eq!(
            selected_regions(&request),
            REGION_ORDER
                .iter()
                .map(|value| value.to_string())
                .collect::<Vec<_>>()
        );
    }

    #[test]
    fn download_shortlist_is_per_group_and_latency_first() {
        let candidates = vec![
            DownloadCandidateRef {
                group: "jp".to_string(),
                latency_ms: 120.0,
            },
            DownloadCandidateRef {
                group: "jp".to_string(),
                latency_ms: 30.0,
            },
            DownloadCandidateRef {
                group: "jp".to_string(),
                latency_ms: 80.0,
            },
            DownloadCandidateRef {
                group: "global".to_string(),
                latency_ms: 200.0,
            },
            DownloadCandidateRef {
                group: "global".to_string(),
                latency_ms: 10.0,
            },
            DownloadCandidateRef {
                group: "unknown".to_string(),
                latency_ms: 50.0,
            },
        ];
        let selected = vec!["jp".to_string()];
        let jobs = select_download_candidates(&candidates, &selected, 2);
        assert_eq!(jobs, vec![1, 2, 4, 3, 5]);
    }

    #[test]
    fn unselected_preferred_colo_is_grouped_into_global_download_shortlist() {
        let selected_hk = vec!["hk".to_string()];
        let nrt_region = crate::region::region_for_any_colo("NRT").expect("NRT region");
        let group = crate::region::effective_region_group(nrt_region, &selected_hk).to_string();
        assert_eq!(group, "global");

        let candidates = vec![DownloadCandidateRef {
            group,
            latency_ms: 45.0,
        }];
        let jobs = select_download_candidates(&candidates, &selected_hk, 1);
        assert_eq!(jobs, vec![0]);
    }

    #[test]
    fn formal_ranking_uses_score_order_and_region_quota() {
        let rows = vec![
            result("jp-1", "jp", 1.0, 100.0, 0.0),
            result("jp-2", "jp", 5.0, 10.0, 0.0),
            result("jp-3", "jp", 9.0, 0.0, 0.0),
            result("de-1", "de", 2.0, 20.0, 0.0),
            result("de-2", "de", 4.0, 10.0, 0.0),
        ];
        let ranked = rank_formal_results(&rows, 2, 1.0);
        assert_eq!(ranked[0].id, "jp-3");
        assert_eq!(ranked[1].id, "jp-2");
        assert_eq!(ranked[2].id, "de-2");
        assert_eq!(ranked[3].id, "de-1");
        assert_eq!(ranked.len(), 4);
    }

    #[test]
    fn control_pause_resume_cancel_are_independent() {
        let control = ScanControl::new();
        let paused = control.paused_flag();
        control.pause();
        assert!(control.is_paused());
        assert!(paused.load(Ordering::Relaxed));
        assert!(!control.is_cancelled());
        control.resume();
        assert!(!control.is_paused());
        assert!(!paused.load(Ordering::Relaxed));
        control.cancel();
        assert!(control.is_cancelled());
    }

    #[test]
    fn probe_concurrency_scales_without_exceeding_configured_limit() {
        assert_eq!(https_probe_concurrency(0), 1);
        assert_eq!(https_probe_concurrency(1), 1);
        assert_eq!(https_probe_concurrency(8), 4);
        assert_eq!(https_probe_concurrency(64), 24);
        assert_eq!(https_probe_concurrency(512), 24);

        assert_eq!(stability_probe_concurrency(0), 1);
        assert_eq!(stability_probe_concurrency(1), 1);
        assert_eq!(stability_probe_concurrency(16), 4);
        assert_eq!(stability_probe_concurrency(64), 12);
        assert_eq!(stability_probe_concurrency(512), 12);
    }
}
