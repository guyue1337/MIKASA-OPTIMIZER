use crate::models::{ExportOptions, ScanResult};
use crate::region::{region_name, region_sort_position, REGION_ORDER};
use crate::CoreError;
use std::collections::BTreeMap;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ExportFile {
    pub name: String,
    pub content: String,
}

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

fn txt_line(result: &ScanResult, options: &ExportOptions) -> String {
    let mut line = format!("{}:{}#三笠优选", result.ip, result.port);
    if options.include_city && !result.region_name.trim().is_empty() {
        line.push_str(&format!(" | {}", txt_value(&result.region_name)));
    }
    if options.include_speed {
        line.push_str(&format!(" | 下载 {:.2}MB/s", result.speed_mb_s));
    }
    if options.include_latency {
        line.push_str(&format!(" | 延迟 {:.0}ms", result.latency));
    }
    if options.include_colo && !result.colo.trim().is_empty() {
        line.push_str(&format!(" | {}", txt_value(&result.colo)));
    }
    if options.include_source && !result.source.trim().is_empty() {
        line.push_str(&format!(" | {}", txt_value(&result.source)));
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

fn csv_line(result: &ScanResult) -> String {
    [
        csv_escape(&result.ip),
        result.port.to_string(),
        csv_escape(&result.region_name),
        csv_escape(&result.colo),
        format!("{:.1}", result.latency),
        format!("{:.2}", result.speed_mb_s),
        format!("{:.1}", result.speed_mbps),
        format!("{:.1}", result.loss),
        format!("{:.1}", result.stability),
        csv_escape(&result.source),
        csv_escape(&result.tested_at),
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
        .filter(|result| {
            export_all
                || if export_global {
                    !REGION_ORDER.contains(&result.region.as_str()) && result.region != "unknown"
                } else if export_unknown {
                    result.region == "unknown"
                } else {
                    result.region == region
                }
        })
        .filter(|result| min_speed <= 0.0 || result.speed_mb_s >= min_speed)
        .filter(|result| max_latency <= 0.0 || result.latency <= max_latency)
        .collect()
}

fn speed_first(left: &&ScanResult, right: &&ScanResult) -> std::cmp::Ordering {
    right
        .speed_mb_s
        .partial_cmp(&left.speed_mb_s)
        .unwrap_or(std::cmp::Ordering::Equal)
        .then_with(|| {
            left.latency
                .partial_cmp(&right.latency)
                .unwrap_or(std::cmp::Ordering::Equal)
        })
        .then_with(|| left.rank.cmp(&right.rank))
}

fn region_order_key(region: &str) -> (usize, &str) {
    (region_sort_position(region), region)
}

fn selected_rows<'a>(
    all_results: &'a [ScanResult],
    options: &ExportOptions,
) -> Vec<&'a ScanResult> {
    let rows = filtered_rows(all_results, options);
    let limit = options.per_region_limit;
    if limit == 0 {
        let mut rows = rows;
        rows.sort_by(|left, right| {
            region_order_key(&left.region)
                .cmp(&region_order_key(&right.region))
                .then_with(|| speed_first(left, right))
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
    selected.sort_by(|left, right| {
        region_order_key(&left.region)
            .cmp(&region_order_key(&right.region))
            .then_with(|| speed_first(left, right))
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

pub fn build_export_files_from_results(
    all_results: &[ScanResult],
    options: &ExportOptions,
) -> Result<Vec<ExportFile>, CoreError> {
    // Formal exports only contain fully passed results. Reference rows must
    // never be silently mixed into a client subscription.
    let passed: Vec<ScanResult> = all_results
        .iter()
        .filter(|result| result.status == "passed")
        .cloned()
        .collect();
    if passed.is_empty() {
        return Err(CoreError::validation(
            "该扫描没有同时满足延迟、下载速度与稳定性要求的 IP，不能生成正式优选文件",
        ));
    }

    let csv = options.format.eq_ignore_ascii_case("csv");
    let extension = if csv { "csv" } else { "txt" };
    let region = options.region.trim();
    let export_all = region.is_empty() || region.eq_ignore_ascii_case("all");
    let rows = selected_rows(&passed, options);
    if rows.is_empty() {
        let region_label = if export_all {
            "全部地区"
        } else {
            region_name(region)
        };
        let min_speed = options.min_speed_mb_s.max(0.0);
        let max_latency = options.max_latency_ms.max(0.0);
        return Err(CoreError::validation(format!(
            "{}筛选后没有符合条件的 IP{}，请降低筛选条件或重新扫描",
            region_label,
            filter_description(min_speed, max_latency)
        )));
    }

    let base_name = if export_all {
        "全部地区".to_string()
    } else {
        region_name(region).to_string()
    };
    let mut content = String::new();
    append_rows(&mut content, &rows, csv, options);
    Ok(vec![ExportFile {
        name: format!("{}{}.{extension}", base_name, filter_file_suffix(options)),
        content,
    }])
}

pub fn build_github_files_from_results(
    all_results: &[ScanResult],
    options: &ExportOptions,
    split_regions: bool,
) -> Result<Vec<ExportFile>, CoreError> {
    let extension = if options.format.eq_ignore_ascii_case("csv") {
        "csv"
    } else {
        "txt"
    };
    let mut files = Vec::new();

    if split_regions {
        let mut region_keys = all_results
            .iter()
            .filter(|result| result.status == "passed")
            .map(|result| result.region.trim().to_string())
            .filter(|region| !region.is_empty())
            .collect::<Vec<_>>();
        region_keys.sort_by(|left, right| {
            region_sort_position(left)
                .cmp(&region_sort_position(right))
                .then_with(|| left.cmp(right))
        });
        region_keys.dedup();
        for code in region_keys {
            let mut regional = options.clone();
            regional.region = code.to_string();
            match build_export_files_from_results(all_results, &regional) {
                Ok(mut built) => {
                    if let Some(mut file) = built.pop() {
                        file.name = format!("{}/all.{extension}", code.to_ascii_uppercase());
                        files.push(file);
                    }
                }
                Err(error) if error.message().contains("没有符合条件") => {}
                Err(error) => return Err(error),
            }
        }

        let mut merged = options.clone();
        merged.region = "all".to_string();
        let mut all = build_export_files_from_results(all_results, &merged)?;
        if let Some(mut file) = all.pop() {
            file.name = format!("all.{extension}");
            files.push(file);
        }
    } else {
        let region = options.region.trim();
        let mut built = build_export_files_from_results(all_results, options)?;
        if let Some(mut file) = built.pop() {
            file.name = if region.is_empty() || region.eq_ignore_ascii_case("all") {
                format!("all.{extension}")
            } else {
                format!("{}/all.{extension}", region.to_ascii_uppercase())
            };
            files.push(file);
        }
    }

    if files.is_empty() {
        return Err(CoreError::validation(
            "没有符合筛选条件的 IP，无法生成 GitHub 订阅文件",
        ));
    }
    Ok(files)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample_result(region: &str, region_name: &str) -> ScanResult {
        ScanResult {
            id: 0,
            scan_id: "scan-1".to_string(),
            rank: 1,
            ip: "198.51.100.1".to_string(),
            port: 443,
            region: region.to_string(),
            region_name: region_name.to_string(),
            colo: "NRT".to_string(),
            latency: 42.0,
            jitter: 2.0,
            speed_mb_s: 5.0,
            speed_mbps: 40.0,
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
    fn txt_line_matches_the_real_client_format() {
        let result = ScanResult {
            ip: "54.250.164.93".to_string(),
            port: 443,
            region: "jp".to_string(),
            region_name: "日本".to_string(),
            speed_mb_s: 7.86,
            latency: 42.0,
            ..sample_result("jp", "日本")
        };
        let options = ExportOptions::default();
        assert_eq!(
            txt_line(&result, &options),
            "54.250.164.93:443#三笠优选 | 日本 | 下载 7.86MB/s"
        );
    }

    #[test]
    fn csv_header_and_column_order_are_frozen() {
        let result = sample_result("jp", "日本");
        let options = ExportOptions {
            format: "csv".to_string(),
            ..Default::default()
        };
        let files = build_export_files_from_results(&[result], &options).unwrap();
        let lines: Vec<&str> = files[0].content.lines().collect();
        assert_eq!(
            lines[0],
            "IP,端口,国家/城市,colo,平均延迟(ms),下载速度(MB/s),下载速度(Mbps),丢包率(%),稳定性(%),来源,测试时间"
        );
        assert_eq!(
            lines[1],
            "198.51.100.1,443,日本,NRT,42.0,5.00,40.0,0.0,100.0,cloudflare,2026-11-30 10:00:00"
        );
    }

    #[test]
    fn per_region_limit_keeps_the_fastest_rows_per_region() {
        let mut jp_fast = sample_result("jp", "日本");
        jp_fast.ip = "198.51.100.30".to_string();
        jp_fast.speed_mb_s = 30.0;
        let mut jp_slow = sample_result("jp", "日本");
        jp_slow.ip = "198.51.100.10".to_string();
        jp_slow.speed_mb_s = 10.0;
        let mut hk = sample_result("hk", "香港");
        hk.ip = "198.51.100.20".to_string();
        hk.speed_mb_s = 20.0;
        let mut de = sample_result("de", "德国");
        de.ip = "198.51.100.1".to_string();
        de.speed_mb_s = 1.0;

        let options = ExportOptions {
            per_region_limit: 1,
            region: "jp".to_string(),
            include_city: false,
            include_speed: false,
            ..Default::default()
        };
        let files = build_export_files_from_results(&[jp_slow, jp_fast, hk, de], &options).unwrap();
        assert_eq!(files[0].content, "198.51.100.30:443#三笠优选\n");
    }

    #[test]
    fn global_and_unknown_partitions_are_exclusive() {
        let mut global = sample_result("de", "德国");
        global.ip = "198.51.100.11".to_string();
        let mut unknown = sample_result("unknown", "未知地区");
        unknown.ip = "198.51.100.12".to_string();
        let preferred = sample_result("hk", "香港");

        let global_options = ExportOptions {
            region: "global".to_string(),
            include_city: false,
            include_speed: false,
            ..Default::default()
        };
        let global_file = build_export_files_from_results(
            &[global.clone(), unknown.clone(), preferred.clone()],
            &global_options,
        )
        .unwrap();
        assert!(global_file[0].content.contains("198.51.100.11"));
        assert!(!global_file[0].content.contains("198.51.100.12"));
        assert!(!global_file[0].content.contains("198.51.100.1:443"));

        let unknown_options = ExportOptions {
            region: "unknown".to_string(),
            include_city: false,
            include_speed: false,
            ..Default::default()
        };
        let unknown_file =
            build_export_files_from_results(&[global, unknown, preferred], &unknown_options)
                .unwrap();
        assert!(unknown_file[0].content.contains("198.51.100.12"));
        assert!(!unknown_file[0].content.contains("198.51.100.11"));
    }

    #[test]
    fn github_split_uses_actual_countries_and_keeps_unknown_separate() {
        let mut de = sample_result("de", "德国");
        de.ip = "198.51.100.11".to_string();
        let mut unknown = sample_result("unknown", "未知地区");
        unknown.ip = "198.51.100.12".to_string();
        let mut jp = sample_result("jp", "日本");
        jp.ip = "198.51.100.13".to_string();
        let options = ExportOptions {
            include_city: false,
            include_speed: false,
            ..Default::default()
        };
        let files = build_github_files_from_results(&[jp, de, unknown], &options, true).unwrap();
        let jp_file = files.iter().find(|file| file.name == "JP/all.txt").unwrap();
        let de_file = files
            .iter()
            .find(|file| file.name == "DE/all.txt")
            .unwrap();
        let unknown_file = files
            .iter()
            .find(|file| file.name == "UNKNOWN/all.txt")
            .unwrap();
        assert!(jp_file.content.contains("198.51.100.13:443"));
        assert!(de_file.content.contains("198.51.100.11:443"));
        assert!(!de_file.content.contains("198.51.100.12:443"));
        assert!(unknown_file.content.contains("198.51.100.12:443"));
        assert!(!files.iter().any(|file| file.name == "GLOBAL/all.txt"));
    }

    #[test]
    fn github_split_keeps_legacy_global_rows_exportable() {
        let mut global = sample_result("global", "全球其他地区");
        global.ip = "198.51.100.21".to_string();
        let options = ExportOptions {
            include_city: false,
            include_speed: false,
            ..Default::default()
        };
        let files = build_github_files_from_results(&[global], &options, true).unwrap();
        let global_file = files
            .iter()
            .find(|file| file.name == "GLOBAL/all.txt")
            .unwrap();
        assert!(global_file.content.contains("198.51.100.21:443"));
    }
}
