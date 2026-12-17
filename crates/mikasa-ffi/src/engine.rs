use crate::{FfiError, FfiScanObserver, LogEventDto, ProgressEventDto, ScanConfigDto};
use futures_util::stream::{self, StreamExt};
use mikasa_core::candidates::parse_candidate_text;
use mikasa_core::export::{
    build_export_files_from_results, build_github_files_from_results, ExportFile,
};
use mikasa_core::models::{AppSettings, Candidate, ExportOptions, ScanRequest, ScanResult};
use mikasa_core::region::{
    colo_city, effective_region_group, node_display_name, region_flag, region_for_any_colo,
    region_name, REGION_ORDER,
};
use mikasa_core::scan::{select_download_candidates, DownloadCandidateRef, ScanControl};
use mikasa_core::score_for;
use mikasa_core::speed_source;
use mikasa_core::speedtest::{self, DownloadProbe, LatencyProbe, TraceProbe};
use serde::{Deserialize, Serialize};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

static NEXT_SCAN_ID: AtomicU64 = AtomicU64::new(1);

#[derive(Clone, Debug, uniffi::Record)]
pub struct ImportResultDto {
    pub added: u32,
    pub duplicates: u32,
    pub total: u32,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ScanResultDto {
    pub ip: String,
    pub port: u16,
    pub region: String,
    pub region_name: String,
    pub city: String,
    pub colo: String,
    pub latency_ms: f64,
    pub jitter_ms: f64,
    pub speed_mb_s: f64,
    pub speed_mbps: f64,
    pub loss_pct: f64,
    pub stability: f64,
    pub source: String,
    pub status: String,
    pub tested_at: String,
    pub rank: u32,
    pub score: f64,
}

#[derive(Clone, Debug, Serialize, Deserialize, uniffi::Record)]
pub struct HistoryDto {
    pub scan_id: String,
    pub started_at: String,
    pub finished_at: String,
    pub status: String,
    pub tested: u32,
    pub passed: u32,
    pub avg_latency_ms: f64,
    pub avg_speed_mb_s: f64,
    pub regions: Vec<String>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ExportFileDto {
    pub name: String,
    pub content: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct EngineCandidate {
    ip: String,
    port: u16,
    sources: Vec<String>,
    initial_region: String,
    first_seen: String,
    last_seen: String,
    last_colo: String,
    last_latency: Option<f64>,
    last_speed_mb_s: Option<f64>,
    last_status: String,
}

struct EngineState {
    data_dir: PathBuf,
    settings: AppSettings,
    candidates: Vec<EngineCandidate>,
    results: Vec<ScanResult>,
    history: Vec<HistoryDto>,
}

#[derive(Clone)]
struct Verified {
    candidate: EngineCandidate,
    region: String,
    group: String,
    trace: TraceProbe,
    latency: LatencyProbe,
    download: Option<DownloadProbe>,
    stability: f64,
    below_limit: bool,
    score: f64,
}

#[derive(uniffi::Object)]
pub struct MikasaEngine {
    state: Arc<Mutex<EngineState>>,
    runtime: Arc<tokio::runtime::Runtime>,
}

#[uniffi::export]
impl MikasaEngine {
    #[uniffi::constructor]
    pub fn new(data_dir: String) -> Arc<Self> {
        let dir = if data_dir.trim().is_empty() {
            PathBuf::from(".mikasa-optimizer")
        } else {
            PathBuf::from(data_dir)
        };
        let _ = std::fs::create_dir_all(&dir);
        let state = EngineState::load(dir);
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("mikasa-scan")
            .enable_all()
            .build()
            .expect("create tokio runtime");
        Arc::new(Self {
            state: Arc::new(Mutex::new(state)),
            runtime: Arc::new(runtime),
        })
    }

    pub fn data_dir(&self) -> String {
        self.state
            .lock()
            .map(|state| state.data_dir.to_string_lossy().to_string())
            .unwrap_or_default()
    }

    pub fn candidate_count(&self) -> u32 {
        self.state
            .lock()
            .map(|state| state.candidates.len() as u32)
            .unwrap_or(0)
    }

    pub fn source_counts_json(&self) -> Result<String, FfiError> {
        let state = self.lock_state()?;
        let mut counts: std::collections::BTreeMap<String, u32> = std::collections::BTreeMap::new();
        for candidate in &state.candidates {
            for source in &candidate.sources {
                *counts.entry(source.clone()).or_default() += 1;
            }
        }
        serde_json::to_string(&counts).map_err(|error| FfiError::Internal {
            detail: error.to_string(),
        })
    }

    pub fn import_text(
        &self,
        text: String,
        port: u16,
        region: Option<String>,
        source: String,
    ) -> Result<ImportResultDto, FfiError> {
        if port == 0 {
            return Err(FfiError::Validation {
                detail: "端口必须大于 0".to_string(),
            });
        }
        let region = region.unwrap_or_else(|| "unknown".to_string());
        let seeds = parse_candidate_text(&text, port, &source, &region);
        let now = now_text();
        let mut state = self.lock_state()?;
        let mut added = 0u32;
        let mut duplicates = 0u32;
        for seed in seeds {
            if let Some(existing) = state
                .candidates
                .iter_mut()
                .find(|candidate| candidate.ip == seed.ip && candidate.port == seed.port)
            {
                duplicates += 1;
                existing.last_seen = now.clone();
                if !existing.sources.iter().any(|value| value == &seed.source) {
                    existing.sources.push(seed.source);
                }
                if existing.initial_region == "unknown" && seed.region != "unknown" {
                    existing.initial_region = seed.region;
                }
                continue;
            }
            state.candidates.push(EngineCandidate {
                ip: seed.ip,
                port: seed.port,
                sources: vec![seed.source],
                initial_region: seed.region,
                first_seen: now.clone(),
                last_seen: now.clone(),
                last_colo: String::new(),
                last_latency: None,
                last_speed_mb_s: None,
                last_status: String::new(),
            });
            added += 1;
        }
        let total = state.candidates.len() as u32;
        state.persist();
        Ok(ImportResultDto {
            added,
            duplicates,
            total,
        })
    }

    pub fn clear_candidates(&self) -> Result<u32, FfiError> {
        let mut state = self.lock_state()?;
        let removed = state.candidates.len() as u32;
        state.candidates.clear();
        state.persist();
        Ok(removed)
    }

    pub fn get_settings_json(&self) -> Result<String, FfiError> {
        let state = self.lock_state()?;
        serde_json::to_string(&state.settings).map_err(|error| FfiError::Internal {
            detail: error.to_string(),
        })
    }

    pub fn set_settings_json(&self, json: String) -> Result<String, FfiError> {
        let mut settings: AppSettings =
            serde_json::from_str(&json).map_err(|error| FfiError::Validation {
                detail: format!("设置格式无效: {error}"),
            })?;
        mikasa_core::normalize_settings(&mut settings);
        mikasa_core::validate_settings(&settings)
            .map_err(|detail| FfiError::Validation { detail })?;
        let mut state = self.lock_state()?;
        state.settings = settings;
        state.persist();
        serde_json::to_string(&state.settings).map_err(|error| FfiError::Internal {
            detail: error.to_string(),
        })
    }

    pub fn results(&self) -> Result<Vec<ScanResultDto>, FfiError> {
        let state = self.lock_state()?;
        let mut rows: Vec<(usize, ScanResultDto)> = state
            .results
            .iter()
            .map(|result| {
                let score = score_for(
                    result.speed_mb_s,
                    result.latency,
                    result.loss,
                    state.settings.speed_limit_mb_s,
                );
                (0, result_to_dto(result, score))
            })
            .collect();
        rows.sort_by(|left, right| {
            right
                .1
                .score
                .partial_cmp(&left.1.score)
                .unwrap_or(std::cmp::Ordering::Equal)
        });
        Ok(rows.into_iter().map(|(_, row)| row).collect())
    }

    pub fn history(&self) -> Result<Vec<HistoryDto>, FfiError> {
        let state = self.lock_state()?;
        Ok(state.history.clone())
    }

    pub fn clear_history(&self) -> Result<(), FfiError> {
        let mut state = self.lock_state()?;
        state.history.clear();
        state.persist();
        Ok(())
    }

    pub fn delete_scan(&self, scan_id: String) -> Result<(), FfiError> {
        let mut state = self.lock_state()?;
        state.history.retain(|row| row.scan_id != scan_id);
        state.results.retain(|row| row.scan_id != scan_id);
        state.persist();
        Ok(())
    }

    pub fn build_export(&self, options: ExportOptionsDto) -> Result<Vec<ExportFileDto>, FfiError> {
        let state = self.lock_state()?;
        let core_options = options.into_core();
        let files = build_export_files_from_results(&state.results, &core_options)?;
        Ok(files.into_iter().map(file_to_dto).collect())
    }

    pub fn build_github_files(
        &self,
        options: ExportOptionsDto,
        split_regions: bool,
    ) -> Result<Vec<ExportFileDto>, FfiError> {
        let state = self.lock_state()?;
        let core_options = options.into_core();
        let files = build_github_files_from_results(&state.results, &core_options, split_regions)?;
        Ok(files.into_iter().map(file_to_dto).collect())
    }

    pub fn start_scan(
        self: Arc<Self>,
        config: ScanConfigDto,
        observer: Box<dyn FfiScanObserver>,
    ) -> Result<Arc<ScanSession>, FfiError> {
        let request = config.into_core_request()?;
        let scan_id = format!(
            "android-scan-{}",
            NEXT_SCAN_ID.fetch_add(1, Ordering::Relaxed)
        );
        let candidates = {
            let state = self.lock_state()?;
            select_scan_candidates(&state, &request)
        };
        if candidates.is_empty() {
            return Err(FfiError::Validation {
                detail: "候选池为空，请先在 IP 来源中导入或刷新节点".to_string(),
            });
        }
        let regions = selected_regions(&request);
        if regions.is_empty() {
            return Err(FfiError::Validation {
                detail: "请选择至少一个目标地区".to_string(),
            });
        }
        let control = ScanControl::new();
        let observer = Arc::new(Mutex::new(observer));
        let session = Arc::new(ScanSession {
            scan_id: scan_id.clone(),
            control: control.clone(),
            observer: observer.clone(),
        });
        let runtime = self.runtime.clone();
        let engine = self.clone();
        let started = now_text();
        runtime.spawn(async move {
            let outcome = engine
                .run_scan(
                    scan_id.clone(),
                    request,
                    regions,
                    candidates,
                    control.clone(),
                    observer.clone(),
                    started,
                )
                .await;
            match outcome {
                Ok(()) => {}
                Err(detail) => {
                    emit_log(&observer, &scan_id, "error", &detail);
                    emit_progress(
                        &observer,
                        &ProgressEventDto {
                            scan_id: scan_id.clone(),
                            status: "failed".to_string(),
                            phase: "failed".to_string(),
                            message: detail.clone(),
                            tested: 0,
                            total: 0,
                            passed: 0,
                        },
                    );
                    if let Ok(mut observer) = observer.lock() {
                        observer.on_finished(crate::FinishedEventDto {
                            scan_id,
                            status: "failed".to_string(),
                            count: 0,
                            reference_count: 0,
                            message: detail,
                        });
                    }
                }
            }
        });
        Ok(session)
    }
}

impl MikasaEngine {
    fn lock_state(&self) -> Result<std::sync::MutexGuard<'_, EngineState>, FfiError> {
        self.state.lock().map_err(|error| FfiError::Internal {
            detail: format!("引擎状态锁失败: {error}"),
        })
    }

    #[allow(clippy::too_many_arguments)]
    async fn run_scan(
        &self,
        scan_id: String,
        request: ScanRequest,
        regions: Vec<String>,
        candidates: Vec<EngineCandidate>,
        control: ScanControl,
        observer: Arc<Mutex<Box<dyn FfiScanObserver>>>,
        started_at: String,
    ) -> Result<(), String> {
        let settings = self
            .state
            .lock()
            .map(|state| state.settings.clone())
            .unwrap_or_default();
        let total_candidates = candidates.len();
        let mut progress = ProgressEventDto {
            scan_id: scan_id.clone(),
            status: "running".to_string(),
            phase: "tcp".to_string(),
            message: format!(
                "正在测试 TCP 连通性：{} 个候选，端口 {}",
                total_candidates, request.port
            ),
            tested: 0,
            total: total_candidates as u64,
            passed: 0,
        };
        emit_progress(&observer, &progress);
        emit_log(
            &observer,
            &scan_id,
            "info",
            &format!(
                "开始扫描：{} 个候选，目标地区 {}，并发 {}，端口 {}",
                total_candidates,
                regions
                    .iter()
                    .map(|key| region_name(key))
                    .collect::<Vec<_>>()
                    .join("、"),
                request.concurrency,
                request.port
            ),
        );

        // Phase 1: TCP reachability.
        let tcp_conc = request.concurrency.clamp(1, 256);
        let tcp_timeout = settings.tcp_timeout_ms;
        let tcp_candidates = candidates.clone();
        let pause_for_tcp = control.paused_flag();
        let cancel_for_tcp = control.cancellation_flag();
        let mut tcp_stream = stream::iter(tcp_candidates.into_iter().map(move |candidate| {
            let paused = pause_for_tcp.clone();
            let cancellation = cancel_for_tcp.clone();
            async move {
                if wait_while_paused_flag(&paused, &cancellation).await {
                    return (
                        candidate,
                        speedtest::TcpProbe {
                            error: "扫描已取消".to_string(),
                            ..Default::default()
                        },
                    );
                }
                let probe = match speedtest::parse_ip(&candidate.ip) {
                    Ok(ip) => speedtest::tcp_probe(ip, candidate.port, tcp_timeout).await,
                    Err(error) => speedtest::TcpProbe {
                        error,
                        ..Default::default()
                    },
                };
                (candidate, probe)
            }
        }))
        .buffer_unordered(tcp_conc);
        let mut tcp_ok: Vec<EngineCandidate> = Vec::new();
        let mut done = 0usize;
        let cancel_for_tcp_loop = control.cancellation_flag();
        loop {
            let (candidate, probe) =
                match next_or_cancel(&mut tcp_stream, &cancel_for_tcp_loop).await {
                    NextOrCancel::Item(item) => item,
                    NextOrCancel::Cancelled | NextOrCancel::Ended => break,
                };
            done += 1;
            if probe.ok {
                tcp_ok.push(candidate);
                progress.passed = tcp_ok.len() as u64;
            }
            progress.tested = done as u64;
            progress.total = total_candidates as u64;
            if done % 25 == 0 || done == total_candidates {
                progress.message = format!(
                    "TCP 连通性：{}/{}，通过 {}",
                    done,
                    total_candidates,
                    tcp_ok.len()
                );
                emit_progress(&observer, &progress);
                emit_log(
                    &observer,
                    &scan_id,
                    "info",
                    &format!("TCP 进度 {done}/{total_candidates}，通过 {}", tcp_ok.len()),
                );
            }
        }
        if control.is_cancelled() {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                done,
                &started_at,
                &regions,
            );
        }
        if tcp_ok.is_empty() {
            if control.is_cancelled() {
                return finish_cancelled(
                    &self.state,
                    &observer,
                    &scan_id,
                    &progress,
                    done,
                    &started_at,
                    &regions,
                );
            }
            return Err("TCP 连通性测试无可用目标，请检查网络或更换 IP 来源".to_string());
        }
        emit_log(
            &observer,
            &scan_id,
            "success",
            &format!("TCP 测试完成：{}/{} 可连接", tcp_ok.len(), total_candidates),
        );
        if wait_while_paused_flag(&control.paused_flag(), &control.cancellation_flag()).await {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                done,
                &started_at,
                &regions,
            );
        }

        // Phase 2: HTTPS / colo / multi-round latency.
        progress.phase = "https".to_string();
        progress.tested = 0;
        progress.total = tcp_ok.len() as u64;
        progress.passed = 0;
        progress.message = "正在验证 HTTPS 与 Cloudflare colo".to_string();
        emit_progress(&observer, &progress);
        let probe_conc = (request.concurrency / 8).clamp(1, 10);
        let cancel_for_probe = control.cancellation_flag();
        let pause_for_probe = control.paused_flag();
        let https_timeout = settings.https_timeout_ms;
        let rounds = request.latency_rounds.clamp(1, 10);
        let total_https = tcp_ok.len();
        let mut https_stream = stream::iter(tcp_ok.into_iter().map(move |candidate| {
            let cancellation = cancel_for_probe.clone();
            let paused = pause_for_probe.clone();
            async move {
                if wait_while_paused_flag(&paused, &cancellation).await {
                    return (candidate, TraceProbe::default(), LatencyProbe::default());
                }
                let ip = match speedtest::parse_ip(&candidate.ip) {
                    Ok(ip) => ip,
                    Err(error) => {
                        return (
                            candidate,
                            TraceProbe {
                                error,
                                ..Default::default()
                            },
                            LatencyProbe::default(),
                        )
                    }
                };
                let trace = match tokio::select! {
                    biased;
                    _ = wait_cancelled_flag(cancellation.clone()) => None,
                    result = speedtest::trace_probe(ip, candidate.port, https_timeout) => Some(result),
                } {
                    Some(result) => result,
                    None => {
                        return (
                            candidate,
                            TraceProbe::default(),
                            LatencyProbe::default(),
                        )
                    }
                };
                if !trace.ok {
                    return (candidate, trace, LatencyProbe::default());
                }
                let latency = match tokio::select! {
                    biased;
                    _ = wait_cancelled_flag(cancellation) => None,
                    result = speedtest::real_ping_probe_with_initial(
                        ip,
                        candidate.port,
                        rounds,
                        https_timeout,
                        Some(trace.elapsed_ms),
                    ) => Some(result),
                } {
                    Some(result) => result,
                    None => LatencyProbe::default(),
                };
                (candidate, trace, latency)
            }
        }))
        .buffer_unordered(probe_conc);
        let mut verified: Vec<Verified> = Vec::new();
        done = 0;
        let cancel_for_https_loop = control.cancellation_flag();
        loop {
            let (candidate, trace, latency) =
                match next_or_cancel(&mut https_stream, &cancel_for_https_loop).await {
                    NextOrCancel::Item(item) => item,
                    NextOrCancel::Cancelled | NextOrCancel::Ended => break,
                };
            done += 1;
            if trace.ok {
                if let Some(key) = region_for_any_colo(&trace.colo) {
                    let group = effective_region_group(key, &regions).to_string();
                    if latency.ok {
                        let within_limit = request.latency_limit_ms <= 0.0
                            || latency.avg_ms <= request.latency_limit_ms;
                        verified.push(Verified {
                            candidate: candidate.clone(),
                            region: key.to_string(),
                            group,
                            trace: trace.clone(),
                            latency: latency.clone(),
                            download: None,
                            stability: (100.0 - latency.loss_pct).clamp(0.0, 100.0),
                            below_limit: !within_limit,
                            score: 0.0,
                        });
                        emit_log(
                            &observer,
                            &scan_id,
                            if within_limit { "success" } else { "info" },
                            &format!(
                                "{}:{} → {} {} · 真连接 {:.1} ms · 抖动 {:.1} ms · 丢包 {:.0}%{}",
                                candidate.ip,
                                candidate.port,
                                trace.colo,
                                node_display_name(key, &trace.colo),
                                latency.avg_ms,
                                latency.jitter_ms,
                                latency.loss_pct,
                                if within_limit {
                                    String::new()
                                } else {
                                    format!(
                                        " · 超出延迟上限 {:.0} ms，仅展示不导出",
                                        request.latency_limit_ms
                                    )
                                }
                            ),
                        );
                    } else {
                        emit_log(
                            &observer,
                            &scan_id,
                            "warn",
                            &format!(
                                "{}:{} → {} 延迟测试失败：{}/{} 轮成功",
                                candidate.ip,
                                candidate.port,
                                trace.colo,
                                latency.success,
                                latency.attempts
                            ),
                        );
                    }
                } else {
                    emit_log(
                        &observer,
                        &scan_id,
                        "warn",
                        &format!(
                            "{}:{} colo {} 无法识别国家/地区，已跳过",
                            candidate.ip, candidate.port, trace.colo
                        ),
                    );
                }
            } else {
                emit_log(
                    &observer,
                    &scan_id,
                    "warn",
                    &format!(
                        "{}:{} HTTPS/trace 失败：{}",
                        candidate.ip, candidate.port, trace.error
                    ),
                );
            }
            progress.tested = done as u64;
            progress.total = total_https as u64;
            progress.passed = verified.len() as u64;
            if done % 20 == 0 || done == total_https {
                progress.message = format!(
                    "HTTPS/colo/延迟：{}/{}，通过 {}",
                    done,
                    total_https,
                    verified.len()
                );
                emit_progress(&observer, &progress);
            }
        }
        if control.is_cancelled() {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                done,
                &started_at,
                &regions,
            );
        }
        if wait_while_paused_flag(&control.paused_flag(), &control.cancellation_flag()).await {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                done,
                &started_at,
                &regions,
            );
        }
        if verified.is_empty() {
            emit_log(
                &observer,
                &scan_id,
                "warn",
                "没有任何候选通过 Cloudflare HTTPS/colo 识别。请确认网络未被代理或 VPN 劫持，并优先使用 443 端口候选。",
            );
        }

        // Phase 3: download tests for per-region latency shortlist.
        let refs: Vec<DownloadCandidateRef> = verified
            .iter()
            .map(|item| DownloadCandidateRef {
                group: item.group.clone(),
                latency_ms: item.latency.avg_ms,
            })
            .collect();
        let jobs = select_download_candidates(&refs, &regions, request.download_top_per_region);
        let total_downloads = jobs.len();
        if total_downloads == 0 {
            if control.is_cancelled() {
                return finish_cancelled(
                    &self.state,
                    &observer,
                    &scan_id,
                    &progress,
                    done,
                    &started_at,
                    &regions,
                );
            }
            return Err(
                "没有候选完成多轮真连接延迟测试或对应地区未勾选，因此无下载测速对象。请勾选目标地区后重试。"
                    .to_string(),
            );
        }
        progress.phase = "download".to_string();
        progress.total = total_downloads as u64;
        progress.tested = 0;
        progress.passed = 0;
        progress.message = format!("正在执行真实下载测速（{total_downloads} 个候选）");
        emit_progress(&observer, &progress);
        let duration = request.download_seconds.clamp(2, 60);
        let min_bytes = request.min_download_bytes.max(64 * 1024);
        let (download_url, backup_url) =
            resolve_download_urls(&settings, request.download_url.clone()).await;
        let download_conc = request.download_threads.clamp(1, 32);
        emit_log(
            &observer,
            &scan_id,
            "info",
            &format!(
                "测速源：主地址={}，备用地址={}，下载并发={}",
                if download_url.is_empty() {
                    "缺失"
                } else {
                    "就绪"
                },
                if backup_url.is_empty() {
                    "未配置"
                } else {
                    "就绪"
                },
                download_conc
            ),
        );
        let download_snapshot = verified.clone();
        let pause_for_download = control.paused_flag();
        let cancel_for_download = control.cancellation_flag();
        let mut download_stream = stream::iter(jobs.into_iter().map(move |index| {
            let item = download_snapshot[index].clone();
            let primary = download_url.clone();
            let backup = backup_url.clone();
            let paused = pause_for_download.clone();
            let cancellation = cancel_for_download.clone();
            async move {
                if wait_while_paused_flag(&paused, &cancellation).await {
                    return (
                        index,
                        DownloadProbe {
                            error: "扫描已取消".to_string(),
                            ..Default::default()
                        },
                        String::new(),
                    );
                }
                let ip = match speedtest::parse_ip(&item.candidate.ip) {
                    Ok(ip) => ip,
                    Err(error) => {
                        return (
                            index,
                            DownloadProbe {
                                error,
                                ..Default::default()
                            },
                            String::new(),
                        )
                    }
                };
                let first = speedtest::download_probe(
                    ip,
                    item.candidate.port,
                    &primary,
                    duration,
                    min_bytes,
                )
                .await;
                if first.ok
                    || backup.trim().is_empty()
                    || backup == primary
                    || cancellation.load(Ordering::Relaxed)
                {
                    (index, first, String::new())
                } else {
                    let second = speedtest::download_probe(
                        ip,
                        item.candidate.port,
                        &backup,
                        duration,
                        min_bytes,
                    )
                    .await;
                    (index, second, "backup".to_string())
                }
            }
        }))
        .buffer_unordered(download_conc);
        done = 0;
        let mut passed = 0usize;
        let cancel_for_download_loop = control.cancellation_flag();
        loop {
            let (index, probe, via) =
                match next_or_cancel(&mut download_stream, &cancel_for_download_loop).await {
                    NextOrCancel::Item(item) => item,
                    NextOrCancel::Cancelled | NextOrCancel::Ended => break,
                };
            done += 1;
            if probe.ok && probe.mb_s >= request.speed_limit_mb_s {
                passed += 1;
                verified[index].download = Some(probe.clone());
                emit_log(
                    &observer,
                    &scan_id,
                    "success",
                    &format!(
                        "{}:{} 下载完成 · {:.2} MB/s ({:.1} Mbps) · {:.1} MB / {:.1}s",
                        verified[index].candidate.ip,
                        verified[index].candidate.port,
                        probe.mb_s,
                        probe.mbps,
                        probe.bytes as f64 / 1_000_000.0,
                        probe.seconds
                    ),
                );
                if !via.is_empty() {
                    emit_log(
                        &observer,
                        &scan_id,
                        "info",
                        "主测速地址未成功，已自动切换备用地址",
                    );
                }
            } else {
                if probe.ok {
                    verified[index].download = Some(probe.clone());
                }
                emit_log(
                    &observer,
                    &scan_id,
                    "warn",
                    &format!(
                        "{}:{} 下载未通过：{} ({:.2} MB/s)",
                        verified[index].candidate.ip,
                        verified[index].candidate.port,
                        if probe.error.is_empty() {
                            "速度低于阈值"
                        } else {
                            &probe.error
                        },
                        probe.mb_s
                    ),
                );
            }
            progress.tested = done as u64;
            progress.total = total_downloads as u64;
            progress.passed = passed as u64;
            progress.message = format!("真实下载测速：{done}/{total_downloads}，通过 {passed}");
            if done % 2 == 0 || done == total_downloads {
                emit_progress(&observer, &progress);
            }
        }
        if control.is_cancelled() {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                done,
                &started_at,
                &regions,
            );
        }
        if wait_while_paused_flag(&control.paused_flag(), &control.cancellation_flag()).await {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                done,
                &started_at,
                &regions,
            );
        }

        // Phase 3.5: optional IP stability re-test. Only shortlisted entries
        // whose download completed (including speed_below references) are probed.
        if request.stability_rounds > 0 {
            let mut by_region: std::collections::HashMap<String, Vec<usize>> =
                std::collections::HashMap::new();
            let mut stability_regions: Vec<String> = Vec::new();
            for (index, item) in verified.iter().enumerate() {
                if item.download.as_ref().map(|probe| probe.ok).unwrap_or(false) {
                    if !stability_regions
                        .iter()
                        .any(|key| key == &item.region)
                    {
                        stability_regions.push(item.region.clone());
                    }
                    by_region.entry(item.region.clone()).or_default().push(index);
                }
            }
            let mut stability_jobs: Vec<usize> = Vec::new();
            for key in &stability_regions {
                if let Some(indices) = by_region.get_mut(key) {
                    indices.sort_by(|left, right| {
                        let left_speed = verified[*left]
                            .download
                            .as_ref()
                            .map(|probe| probe.mb_s)
                            .unwrap_or(0.0);
                        let right_speed = verified[*right]
                            .download
                            .as_ref()
                            .map(|probe| probe.mb_s)
                            .unwrap_or(0.0);
                        right_speed
                            .partial_cmp(&left_speed)
                            .unwrap_or(std::cmp::Ordering::Equal)
                    });
                    let take = (request.per_region_top.max(1) as usize + 4).min(indices.len());
                    stability_jobs.extend(indices.iter().take(take).cloned());
                }
            }
            let total_stability = stability_jobs.len();
            if total_stability > 0 {
                progress.phase = "stability".to_string();
                progress.total = total_stability as u64;
                progress.tested = 0;
                progress.message = "正在复测 HTTPS 真连接稳定性".to_string();
                emit_progress(&observer, &progress);
                // 每个复测轮次执行 2 次真实 HTTPS 请求（参考 v2rayN RealPing
                // 的双请求取样节奏），并直接以真实请求成功率计算稳定性。
                let stability_attempts = request
                    .stability_rounds
                    .clamp(1, 5)
                    .saturating_mul(2);
                let stability_conc = ((request.concurrency / 10) as usize).clamp(1, 6);
                let snapshot = verified.clone();
                let cancel_for_stability = control.cancellation_flag();
                let pause_for_stability = control.paused_flag();
                let mut stability_stream = stream::iter(stability_jobs.into_iter().map(move |index| {
                    let item = snapshot[index].clone();
                    let cancellation = cancel_for_stability.clone();
                    let paused = pause_for_stability.clone();
                    async move {
                        if wait_while_paused_flag(&paused, &cancellation).await {
                            return (index, 0.0);
                        }
                        let ip = match speedtest::parse_ip(&item.candidate.ip) {
                            Ok(ip) => ip,
                            Err(_) => return (index, 0.0),
                        };
                        let probe = match tokio::select! {
                            biased;
                            _ = wait_cancelled_flag(cancellation) => None,
                            result = speedtest::real_ping_probe(
                                ip,
                                item.candidate.port,
                                stability_attempts,
                                https_timeout,
                            ) => Some(result),
                        } {
                            Some(result) => result,
                            None => return (index, 0.0),
                        };
                        (
                            index,
                            probe.success as f64 / probe.attempts.max(1) as f64 * 100.0,
                        )
                    }
                }))
                .buffer_unordered(stability_conc);
                let mut stability_done = 0usize;
                let cancel_for_stability_loop = control.cancellation_flag();
                loop {
                    let (index, stability) = match next_or_cancel(
                        &mut stability_stream,
                        &cancel_for_stability_loop,
                    )
                    .await
                    {
                        NextOrCancel::Item(item) => item,
                        NextOrCancel::Cancelled | NextOrCancel::Ended => break,
                    };
                    stability_done += 1;
                    verified[index].stability = stability;
                    progress.total = total_stability as u64;
                    progress.tested = stability_done as u64;
                    progress.message =
                        format!("真连接稳定性复测：{stability_done}/{total_stability}");
                    if stability_done % 3 == 0 || stability_done == total_stability {
                        emit_progress(&observer, &progress);
                    }
                }
                if control.is_cancelled() {
                    return finish_cancelled(
                        &self.state,
                        &observer,
                        &scan_id,
                        &progress,
                        stability_done,
                        &started_at,
                        &regions,
                    );
                }
                if wait_while_paused_flag(&control.paused_flag(), &control.cancellation_flag())
                    .await
                {
                    return finish_cancelled(
                        &self.state,
                        &observer,
                        &scan_id,
                        &progress,
                        stability_done,
                        &started_at,
                        &regions,
                    );
                }
                emit_log(
                    &observer,
                    &scan_id,
                    "success",
                    &format!("稳定性复测完成：{total_stability} 个候选"),
                );
            }
        }

        // Phase 4: build final results.
        if control.is_cancelled() {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                total_candidates,
                &started_at,
                &regions,
            );
        }
        if wait_while_paused_flag(&control.paused_flag(), &control.cancellation_flag()).await {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                total_candidates,
                &started_at,
                &regions,
            );
        }
        progress.phase = "finalize".to_string();
        progress.message = "正在计算评分、排序并保存结果".to_string();
        emit_progress(&observer, &progress);
        let mut final_results: Vec<ScanResult> = Vec::new();
        let mut region_keys: Vec<String> = Vec::new();
        for item in &verified {
            if item
                .download
                .as_ref()
                .map(|probe| probe.ok)
                .unwrap_or(false)
                && !region_keys.contains(&item.region)
            {
                region_keys.push(item.region.clone());
            }
        }
        let mut passed_count = 0usize;
        let mut below_count = 0usize;
        for key in &region_keys {
            let mut group: Vec<&Verified> = verified
                .iter()
                .filter(|item| {
                    item.region == *key
                        && item
                            .download
                            .as_ref()
                            .map(|probe| probe.ok)
                            .unwrap_or(false)
                })
                .collect();
            group.sort_by(|left, right| {
                right
                    .score
                    .partial_cmp(&left.score)
                    .unwrap_or(std::cmp::Ordering::Equal)
            });
            let quota = if REGION_ORDER.contains(&key.as_str()) {
                request.per_region_top.max(1)
            } else {
                usize::MAX
            };
            let mut taken = 0usize;
            for item in group {
                let download = item.download.as_ref().expect("download present");
                let speed_ok = download.mb_s >= request.speed_limit_mb_s;
                let compliant = !item.below_limit && speed_ok;
                if compliant && taken >= quota {
                    continue;
                }
                let status = if compliant {
                    taken += 1;
                    passed_count += 1;
                    "passed"
                } else if item.below_limit {
                    below_count += 1;
                    "latency_below"
                } else {
                    below_count += 1;
                    "speed_below"
                };
                final_results.push(ScanResult {
                    id: 0,
                    scan_id: scan_id.clone(),
                    rank: if status == "passed" { taken } else { 0 },
                    ip: item.candidate.ip.clone(),
                    port: item.candidate.port,
                    region: key.clone(),
                    region_name: node_display_name(key, &item.trace.colo),
                    colo: item.trace.colo.clone(),
                    latency: item.latency.avg_ms,
                    jitter: item.latency.jitter_ms,
                    speed_mb_s: download.mb_s,
                    speed_mbps: download.mbps,
                    loss: item.latency.loss_pct,
                    stability: item.stability,
                    source: item.candidate.sources.join("/"),
                    status: status.to_string(),
                    tested_at: now_text(),
                });
            }
        }
        final_results.sort_by(|left, right| {
            let left_score = score_for(
                left.speed_mb_s,
                left.latency,
                left.loss,
                request.speed_limit_mb_s,
            );
            let right_score = score_for(
                right.speed_mb_s,
                right.latency,
                right.loss,
                request.speed_limit_mb_s,
            );
            right_score
                .partial_cmp(&left_score)
                .unwrap_or(std::cmp::Ordering::Equal)
        });

        let finished_at = now_text();
        let avg_latency = if final_results.is_empty() {
            0.0
        } else {
            final_results.iter().map(|row| row.latency).sum::<f64>() / final_results.len() as f64
        };
        let avg_speed = if final_results.is_empty() {
            0.0
        } else {
            final_results.iter().map(|row| row.speed_mb_s).sum::<f64>() / final_results.len() as f64
        };
        if control.is_cancelled() {
            return finish_cancelled(
                &self.state,
                &observer,
                &scan_id,
                &progress,
                total_candidates,
                &started_at,
                &regions,
            );
        }

        {
            let mut state = self.state.lock().map_err(|error| error.to_string())?;
            for row in &final_results {
                if let Some(candidate) = state
                    .candidates
                    .iter_mut()
                    .find(|candidate| candidate.ip == row.ip && candidate.port == row.port)
                {
                    candidate.last_colo = row.colo.clone();
                    candidate.last_latency = Some(row.latency);
                    candidate.last_speed_mb_s = Some(row.speed_mb_s);
                    candidate.last_status = row.status.clone();
                    candidate.last_seen = finished_at.clone();
                }
            }
            state.results.retain(|row| row.scan_id != scan_id);
            state.results.extend(final_results.clone());
            state.history.insert(
                0,
                HistoryDto {
                    scan_id: scan_id.clone(),
                    started_at,
                    finished_at: finished_at.clone(),
                    status: "completed".to_string(),
                    tested: total_candidates as u32,
                    passed: passed_count as u32,
                    avg_latency_ms: avg_latency,
                    avg_speed_mb_s: avg_speed,
                    regions: regions.clone(),
                },
            );
            state.history.truncate(100);
            state.persist();
        }

        progress.status = "completed".to_string();
        progress.phase = "completed".to_string();
        progress.total = total_candidates as u64;
        progress.tested = progress.total;
        progress.passed = passed_count as u64;
        progress.message = if passed_count > 0 {
            format!(
                "优选完成：{passed_count} 个 IP 通过全部测试，另有 {below_count} 个已完成测速但未达延迟/速度标准（仅展示，不导出）"
            )
        } else if below_count > 0 {
            format!(
                "本轮没有 IP 达到全部标准；{below_count} 个 IP 已完成测速但未达标（仅展示，不导出）。可放宽延迟上限或降低最低速度后重试。"
            )
        } else {
            "本轮没有 IP 完成下载测速，未产生优选结果".to_string()
        };
        emit_progress(&observer, &progress);
        emit_log(
            &observer,
            &scan_id,
            "success",
            &format!(
                "扫描完成：正式结果 {passed_count} 个，参考结果 {below_count} 个，结果已写入本地数据"
            ),
        );
        if let Ok(mut observer) = observer.lock() {
            observer.on_finished(crate::FinishedEventDto {
                scan_id,
                status: "completed".to_string(),
                count: passed_count as u64,
                reference_count: below_count as u64,
                message: progress.message,
            });
        }
        Ok(())
    }
}

#[derive(uniffi::Object)]
pub struct ScanSession {
    scan_id: String,
    control: ScanControl,
    observer: Arc<Mutex<Box<dyn FfiScanObserver>>>,
}

#[uniffi::export]
impl ScanSession {
    pub fn scan_id(&self) -> String {
        self.scan_id.clone()
    }

    pub fn status(&self) -> String {
        if self.control.is_cancelled() {
            "cancelled".to_string()
        } else if self.control.is_paused() {
            "paused".to_string()
        } else {
            "running".to_string()
        }
    }

    pub fn pause(&self) {
        self.control.pause();
        emit_log(
            &self.observer,
            &self.scan_id,
            "info",
            "扫描已暂停，当前任务会等待继续或取消",
        );
    }

    pub fn resume(&self) {
        self.control.resume();
        emit_log(&self.observer, &self.scan_id, "info", "扫描已继续");
    }

    pub fn cancel(&self) {
        self.control.cancel();
        emit_log(
            &self.observer,
            &self.scan_id,
            "warn",
            "扫描已请求取消，正在停止任务",
        );
    }
}

impl EngineState {
    fn load(data_dir: PathBuf) -> Self {
        let settings = read_json::<AppSettings>(&data_dir.join("settings.json"))
            .unwrap_or_else(AppSettings::default);
        let candidates = read_json::<Vec<EngineCandidate>>(&data_dir.join("candidates.json"))
            .filter(|rows| !rows.is_empty())
            .unwrap_or_else(|| migrate_candidate_file(&data_dir));
        let results =
            read_json::<Vec<ScanResult>>(&data_dir.join("results.json")).unwrap_or_default();
        let history =
            read_json::<Vec<HistoryDto>>(&data_dir.join("history.json")).unwrap_or_default();
        Self {
            data_dir,
            settings,
            candidates,
            results,
            history,
        }
    }

    fn persist(&self) {
        let _ = write_json(&self.data_dir.join("settings.json"), &self.settings);
        let _ = write_json(&self.data_dir.join("candidates.json"), &self.candidates);
        let _ = write_json(&self.data_dir.join("results.json"), &self.results);
        let _ = write_json(&self.data_dir.join("history.json"), &self.history);
    }
}

fn migrate_candidate_file(data_dir: &Path) -> Vec<EngineCandidate> {
    // The Windows host stores richer SQLite rows. Android starts from its own
    // JSON store, so an empty or foreign file must never be interpreted as
    // fake candidates.
    if read_json::<Vec<Candidate>>(&data_dir.join("candidates.json")).is_some() {
        return Vec::new();
    }
    Vec::new()
}

fn read_json<T: for<'de> Deserialize<'de>>(path: &Path) -> Option<T> {
    let text = std::fs::read_to_string(path).ok()?;
    serde_json::from_str(&text).ok()
}

fn write_json<T: Serialize>(path: &Path, value: &T) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent)?;
    }
    let temporary = path.with_extension("tmp");
    std::fs::write(&temporary, serde_json::to_vec(value)?)?;
    std::fs::rename(temporary, path)
}

fn select_scan_candidates(state: &EngineState, request: &ScanRequest) -> Vec<EngineCandidate> {
    let mut pool: Vec<&EngineCandidate> = state
        .candidates
        .iter()
        .filter(|candidate| {
            request.source_filter.is_empty()
                || candidate
                    .sources
                    .iter()
                    .any(|source| request.source_filter.iter().any(|filter| filter == source))
        })
        .collect();
    pool.sort_by(
        |left, right| match (left.last_latency, right.last_latency) {
            (Some(a), Some(b)) => a.partial_cmp(&b).unwrap_or(std::cmp::Ordering::Equal),
            (Some(_), None) => std::cmp::Ordering::Less,
            (None, Some(_)) => std::cmp::Ordering::Greater,
            (None, None) => std::cmp::Ordering::Equal,
        },
    );
    let limit = if request.max_candidates == 0 {
        pool.len()
    } else {
        request.max_candidates
    };
    pool.into_iter().take(limit).cloned().collect()
}

async fn resolve_download_urls(
    settings: &AppSettings,
    request_url: Option<String>,
) -> (String, String) {
    let primary = if let Some(url) = request_url.filter(|value| !value.trim().is_empty()) {
        url
    } else if settings.speed_source == speed_source::SOURCE_AUTO {
        speed_source::resolve_auto(&settings.custom_speed_url)
            .await
            .1
    } else {
        speed_source::url_for(&settings.speed_source, &settings.custom_speed_url)
            .unwrap_or_else(|| settings.download_url.clone())
    };
    let backup = if settings.auto_switch_speed_source {
        match speed_source::resolve_backup(
            &settings.speed_source,
            &settings.backup_speed_source,
            &settings.custom_speed_url,
        )
        .await
        {
            Some((_key, url)) => url,
            None => settings.backup_download_url.clone(),
        }
    } else {
        settings.backup_download_url.clone()
    };
    let backup = if backup.trim().is_empty() || backup == primary {
        if settings.backup_download_url.trim().is_empty()
            || settings.backup_download_url == primary
        {
            String::new()
        } else {
            settings.backup_download_url.clone()
        }
    } else {
        backup
    };
    (primary, backup)
}

fn selected_regions(request: &ScanRequest) -> Vec<String> {
    if request.regions.iter().any(|region| region == "all") {
        return REGION_ORDER.iter().map(|key| key.to_string()).collect();
    }
    let mut regions = Vec::new();
    for region in &request.regions {
        if REGION_ORDER.contains(&region.as_str()) && !regions.contains(region) {
            regions.push(region.clone());
        }
    }
    regions
}

async fn wait_while_paused_flag(paused: &Arc<AtomicBool>, cancel: &Arc<AtomicBool>) -> bool {
    while paused.load(Ordering::Relaxed) {
        if cancel.load(Ordering::Relaxed) {
            return true;
        }
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
    cancel.load(Ordering::Relaxed)
}

enum NextOrCancel<T> {
    Item(T),
    Ended,
    Cancelled,
}

async fn next_or_cancel<S>(stream: &mut S, cancel: &Arc<AtomicBool>) -> NextOrCancel<S::Item>
where
    S: futures_util::Stream + Unpin,
{
    tokio::select! {
        biased;
        _ = wait_cancelled_flag(cancel.clone()) => NextOrCancel::Cancelled,
        item = stream.next() => match item {
            Some(item) => NextOrCancel::Item(item),
            None => NextOrCancel::Ended,
        },
    }
}

async fn wait_cancelled_flag(cancel: Arc<AtomicBool>) {
    while !cancel.load(Ordering::Relaxed) {
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
}

fn finish_cancelled(
    state: &Arc<Mutex<EngineState>>,
    observer: &Arc<Mutex<Box<dyn FfiScanObserver>>>,
    scan_id: &str,
    progress: &ProgressEventDto,
    tested: usize,
    started_at: &str,
    regions: &[String],
) -> Result<(), String> {
    if let Ok(mut state) = state.lock() {
        state.history.insert(
            0,
            HistoryDto {
                scan_id: scan_id.to_string(),
                started_at: started_at.to_string(),
                finished_at: now_text(),
                status: "cancelled".to_string(),
                tested: tested as u32,
                passed: 0,
                avg_latency_ms: 0.0,
                avg_speed_mb_s: 0.0,
                regions: regions.to_vec(),
            },
        );
        state.history.truncate(100);
        state.persist();
    }
    let event = ProgressEventDto {
        scan_id: scan_id.to_string(),
        status: "cancelled".to_string(),
        phase: "cancelled".to_string(),
        message: "扫描已取消".to_string(),
        tested: progress.tested,
        total: progress.total,
        passed: progress.passed,
    };
    emit_progress(observer, &event);
    emit_log(
        observer,
        scan_id,
        "warn",
        "扫描已由用户取消，未产生新的优选结果",
    );
    if let Ok(mut observer) = observer.lock() {
        observer.on_finished(crate::FinishedEventDto {
            scan_id: scan_id.to_string(),
            status: "cancelled".to_string(),
            count: 0,
            reference_count: 0,
            message: "扫描已取消".to_string(),
        });
    }
    Ok(())
}

fn emit_progress(observer: &Arc<Mutex<Box<dyn FfiScanObserver>>>, progress: &ProgressEventDto) {
    if let Ok(observer) = observer.lock() {
        observer.on_progress(progress.clone());
    }
}

fn emit_log(
    observer: &Arc<Mutex<Box<dyn FfiScanObserver>>>,
    scan_id: &str,
    level: &str,
    message: &str,
) {
    if let Ok(observer) = observer.lock() {
        observer.on_log(LogEventDto {
            scan_id: scan_id.to_string(),
            time: unix_millis().to_string(),
            level: level.to_string(),
            message: message.to_string(),
        });
    }
}

fn result_to_dto(result: &ScanResult, score: f64) -> ScanResultDto {
    ScanResultDto {
        ip: result.ip.clone(),
        port: result.port,
        region: result.region.clone(),
        region_name: result.region_name.clone(),
        city: colo_city(&result.colo).unwrap_or("").to_string(),
        colo: result.colo.clone(),
        latency_ms: result.latency,
        jitter_ms: result.jitter,
        speed_mb_s: result.speed_mb_s,
        speed_mbps: result.speed_mbps,
        loss_pct: result.loss,
        stability: result.stability,
        source: result.source.clone(),
        status: result.status.clone(),
        tested_at: result.tested_at.clone(),
        rank: result.rank as u32,
        score,
    }
}

fn file_to_dto(file: ExportFile) -> ExportFileDto {
    ExportFileDto {
        name: file.name,
        content: file.content,
    }
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct ExportOptionsDto {
    pub format: String,
    pub region: String,
    pub per_region_limit: u32,
    pub min_speed_mb_s: f64,
    pub max_latency_ms: f64,
    pub include_speed: bool,
    pub include_latency: bool,
    pub include_city: bool,
    pub include_colo: bool,
    pub include_source: bool,
}

impl ExportOptionsDto {
    fn into_core(self) -> ExportOptions {
        ExportOptions {
            scan_id: String::new(),
            directory: String::new(),
            format: self.format,
            region: self.region,
            per_region_limit: self.per_region_limit as usize,
            min_speed_mb_s: self.min_speed_mb_s,
            max_latency_ms: self.max_latency_ms,
            include_speed: self.include_speed,
            include_latency: self.include_latency,
            include_city: self.include_city,
            include_colo: self.include_colo,
            include_source: self.include_source,
        }
    }
}

fn now_text() -> String {
    let millis = unix_millis();
    let seconds = (millis / 1000) as i64;
    chrono::DateTime::from_timestamp(seconds, 0)
        .unwrap_or_else(|| chrono::DateTime::from_timestamp(0, 0).expect("epoch"))
        .with_timezone(&chrono::Local)
        .format("%Y-%m-%d %H:%M:%S")
        .to_string()
}

fn unix_millis() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| duration.as_millis() as u64)
        .unwrap_or_default()
}

pub fn region_catalog() -> Vec<String> {
    REGION_ORDER
        .iter()
        .map(|key| format!("{}|{}|{}", key, region_name(key), region_flag(key)))
        .collect()
}
