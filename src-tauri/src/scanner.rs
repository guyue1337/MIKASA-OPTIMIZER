use crate::{db, models::*, speedtest, AppState};
use chrono::Local;
use futures_util::stream::{self, StreamExt};
use serde::Serialize;
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;
use tauri::{AppHandle, Emitter, Manager};

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
struct LogEvent {
    scan_id: String,
    time: String,
    level: String,
    message: String,
}

#[derive(Clone)]
struct Verified {
    candidate: Candidate,
    region: String,
    /// 下载候选分组：首选地区使用其 key；其他已知地区归入 global；未知地区保持 unknown
    group: String,
    trace: speedtest::TraceProbe,
    latency: speedtest::LatencyProbe,
    download: Option<speedtest::DownloadProbe>,
    stability: f64,
    score: f64,
    /// 延迟测试成功但超过用户设置的延迟上限：可展示、可下载测速，但不进入正式导出
    below_limit: bool,
}

fn candidate_stat_key(candidate: &Candidate) -> String {
    mikasa_core::region_key_for_code(candidate.initial_region.trim())
        .unwrap_or("unknown")
        .to_string()
}

fn ensure_region_stat(progress: &mut ScanProgress, key: &str) {
    if progress.region_stats.iter().any(|stat| stat.key == key) {
        return;
    }
    progress.region_stats.push(RegionStats {
        key: key.to_string(),
        name: region_name(key).to_string(),
        flag: region_flag(key).to_string(),
        ..Default::default()
    });
    progress
        .region_stats
        .sort_by_key(|stat| mikasa_core::region_sort_position(&stat.key));
}

fn selected_regions(req: &ScanRequest) -> Vec<String> {
    let core_request = mikasa_core::models::ScanRequest {
        regions: req.regions.clone(),
        per_region_top: req.per_region_top,
        download_top_per_region: req.download_top_per_region,
        port: req.port,
        concurrency: req.concurrency,
        latency_limit_ms: req.latency_limit_ms,
        speed_limit_mb_s: req.speed_limit_mb_s,
        download_seconds: req.download_seconds,
        min_download_bytes: req.min_download_bytes,
        latency_rounds: req.latency_rounds,
        stability_rounds: req.stability_rounds,
        download_threads: req.download_threads,
        smart_supplement: req.smart_supplement,
        max_candidates: req.max_candidates,
        source_filter: req.source_filter.clone(),
        download_url: req.download_url.clone(),
    };
    mikasa_core::scan::selected_regions(&core_request)
}

fn log(app: &AppHandle, state: &AppState, scan_id: &str, level: &str, message: &str) {
    let evt = LogEvent {
        scan_id: scan_id.to_string(),
        time: Local::now().format("%H:%M:%S").to_string(),
        level: level.to_string(),
        message: message.to_string(),
    };
    let _ = app.emit("scan-log", evt);
    if let Ok(dir) = app.path().app_data_dir() {
        let log_dir = dir.join("logs");
        let _ = std::fs::create_dir_all(&log_dir);
        let line = format!(
            "[{}] [{}] {}\n",
            Local::now().format("%Y-%m-%d %H:%M:%S"),
            level.to_uppercase(),
            message
        );
        use std::io::Write;
        if let Ok(mut f) = std::fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(log_dir.join(format!("scan-{scan_id}.log")))
        {
            let _ = f.write_all(line.as_bytes());
        }
    }
    let _ = state;
}

fn emit_progress(app: &AppHandle, progress: &Arc<Mutex<ScanProgress>>, state: &AppState) {
    let snapshot = progress
        .lock()
        .map(|p| {
            let mut snapshot = p.clone();
            if snapshot.status == "running" || snapshot.status == "paused" {
                snapshot.status = if state.paused.load(Ordering::Relaxed) {
                    "paused"
                } else {
                    "running"
                }
                .to_string();
            }
            snapshot
        })
        .unwrap_or_default();
    if let Ok(mut last) = state.last_progress.lock() {
        *last = Some(snapshot.clone());
    }
    let _ = app.emit("scan-progress", snapshot);
}

fn is_cancelled(cancel: &Arc<AtomicBool>) -> bool {
    cancel.load(Ordering::Relaxed)
}

async fn wait_cancelled_flag(cancel: Arc<AtomicBool>) {
    while !cancel.load(Ordering::Relaxed) {
        tokio::time::sleep(Duration::from_millis(50)).await;
    }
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

/// 等待流中的下一项，同时响应取消；取消分支胜出后外层会 drop 整个流，
/// 从而中止所有已经并发派发的 TCP/HTTPS/下载请求。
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

/// 在阶段循环之间响应暂停：暂停期间不拉取新的测试任务，已经发出的请求会自然完成。
/// 返回 true 表示等待期间收到了取消请求。
async fn wait_while_paused(
    app: &AppHandle,
    state: &AppState,
    progress: &Arc<Mutex<ScanProgress>>,
    cancel: &Arc<AtomicBool>,
    scan_id: &str,
) -> bool {
    if !state.paused.load(Ordering::Relaxed) {
        return false;
    }
    {
        if let Ok(mut p) = progress.lock() {
            p.status = "paused".to_string();
            p.message = "任务已暂停，点击「继续」恢复扫描".to_string();
        }
        emit_progress(app, progress, state);
        log(
            app,
            state,
            scan_id,
            "warn",
            "扫描已暂停：等待当前测试项完成后不再派发新任务",
        );
    }
    loop {
        if is_cancelled(cancel) {
            return true;
        }
        if !state.paused.load(Ordering::Relaxed) {
            if let Ok(mut p) = progress.lock() {
                if p.status == "paused" {
                    p.status = "running".to_string();
                    p.message = "任务已继续".to_string();
                }
            }
            emit_progress(app, progress, state);
            log(app, state, scan_id, "info", "扫描已继续");
            return false;
        }
        tokio::time::sleep(Duration::from_millis(250)).await;
    }
}

fn save_candidate_status(
    state: &AppState,
    candidate: &Candidate,
    status: &str,
    latency: Option<f64>,
    speed: Option<f64>,
    loss: Option<f64>,
    stability: Option<f64>,
    colo: &str,
) {
    if let Ok(conn) = state.db.lock() {
        let _ = db::update_candidate_test(
            &conn,
            &candidate.ip,
            candidate.port,
            status,
            latency,
            speed,
            loss,
            stability,
            colo,
        );
    }
}

fn score_for(v: &Verified, speed_limit: f64) -> f64 {
    mikasa_core::scoring::score_for(
        v.download.as_ref().map(|d| d.mb_s).unwrap_or(0.0),
        v.latency.avg_ms,
        v.latency.loss_pct,
        speed_limit,
    )
}

/// 下载请求只要完整成功就保留为参考候选（速度不足标记为 speed_below），
/// 与 Android FFI 保持同一语义，供稳定性复测和最终参考结果使用。
fn record_download_probe(
    verified: &mut Verified,
    probe: &speedtest::DownloadProbe,
    speed_limit_mb_s: f64,
) -> &'static str {
    if probe.ok {
        verified.download = Some(probe.clone());
        if probe.mb_s >= speed_limit_mb_s {
            "download_ok"
        } else {
            "speed_below"
        }
    } else {
        "download_failed"
    }
}

fn select_download_jobs(
    verified: &[Verified],
    regions: &[String],
    top_per_group: usize,
) -> Vec<usize> {
    let candidates: Vec<mikasa_core::scan::DownloadCandidateRef> = verified
        .iter()
        .map(|item| mikasa_core::scan::DownloadCandidateRef {
            group: item.group.clone(),
            latency_ms: item.latency.avg_ms,
        })
        .collect();
    mikasa_core::scan::select_download_candidates(&candidates, regions, top_per_group)
}

pub async fn run_scan(
    app: AppHandle,
    state: AppState,
    scan_id: String,
    req: ScanRequest,
    cancel: Arc<AtomicBool>,
) -> Result<(), String> {
    let settings = state.settings.lock().map(|s| s.clone()).unwrap_or_default();
    let regions = selected_regions(&req);
    if regions.is_empty() {
        return Err("请选择至少一个目标地区".to_string());
    }
    let candidates = {
        let conn = state
            .db
            .lock()
            .map_err(|e| format!("读取候选池失败: {e}"))?;
        db::get_candidates_for_scan(&conn, &req)?
    };
    if candidates.is_empty() {
        return Err("候选池为空，请先导入 IP 来源".to_string());
    }
    let mut stat_keys = regions.clone();
    for candidate in &candidates {
        stat_keys.push(candidate_stat_key(candidate));
    }
    stat_keys.push("unknown".to_string());
    stat_keys.sort_by_key(|key| mikasa_core::region_sort_position(key));
    stat_keys.dedup();
    let mut initial_stats = Vec::new();
    for key in &stat_keys {
        let mut stat = RegionStats {
            key: key.clone(),
            name: region_name(key).to_string(),
            flag: region_flag(key).to_string(),
            ..Default::default()
        };
        stat.candidates = candidates
            .iter()
            .filter(|candidate| candidate_stat_key(candidate) == *key)
            .count();
        initial_stats.push(stat);
    }
    let progress = Arc::new(Mutex::new(ScanProgress {
        scan_id: scan_id.clone(),
        status: "running".to_string(),
        phase: "tcp".to_string(),
        message: "正在测试 TCP 连通性".to_string(),
        total: candidates.len(),
        region_stats: initial_stats,
        started_at: db::now_text(),
        ..Default::default()
    }));
    emit_progress(&app, &progress, &state);
    log(
        &app,
        &state,
        &scan_id,
        "info",
        &format!(
            "开始扫描：{} 个深度测试候选（按历史真实成绩、地区配额与新节点探索综合选取，不按导入顺序截断）；目标地区 {}，并发 {}，端口 {}",
            candidates.len(),
            regions.iter().map(|k| region_name(k)).collect::<Vec<_>>().join("、"),
            req.concurrency,
            req.port
        ),
    );

    // Phase 1: TCP reachability
    let tcp_conc = req.concurrency.clamp(1, 256);
    let tcp_timeout = settings.tcp_timeout_ms;
    let pause_for_tcp = state.paused.clone();
    let cancel_for_tcp = cancel.clone();
    let mut tcp_ok: Vec<Candidate> = Vec::new();
    let mut tcp_stream = stream::iter(candidates.clone().into_iter().map(move |c| {
        let paused = pause_for_tcp.clone();
        let cancellation = cancel_for_tcp.clone();
        async move {
            if wait_while_paused_flag(&paused, &cancellation).await {
                return (
                    c,
                    speedtest::TcpProbe {
                        ok: false,
                        error: "扫描已取消".to_string(),
                        ..Default::default()
                    },
                );
            }
            let ip = speedtest::parse_ip(&c.ip);
            let probe = match ip {
                Ok(ip) => speedtest::tcp_probe(ip, c.port, tcp_timeout).await,
                Err(e) => speedtest::TcpProbe {
                    ok: false,
                    error: e,
                    ..Default::default()
                },
            };
            (c, probe)
        }
    }))
    .buffer_unordered(tcp_conc);
    let mut done = 0usize;
    loop {
        let (candidate, probe) = match next_or_cancel(&mut tcp_stream, &cancel).await {
            NextOrCancel::Item(item) => item,
            NextOrCancel::Cancelled | NextOrCancel::Ended => break,
        };
        done += 1;
        if probe.ok {
            tcp_ok.push(candidate.clone());
            if let Ok(mut p) = progress.lock() {
                p.tcp_ok += 1;
                p.tcp_tested = done;
                p.tcp_passed = p.tcp_ok;
                p.tested = done;
                p.total = candidates.len();
                let stat_key = candidate_stat_key(&candidate);
                if let Some(stat) = p.region_stats.iter_mut().find(|s| s.key == stat_key) {
                    stat.tcp_ok += 1;
                }
            }
            save_candidate_status(&state, &candidate, "tcp_ok", None, None, None, None, "");
        } else {
            if let Ok(mut p) = progress.lock() {
                p.tcp_tested = done;
                p.tested = done;
                p.total = candidates.len();
            }
            save_candidate_status(&state, &candidate, "tcp_failed", None, None, None, None, "");
        }
        if done % 25 == 0 || done == candidates.len() {
            if let Ok(mut p) = progress.lock() {
                p.tested = done;
                p.total = candidates.len();
                p.message = format!("TCP 连通性：{done}/{}，成功 {}", candidates.len(), p.tcp_ok);
            }
            emit_progress(&app, &progress, &state);
            log(
                &app,
                &state,
                &scan_id,
                "info",
                &format!(
                    "TCP 进度 {done}/{}，通过 {}",
                    candidates.len(),
                    tcp_ok.len()
                ),
            );
        }
    }
    if is_cancelled(&cancel) {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    if tcp_ok.is_empty() {
        return Err("TCP 连通性测试无可用目标".to_string());
    }
    log(
        &app,
        &state,
        &scan_id,
        "success",
        &format!("TCP 测试完成：{}/{} 可连接", tcp_ok.len(), candidates.len()),
    );

    // Phase 2: HTTPS validation + real multi-round latency
    if let Ok(mut p) = progress.lock() {
        p.phase = "https".to_string();
        p.message = "正在验证 HTTPS 与 Cloudflare colo".to_string();
        p.total = tcp_ok.len();
        p.tested = 0;
    }
    emit_progress(&app, &progress, &state);
    // 参考 v2rayN RealPing：HTTPS / colo 校验与真连接延迟在同一 pinned 连接
    // 上完成，既不重复握手，也避免为同一节点建立两套 TLS 连接。
    let probe_conc = mikasa_core::scan::https_probe_concurrency(req.concurrency);
    // 所有通过 colo + 多轮真连接延迟的候选都进入下载候选池；延迟上限只在最终筛选时应用
    let mut verified_all: Vec<Verified> = Vec::new();
    let cancel_for_probe = cancel.clone();
    let pause_for_probe = state.paused.clone();
    let mut https_stream = stream::iter(tcp_ok.clone().into_iter().map(move |c| {
        let timeout = settings.https_timeout_ms;
        let rounds = req.latency_rounds.clamp(1, 10);
        let cancellation = cancel_for_probe.clone();
        let paused = pause_for_probe.clone();
        async move {
            if wait_while_paused_flag(&paused, &cancellation).await {
                return (
                    c,
                    speedtest::TraceProbe::default(),
                    speedtest::LatencyProbe::default(),
                );
            }
            let ip = match speedtest::parse_ip(&c.ip) {
                Ok(ip) => ip,
                Err(e) => {
                    return (
                        c,
                        speedtest::TraceProbe {
                            error: e,
                            ..Default::default()
                        },
                        speedtest::LatencyProbe::default(),
                    )
                }
            };
            let combined = match tokio::select! {
                biased;
                _ = wait_cancelled_flag(cancellation.clone()) => None,
                result = speedtest::trace_and_real_ping_probe(
                    ip,
                    c.port,
                    rounds,
                    timeout,
                ) => Some(result),
            } {
                Some(result) => result,
                None => {
                    return (
                        c,
                        speedtest::TraceProbe::default(),
                        speedtest::LatencyProbe::default(),
                    )
                }
            };
            (c, combined.trace, combined.latency)
        }
    }))
    .buffer_unordered(probe_conc);
    let total_https = tcp_ok.len();
    done = 0;
    loop {
        let (candidate, trace, latency) = match next_or_cancel(&mut https_stream, &cancel).await {
            NextOrCancel::Item(item) => item,
            NextOrCancel::Cancelled | NextOrCancel::Ended => break,
        };
        done += 1;
        if trace.ok {
            let region = region_for_any_colo(&trace.colo);
            if let Some(key) = region {
                let group_key =
                    mikasa_core::effective_region_group(key, &regions).to_string();
                let initial_stat_key = candidate_stat_key(&candidate);
                if let Ok(mut p) = progress.lock() {
                    ensure_region_stat(&mut p, key);
                    if initial_stat_key != key {
                        if let Some(old) = p
                            .region_stats
                            .iter_mut()
                            .find(|stat| stat.key == initial_stat_key)
                        {
                            old.candidates = old.candidates.saturating_sub(1);
                            old.tcp_ok = old.tcp_ok.saturating_sub(1);
                        }
                        if let Some(actual) = p.region_stats.iter_mut().find(|stat| stat.key == key) {
                            actual.candidates += 1;
                            actual.tcp_ok += 1;
                        }
                    }
                    p.https_ok += 1;
                    p.colo_ok += 1;
                    p.https_tested = done;
                    p.https_passed = p.https_ok;
                    p.tested = done;
                    p.total = total_https;
                    if let Some(stat) = p.region_stats.iter_mut().find(|s| s.key == key) {
                        stat.https_ok += 1;
                        stat.colo_ok += 1;
                    }
                }
                if latency.ok {
                    // 延迟上限只做标记，不在这一步淘汰：超限候选仍进入下载测速，最终筛选时排除
                    let within_limit =
                        req.latency_limit_ms <= 0.0 || latency.avg_ms <= req.latency_limit_ms;
                    if let Ok(mut p) = progress.lock() {
                        p.latency_ok += 1;
                        p.latency_tested += 1;
                        p.latency_passed += 1;
                        p.tested = done;
                        p.total = total_https;
                        if !within_limit {
                            p.latency_eliminated += 1;
                        }
                        if let Some(stat) = p.region_stats.iter_mut().find(|s| s.key == key) {
                            stat.latency_ok += 1;
                            if !within_limit {
                                stat.latency_eliminated += 1;
                            }
                        }
                    }
                    verified_all.push(Verified {
                        candidate: candidate.clone(),
                        region: key.to_string(),
                        group: group_key.to_string(),
                        trace: trace.clone(),
                        latency: latency.clone(),
                        download: None,
                        stability: (100.0 - latency.loss_pct).clamp(0.0, 100.0),
                        score: 0.0,
                        below_limit: !within_limit,
                    });
                    save_candidate_status(
                        &state,
                        &candidate,
                        if within_limit {
                            "latency_ok"
                        } else {
                            "latency_below"
                        },
                        Some(latency.avg_ms),
                        None,
                        Some(latency.loss_pct),
                        None,
                        &trace.colo,
                    );
                    log(
                        &app,
                        &state,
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
                            if within_limit { String::new() } else { format!(" · 超出延迟上限 {:.0} ms，仅展示不导出", req.latency_limit_ms) }
                        ),
                    );
                } else {
                    if let Ok(mut p) = progress.lock() {
                        p.latency_tested += 1;
                        p.tested = done;
                        p.total = total_https;
                    }
                    save_candidate_status(
                        &state,
                        &candidate,
                        "latency_failed",
                        None,
                        None,
                        None,
                        None,
                        &trace.colo,
                    );
                    log(
                        &app,
                        &state,
                        &scan_id,
                        "warn",
                        &format!(
                            "{}:{} → {} 延迟测试失败：{}/{} 轮成功{}",
                            candidate.ip,
                            candidate.port,
                            trace.colo,
                            latency.success,
                            latency.attempts,
                            if latency.last_error.is_empty() {
                                String::new()
                            } else {
                                format!(" · {}", latency.last_error)
                            }
                        ),
                    );
                }
            } else {
                if let Ok(mut p) = progress.lock() {
                    p.tested = done;
                    p.total = total_https;
                }
                save_candidate_status(
                    &state,
                    &candidate,
                    "colo_unmatched",
                    Some(latency.avg_ms),
                    None,
                    None,
                    None,
                    &trace.colo,
                );
                log(
                    &app,
                    &state,
                    &scan_id,
                    "warn",
                    &format!(
                        "{}:{} colo {} 无法识别国家/地区，已跳过",
                        candidate.ip, candidate.port, trace.colo
                    ),
                );
            }
        } else {
            if let Ok(mut p) = progress.lock() {
                p.tested = done;
                p.total = total_https;
            }
            save_candidate_status(
                &state,
                &candidate,
                "https_failed",
                None,
                None,
                None,
                None,
                "",
            );
            log(
                &app,
                &state,
                &scan_id,
                "warn",
                &format!(
                    "{}:{} HTTPS/trace 失败：{}",
                    candidate.ip, candidate.port, trace.error
                ),
            );
        }
        if done % 20 == 0 || done == total_https {
            let (h, c, lt, lp, le) = progress
                .lock()
                .map(|p| {
                    (
                        p.https_ok,
                        p.colo_ok,
                        p.latency_tested,
                        p.latency_passed,
                        p.latency_eliminated,
                    )
                })
                .unwrap_or((0, 0, 0, 0, 0));
            if let Ok(mut p) = progress.lock() {
                p.tested = done;
                p.total = total_https;
                p.https_tested = done;
                p.https_passed = h;
                p.message = format!(
                    "HTTPS/colo/延迟：{done}/{total_https}，HTTPS {h}，colo {c}，延迟通过 {lp}/{lt}（超限 {le}）"
                );
            }
            emit_progress(&app, &progress, &state);
            if done % 100 == 0 {
                log(
                    &app,
                    &state,
                    &scan_id,
                    "info",
                    &format!(
                        "阶段进度 HTTPS/colo：{done}/{total_https} · HTTPS 成功 {h} · colo 命中 {c} · 延迟通过 {lp} · 超出上限 {le} · 剩余 {}",
                        total_https.saturating_sub(done)
                    ),
                );
            }
        }
    }
    if is_cancelled(&cancel) {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    if wait_while_paused(&app, &state, &progress, &cancel, &scan_id).await {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    // 延迟上限不再用于此阶段淘汰：拿到 colo 且延迟测试成功的候选先进入候选池，
    // 随后每个地区只取延迟最快的前 30 个进入真实下载测速。
    let effective_latency_limit = req.latency_limit_ms;
    let below_now = verified_all.iter().filter(|v| v.below_limit).count();
    let colo_ok_now = progress.lock().map(|p| p.colo_ok).unwrap_or(0);
    log(
        &app,
        &state,
        &scan_id,
        if verified_all.is_empty() { "warn" } else { "success" },
        &format!(
            "HTTPS / colo / 延迟完成：{} 个候选通过，接下来每个地区取延迟最快前 30 个进入下载测速（colo 命中 {} 个，其中 {} 个超出延迟上限 {:.0} ms，仅展示不导出）",
            verified_all.len(),
            colo_ok_now,
            below_now,
            effective_latency_limit
        ),
    );
    if verified_all.is_empty() {
        log(
            &app,
            &state,
            &scan_id,
            "warn",
            if colo_ok_now == 0 {
                "没有任何候选通过 Cloudflare HTTPS/colo 识别：请确认网络未被代理或 VPN 劫持，并优先使用 443 端口候选。"
            } else {
                "有 IP 识别到 colo，但延迟测试全部失败或对应地区未勾选：请检查目标地区选择与网络代理设置。"
            },
        );
    }

    // Phase 3: actual download tests for a surplus shortlist in every region
    // 下载测速默认只保留每个地区真连接延迟最快的前 30 个候选，
    // 用户可在 20 / 30 / 50 / 100 / 全部之间调整。0 表示不限制。
    // 地区分组与排名页一致：七个首选地区各自一组，全球其他与未知地区各一组。
    let download_top = req.download_top_per_region;
    let download_jobs = select_download_jobs(&verified_all, &regions, download_top);
    let total_downloads = download_jobs.len();
    if let Ok(mut p) = progress.lock() {
        p.phase = "download".to_string();
        p.total = total_downloads;
        p.tested = 0;
        p.message = format!("正在执行真实下载测速（{total_downloads} 个候选）");
    }
    emit_progress(&app, &progress, &state);
    let limit_description = if download_top == 0 {
        "全部候选".to_string()
    } else {
        format!("延迟最快前 {download_top} 个")
    };
    log(
        &app,
        &state,
        &scan_id,
        "info",
        &format!("下载测速：每个地区取{limit_description}进入测试，共 {total_downloads} 个候选"),
    );
    // 下载测速会共享本机出口带宽：1 线程最接近客户端单连接速度，
    // 多线程只用于快速筛选，数值会因互抢带宽而偏低。
    let download_conc = req.download_threads.clamp(1, 32);
    log(
        &app,
        &state,
        &scan_id,
        "info",
        &format!(
            "下载测速线程 {}；{}",
            download_conc,
            if download_conc == 1 {
                "单线程精准模式，结果最接近 v2rayN / CFData 的单连接速度"
            } else {
                "多线程加速模式，单 IP 速度会受并发分摊影响"
            }
        ),
    );
    let primary_url = if let Some(url) = req.download_url.clone() {
        url
    } else if settings.speed_source == crate::speed_source::SOURCE_AUTO {
        let (_key, url, _probes) =
            crate::speed_source::resolve_auto(&settings.custom_speed_url).await;
        url
    } else {
        crate::speed_source::url_for(&settings.speed_source, &settings.custom_speed_url)
            .unwrap_or_else(|| settings.download_url.clone())
    };
    let backup_url = if settings.auto_switch_speed_source {
        match crate::speed_source::resolve_backup(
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
    let backup_url = if backup_url.trim().is_empty() || backup_url == primary_url {
        settings.backup_download_url.clone()
    } else {
        backup_url
    };
    let duration = req.download_seconds.clamp(2, 60);
    let min_bytes = req.min_download_bytes.max(64 * 1024);
    let download_snapshot = verified_all.clone();
    let pause_for_download = state.paused.clone();
    let cancel_for_download = cancel.clone();
    let mut download_stream = stream::iter(download_jobs.into_iter().map(move |idx| {
        let item = download_snapshot[idx].clone();
        let primary = primary_url.clone();
        let backup = backup_url.clone();
        let paused = pause_for_download.clone();
        let cancellation = cancel_for_download.clone();
        async move {
            if wait_while_paused_flag(&paused, &cancellation).await {
                return (
                    idx,
                    item,
                    speedtest::DownloadProbe {
                        error: "扫描已取消".to_string(),
                        ..Default::default()
                    },
                    String::new(),
                );
            }
            let ip = match speedtest::parse_ip(&item.candidate.ip) {
                Ok(ip) => ip,
                Err(e) => {
                    return (
                        idx,
                        item,
                        speedtest::DownloadProbe {
                            error: e,
                            ..Default::default()
                        },
                        String::new(),
                    );
                }
            };
            let first =
                speedtest::download_probe(ip, item.candidate.port, &primary, duration, min_bytes)
                    .await;
            if first.ok
                || backup.trim().is_empty()
                || backup == primary
                || is_cancelled(&cancellation)
            {
                (idx, item, first, String::new())
            } else {
                let second = speedtest::download_probe(
                    ip,
                    item.candidate.port,
                    &backup,
                    duration,
                    min_bytes,
                )
                .await;
                (idx, item, second, "备用地址".to_string())
            }
        }
    }))
    .buffer_unordered(download_conc);
    done = 0;
    let mut download_ok = 0usize;
    let mut speed_ok = 0usize;
    loop {
        let (idx, item, probe, via) = match next_or_cancel(&mut download_stream, &cancel).await {
            NextOrCancel::Item(item) => item,
            NextOrCancel::Cancelled | NextOrCancel::Ended => break,
        };
        done += 1;
        let status = record_download_probe(
            &mut verified_all[idx],
            &probe,
            req.speed_limit_mb_s,
        );
        if probe.ok && probe.mb_s >= req.speed_limit_mb_s {
            speed_ok += 1;
            download_ok += 1;
            if let Ok(mut p) = progress.lock() {
                p.download_ok += 1;
                p.speed_ok += 1;
                p.download_tested = done;
                p.download_passed = p.download_ok;
                p.total = total_downloads;
                p.tested = done;
                ensure_region_stat(&mut p, &item.region);
                if let Some(stat) = p.region_stats.iter_mut().find(|s| s.key == item.region) {
                    stat.download_ok += 1;
                    stat.speed_ok += 1;
                }
            }
            save_candidate_status(
                &state,
                &item.candidate,
                status,
                Some(item.latency.avg_ms),
                Some(probe.mb_s),
                Some(item.latency.loss_pct),
                None,
                &item.trace.colo,
            );
            log(
                &app,
                &state,
                &scan_id,
                "success",
                &format!(
                    "{}:{} 下载完成 · {:.2} MB/s ({:.1} Mbps) · {:.1} MB / {:.1}s{}",
                    item.candidate.ip,
                    item.candidate.port,
                    probe.mb_s,
                    probe.mbps,
                    probe.bytes as f64 / 1_000_000.0,
                    probe.seconds,
                    if via.is_empty() {
                        String::new()
                    } else {
                        format!(" · {via}")
                    }
                ),
            );
        } else {
            if probe.ok {
                download_ok += 1;
            }
            save_candidate_status(
                &state,
                &item.candidate,
                status,
                Some(item.latency.avg_ms),
                Some(probe.mb_s),
                Some(item.latency.loss_pct),
                None,
                &item.trace.colo,
            );
            log(
                &app,
                &state,
                &scan_id,
                "warn",
                &format!(
                    "{}:{} 下载未通过：{} ({:.2} MB/s)",
                    item.candidate.ip,
                    item.candidate.port,
                    if probe.error.is_empty() {
                        "速度低于阈值"
                    } else {
                        &probe.error
                    },
                    probe.mb_s
                ),
            );
        }
        if let Ok(mut p) = progress.lock() {
            p.total = total_downloads;
            p.tested = done;
            p.message = format!("真实下载测速：{done}/{total_downloads}，通过 {speed_ok}");
        }
        if done % 2 == 0 || done == total_downloads {
            emit_progress(&app, &progress, &state);
        }
    }
    if is_cancelled(&cancel) {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    if wait_while_paused(&app, &state, &progress, &cancel, &scan_id).await {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    // 下载阶段没有任何候选可测，属于流程前置条件不满足，直接给出可行动的失败原因
    if total_downloads == 0 {
        let colo = progress.lock().map(|p| p.colo_ok).unwrap_or(0);
        return Err(if colo == 0 {
            "没有任何候选通过 HTTPS Cloudflare 握手并识别到 colo。请确认网络未被代理/VPN 劫持，并优先使用 443 端口的候选 IP。".to_string()
        } else {
            format!("有 {colo} 个候选识别到 colo，但没有候选完成多轮真连接延迟测试或对应地区未勾选，因此无可下载测速对象。请勾选目标地区后重试。")
        });
    }
    // 有候选可测但全部未达标：不中断扫描，继续完成稳定性与统计，最终以 0 结果结束并保留全过程证据
    if download_ok == 0 {
        log(
            &app,
            &state,
            &scan_id,
            "warn",
            &format!(
                "{} 个候选进入下载测速，但全部未达标（最低速度 {:.2} MB/s、最低数据量 {} KB、单次时长 {}s）。本轮不产生正式优选结果，过程统计与失败原因已保留。",
                total_downloads,
                req.speed_limit_mb_s,
                min_bytes / 1024,
                duration
            ),
        );
    }

    // Phase 4: optional stability re-test. Disabled by default because a single
    // failed stability sample must never hide otherwise usable IPs.
    if req.stability_rounds > 0 {
        if wait_while_paused(&app, &state, &progress, &cancel, &scan_id).await {
            finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
            return Ok(());
        }
        let mut stability_jobs: Vec<usize> = Vec::new();
        let mut stability_regions: Vec<String> = Vec::new();
        let mut by_region: HashMap<String, Vec<usize>> = HashMap::new();
        for (idx, item) in verified_all.iter().enumerate() {
            if item.download.as_ref().map(|d| d.ok).unwrap_or(false) {
                if !stability_regions.iter().any(|key| key == &item.region) {
                    stability_regions.push(item.region.clone());
                }
                by_region.entry(item.region.clone()).or_default().push(idx);
            }
        }
        for key in &stability_regions {
            if let Some(indices) = by_region.get_mut(key) {
                indices.sort_by(|a, b| {
                    let da = verified_all[*a]
                        .download
                        .as_ref()
                        .map(|d| d.mb_s)
                        .unwrap_or(0.0);
                    let db = verified_all[*b]
                        .download
                        .as_ref()
                        .map(|d| d.mb_s)
                        .unwrap_or(0.0);
                    db.partial_cmp(&da).unwrap_or(std::cmp::Ordering::Equal)
                });
                let take = (req.per_region_top.max(1) + 4).min(indices.len());
                stability_jobs.extend(indices.iter().take(take).cloned());
            }
        }
        let total_stability = stability_jobs.len();
        if total_stability > 0 {
            if let Ok(mut p) = progress.lock() {
                p.phase = "stability".to_string();
                p.total = total_stability;
                p.tested = 0;
                p.message = "正在复测 HTTPS 真连接稳定性".to_string();
            }
            emit_progress(&app, &progress, &state);
        }
        let stability_conc = mikasa_core::scan::stability_probe_concurrency(req.concurrency);
        // 每个复测轮次执行 2 次真实 HTTPS 请求（参考 v2rayN RealPing
        // 的双请求取样节奏），并直接以真实请求成功率计算稳定性。
        let stability_attempts = req.stability_rounds.clamp(1, 5).saturating_mul(2);
        let timeout = settings.https_timeout_ms;
        let stability_snapshot = verified_all.clone();
        let cancel_for_stability = cancel.clone();
        let pause_for_stability = state.paused.clone();
        let mut stability_stream = stream::iter(stability_jobs.into_iter().map(move |idx| {
            let item = stability_snapshot[idx].clone();
            let cancellation = cancel_for_stability.clone();
            let paused = pause_for_stability.clone();
            async move {
                if wait_while_paused_flag(&paused, &cancellation).await {
                    return (idx, 0.0);
                }
                let ip = match speedtest::parse_ip(&item.candidate.ip) {
                    Ok(ip) => ip,
                    Err(_) => return (idx, 0.0),
                };
                let probe = match tokio::select! {
                    biased;
                    _ = wait_cancelled_flag(cancellation) => None,
                    result = speedtest::real_ping_probe_expecting_colo(
                        ip,
                        item.candidate.port,
                        stability_attempts,
                        timeout,
                        &item.trace.colo,
                    ) => Some(result),
                } {
                    Some(result) => result,
                    None => return (idx, 0.0),
                };
                (
                    idx,
                    probe.success as f64 / probe.attempts.max(1) as f64 * 100.0,
                )
            }
        }))
        .buffer_unordered(stability_conc);
        done = 0;
        loop {
            let (idx, stability) = match next_or_cancel(&mut stability_stream, &cancel).await {
                NextOrCancel::Item(item) => item,
                NextOrCancel::Cancelled | NextOrCancel::Ended => break,
            };
            done += 1;
            verified_all[idx].stability = stability;
            if let Ok(mut p) = progress.lock() {
                p.total = total_stability;
                p.tested = done;
                p.message = format!("真连接稳定性复测：{done}/{total_stability}");
            }
            if done % 5 == 0 || done == total_stability {
                emit_progress(&app, &progress, &state);
            }
        }
        if is_cancelled(&cancel) {
            finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
            return Ok(());
        }
    }

    // Rank, persist, and report
    if wait_while_paused(&app, &state, &progress, &cancel, &scan_id).await {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    for item in &mut verified_all {
        item.score = score_for(item, req.speed_limit_mb_s.max(0.1));
    }
    if is_cancelled(&cancel) {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    // 两种状态都保留：passed（全部达标，可正式导出）与 latency_below / speed_below（仅展示，不导出）
    let mut final_results: Vec<ScanResult> = Vec::new();
    let mut passed_count = 0usize;
    let mut below_count = 0usize;
    let mut result_regions = regions.clone();
    for item in &verified_all {
        if (item.group == "global" || item.group == "unknown")
            && !result_regions.iter().any(|key| key == &item.region)
        {
            result_regions.push(item.region.clone());
        }
    }
    for key in &result_regions {
        let mut group: Vec<&Verified> = verified_all
            .iter()
            .filter(|v| v.region == *key && v.download.as_ref().map(|d| d.ok).unwrap_or(false))
            .collect();
        group.sort_by(|a, b| {
            b.score
                .partial_cmp(&a.score)
                .unwrap_or(std::cmp::Ordering::Equal)
        });
        // 首选地区按 per_region_top 保留；全球其他地区和未知地区只要达标全部保留。
        let preferred = REGION_ORDER.contains(&key.as_str());
        let quota = if preferred {
            req.per_region_top.max(1)
        } else {
            usize::MAX
        };
        let mut taken = 0usize;
        for item in group.iter() {
            let d = item.download.as_ref().unwrap();
            let speed_ok = d.mb_s >= req.speed_limit_mb_s;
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
                rank: if compliant { taken } else { 0 },
                ip: item.candidate.ip.clone(),
                port: item.candidate.port,
                region: key.clone(),
                region_name: node_display_name(key, &item.trace.colo),
                colo: item.trace.colo.clone(),
                latency: item.latency.avg_ms,
                jitter: item.latency.jitter_ms,
                speed_mb_s: d.mb_s,
                speed_mbps: d.mbps,
                loss: item.latency.loss_pct,
                stability: item.stability,
                source: item.candidate.sources.join("/"),
                status: status.to_string(),
                tested_at: db::now_text(),
                download_stability: 0.0,
                retested_at: String::new(),
                previous_speed_mb_s: None,
                speed_delta_pct: None,
                retest_status: "fresh".to_string(),
                retest_count: 0,
            });
            save_candidate_status(
                &state,
                &item.candidate,
                status,
                Some(item.latency.avg_ms),
                Some(d.mb_s),
                Some(item.latency.loss_pct),
                Some(item.stability),
                &item.trace.colo,
            );
        }
    }
    let avg_latency = if final_results.is_empty() {
        0.0
    } else {
        final_results.iter().map(|r| r.latency).sum::<f64>() / final_results.len() as f64
    };
    let avg_speed = if final_results.is_empty() {
        0.0
    } else {
        final_results.iter().map(|r| r.speed_mb_s).sum::<f64>() / final_results.len() as f64
    };
    if is_cancelled(&cancel) {
        finish_cancelled(&app, &state, &progress, &scan_id, candidates.len());
        return Ok(());
    }
    {
        let conn = state.db.lock().map_err(|e| format!("保存结果失败: {e}"))?;
        for r in &final_results {
            db::insert_result(&conn, r)?;
        }
        db::finish_scan(
            &conn,
            &scan_id,
            "completed",
            candidates.len(),
            passed_count,
            avg_latency,
            avg_speed,
        )?;
    }
    {
        let mut p = progress.lock().map_err(|e| e.to_string())?;
        p.status = "completed".to_string();
        p.phase = "completed".to_string();
        p.message = if passed_count > 0 {
            format!(
                "优选完成：{} 个 IP 通过全部测试，另有 {} 个已完成测速但未达延迟/速度标准（仅展示，不导出）",
                passed_count, below_count
            )
        } else if below_count > 0 {
            format!(
                "本轮没有 IP 达到全部标准；{} 个 IP 已完成测速但未达标（仅展示，不导出）。可放宽延迟上限或降低最低速度后重试。",
                below_count
            )
        } else {
            "本轮没有 IP 完成下载测速，未产生优选结果".to_string()
        };
        p.download_tested = total_downloads;
        p.download_passed = download_ok;
        p.final_count = passed_count;
        p.final_selected = passed_count;
        p.total = candidates.len();
        p.tested = p.total;
        p.finished_at = db::now_text();
        for stat in &mut p.region_stats {
            let group: Vec<&ScanResult> = final_results
                .iter()
                .filter(|r| r.region == stat.key && r.status == "passed")
                .collect();
            stat.final_count = group.len();
            stat.avg_latency = if group.is_empty() {
                0.0
            } else {
                group.iter().map(|r| r.latency).sum::<f64>() / group.len() as f64
            };
            stat.avg_speed = if group.is_empty() {
                0.0
            } else {
                group.iter().map(|r| r.speed_mb_s).sum::<f64>() / group.len() as f64
            };
        }
    }
    emit_progress(&app, &progress, &state);
    for key in &regions {
        let passed = final_results
            .iter()
            .filter(|r| r.region == *key && r.status == "passed")
            .count();
        let below = final_results
            .iter()
            .filter(|r| r.region == *key && r.status != "passed")
            .count();
        log(
            &app,
            &state,
            &scan_id,
            if passed > 0 { "success" } else { "warn" },
            &format!(
                "{}：正式保留 {} 个，另有 {} 个已完成测速但未达标{}",
                region_name(key),
                passed,
                below,
                if passed == 0 && below == 0 {
                    "（未发现该地区实际 colo）"
                } else {
                    ""
                }
            ),
        );
    }
    let global_passed = final_results
        .iter()
        .filter(|r| {
            r.status == "passed"
                && !regions.iter().any(|key| key == &r.region)
                && r.region != "unknown"
        })
        .count();
    let global_below = final_results
        .iter()
        .filter(|r| {
            r.status != "passed"
                && !regions.iter().any(|key| key == &r.region)
                && r.region != "unknown"
        })
        .count();
    let mut other_region_keys: Vec<String> = final_results
        .iter()
        .filter(|r| r.region != "unknown" && !regions.iter().any(|key| key == &r.region))
        .map(|r| r.region.clone())
        .collect();
    other_region_keys.sort_by_key(|key| mikasa_core::region_sort_position(key));
    other_region_keys.dedup();
    for key in other_region_keys {
        let passed = final_results
            .iter()
            .filter(|r| r.region == key && r.status == "passed")
            .count();
        let below = final_results
            .iter()
            .filter(|r| r.region == key && r.status != "passed")
            .count();
        log(
            &app,
            &state,
            &scan_id,
            if passed > 0 { "success" } else { "warn" },
            &format!(
                "{}：正式保留 {} 个，另有 {} 个已完成测速但未达标",
                region_name(&key),
                passed,
                below
            ),
        );
    }
    let unknown_passed = final_results
        .iter()
        .filter(|r| r.status == "passed" && r.region == "unknown")
        .count();
    let unknown_below = final_results
        .iter()
        .filter(|r| r.status != "passed" && r.region == "unknown")
        .count();
    log(
        &app,
        &state,
        &scan_id,
        if global_passed > 0 { "success" } else { "info" },
        &format!(
            "全球其他地区：正式保留 {} 个，另有 {} 个已完成测速但未达标（所有达标 IP 均保留）",
            global_passed, global_below
        ),
    );
    if unknown_passed > 0 || unknown_below > 0 {
        log(
            &app,
            &state,
            &scan_id,
            if unknown_passed > 0 { "success" } else { "warn" },
            &format!(
                "未知地区：正式保留 {} 个，另有 {} 个已完成测速但未达标（不猜测地区）",
                unknown_passed, unknown_below
            ),
        );
    }
    log(
        &app,
        &state,
        &scan_id,
        "success",
        &format!(
            "扫描完成：正式结果 {} 个，参考结果 {} 个，结果已写入本地数据库",
            passed_count, below_count
        ),
    );
    let _ = app.emit("scan-finished", serde_json::json!({"scanId": scan_id, "status": "completed", "count": passed_count, "referenceCount": below_count}));
    Ok(())
}

fn finish_cancelled(
    app: &AppHandle,
    state: &AppState,
    progress: &Arc<Mutex<ScanProgress>>,
    scan_id: &str,
    tested: usize,
) {
    if let Ok(conn) = state.db.lock() {
        let _ = db::finish_scan(&conn, scan_id, "cancelled", tested, 0, 0.0, 0.0);
    }
    if let Ok(mut p) = progress.lock() {
        p.status = "cancelled".to_string();
        p.phase = "cancelled".to_string();
        p.message = "扫描已取消".to_string();
        p.finished_at = db::now_text();
    }
    emit_progress(app, progress, state);
    log(
        app,
        state,
        scan_id,
        "warn",
        "扫描已由用户取消，未产生新的优选结果",
    );
    let _ = app.emit(
        "scan-finished",
        serde_json::json!({"scanId": scan_id, "status": "cancelled", "count": 0}),
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    fn request(regions: &[&str]) -> ScanRequest {
        ScanRequest {
            regions: regions.iter().map(|region| (*region).to_string()).collect(),
            per_region_top: 20,
            download_top_per_region: 30,
            port: 443,
            concurrency: 8,
            latency_limit_ms: 1500.0,
            speed_limit_mb_s: 1.0,
            download_seconds: 5,
            min_download_bytes: 1,
            latency_rounds: 2,
            stability_rounds: 1,
            download_threads: 1,
            smart_supplement: false,
            max_candidates: 1024,
            source_filter: Vec::new(),
            download_url: None,
        }
    }

    fn candidate(ip: &str) -> Candidate {
        Candidate {
            id: 0,
            ip: ip.to_string(),
            port: 443,
            sources: Vec::new(),
            initial_region: String::new(),
            first_seen: String::new(),
            last_seen: String::new(),
            last_colo: String::new(),
            last_latency: None,
            last_download_mb_s: None,
            last_loss: None,
            last_stability: None,
            last_status: String::new(),
            last_tested: String::new(),
            ip_type: String::new(),
            ip_version: 4,
            success_count: 0,
            fail_count: 0,
        }
    }

    fn verified(group: &str, latency_ms: f64, speed_mb_s: f64) -> Verified {
        Verified {
            candidate: candidate("198.51.100.1"),
            region: group.to_string(),
            group: group.to_string(),
            trace: speedtest::TraceProbe::default(),
            latency: speedtest::LatencyProbe {
                ok: true,
                avg_ms: latency_ms,
                loss_pct: 0.0,
                ..Default::default()
            },
            download: Some(speedtest::DownloadProbe {
                ok: true,
                mb_s: speed_mb_s,
                ..Default::default()
            }),
            stability: 100.0,
            score: 0.0,
            below_limit: false,
        }
    }

    #[test]
    fn selected_regions_are_delegated_to_the_shared_core() {
        assert_eq!(
            selected_regions(&request(&["all", "jp"])),
            REGION_ORDER
                .iter()
                .map(|region| (*region).to_string())
                .collect::<Vec<_>>()
        );
        assert_eq!(
            selected_regions(&request(&["jp", "de", "hk", "jp"])),
            vec!["jp".to_string(), "hk".to_string(), "jp".to_string()]
        );
    }

    #[test]
    fn region_stats_expand_and_sort_by_actual_country_catalog() {
        let mut progress = ScanProgress::default();
        ensure_region_stat(&mut progress, "unknown");
        ensure_region_stat(&mut progress, "de");
        ensure_region_stat(&mut progress, "jp");
        ensure_region_stat(&mut progress, "de");
        let keys: Vec<&str> = progress
            .region_stats
            .iter()
            .map(|stat| stat.key.as_str())
            .collect();
        assert_eq!(keys, vec!["jp", "de", "unknown"]);

        let mut japan = candidate("198.51.100.2");
        japan.initial_region = "JP".to_string();
        let mut germany = candidate("198.51.100.3");
        germany.initial_region = "de".to_string();
        let unlabeled = candidate("198.51.100.4");
        assert_eq!(candidate_stat_key(&japan), "jp");
        assert_eq!(candidate_stat_key(&germany), "de");
        assert_eq!(candidate_stat_key(&unlabeled), "unknown");
    }

    #[test]
    fn score_wrapper_matches_the_frozen_windows_formula() {
        let item = verified("jp", 100.0, 10.0);
        let score = score_for(&item, 1.0);
        assert!((score - 92.5).abs() < 1e-9, "unexpected score: {score}");
    }

    #[test]
    fn download_shortlist_keeps_fastest_latency_nodes_per_group() {
        let items = vec![
            verified("jp", 40.0, 1.0),
            verified("jp", 10.0, 1.0),
            verified("jp", 30.0, 1.0),
            verified("hk", 20.0, 1.0),
            verified("global", 5.0, 1.0),
            verified("unknown", 1.0, 1.0),
        ];
        let jobs = select_download_jobs(&items, &["jp".to_string(), "hk".to_string()], 2);
        assert_eq!(jobs, vec![1, 2, 3, 4, 5]);
    }

    #[tokio::test]
    async fn pause_gate_waits_until_resume() {
        let paused = Arc::new(AtomicBool::new(true));
        let cancel = Arc::new(AtomicBool::new(false));
        let waiter = tokio::spawn({
            let paused = paused.clone();
            let cancel = cancel.clone();
            async move { wait_while_paused_flag(&paused, &cancel).await }
        });

        tokio::time::sleep(Duration::from_millis(120)).await;
        assert!(!waiter.is_finished());
        paused.store(false, Ordering::Relaxed);
        assert!(!waiter.await.expect("pause gate task"));
    }

    #[tokio::test]
    async fn pause_gate_wakes_for_cancel() {
        let paused = Arc::new(AtomicBool::new(true));
        let cancel = Arc::new(AtomicBool::new(false));
        let waiter = tokio::spawn({
            let paused = paused.clone();
            let cancel = cancel.clone();
            async move { wait_while_paused_flag(&paused, &cancel).await }
        });

        tokio::time::sleep(Duration::from_millis(80)).await;
        cancel.store(true, Ordering::Relaxed);
        assert!(waiter.await.expect("pause gate task"));
    }

    #[test]
    fn speed_below_download_is_kept_as_reference_candidate() {
        let mut item = verified("jp", 100.0, 0.5);
        item.download = None;
        let slow = speedtest::DownloadProbe {
            ok: true,
            mb_s: 0.5,
            ..Default::default()
        };
        assert_eq!(record_download_probe(&mut item, &slow, 1.0), "speed_below");
        assert!(item
            .download
            .as_ref()
            .map(|probe| probe.ok && probe.mb_s == 0.5)
            .unwrap_or(false));

        let failed = speedtest::DownloadProbe::default();
        item.download = None;
        assert_eq!(
            record_download_probe(&mut item, &failed, 1.0),
            "download_failed"
        );
        assert!(item.download.is_none());

        let fast = speedtest::DownloadProbe {
            ok: true,
            mb_s: 2.0,
            ..Default::default()
        };
        assert_eq!(record_download_probe(&mut item, &fast, 1.0), "download_ok");
    }

    #[tokio::test]
    async fn next_or_cancel_aborts_a_pending_stream() {
        let mut pending = stream::pending::<usize>();
        let cancel = Arc::new(AtomicBool::new(false));
        let trigger = cancel.clone();
        tokio::spawn(async move {
            tokio::time::sleep(Duration::from_millis(40)).await;
            trigger.store(true, Ordering::Relaxed);
        });
        let started = std::time::Instant::now();
        let outcome = next_or_cancel(&mut pending, &cancel).await;
        assert!(matches!(outcome, NextOrCancel::Cancelled));
        assert!(started.elapsed() < Duration::from_millis(500));
    }

    #[tokio::test]
    async fn next_or_cancel_yields_items_then_end() {
        let cancel = Arc::new(AtomicBool::new(false));
        let mut items = stream::iter(vec![1usize, 2]);
        match next_or_cancel(&mut items, &cancel).await {
            NextOrCancel::Item(value) => assert_eq!(value, 1),
            _ => panic!("expected first item"),
        }
        match next_or_cancel(&mut items, &cancel).await {
            NextOrCancel::Item(value) => assert_eq!(value, 2),
            _ => panic!("expected second item"),
        }
        assert!(matches!(
            next_or_cancel(&mut items, &cancel).await,
            NextOrCancel::Ended
        ));
    }
}
