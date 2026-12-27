use crate::models::ScanResult;
use crate::models::{AppSettings, TestRound};
use crate::region::{node_display_name, region_for_any_colo};
use crate::speedtest::{self, DownloadProbe, LatencyProbe, TraceProbe};
use std::net::IpAddr;

/// 两次完整下载速度样本的最低一致率。低于该值说明节点当前速度波动过大，
/// 即使单次结果超过阈值也只作为参考，不进入正式导出。
pub const MIN_DOWNLOAD_STABILITY_PCT: f64 = 60.0;
/// 手动复测要求真实请求成功率不低于该值，低于说明连接连续性不足。
pub const MIN_LATENCY_STABILITY_PCT: f64 = 50.0;
/// 相对上次速度下降达到该比例时，标记为降速，方便界面突出提示。
pub const DEGRADED_SPEED_DELTA_PCT: f64 = -30.0;
/// 相对上次速度提升达到该比例时，标记为提速。
pub const IMPROVED_SPEED_DELTA_PCT: f64 = 20.0;

#[derive(Debug, Clone, Default)]
pub struct RetestEvaluation {
    pub ok: bool,
    pub status: String,
    pub retest_status: String,
    pub message: String,
    pub download: DownloadProbe,
    pub download_stability: f64,
    pub speed_delta_pct: Option<f64>,
}

#[derive(Debug, Clone, Default)]
pub struct RetestMeasurement {
    pub trace: TraceProbe,
    pub latency: LatencyProbe,
    pub stability: f64,
    pub download: DownloadProbe,
    pub download_passes: Vec<DownloadProbe>,
    pub download_stability: f64,
    pub speed_delta_pct: Option<f64>,
    pub tcp_ok: bool,
    pub ok: bool,
    pub status: String,
    pub retest_status: String,
    pub message: String,
    pub rounds: Vec<TestRound>,
}

fn round(
    phase: &str,
    number: usize,
    latency_ms: Option<f64>,
    speed_mb_s: Option<f64>,
    ok: bool,
    message: impl Into<String>,
) -> TestRound {
    TestRound {
        phase: phase.to_string(),
        round: number,
        latency_ms,
        speed_mb_s,
        ok,
        message: message.into(),
    }
}

fn download_stability(first: &DownloadProbe, second: &DownloadProbe) -> f64 {
    if !first.ok || !second.ok {
        return 0.0;
    }
    let low = first.mb_s.min(second.mb_s);
    let high = first.mb_s.max(second.mb_s);
    if high <= 0.0 {
        return 0.0;
    }
    (low / high * 100.0).clamp(0.0, 100.0)
}

fn combine_download_probes(passes: &[DownloadProbe], ok: bool) -> DownloadProbe {
    let valid: Vec<&DownloadProbe> = passes.iter().filter(|probe| probe.mb_s > 0.0).collect();
    if valid.is_empty() {
        return passes.last().cloned().unwrap_or_else(|| DownloadProbe {
            ok: false,
            error: "没有有效的下载样本".to_string(),
            ..Default::default()
        });
    }
    let seconds: f64 = valid.iter().map(|probe| probe.seconds).sum();
    let bytes: u64 = valid.iter().map(|probe| probe.bytes).sum();
    let average_mb_s = valid.iter().map(|probe| probe.mb_s).sum::<f64>() / valid.len() as f64;
    let error = passes
        .iter()
        .filter(|probe| !probe.error.trim().is_empty())
        .map(|probe| probe.error.clone())
        .collect::<Vec<_>>()
        .join("；");
    let last = passes.last().cloned().unwrap_or_default();
    DownloadProbe {
        ok,
        bytes,
        seconds,
        mb_s: average_mb_s,
        mbps: average_mb_s * 8.0,
        status: last.status,
        connected_ip: last.connected_ip,
        error,
    }
}

/// 将真实测量样本转换为统一判定。纯函数便于 Windows、Android 和单元测试
/// 使用完全相同的阈值与状态语义。
pub fn evaluate_retest(
    latency: &LatencyProbe,
    stability: f64,
    passes: &[DownloadProbe],
    settings: &AppSettings,
    previous_speed_mb_s: Option<f64>,
) -> RetestEvaluation {
    let first = passes.first().cloned().unwrap_or_default();
    let second = passes.get(1).cloned().unwrap_or_default();
    let both_download_ok = passes.len() >= 2
        && passes.iter().take(2).all(|probe| {
            probe.ok
                && probe.mb_s > 0.0
                && probe.mb_s >= settings.speed_limit_mb_s
                && probe.error.trim().is_empty()
        });
    let speed_stability = download_stability(&first, &second);
    let download = combine_download_probes(passes, both_download_ok);
    let within_limit =
        settings.latency_limit_ms <= 0.0 || latency.avg_ms <= settings.latency_limit_ms;
    let speed_ok = download.mb_s >= settings.speed_limit_mb_s && download.mb_s > 0.0;
    let stability_ok = speed_stability >= MIN_DOWNLOAD_STABILITY_PCT;
    let latency_stability_ok = stability.clamp(0.0, 100.0) >= MIN_LATENCY_STABILITY_PCT;
    let ok = latency.ok
        && within_limit
        && latency_stability_ok
        && both_download_ok
        && speed_ok
        && stability_ok;

    let status = if !latency.ok {
        "latency_failed"
    } else if !within_limit {
        "latency_below"
    } else if !latency_stability_ok {
        "latency_unstable"
    } else if !both_download_ok {
        if passes
            .iter()
            .any(|probe| probe.ok && probe.mb_s >= settings.speed_limit_mb_s)
        {
            "download_failed"
        } else if passes.iter().any(|probe| probe.ok && probe.mb_s > 0.0) {
            "speed_below"
        } else {
            "download_failed"
        }
    } else if !speed_ok {
        "speed_below"
    } else if !stability_ok {
        "speed_unstable"
    } else {
        "passed"
    };

    let speed_delta_pct = previous_speed_mb_s
        .filter(|value| *value > 0.0)
        .zip((download.mb_s > 0.0).then_some(download.mb_s))
        .map(|(previous, current)| (current - previous) / previous * 100.0);
    let retest_status = if !ok {
        "failed"
    } else if speed_delta_pct
        .map(|delta| delta <= DEGRADED_SPEED_DELTA_PCT)
        .unwrap_or(false)
    {
        "degraded"
    } else if speed_delta_pct
        .map(|delta| delta >= IMPROVED_SPEED_DELTA_PCT)
        .unwrap_or(false)
    {
        "improved"
    } else {
        "stable"
    };

    let detail = if passes.len() >= 2 {
        let first_speed = first.mb_s;
        let second_speed = second.mb_s;
        format!(
            "下载复测 {:.2} / {:.2} MB/s（均值 {:.2} MB/s，一致率 {:.0}%）",
            first_speed, second_speed, download.mb_s, speed_stability
        )
    } else {
        format!("下载复测 {:.2} MB/s", download.mb_s)
    };
    let delta_text = speed_delta_pct
        .map(|delta| format!("，较上次 {:+.1}%", delta))
        .unwrap_or_default();
    let message = if ok {
        format!(
            "复测通过：真连接 {:.1} ms，稳定性 {:.0}%，{}{}",
            latency.avg_ms,
            stability.clamp(0.0, 100.0),
            detail,
            delta_text
        )
    } else if !latency.ok {
        format!("真连接延迟测试失败：{}", latency.last_error)
    } else if !within_limit {
        format!(
            "真连接延迟 {:.1} ms 超出上限 {:.0} ms，仅作参考",
            latency.avg_ms, settings.latency_limit_ms
        )
    } else if !latency_stability_ok {
        format!(
            "真连接稳定性 {:.0}% 低于 {:.0}%，连接连续性不足",
            stability.clamp(0.0, 100.0),
            MIN_LATENCY_STABILITY_PCT
        )
    } else if !both_download_ok {
        let errors = passes
            .iter()
            .filter(|probe| !probe.error.trim().is_empty())
            .map(|probe| probe.error.as_str())
            .collect::<Vec<_>>()
            .join("；");
        if errors.is_empty() {
            format!(
                "两次下载复测未全部达到 {:.2} MB/s",
                settings.speed_limit_mb_s
            )
        } else {
            format!("下载复测失败：{errors}")
        }
    } else if !speed_ok {
        format!(
            "{detail}，低于阈值 {:.2} MB/s{}",
            settings.speed_limit_mb_s, delta_text
        )
    } else {
        format!(
            "{detail}，两次一致率低于 {:.0}%，当前速度不稳定{}",
            MIN_DOWNLOAD_STABILITY_PCT, delta_text
        )
    };

    RetestEvaluation {
        ok,
        status: status.to_string(),
        retest_status: retest_status.to_string(),
        message,
        download,
        download_stability: speed_stability,
        speed_delta_pct,
    }
}

async fn download_with_fallback(
    ip: IpAddr,
    port: u16,
    primary_url: &str,
    backup_url: &str,
    duration_secs: u64,
    min_bytes: u64,
) -> (DownloadProbe, String) {
    let first = speedtest::download_probe(ip, port, primary_url, duration_secs, min_bytes).await;
    if first.ok || backup_url.trim().is_empty() || backup_url == primary_url {
        return (first, primary_url.to_string());
    }
    let second = speedtest::download_probe(ip, port, backup_url, duration_secs, min_bytes).await;
    if second.ok {
        (second, backup_url.to_string())
    } else {
        (first, primary_url.to_string())
    }
}

/// 对一个节点执行完整复测：同连接 HTTPS trace + 多轮 RealPing、真实请求
/// 稳定性复测，以及两个完整时间窗的下载速度复测。两个下载样本会取均值作为
/// 当前速度，并以一致率与阈值共同决定是否仍可进入正式导出。
pub async fn retest_endpoint(
    ip: IpAddr,
    port: u16,
    settings: &AppSettings,
    primary_url: &str,
    backup_url: &str,
    previous_speed_mb_s: Option<f64>,
) -> RetestMeasurement {
    let mut rounds = Vec::new();
    let combined = speedtest::trace_and_real_ping_probe(
        ip,
        port,
        settings.latency_rounds.clamp(1, 10),
        settings.https_timeout_ms,
    )
    .await;
    let trace = combined.trace;
    let latency = combined.latency;
    if !trace.ok {
        rounds.push(round(
            "https",
            1,
            (trace.elapsed_ms > 0.0).then_some(trace.elapsed_ms),
            None,
            false,
            trace.error.clone(),
        ));
        let message = format!("HTTPS 真连接校验失败：{}", trace.error);
        return RetestMeasurement {
            trace,
            latency,
            rounds,
            tcp_ok: false,
            ok: false,
            status: "https_failed".to_string(),
            retest_status: "failed".to_string(),
            message,
            ..Default::default()
        };
    }
    rounds.push(round(
        "https",
        1,
        Some(trace.elapsed_ms),
        None,
        true,
        format!(
            "HTTPS 真连接校验通过 · colo {} · {} · 首轮完整响应 {:.0} ms",
            trace.colo, trace.loc, trace.elapsed_ms
        ),
    ));
    for (index, sample) in latency.samples.iter().skip(1).enumerate() {
        let number = index + 2;
        rounds.push(round(
            "latency",
            number,
            Some(*sample),
            None,
            true,
            format!("第 {number} 轮 HTTPS 真连接 {:.1} ms（完整响应）", sample),
        ));
    }
    if !latency.ok {
        rounds.push(round(
            "latency",
            latency.samples.len() + 1,
            None,
            None,
            false,
            format!(
                "{}/{} 轮成功 · 丢包 {:.0}% · {}",
                latency.success, latency.attempts, latency.loss_pct, latency.last_error
            ),
        ));
        let message = format!("真连接延迟测试失败：{}", latency.last_error);
        return RetestMeasurement {
            trace,
            latency,
            rounds,
            tcp_ok: true,
            ok: false,
            status: "latency_failed".to_string(),
            retest_status: "failed".to_string(),
            message,
            ..Default::default()
        };
    }

    let stability_attempts = settings.stability_rounds.clamp(1, 5).saturating_mul(2);
    // 稳定性轮次同样要求每次响应落在与 trace 一致的真实 Cloudflare colo；
    // 路由漂移到其他机房的轮次计为失败，避免把漂移节点当作同一地区稳定节点。
    let stability_probe = speedtest::real_ping_probe_expecting_colo(
        ip,
        port,
        stability_attempts,
        settings.https_timeout_ms,
        &trace.colo,
    )
    .await;
    let stability = stability_probe.success as f64 / stability_probe.attempts.max(1) as f64 * 100.0;
    for (index, sample) in stability_probe.samples.iter().enumerate() {
        rounds.push(round(
            "stability",
            index + 1,
            Some(*sample),
            None,
            true,
            format!("稳定性复测第 {} 次 HTTPS 请求 {:.1} ms", index + 1, sample),
        ));
    }
    if stability_probe.success < stability_probe.attempts {
        rounds.push(round(
            "stability",
            stability_probe.attempts.max(1),
            None,
            None,
            false,
            format!(
                "真实请求成功率 {:.0}%（{}/{}）{}",
                stability,
                stability_probe.success,
                stability_probe.attempts,
                if stability_probe.last_error.is_empty() {
                    String::new()
                } else {
                    format!("：{}", stability_probe.last_error)
                }
            ),
        ));
    }

    let duration = settings.download_seconds.clamp(2, 60);
    let min_bytes = settings.min_download_bytes.max(64 * 1024);
    let (first_download, selected_download_url) =
        download_with_fallback(ip, port, primary_url, backup_url, duration, min_bytes).await;
    rounds.push(round(
        "download",
        1,
        None,
        Some(first_download.mb_s),
        first_download.ok,
        if first_download.ok {
            format!(
                "下载复测 A · {:.2} MB/s ({:.1} Mbps) · {:.1} MB / {:.1}s",
                first_download.mb_s,
                first_download.mbps,
                first_download.bytes as f64 / 1_000_000.0,
                first_download.seconds
            )
        } else if first_download.error.is_empty() {
            "下载复测 A 未通过".to_string()
        } else {
            format!("下载复测 A 失败：{}", first_download.error)
        },
    ));
    // 第二轮固定复用第一轮实际成功的测速地址，避免主/备端点切换后把服务器
    // 差异误判为节点速度波动；若首轮两个地址都失败，则第二轮重试主地址。
    let second_download =
        speedtest::download_probe(ip, port, &selected_download_url, duration, min_bytes).await;
    rounds.push(round(
        "download",
        2,
        None,
        Some(second_download.mb_s),
        second_download.ok,
        if second_download.ok {
            format!(
                "下载复测 B · {:.2} MB/s ({:.1} Mbps) · {:.1} MB / {:.1}s",
                second_download.mb_s,
                second_download.mbps,
                second_download.bytes as f64 / 1_000_000.0,
                second_download.seconds
            )
        } else if second_download.error.is_empty() {
            "下载复测 B 未通过".to_string()
        } else {
            format!("下载复测 B 失败：{}", second_download.error)
        },
    ));
    let passes = vec![first_download, second_download];
    let evaluation = evaluate_retest(&latency, stability, &passes, settings, previous_speed_mb_s);
    RetestMeasurement {
        trace,
        latency,
        stability,
        download: evaluation.download,
        download_passes: passes,
        download_stability: evaluation.download_stability,
        speed_delta_pct: evaluation.speed_delta_pct,
        tcp_ok: true,
        ok: evaluation.ok,
        status: evaluation.status,
        retest_status: evaluation.retest_status,
        message: evaluation.message,
        rounds,
    }
}

/// 将复测测量值应用到已有结果记录。保留原扫描归属与来源，只更新当前可验证
/// 的指标、状态及速度变化信息；失败时仍返回可持久化的结果，确保界面和导出
/// 不会继续把旧的高速结果当作当前可用节点。
pub fn apply_measurement_to_result(
    existing: &ScanResult,
    measurement: &RetestMeasurement,
    tested_at: String,
) -> ScanResult {
    let colo = if measurement.trace.colo.trim().is_empty() {
        existing.colo.clone()
    } else {
        measurement.trace.colo.clone()
    };
    let region = if measurement.trace.ok {
        region_for_any_colo(&colo)
            .unwrap_or(existing.region.as_str())
            .to_string()
    } else {
        existing.region.clone()
    };
    let keep_previous_speed =
        measurement.status == "https_failed" || measurement.status == "latency_failed";
    let speed_mb_s = if keep_previous_speed {
        existing.speed_mb_s
    } else if measurement.download.mb_s > 0.0 {
        measurement.download.mb_s
    } else {
        0.0
    };
    let speed_mbps = if keep_previous_speed {
        existing.speed_mbps
    } else {
        speed_mb_s * 8.0
    };
    let previous_speed = if existing.speed_mb_s > 0.0 {
        Some(existing.speed_mb_s)
    } else {
        existing.previous_speed_mb_s
    };
    let speed_delta_pct = if keep_previous_speed {
        existing.speed_delta_pct
    } else {
        measurement.speed_delta_pct.or_else(|| {
            previous_speed
                .filter(|value| *value > 0.0 && speed_mb_s > 0.0)
                .map(|previous| (speed_mb_s - previous) / previous * 100.0)
        })
    };
    ScanResult {
        id: existing.id,
        scan_id: existing.scan_id.clone(),
        rank: existing.rank,
        ip: existing.ip.clone(),
        port: existing.port,
        region_name: node_display_name(&region, &colo),
        region,
        colo,
        latency: if measurement.latency.attempts > 0 && measurement.latency.avg_ms > 0.0 {
            measurement.latency.avg_ms
        } else {
            existing.latency
        },
        jitter: if measurement.latency.ok {
            measurement.latency.jitter_ms
        } else {
            existing.jitter
        },
        speed_mb_s,
        speed_mbps,
        loss: if measurement.latency.attempts > 0 {
            measurement.latency.loss_pct
        } else {
            existing.loss
        },
        stability: if measurement.tcp_ok {
            measurement.stability
        } else {
            existing.stability
        },
        source: existing.source.clone(),
        status: measurement.status.clone(),
        tested_at: tested_at.clone(),
        download_stability: measurement.download_stability,
        retested_at: tested_at,
        previous_speed_mb_s: previous_speed,
        speed_delta_pct,
        retest_status: measurement.retest_status.clone(),
        retest_count: existing.retest_count.saturating_add(1),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn settings() -> AppSettings {
        AppSettings {
            latency_limit_ms: 1500.0,
            speed_limit_mb_s: 1.0,
            download_seconds: 10,
            min_download_bytes: 64 * 1024,
            stability_rounds: 1,
            ..AppSettings::default()
        }
    }

    fn latency() -> LatencyProbe {
        LatencyProbe {
            ok: true,
            avg_ms: 80.0,
            jitter_ms: 4.0,
            loss_pct: 0.0,
            success: 4,
            attempts: 4,
            ..Default::default()
        }
    }

    fn download(speed: f64, ok: bool) -> DownloadProbe {
        DownloadProbe {
            ok,
            bytes: (speed * 10_000_000.0) as u64,
            seconds: 10.0,
            mb_s: speed,
            mbps: speed * 8.0,
            status: if ok { 200 } else { 0 },
            error: if ok {
                String::new()
            } else {
                "下载请求超时".to_string()
            },
            ..Default::default()
        }
    }

    fn existing_result() -> ScanResult {
        ScanResult {
            id: 7,
            scan_id: "scan-retest-test".to_string(),
            rank: 3,
            ip: "198.51.100.7".to_string(),
            port: 443,
            region_name: "日本东京".to_string(),
            region: "jp".to_string(),
            colo: "NRT".to_string(),
            latency: 60.0,
            jitter: 3.0,
            speed_mb_s: 9.0,
            speed_mbps: 72.0,
            loss: 0.0,
            stability: 100.0,
            source: "test".to_string(),
            status: "passed".to_string(),
            tested_at: "2026-01-01 00:00:00".to_string(),
            download_stability: 0.0,
            retested_at: String::new(),
            previous_speed_mb_s: None,
            speed_delta_pct: None,
            retest_status: "fresh".to_string(),
            retest_count: 0,
        }
    }

    #[test]
    fn two_consistent_download_passes_pass_with_conservative_average() {
        let outcome = evaluate_retest(
            &latency(),
            100.0,
            &[download(10.0, true), download(8.0, true)],
            &settings(),
            Some(9.0),
        );
        assert!(outcome.ok);
        assert_eq!(outcome.status, "passed");
        assert!((outcome.download.mb_s - 9.0).abs() < 1e-9);
        assert!((outcome.download_stability - 80.0).abs() < 1e-9);
        assert_eq!(outcome.retest_status, "stable");
    }

    #[test]
    fn large_speed_drop_marks_degraded_but_still_requires_both_passes() {
        let outcome = evaluate_retest(
            &latency(),
            100.0,
            &[download(2.0, true), download(2.0, true)],
            &settings(),
            Some(5.0),
        );
        assert!(outcome.ok);
        assert_eq!(outcome.retest_status, "degraded");
        assert!(outcome.speed_delta_pct.unwrap() <= DEGRADED_SPEED_DELTA_PCT);
    }

    #[test]
    fn unstable_download_passes_are_excluded_even_when_average_is_fast() {
        let outcome = evaluate_retest(
            &latency(),
            100.0,
            &[download(10.0, true), download(2.0, true)],
            &settings(),
            None,
        );
        assert!(!outcome.ok);
        assert_eq!(outcome.status, "speed_unstable");
        assert!(outcome.download_stability < MIN_DOWNLOAD_STABILITY_PCT);
    }

    #[test]
    fn one_failed_download_pass_marks_retest_failed() {
        let outcome = evaluate_retest(
            &latency(),
            100.0,
            &[download(12.0, true), download(0.0, false)],
            &settings(),
            Some(8.0),
        );
        assert!(!outcome.ok);
        assert_eq!(outcome.status, "download_failed");
        assert_eq!(outcome.retest_status, "failed");
    }

    #[test]
    fn below_speed_limit_is_not_passed() {
        let outcome = evaluate_retest(
            &latency(),
            100.0,
            &[download(0.6, true), download(0.8, true)],
            &settings(),
            Some(2.0),
        );
        assert!(!outcome.ok);
        assert_eq!(outcome.status, "speed_below");
    }

    #[test]
    fn latency_below_limit_is_reference_only() {
        let mut slow = latency();
        slow.avg_ms = 1800.0;
        let outcome = evaluate_retest(
            &slow,
            100.0,
            &[download(9.0, true), download(9.0, true)],
            &settings(),
            None,
        );
        assert!(!outcome.ok);
        assert_eq!(outcome.status, "latency_below");
    }

    #[test]
    fn poor_latency_stability_fails_strict_retest() {
        let outcome = evaluate_retest(
            &latency(),
            25.0,
            &[download(9.0, true), download(9.0, true)],
            &settings(),
            None,
        );
        assert!(!outcome.ok);
        assert_eq!(outcome.status, "latency_unstable");
    }

    #[test]
    fn applying_failed_download_retest_keeps_history_and_excludes_old_fast_speed() {
        let existing = existing_result();
        let mut measurement = RetestMeasurement {
            trace: TraceProbe {
                ok: true,
                colo: "NRT".to_string(),
                ..Default::default()
            },
            latency: latency(),
            stability: 100.0,
            tcp_ok: true,
            ..Default::default()
        };
        let evaluation = evaluate_retest(
            &measurement.latency,
            measurement.stability,
            &[download(0.6, true), download(0.5, true)],
            &settings(),
            Some(existing.speed_mb_s),
        );
        measurement.download = evaluation.download;
        measurement.download_stability = evaluation.download_stability;
        measurement.speed_delta_pct = evaluation.speed_delta_pct;
        measurement.ok = evaluation.ok;
        measurement.status = evaluation.status;
        measurement.retest_status = evaluation.retest_status;

        let updated =
            apply_measurement_to_result(&existing, &measurement, "2026-01-02 00:00:00".to_string());
        assert_eq!(updated.status, "speed_below");
        assert_eq!(updated.retest_status, "failed");
        assert_eq!(updated.retest_count, 1);
        assert_eq!(updated.previous_speed_mb_s, Some(9.0));
        assert!((updated.speed_mb_s - 0.55).abs() < 1e-9);
        assert_eq!(updated.tested_at, "2026-01-02 00:00:00");
    }

    #[test]
    fn applying_retest_refreshes_real_region_from_trace_colo() {
        let existing = existing_result();
        let mut measurement = RetestMeasurement {
            trace: TraceProbe {
                ok: true,
                colo: "VNO".to_string(),
                ..Default::default()
            },
            latency: latency(),
            stability: 100.0,
            download: download(8.0, true),
            download_stability: 100.0,
            tcp_ok: true,
            ok: true,
            status: "passed".to_string(),
            retest_status: "degraded".to_string(),
            ..Default::default()
        };
        measurement.download_passes = vec![download(8.0, true), download(8.0, true)];

        let updated =
            apply_measurement_to_result(&existing, &measurement, "2026-01-02 00:00:00".to_string());
        assert_eq!(updated.region, "lt");
        assert!(updated.region_name.contains("立陶宛"));
        assert_eq!(updated.retest_status, "degraded");
        assert_eq!(updated.retest_count, 1);
    }
}
