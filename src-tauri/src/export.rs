use crate::db;
use crate::models::*;
use rusqlite::Connection;
use std::path::{Path, PathBuf};

#[derive(Debug)]
pub struct ExportFile {
    pub name: String,
    pub content: String,
}

fn home_directory() -> PathBuf {
    #[cfg(windows)]
    {
        std::env::var_os("USERPROFILE")
            .map(PathBuf::from)
            .unwrap_or_else(|| PathBuf::from("."))
    }
    #[cfg(not(windows))]
    {
        std::env::var_os("HOME")
            .map(PathBuf::from)
            .unwrap_or_else(|| PathBuf::from("."))
    }
}

#[cfg(test)]
#[allow(dead_code)]
mod legacy_export {
    use super::*;
    use std::collections::BTreeMap;

    fn number_label(value: f64) -> String {
        if (value - value.round()).abs() < 0.005 {
            format!("{value:.0}")
        } else {
            format!("{value:.1}")
        }
    }

    fn txt_value(value: &str) -> String {
        value.replace(['\r', '\n'], " ").trim().to_string()
    }

    fn txt_line(r: &ScanResult, options: &ExportOptions) -> String {
        let mut line = format!("{}:{}#三笠优选", r.ip, r.port);
        if options.include_city && !r.region_name.trim().is_empty() {
            line.push_str(&format!(" | {}", txt_value(&r.region_name)));
        }
        if options.include_speed {
            line.push_str(&format!(" | 下载 {:.2}MB/s", r.speed_mb_s));
        }
        if options.include_latency {
            line.push_str(&format!(" | 延迟 {:.0}ms", r.latency));
        }
        if options.include_colo && !r.colo.trim().is_empty() {
            line.push_str(&format!(" | {}", txt_value(&r.colo)));
        }
        if options.include_source && !r.source.trim().is_empty() {
            line.push_str(&format!(" | {}", txt_value(&r.source)));
        }
        line
    }

    fn csv_escape(value: &str) -> String {
        if value.contains(',') || value.contains('"') || value.contains('\n') {
            format!("\"{}\"", value.replace('"', "\"\""))
        } else {
            value.to_string()
        }
    }

    fn csv_line(r: &ScanResult) -> String {
        [
            csv_escape(&r.ip),
            r.port.to_string(),
            csv_escape(&r.region_name),
            csv_escape(&r.colo),
            format!("{:.1}", r.latency),
            format!("{:.2}", r.speed_mb_s),
            format!("{:.1}", r.speed_mbps),
            format!("{:.1}", r.loss),
            format!("{:.1}", r.stability),
            csv_escape(&r.source),
            csv_escape(&r.tested_at),
        ]
        .join(",")
    }

    fn header(csv: bool) -> &'static str {
        if csv {
            "IP,端口,国家/城市,colo,平均延迟(ms),下载速度(MB/s),下载速度(Mbps),丢包率(%),稳定性(%),来源,测试时间\n"
        } else {
            ""
        }
    }

    fn append_rows(content: &mut String, rows: &[&ScanResult], csv: bool, options: &ExportOptions) {
        content.push_str(header(csv));
        for row in rows {
            if csv {
                content.push_str(&csv_line(row));
            } else {
                content.push_str(&txt_line(row, options));
            }
            content.push('\n');
        }
    }

    fn filter_description(min_speed: f64, max_latency: f64) -> String {
        let mut parts = Vec::new();
        if min_speed > 0.0 {
            parts.push(format!("速度 ≥ {} MB/s", number_label(min_speed)));
        }
        if max_latency > 0.0 {
            parts.push(format!("延迟 ≤ {} ms", number_label(max_latency)));
        }
        if parts.is_empty() {
            String::new()
        } else {
            format!("（{}）", parts.join("、"))
        }
    }

    fn filtered_rows<'a>(
        all_results: &'a [ScanResult],
        options: &ExportOptions,
    ) -> Vec<&'a ScanResult> {
        let min_speed = if options.min_speed_mb_s.is_finite() {
            options.min_speed_mb_s.max(0.0)
        } else {
            0.0
        };
        let max_latency = if options.max_latency_ms.is_finite() {
            options.max_latency_ms.max(0.0)
        } else {
            0.0
        };
        let region = options.region.trim();
        let export_all = region.is_empty() || region.eq_ignore_ascii_case("all");
        let export_global = region.eq_ignore_ascii_case("global");
        let export_unknown = region.eq_ignore_ascii_case("unknown");
        all_results
            .iter()
            .filter(|r| {
                export_all
                    || if export_global {
                        !REGION_ORDER.contains(&r.region.as_str()) && r.region != "unknown"
                    } else if export_unknown {
                        r.region == "unknown"
                    } else {
                        r.region == region
                    }
            })
            .filter(|r| min_speed <= 0.0 || r.speed_mb_s >= min_speed)
            .filter(|r| max_latency <= 0.0 || r.latency <= max_latency)
            .collect()
    }

    fn speed_first(a: &&ScanResult, b: &&ScanResult) -> std::cmp::Ordering {
        b.speed_mb_s
            .partial_cmp(&a.speed_mb_s)
            .unwrap_or(std::cmp::Ordering::Equal)
            .then_with(|| {
                a.latency
                    .partial_cmp(&b.latency)
                    .unwrap_or(std::cmp::Ordering::Equal)
            })
            .then_with(|| a.rank.cmp(&b.rank))
    }

    fn region_order_key(region: &str) -> (usize, &str) {
        let index = REGION_ORDER
            .iter()
            .position(|key| *key == region)
            .unwrap_or(match region {
                "unknown" => 98,
                _ => 97,
            });
        (index, region)
    }

    /// 先按地区分组，再在每个地区内按真实下载速度降序取前 N。
    /// per_region_limit = 0 时保留全部，但仍按地区和速度稳定排序。
    fn selected_rows<'a>(
        all_results: &'a [ScanResult],
        options: &ExportOptions,
    ) -> Vec<&'a ScanResult> {
        let rows = filtered_rows(all_results, options);
        let limit = options.per_region_limit;
        if limit == 0 {
            let mut rows = rows;
            rows.sort_by(|a, b| {
                region_order_key(&a.region)
                    .cmp(&region_order_key(&b.region))
                    .then_with(|| speed_first(a, b))
            });
            return rows;
        }

        let mut grouped: BTreeMap<&str, Vec<&ScanResult>> = BTreeMap::new();
        for row in rows {
            grouped.entry(row.region.as_str()).or_default().push(row);
        }
        let mut selected = Vec::new();
        for (_, mut group) in grouped {
            group.sort_by(speed_first);
            selected.extend(group.into_iter().take(limit));
        }
        selected.sort_by(|a, b| {
            region_order_key(&a.region)
                .cmp(&region_order_key(&b.region))
                .then_with(|| speed_first(a, b))
        });
        selected
    }

    fn filter_file_suffix(options: &ExportOptions) -> String {
        let min_speed = if options.min_speed_mb_s.is_finite() {
            options.min_speed_mb_s.max(0.0)
        } else {
            0.0
        };
        let max_latency = if options.max_latency_ms.is_finite() {
            options.max_latency_ms.max(0.0)
        } else {
            0.0
        };
        let mut parts = Vec::new();
        if min_speed > 0.0 {
            parts.push(format!("{}MBs以上", number_label(min_speed)));
        }
        if max_latency > 0.0 {
            parts.push(format!("{}ms内", number_label(max_latency)));
        }
        if options.per_region_limit > 0 {
            parts.push(format!("每地区前{}", options.per_region_limit));
        }
        if parts.is_empty() {
            String::new()
        } else {
            format!("_{}", parts.join("_"))
        }
    }
}

/// 单个地区只写一个文件；全部地区合并为一个文件。
/// `region` 为空或 "all" 表示全部地区合并。
fn core_export_options(options: &ExportOptions) -> mikasa_core::models::ExportOptions {
    mikasa_core::models::ExportOptions {
        scan_id: options.scan_id.clone(),
        directory: options.directory.clone(),
        format: options.format.clone(),
        region: options.region.clone(),
        per_region_limit: options.per_region_limit,
        min_speed_mb_s: options.min_speed_mb_s,
        max_latency_ms: options.max_latency_ms,
        include_speed: options.include_speed,
        include_latency: options.include_latency,
        include_city: options.include_city,
        include_colo: options.include_colo,
        include_source: options.include_source,
    }
}

fn core_scan_results(results: &[ScanResult]) -> Vec<mikasa_core::models::ScanResult> {
    results
        .iter()
        .map(|result| mikasa_core::models::ScanResult {
            id: result.id,
            scan_id: result.scan_id.clone(),
            rank: result.rank,
            ip: result.ip.clone(),
            port: result.port,
            region: result.region.clone(),
            region_name: result.region_name.clone(),
            colo: result.colo.clone(),
            latency: result.latency,
            jitter: result.jitter,
            speed_mb_s: result.speed_mb_s,
            speed_mbps: result.speed_mbps,
            loss: result.loss,
            stability: result.stability,
            source: result.source.clone(),
            status: result.status.clone(),
            tested_at: result.tested_at.clone(),
            download_stability: result.download_stability,
            retested_at: result.retested_at.clone(),
            previous_speed_mb_s: result.previous_speed_mb_s,
            speed_delta_pct: result.speed_delta_pct,
            retest_status: result.retest_status.clone(),
            retest_count: result.retest_count,
        })
        .collect()
}

fn local_export_files(files: Vec<mikasa_core::export::ExportFile>) -> Vec<ExportFile> {
    files
        .into_iter()
        .map(|file| ExportFile {
            name: file.name,
            content: file.content,
        })
        .collect()
}

pub fn build_export_files(
    conn: &Connection,
    options: &ExportOptions,
) -> Result<Vec<ExportFile>, String> {
    let scan_id = if options.scan_id.trim().is_empty() {
        db::latest_scan_id(conn).ok_or_else(|| "还没有完成的扫描记录，请先执行优选".to_string())?
    } else {
        options.scan_id.trim().to_string()
    };
    let all_results = db::list_results(conn, &scan_id, "all")?;
    let files = mikasa_core::export::build_export_files_from_results(
        &core_scan_results(&all_results),
        &core_export_options(options),
    )
    .map_err(|error| error.message().to_string())?;
    Ok(local_export_files(files))
}

/// GitHub 订阅使用固定的 ASCII 路径，避免中文文件名在脚本、CDN 和客户端里
/// 变成一长串 percent-encoding。合并文件为 all.txt，分地区文件为 JP/all.txt。
pub fn build_github_files(
    conn: &Connection,
    options: &ExportOptions,
    split_regions: bool,
) -> Result<Vec<ExportFile>, String> {
    let scan_id = if options.scan_id.trim().is_empty() {
        db::latest_scan_id(conn).ok_or_else(|| "还没有完成的扫描记录，请先执行优选".to_string())?
    } else {
        options.scan_id.trim().to_string()
    };
    let all_results = db::list_results(conn, &scan_id, "all")?;
    let files = mikasa_core::export::build_github_files_from_results(
        &core_scan_results(&all_results),
        &core_export_options(options),
        split_regions,
    )
    .map_err(|error| error.message().to_string())?;
    Ok(local_export_files(files))
}

pub fn write_exports(
    conn: &Connection,
    directory: &str,
    options: &ExportOptions,
) -> Result<ExportOutcome, String> {
    let files = build_export_files(conn, options)?;
    let node_count = files
        .iter()
        .map(|file| {
            file.content
                .lines()
                .filter(|line| !line.trim().is_empty() && !line.starts_with("IP,"))
                .count()
        })
        .sum();
    let dir = if directory.trim().is_empty() {
        home_directory().join("Documents").join("三笠优选导出")
    } else {
        PathBuf::from(directory)
    };
    std::fs::create_dir_all(&dir).map_err(|e| format!("创建导出目录失败: {e}"))?;
    let mut written = Vec::new();
    for file in &files {
        let target = dir.join(&file.name);
        std::fs::write(&target, file.content.as_bytes())
            .map_err(|e| format!("写入 {} 失败: {e}", target.display()))?;
        written.push(target.to_string_lossy().to_string());
    }
    Ok(ExportOutcome {
        directory: dir.to_string_lossy().to_string(),
        count: node_count,
        files: written,
        format: if options.format.eq_ignore_ascii_case("csv") {
            "csv"
        } else {
            "txt"
        }
        .to_string(),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_result(region: &str) -> ScanResult {
        let colo = if region == "hk" { "HKG" } else { "LAX" };
        ScanResult {
            id: 0,
            scan_id: "scan-test".into(),
            rank: 1,
            ip: "198.51.100.10".into(),
            port: 443,
            region: region.into(),
            region_name: node_display_name(region, colo),
            colo: colo.into(),
            latency: 42.6,
            jitter: 2.0,
            speed_mb_s: 18.35,
            speed_mbps: 146.8,
            loss: 0.0,
            stability: 100.0,
            source: "CM IP 库".into(),
            status: "passed".into(),
            tested_at: "2026-11-23 21:00:00".into(),
            download_stability: 0.0,
            retested_at: String::new(),
            previous_speed_mb_s: None,
            speed_delta_pct: None,
            retest_status: String::new(),
            retest_count: 0,
        }
    }

    fn temp_db() -> (Connection, PathBuf) {
        let path = std::env::temp_dir().join(format!(
            "mikasa-export-test-{}-{}.sqlite",
            std::process::id(),
            uuid::Uuid::new_v4()
        ));
        let _ = std::fs::remove_file(&path);
        let conn = db::open_database(&path).expect("open temp database");
        (conn, path)
    }

    fn seed(conn: &Connection) {
        let req = ScanRequest {
            regions: vec!["hk".into(), "us".into()],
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
            max_candidates: 10,
            source_filter: Vec::new(),
            download_url: None,
        };
        db::create_scan(conn, "scan-test", &req).unwrap();
        db::insert_result(conn, &sample_result("hk")).unwrap();
    }

    fn seed_other_regions(conn: &Connection) {
        let mut de = sample_result("de");
        de.ip = "198.51.100.11".into();
        de.colo = "FRA".into();
        db::insert_result(conn, &de).unwrap();

        let mut unknown = sample_result("unknown");
        unknown.ip = "198.51.100.12".into();
        unknown.colo = "XXX".into();
        db::insert_result(conn, &unknown).unwrap();
    }

    fn export_options() -> ExportOptions {
        ExportOptions {
            scan_id: "scan-test".into(),
            ..Default::default()
        }
    }

    #[test]
    fn exports_all_regions_as_one_file_without_duplicate_ip_suffix() {
        let (conn, path) = temp_db();
        seed(&conn);
        let files = build_export_files(&conn, &export_options()).unwrap();
        assert_eq!(files.len(), 1, "all regions must merge into one file");
        assert_eq!(files[0].name, "全部地区.txt");
        assert!(files[0].content.contains("香港"));
        assert!(files[0].content.contains("下载 18.35MB/s"));
        assert!(!files[0].content.contains("延迟"));
        assert!(!files[0].content.contains("| IP:"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn exports_single_region_as_one_file() {
        let (conn, path) = temp_db();
        seed(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            region: "hk".into(),
            ..Default::default()
        };
        let files = build_export_files(&conn, &options).unwrap();
        assert_eq!(files.len(), 1);
        assert_eq!(files[0].name, "香港.txt");
        assert!(files[0].content.contains("198.51.100.10:443"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn rejects_empty_single_region_export() {
        let (conn, path) = temp_db();
        seed(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            region: "jp".into(),
            ..Default::default()
        };
        let err = build_export_files(&conn, &options).unwrap_err();
        assert!(err.contains("日本筛选后没有符合条件的 IP"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn export_supports_optional_suffix_fields() {
        let (conn, path) = temp_db();
        seed(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            include_latency: true,
            include_colo: true,
            include_source: true,
            ..Default::default()
        };
        let files = build_export_files(&conn, &options).unwrap();
        assert_eq!(
            files[0].content.trim(),
            "198.51.100.10:443#三笠优选 | 香港 | 下载 18.35MB/s | 延迟 43ms | HKG | CM IP 库"
        );
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn export_filters_by_speed_and_latency() {
        let (conn, path) = temp_db();
        seed(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            min_speed_mb_s: 5.0,
            max_latency_ms: 100.0,
            ..Default::default()
        };
        let files = build_export_files(&conn, &options).unwrap();
        assert_eq!(files[0].name, "全部地区_5MBs以上_100ms内.txt");
        assert!(files[0].content.contains("198.51.100.10:443"));

        let too_strict = ExportOptions {
            scan_id: "scan-test".into(),
            min_speed_mb_s: 20.0,
            ..Default::default()
        };
        let err = build_export_files(&conn, &too_strict).unwrap_err();
        assert!(err.contains("速度 ≥ 20 MB/s"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn export_supports_global_and_unknown_regions() {
        let (conn, path) = temp_db();
        seed(&conn);
        seed_other_regions(&conn);

        let global = build_export_files(
            &conn,
            &ExportOptions {
                scan_id: "scan-test".into(),
                region: "global".into(),
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(global.len(), 1);
        assert_eq!(global[0].name, "全球其他地区.txt");
        assert!(global[0].content.contains("198.51.100.11:443"));
        assert!(!global[0].content.contains("198.51.100.12:443"));

        let unknown = build_export_files(
            &conn,
            &ExportOptions {
                scan_id: "scan-test".into(),
                region: "unknown".into(),
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(unknown.len(), 1);
        assert_eq!(unknown[0].name, "未知地区.txt");
        assert!(unknown[0].content.contains("198.51.100.12:443"));
        assert!(!unknown[0].content.contains("198.51.100.11:443"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn github_files_use_ascii_paths_and_split_regions() {
        let (conn, path) = temp_db();
        seed(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            ..Default::default()
        };

        let merged = build_github_files(&conn, &options, false).unwrap();
        assert_eq!(merged.len(), 1);
        assert_eq!(merged[0].name, "all.txt");
        assert!(merged[0].content.contains("198.51.100.10:443"));

        let split = build_github_files(&conn, &options, true).unwrap();
        assert!(split.iter().any(|file| file.name == "HK/all.txt"));
        assert!(split.iter().any(|file| file.name == "all.txt"));
        assert!(!split.iter().any(|file| file.name.contains("全部地区")));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn github_files_split_actual_countries_and_unknown() {
        let (conn, path) = temp_db();
        seed(&conn);
        seed_other_regions(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            ..Default::default()
        };

        let split = build_github_files(&conn, &options, true).unwrap();
        let de = split
            .iter()
            .find(|file| file.name == "DE/all.txt")
            .unwrap();
        let unknown = split
            .iter()
            .find(|file| file.name == "UNKNOWN/all.txt")
            .unwrap();
        assert!(de.content.contains("198.51.100.11:443"));
        assert!(!de.content.contains("198.51.100.12:443"));
        assert!(unknown.content.contains("198.51.100.12:443"));
        assert!(!split.iter().any(|file| file.name == "GLOBAL/all.txt"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn github_files_honour_speed_filter_and_extension() {
        let (conn, path) = temp_db();
        seed(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            format: "csv".into(),
            min_speed_mb_s: 5.0,
            ..Default::default()
        };
        let files = build_github_files(&conn, &options, false).unwrap();
        assert_eq!(files[0].name, "all.csv");
        assert!(files[0].content.starts_with("IP,端口"));

        let strict = ExportOptions {
            scan_id: "scan-test".into(),
            min_speed_mb_s: 50.0,
            ..Default::default()
        };
        let error = build_github_files(&conn, &strict, false).unwrap_err();
        assert!(error.contains("没有符合条件"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn export_limits_each_region_to_fastest_nodes() {
        let (conn, path) = temp_db();
        seed(&conn);
        for (ip, speed) in [
            ("198.51.100.21", 9.0_f64),
            ("198.51.100.22", 30.0_f64),
            ("198.51.100.23", 1.0_f64),
        ] {
            let mut row = sample_result("hk");
            row.ip = ip.into();
            row.speed_mb_s = speed;
            row.speed_mbps = speed * 8.0;
            db::insert_result(&conn, &row).unwrap();
        }
        let files = build_export_files(
            &conn,
            &ExportOptions {
                scan_id: "scan-test".into(),
                per_region_limit: 2,
                ..Default::default()
            },
        )
        .unwrap();
        assert_eq!(files[0].name, "全部地区_每地区前2.txt");
        assert!(files[0].content.contains("198.51.100.22:443"));
        assert!(files[0].content.contains("198.51.100.10:443"));
        assert!(!files[0].content.contains("198.51.100.21:443"));
        assert!(!files[0].content.contains("198.51.100.23:443"));
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn node_names_include_city_for_supported_countries() {
        assert_eq!(node_display_name("jp", "NRT"), "日本东京");
        assert_eq!(node_display_name("jp", "KIX"), "日本大阪");
        assert_eq!(node_display_name("us", "LAX"), "美国洛杉矶");
        assert_eq!(node_display_name("hk", "HKG"), "香港");
        assert_eq!(node_display_name("tw", "TPE"), "台湾");
        assert_eq!(node_display_name("sg", "SIN"), "新加坡");
    }

    #[test]
    fn windows_export_adapter_is_byte_equivalent_to_shared_core() {
        let (conn, path) = temp_db();
        seed(&conn);
        seed_other_regions(&conn);
        let options = ExportOptions {
            scan_id: "scan-test".into(),
            include_latency: true,
            include_colo: true,
            include_source: true,
            per_region_limit: 1,
            ..Default::default()
        };
        let local = build_export_files(&conn, &options).unwrap();
        let core_results = core_scan_results(&db::list_results(&conn, "scan-test", "all").unwrap());
        let shared = mikasa_core::export::build_export_files_from_results(
            &core_results,
            &core_export_options(&options),
        )
        .unwrap();
        let local_pairs = local
            .iter()
            .map(|file| (file.name.clone(), file.content.clone()))
            .collect::<Vec<_>>();
        let shared_pairs = shared
            .iter()
            .map(|file| (file.name.clone(), file.content.clone()))
            .collect::<Vec<_>>();
        assert_eq!(local_pairs, shared_pairs);

        let local_github = build_github_files(&conn, &options, true).unwrap();
        let shared_github = mikasa_core::export::build_github_files_from_results(
            &core_results,
            &core_export_options(&options),
            true,
        )
        .unwrap();
        let local_pairs = local_github
            .iter()
            .map(|file| (file.name.clone(), file.content.clone()))
            .collect::<Vec<_>>();
        let shared_pairs = shared_github
            .iter()
            .map(|file| (file.name.clone(), file.content.clone()))
            .collect::<Vec<_>>();
        assert_eq!(local_pairs, shared_pairs);
        let _ = std::fs::remove_file(path);
    }
}

pub fn ensure_directory(path: &str) -> Result<(), String> {
    if path.trim().is_empty() {
        return Ok(());
    }
    let p = Path::new(path);
    if p.exists() && !p.is_dir() {
        return Err("导出路径不是文件夹".to_string());
    }
    std::fs::create_dir_all(p).map_err(|e| format!("创建目录失败: {e}"))
}
