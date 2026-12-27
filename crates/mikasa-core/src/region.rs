use serde::{Deserialize, Serialize};
use std::collections::{BTreeSet, HashMap};
use std::sync::LazyLock;

pub const REGION_ORDER: [&str; 7] = ["hk", "tw", "jp", "sg", "kr", "fr", "us"];

pub const GLOBAL_REGION_ORDER: [&str; 129] = [
    "ae", "al", "am", "ao", "ar", "at", "au", "az", "bb", "bd", "be", "bf", "bg", "bh", "bn", "bo",
    "br", "bt", "bw", "by", "ca", "cd", "ch", "ci", "cl", "cm", "cn", "co", "cr", "cy", "cz", "de",
    "dj", "dk", "do", "dz", "ec", "ee", "eg", "es", "et", "fi", "fj", "gb", "gd", "ge", "gh", "gr",
    "gt", "gu", "gy", "hn", "hr", "hu", "id", "ie", "il", "in", "iq", "is", "it", "jm", "jo", "ke",
    "kg", "kh", "kw", "kz", "la", "lb", "lk", "lt", "lu", "lv", "md", "mg", "mk", "mn", "mo", "mt",
    "mu", "mv", "mw", "mx", "my", "mz", "na", "nc", "ng", "nl", "no", "np", "nz", "om", "pa", "pe",
    "pf", "ph", "pk", "pl", "pr", "ps", "pt", "py", "qa", "re", "ro", "rs", "ru", "rw", "sa", "se",
    "si", "sk", "sn", "sr", "th", "tj", "tn", "tr", "tt", "tz", "ua", "ug", "vn", "xk", "za", "zm",
    "zw",
];

const CATALOG_SOURCE: &str = include_str!("../data/cloudflare-colos.tsv");

struct CatalogCountry {
    name: &'static str,
    flag: String,
}

struct CatalogColo {
    region: &'static str,
    city: &'static str,
}

struct RegionCatalog {
    countries: HashMap<&'static str, CatalogCountry>,
    colos: HashMap<&'static str, CatalogColo>,
    region_colos: HashMap<&'static str, Vec<&'static str>>,
}

fn country_flag(code: &str) -> String {
    code.bytes()
        .filter(u8::is_ascii_alphabetic)
        .map(|byte| {
            char::from_u32(0x1F1E6 + u32::from(byte.to_ascii_uppercase() - b'A'))
                .unwrap_or('🌐')
        })
        .collect()
}

fn load_catalog() -> RegionCatalog {
    let mut countries: HashMap<&'static str, CatalogCountry> = HashMap::new();
    let mut colos: HashMap<&'static str, CatalogColo> = HashMap::new();
    let mut region_colos: HashMap<&'static str, Vec<&'static str>> = HashMap::new();
    for line in CATALOG_SOURCE.lines() {
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let mut fields = line.split('\t');
        match fields.next() {
            Some("C") => {
                let Some(code) = fields.next() else { continue };
                let Some(name) = fields.next() else { continue };
                countries.insert(
                    code,
                    CatalogCountry {
                        name,
                        flag: country_flag(code),
                    },
                );
            }
            Some("O") => {
                let Some(colo) = fields.next() else { continue };
                let Some(region) = fields.next() else { continue };
                let Some(city) = fields.next() else { continue };
                colos.insert(colo, CatalogColo { region, city });
                region_colos.entry(region).or_default().push(colo);
            }
            _ => {}
        }
    }
    RegionCatalog {
        countries,
        colos,
        region_colos,
    }
}

static REGION_CATALOG: LazyLock<RegionCatalog> = LazyLock::new(load_catalog);

fn catalog() -> &'static RegionCatalog {
    &REGION_CATALOG
}

fn normalized_region(key: &str) -> String {
    key.trim().to_ascii_lowercase()
}

fn normalized_colo(colo: &str) -> String {
    colo.trim().to_ascii_uppercase()
}

/// 完整 Cloudflare colo 目录包含的已知国家/地区 key。
pub fn is_known_region(key: &str) -> bool {
    let key = normalized_region(key);
    catalog().countries.contains_key(key.as_str())
}

/// 把 ISO-3166-1 alpha-2 国家/地区代码映射到目录中的稳定小写 key。
pub fn region_key_for_code(code: &str) -> Option<&'static str> {
    let code = code.trim();
    if code.is_empty() {
        return None;
    }
    REGION_ORDER
        .iter()
        .chain(GLOBAL_REGION_ORDER.iter())
        .copied()
        .find(|key| key.eq_ignore_ascii_case(code))
}

/// 地区展示顺序：已选首选地区保持用户顺序，其后为全球已知国家，再为全球聚合与未知地区。
pub fn region_sort_position(key: &str) -> usize {
    let key = normalized_region(key);
    if let Some(index) = REGION_ORDER.iter().position(|value| *value == key) {
        return index;
    }
    if let Some(index) = GLOBAL_REGION_ORDER.iter().position(|value| *value == key) {
        return REGION_ORDER.len() + index;
    }
    match key.as_str() {
        "global" => REGION_ORDER.len() + GLOBAL_REGION_ORDER.len(),
        _ => REGION_ORDER.len() + GLOBAL_REGION_ORDER.len() + 1,
    }
}

pub fn region_name(key: &str) -> &'static str {
    match key {
        "global" => return "全球其他地区",
        "unknown" => return "未知地区",
        "all" => return "全部地区",
        _ => {}
    }
    let key = normalized_region(key);
    catalog()
        .countries
        .get(key.as_str())
        .map(|country| country.name)
        .unwrap_or("未知地区")
}

pub fn region_flag(key: &str) -> &'static str {
    match key {
        "global" => return "🌐",
        "unknown" => return "❓",
        "all" => return "🌍",
        _ => {}
    }
    let key = normalized_region(key);
    catalog()
        .countries
        .get(key.as_str())
        .map(|country| country.flag.as_str())
        .unwrap_or("🌐")
}

pub fn region_colos(key: &str) -> &'static [&'static str] {
    let key = normalized_region(key);
    // 统一从完整 colo 目录派生，避免首选地区手写子集遗漏 HND/CTS/BOD/LYS 等
    // 真实存在的 Cloudflare 机房，导致目录元数据与识别结果不一致。
    catalog()
        .region_colos
        .get(key.as_str())
        .map(Vec::as_slice)
        .unwrap_or(&[])
}

fn chinese_city(colo: &str) -> Option<&'static str> {
    let city = match colo {
        "HKG" => "香港",
        "TPE" => "台北",
        "KHH" => "高雄",
        "RMQ" => "台中",
        "NRT" | "HND" => "东京",
        "KIX" | "ITM" => "大阪",
        "UKB" => "神户",
        "FUK" => "福冈",
        "OKA" => "冲绳",
        "CTS" => "札幌",
        "SIN" => "新加坡",
        "ICN" | "SEL" => "首尔",
        "CDG" => "巴黎",
        "MRS" => "马赛",
        "LAX" => "洛杉矶",
        "SJC" => "圣何塞",
        "SFO" => "旧金山",
        "SEA" => "西雅图",
        "ORD" => "芝加哥",
        "IAD" => "阿什本",
        "ATL" => "亚特兰大",
        "DFW" => "达拉斯",
        "MIA" => "迈阿密",
        "EWR" => "纽瓦克",
        "BOS" => "波士顿",
        "DEN" => "丹佛",
        "PHX" => "凤凰城",
        "IAH" => "休斯敦",
        "LAS" => "拉斯维加斯",
        "MSP" => "明尼阿波利斯",
        "DTW" => "底特律",
        "PHL" => "费城",
        "SAN" => "圣迭戈",
        "CLT" => "夏洛特",
        "SLC" => "盐湖城",
        "PDX" => "波特兰",
        "AUS" => "奥斯汀",
        "YYZ" => "多伦多",
        "YVR" => "温哥华",
        "YUL" => "蒙特利尔",
        "YYC" => "卡尔加里",
        "FRA" => "法兰克福",
        "DUS" => "杜塞尔多夫",
        "TXL" | "BER" => "柏林",
        "MUC" => "慕尼黑",
        "HAM" => "汉堡",
        "LHR" | "LGW" => "伦敦",
        "MAN" => "曼彻斯特",
        "EDI" => "爱丁堡",
        "SYD" => "悉尼",
        "MEL" => "墨尔本",
        "BNE" => "布里斯班",
        "PER" => "珀斯",
        "ADL" => "阿德莱德",
        "AMS" => "阿姆斯特丹",
        "ZRH" => "苏黎世",
        "ARN" => "斯德哥尔摩",
        "HEL" => "赫尔辛基",
        "OSL" => "奥斯陆",
        "CPH" => "哥本哈根",
        "MAD" => "马德里",
        "BCN" => "巴塞罗那",
        "MXP" => "米兰",
        "FCO" => "罗马",
        "WAW" => "华沙",
        "VIE" => "维也纳",
        "PRG" => "布拉格",
        "IST" => "伊斯坦布尔",
        "DXB" => "迪拜",
        "TLV" => "特拉维夫",
        "JNB" => "约翰内斯堡",
        "CPT" => "开普敦",
        "GRU" => "圣保罗",
        "GIG" => "里约热内卢",
        "EZE" => "布宜诺斯艾利斯",
        "SCL" => "圣地亚哥",
        "BOG" => "波哥大",
        "LIM" => "利马",
        "MEX" => "墨西哥城",
        "KUL" => "吉隆坡",
        "BKK" => "曼谷",
        "SGN" => "胡志明市",
        "HAN" => "河内",
        "MNL" => "马尼拉",
        "BOM" => "孟买",
        "MAA" => "金奈",
        "DEL" => "新德里",
        "BLR" => "班加罗尔",
        "SVO" | "DME" => "莫斯科",
        "LED" => "圣彼得堡",
        "AKL" => "奥克兰",
        "GVA" => "日内瓦",
        "GOT" => "哥德堡",
        "STR" => "斯图加特",
        "DUB" => "都柏林",
        "LIS" => "里斯本",
        "OTP" => "布加勒斯特",
        "BUD" => "布达佩斯",
        "ATH" => "雅典",
        "TIA" => "地拉那",
        _ => return None,
    };
    Some(city)
}

pub fn colo_city(colo: &str) -> Option<&'static str> {
    let colo = normalized_colo(colo);
    if let Some(city) = chinese_city(&colo) {
        return Some(city);
    }
    catalog()
        .colos
        .get(colo.as_str())
        .map(|entry| entry.city)
}

pub fn node_display_name(region: &str, colo: &str) -> String {
    let region = region_key_for_code(region).unwrap_or(region.trim());
    if region == "unknown" || region == "global" {
        return region_name(region).to_string();
    }
    if matches!(region, "hk" | "tw" | "sg") {
        return region_name(region).to_string();
    }
    match colo_city(colo) {
        Some(city) if city.is_ascii() => format!("{} · {}", region_name(region), city),
        Some(city) => format!("{}{}", region_name(region), city),
        None => region_name(region).to_string(),
    }
}

pub fn region_for_colo(colo: &str) -> Option<&'static str> {
    let colo = normalized_colo(colo);
    for key in REGION_ORDER {
        if region_colos(key)
            .iter()
            .any(|candidate| *candidate == colo.as_str())
        {
            return Some(key);
        }
    }
    None
}

pub fn global_region_for_colo(colo: &str) -> Option<&'static str> {
    let colo = normalized_colo(colo);
    if colo.is_empty() {
        return None;
    }
    Some(
        catalog()
            .colos
            .get(colo.as_str())
            .map(|entry| entry.region)
            .unwrap_or("unknown"),
    )
}

pub fn region_for_any_colo(colo: &str) -> Option<&'static str> {
    region_for_colo(colo).or_else(|| global_region_for_colo(colo))
}

/// Windows rank/export grouping: preferred regions keep their key, known
/// non-preferred countries are grouped as `global`, and unknown colos as
/// `unknown`.
pub fn group_for_region(region: &str) -> &str {
    let key = region_key_for_code(region)
        .map(str::to_string)
        .unwrap_or_else(|| normalized_region(region));
    if REGION_ORDER.contains(&key.as_str()) {
        REGION_ORDER
            .iter()
            .copied()
            .find(|value| *value == key)
            .unwrap_or("unknown")
    } else if key == "global" {
        "global"
    } else if key == "unknown" || key.is_empty() || !is_known_region(&key) {
        "unknown"
    } else {
        "global"
    }
}

/// 按本次勾选的目标地区计算下载候选与统计分组：
/// - `unknown` 保持 `unknown`；
/// - 已勾选的首选地区保持其地区 key；
/// - 其他已知地区（包括未勾选的首选地区）统一归入 `global`。
pub fn effective_region_group<'a>(region: &'a str, selected_regions: &[String]) -> &'a str {
    let canonical = region_key_for_code(region).unwrap_or(region);
    if canonical == "unknown"
        || canonical.is_empty()
        || (!REGION_ORDER.contains(&canonical)
            && !is_known_region(canonical)
            && canonical != "global")
    {
        "unknown"
    } else if REGION_ORDER.contains(&canonical)
        && selected_regions.iter().any(|key| key == canonical)
    {
        canonical
    } else {
        "global"
    }
}

/// 扫描调度使用的国家归属：已知初始地区保持不变；来源未识别或标记为
/// `unknown/global` 时，用上一次真实 CF-RAY colo 恢复国家，避免这些节点
/// 全部挤进同一个探索桶。
pub fn candidate_region_for_scheduling(initial_region: &str, last_colo: &str) -> String {
    if let Some(key) = region_key_for_code(initial_region.trim()) {
        return key.to_string();
    }
    let normalized = normalized_region(initial_region);
    let unresolved =
        normalized.is_empty() || normalized == "unknown" || normalized == "global";
    if unresolved {
        if let Some(key) = region_for_any_colo(last_colo).filter(|key| *key != "unknown") {
            return key.to_string();
        }
    }
    normalized
}

pub fn region_options() -> Vec<RegionInfo> {
    REGION_ORDER
        .iter()
        .map(|key| RegionInfo {
            key: (*key).to_string(),
            name: region_name(key).to_string(),
            flag: region_flag(key).to_string(),
            colos: region_colos(key)
                .iter()
                .map(|colo| (*colo).to_string())
                .collect(),
        })
        .collect()
}

/// 完整已知全球国家/地区选项（不含 7 个首选地区与聚合/未知）。
pub fn global_region_options() -> Vec<RegionInfo> {
    GLOBAL_REGION_ORDER
        .iter()
        .map(|key| RegionInfo {
            key: (*key).to_string(),
            name: region_name(key).to_string(),
            flag: region_flag(key).to_string(),
            colos: region_colos(key)
                .iter()
                .map(|colo| (*colo).to_string())
                .collect(),
        })
        .collect()
}

/// 全部已知国家/地区选项：7 个首选地区在前，其余全球国家随后。
pub fn all_region_options() -> Vec<RegionInfo> {
    REGION_ORDER
        .iter()
        .chain(GLOBAL_REGION_ORDER.iter())
        .map(|key| RegionInfo {
            key: (*key).to_string(),
            name: region_name(key).to_string(),
            flag: region_flag(key).to_string(),
            colos: region_colos(key)
                .iter()
                .map(|colo| (*colo).to_string())
                .collect(),
        })
        .collect()
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct RegionInfo {
    pub key: String,
    pub name: String,
    pub flag: String,
    pub colos: Vec<String>,
}

#[derive(Debug, Clone, Default)]
pub struct RegionBuckets {
    pub preferred: Vec<String>,
    pub global: Vec<String>,
    pub unknown: Vec<String>,
}

pub fn bucket_locale_codes(codes: &[String]) -> RegionBuckets {
    let mut buckets = RegionBuckets::default();
    let mut seen = BTreeSet::<String>::new();
    for code in codes {
        let normalized = region_key_for_code(code)
            .map(str::to_string)
            .unwrap_or_else(|| normalized_region(code));
        if !seen.insert(normalized.clone()) {
            continue;
        }
        if REGION_ORDER.contains(&normalized.as_str()) {
            buckets.preferred.push(normalized);
        } else if normalized == "unknown" {
            buckets.unknown.push(normalized);
        } else if normalized == "global" || is_known_region(&normalized) {
            buckets.global.push(normalized);
        }
    }
    buckets
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn region_order_is_frozen() {
        assert_eq!(REGION_ORDER, ["hk", "tw", "jp", "sg", "kr", "fr", "us"]);
        assert_eq!(GLOBAL_REGION_ORDER.len(), 129);
        let mut expected = catalog()
            .countries
            .keys()
            .copied()
            .filter(|key| !REGION_ORDER.contains(key))
            .collect::<Vec<_>>();
        expected.sort_unstable();
        assert_eq!(GLOBAL_REGION_ORDER.as_slice(), expected.as_slice());
        assert_eq!(all_region_options().len(), 136);
        assert_eq!(global_region_options().len(), 129);
    }

    #[test]
    fn preferred_and_global_colo_mapping_is_unchanged() {
        assert_eq!(region_for_colo("HKG"), Some("hk"));
        assert_eq!(region_for_colo("NRT"), Some("jp"));
        assert_eq!(region_for_colo("FRA"), None);
        assert_eq!(global_region_for_colo("FRA"), Some("de"));
        assert_eq!(region_for_any_colo("SZX"), Some("cn"));
        assert_eq!(region_for_any_colo("gru"), Some("br"));
        assert_eq!(region_for_any_colo("BER"), Some("de"));
        assert_eq!(global_region_for_colo("ZZZ"), Some("unknown"));
        assert_eq!(global_region_for_colo(""), None);
    }

    #[test]
    fn preferred_region_colos_include_every_catalog_colo() {
        for key in REGION_ORDER {
            let options = region_options();
            let listed = options
                .iter()
                .find(|item| item.key == key)
                .map(|item| item.colos.clone())
                .unwrap_or_default();
            let catalog_colos = catalog()
                .colos
                .iter()
                .filter(|(_, entry)| entry.region == key)
                .map(|(colo, _)| (*colo).to_string())
                .collect::<Vec<_>>();
            assert!(!catalog_colos.is_empty(), "{key} should have catalog colos");
            for colo in &catalog_colos {
                assert!(
                    listed.contains(colo),
                    "{key} region_options should include {colo}"
                );
                assert_eq!(region_for_colo(colo), Some(key));
            }
        }
        assert!(region_colos("jp").contains(&"HND"));
        assert!(region_colos("jp").contains(&"CTS"));
        assert!(region_colos("fr").contains(&"BOD"));
    }

    #[test]
    fn catalog_covers_cloudflare_countries_and_legacy_aliases() {
        assert_eq!(catalog().countries.len(), 136);
        assert!(catalog().colos.len() >= 357);
        assert_eq!(region_name("cn"), "中国");
        assert_eq!(region_flag("br"), "🇧🇷");
        assert_eq!(region_name("not-a-region"), "未知地区");
        assert_eq!(region_key_for_code("JP"), Some("jp"));
        assert_eq!(region_key_for_code("de"), Some("de"));
        assert_eq!(region_key_for_code("xx"), None);
        for (colo, entry) in &catalog().colos {
            assert!(
                catalog().countries.contains_key(entry.region),
                "{colo} points to unknown country {}",
                entry.region
            );
            assert_eq!(region_for_any_colo(colo), Some(entry.region));
        }
    }

    #[test]
    fn all_region_options_follow_canonical_order() {
        let options = all_region_options();
        let keys = options.iter().map(|item| item.key.as_str()).collect::<Vec<_>>();
        assert_eq!(&keys[..7], REGION_ORDER.as_slice());
        assert_eq!(&keys[7..], GLOBAL_REGION_ORDER.as_slice());
        assert!(keys.iter().all(|key| !region_flag(key).is_empty()));
    }

    #[test]
    fn grouping_matches_rank_and_export_partitions() {
        assert_eq!(group_for_region("jp"), "jp");
        assert_eq!(group_for_region("de"), "global");
        assert_eq!(group_for_region("DE"), "global");
        assert_eq!(group_for_region("unknown"), "unknown");
        assert_eq!(group_for_region("global"), "global");
    }

    #[test]
    fn effective_group_treats_unselected_preferred_region_as_global() {
        let selected_hk = vec!["hk".to_string()];
        assert_eq!(effective_region_group("hk", &selected_hk), "hk");
        assert_eq!(effective_region_group("jp", &selected_hk), "global");
        assert_eq!(effective_region_group("de", &selected_hk), "global");
        assert_eq!(effective_region_group("unknown", &selected_hk), "unknown");
        assert_eq!(effective_region_group("global", &selected_hk), "global");

        let selected_all = REGION_ORDER
            .iter()
            .map(|key| (*key).to_string())
            .collect::<Vec<_>>();
        assert_eq!(effective_region_group("jp", &selected_all), "jp");
    }

    #[test]
    fn scheduling_uses_real_colo_for_unresolved_candidates() {
        assert_eq!(candidate_region_for_scheduling("unknown", "FRA"), "de");
        assert_eq!(candidate_region_for_scheduling("global", "NRT"), "jp");
        assert_eq!(candidate_region_for_scheduling("", "GRU"), "br");
        assert_eq!(candidate_region_for_scheduling("JP", "LAX"), "jp");
        assert_eq!(candidate_region_for_scheduling("hk", ""), "hk");
        assert_eq!(candidate_region_for_scheduling("unknown", "ZZZ"), "unknown");
        assert_eq!(candidate_region_for_scheduling("", ""), "");
    }

    #[test]
    fn display_names_keep_hk_tw_sg_short_and_add_city_elsewhere() {
        assert_eq!(node_display_name("hk", "HKG"), "香港");
        assert_eq!(node_display_name("tw", "TPE"), "台湾");
        assert_eq!(node_display_name("sg", "SIN"), "新加坡");
        assert_eq!(node_display_name("jp", "NRT"), "日本东京");
        assert_eq!(node_display_name("us", "LAX"), "美国洛杉矶");
        assert_eq!(node_display_name("de", "UNKNOWN"), "德国");
        assert_eq!(node_display_name("BD", "DAC"), "孟加拉国 · Dhaka");
    }

    #[test]
    fn locale_buckets_keep_preferred_global_and_unknown_separate() {
        let buckets = bucket_locale_codes(&[
            "jp".to_string(),
            "de".to_string(),
            "unknown".to_string(),
            "jp".to_string(),
            "global".to_string(),
        ]);
        assert_eq!(buckets.preferred, vec!["jp"]);
        assert_eq!(buckets.global, vec!["de", "global"]);
        assert_eq!(buckets.unknown, vec!["unknown"]);
    }
}
