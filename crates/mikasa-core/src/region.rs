use serde::{Deserialize, Serialize};
use std::collections::BTreeSet;

pub const REGION_ORDER: [&str; 7] = ["hk", "tw", "jp", "sg", "kr", "fr", "us"];

pub const GLOBAL_REGION_ORDER: [&str; 31] = [
    "ca", "de", "gb", "au", "nl", "ch", "se", "fi", "no", "dk", "es", "it", "pl", "at", "cz", "tr",
    "ae", "il", "za", "br", "ar", "cl", "co", "pe", "mx", "my", "th", "vn", "ph", "in", "nz",
];

pub fn region_name(key: &str) -> &'static str {
    match key {
        "hk" => "香港",
        "tw" => "台湾",
        "jp" => "日本",
        "sg" => "新加坡",
        "kr" => "韩国",
        "fr" => "法国",
        "us" => "美国",
        "ca" => "加拿大",
        "de" => "德国",
        "gb" => "英国",
        "au" => "澳大利亚",
        "nl" => "荷兰",
        "ch" => "瑞士",
        "se" => "瑞典",
        "fi" => "芬兰",
        "no" => "挪威",
        "dk" => "丹麦",
        "es" => "西班牙",
        "it" => "意大利",
        "pl" => "波兰",
        "at" => "奥地利",
        "cz" => "捷克",
        "tr" => "土耳其",
        "ae" => "阿联酋",
        "il" => "以色列",
        "za" => "南非",
        "br" => "巴西",
        "ar" => "阿根廷",
        "cl" => "智利",
        "co" => "哥伦比亚",
        "pe" => "秘鲁",
        "mx" => "墨西哥",
        "my" => "马来西亚",
        "th" => "泰国",
        "vn" => "越南",
        "ph" => "菲律宾",
        "in" => "印度",
        "ru" => "俄罗斯",
        "nz" => "新西兰",
        "global" => "全球其他地区",
        "unknown" => "未知地区",
        "all" => "全部地区",
        _ => "未知地区",
    }
}

pub fn region_flag(key: &str) -> &'static str {
    match key {
        "hk" => "🇭🇰",
        "tw" => "🇹🇼",
        "jp" => "🇯🇵",
        "sg" => "🇸🇬",
        "kr" => "🇰🇷",
        "fr" => "🇫🇷",
        "us" => "🇺🇸",
        "ca" => "🇨🇦",
        "de" => "🇩🇪",
        "gb" => "🇬🇧",
        "au" => "🇦🇺",
        "nl" => "🇳🇱",
        "ch" => "🇨🇭",
        "se" => "🇸🇪",
        "fi" => "🇫🇮",
        "no" => "🇳🇴",
        "dk" => "🇩🇰",
        "es" => "🇪🇸",
        "it" => "🇮🇹",
        "pl" => "🇵🇱",
        "at" => "🇦🇹",
        "cz" => "🇨🇿",
        "tr" => "🇹🇷",
        "ae" => "🇦🇪",
        "il" => "🇮🇱",
        "za" => "🇿🇦",
        "br" => "🇧🇷",
        "ar" => "🇦🇷",
        "cl" => "🇨🇱",
        "co" => "🇨🇴",
        "pe" => "🇵🇪",
        "mx" => "🇲🇽",
        "my" => "🇲🇾",
        "th" => "🇹🇭",
        "vn" => "🇻🇳",
        "ph" => "🇵🇭",
        "in" => "🇮🇳",
        "ru" => "🇷🇺",
        "nz" => "🇳🇿",
        _ => "🌐",
    }
}

pub fn region_colos(key: &str) -> &'static [&'static str] {
    match key {
        "hk" => &["HKG"],
        "tw" => &["TPE", "KHH", "RMQ"],
        "jp" => &["NRT", "KIX", "FUK", "OKA", "UKB", "ITM"],
        "sg" => &["SIN"],
        "kr" => &["ICN", "SEL"],
        "fr" => &["CDG", "MRS"],
        "us" => &[
            "LAX", "SJC", "SEA", "ORD", "IAD", "ATL", "DFW", "MIA", "EWR", "BOS", "DEN", "PHX",
            "IAH", "LAS", "MSP", "DTW", "PHL", "SAN", "CLT", "SLC", "PDX", "AUS",
        ],
        _ => &[],
    }
}

pub fn colo_city(colo: &str) -> Option<&'static str> {
    let city = match colo.trim().to_ascii_uppercase().as_str() {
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
        "BER" => "柏林",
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
        "AKL" => "奥克兰",
        _ => return None,
    };
    Some(city)
}

pub fn node_display_name(region: &str, colo: &str) -> String {
    let region = region.trim();
    if region == "unknown" || region == "global" {
        return region_name(region).to_string();
    }
    if matches!(region, "hk" | "tw" | "sg") {
        return region_name(region).to_string();
    }
    match colo_city(colo) {
        Some(city) => format!("{}{}", region_name(region), city),
        None => region_name(region).to_string(),
    }
}

pub fn region_for_colo(colo: &str) -> Option<&'static str> {
    let colo = colo.to_ascii_uppercase();
    for key in REGION_ORDER {
        if region_colos(key).iter().any(|candidate| *candidate == colo) {
            return Some(key);
        }
    }
    None
}

pub fn global_region_for_colo(colo: &str) -> Option<&'static str> {
    let key = match colo.trim().to_ascii_uppercase().as_str() {
        "HKG" => "hk",
        "TPE" | "KHH" | "RMQ" => "tw",
        "NRT" | "KIX" | "FUK" | "OKA" | "UKB" | "ITM" => "jp",
        "SIN" => "sg",
        "ICN" | "SEL" => "kr",
        "CDG" | "MRS" => "fr",
        "LAX" | "SJC" | "SEA" | "ORD" | "IAD" | "DFW" | "ATL" | "EWR" | "MIA" | "DEN" | "BOS"
        | "SFO" | "PHX" | "IAH" | "LAS" | "MSP" | "DTW" | "PHL" | "SAN" | "CLT" | "SLC" | "PDX"
        | "AUS" => "us",
        "YYZ" | "YVR" | "YUL" | "YYC" => "ca",
        "FRA" | "DUS" | "BER" | "MUC" | "HAM" => "de",
        "LHR" | "LGW" | "MAN" | "EDI" => "gb",
        "SYD" | "MEL" | "BNE" | "PER" | "ADL" => "au",
        "AMS" => "nl",
        "ZRH" => "ch",
        "ARN" => "se",
        "HEL" => "fi",
        "OSL" => "no",
        "CPH" => "dk",
        "MAD" | "BCN" => "es",
        "MXP" | "FCO" => "it",
        "WAW" => "pl",
        "VIE" => "at",
        "PRG" => "cz",
        "IST" => "tr",
        "DXB" => "ae",
        "TLV" => "il",
        "JNB" | "CPT" => "za",
        "GRU" | "GIG" => "br",
        "EZE" => "ar",
        "SCL" => "cl",
        "BOG" => "co",
        "LIM" => "pe",
        "MEX" => "mx",
        "KUL" => "my",
        "BKK" => "th",
        "SGN" | "HAN" => "vn",
        "MNL" => "ph",
        "BOM" | "MAA" | "DEL" | "BLR" => "in",
        "SVO" | "DME" => "ru",
        "AKL" => "nz",
        _ => {
            if colo.trim().is_empty() {
                return None;
            }
            return Some("unknown");
        }
    };
    Some(key)
}

pub fn region_for_any_colo(colo: &str) -> Option<&'static str> {
    region_for_colo(colo).or_else(|| global_region_for_colo(colo))
}

/// Windows rank/export grouping: preferred regions keep their key, known
/// non-preferred countries are grouped as `global`, and unknown colos as
/// `unknown`.
pub fn group_for_region(region: &str) -> &str {
    if REGION_ORDER.contains(&region) {
        region
    } else if region == "unknown" {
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
    if region == "unknown" {
        "unknown"
    } else if REGION_ORDER.contains(&region)
        && selected_regions.iter().any(|key| key == region)
    {
        region
    } else {
        "global"
    }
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
        if !seen.insert(code.clone()) {
            continue;
        }
        if REGION_ORDER.contains(&code.as_str()) {
            buckets.preferred.push(code.clone());
        } else if code == "unknown" {
            buckets.unknown.push(code.clone());
        } else if code == "global" || GLOBAL_REGION_ORDER.contains(&code.as_str()) {
            buckets.global.push(code.clone());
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
        assert_eq!(GLOBAL_REGION_ORDER.len(), 31);
    }

    #[test]
    fn preferred_and_global_colo_mapping_is_unchanged() {
        assert_eq!(region_for_colo("HKG"), Some("hk"));
        assert_eq!(region_for_colo("NRT"), Some("jp"));
        assert_eq!(region_for_colo("FRA"), None);
        assert_eq!(global_region_for_colo("FRA"), Some("de"));
        assert_eq!(global_region_for_colo("ZZZ"), Some("unknown"));
        assert_eq!(global_region_for_colo(""), None);
    }

    #[test]
    fn grouping_matches_rank_and_export_partitions() {
        assert_eq!(group_for_region("jp"), "jp");
        assert_eq!(group_for_region("de"), "global");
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
    fn display_names_keep_hk_tw_sg_short_and_add_city_elsewhere() {
        assert_eq!(node_display_name("hk", "HKG"), "香港");
        assert_eq!(node_display_name("tw", "TPE"), "台湾");
        assert_eq!(node_display_name("sg", "SIN"), "新加坡");
        assert_eq!(node_display_name("jp", "NRT"), "日本东京");
        assert_eq!(node_display_name("us", "LAX"), "美国洛杉矶");
        assert_eq!(node_display_name("de", "UNKNOWN"), "德国");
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
