use crate::AppState;
use chrono::{SecondsFormat, Utc};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::cmp::Ordering;
use std::time::Duration;
use tauri::State;

const REPO_SLUG: &str = "guyue1337/MIKASA-OPTIMIZER";
const RELEASE_API: &str =
    "https://api.github.com/repos/guyue1337/MIKASA-OPTIMIZER/releases/latest";
const RELEASE_FALLBACK: &str = "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/latest";
const DOWNLOAD_PREFIX: &str =
    "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/download/";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct UpdateAsset {
    pub name: String,
    pub browser_download_url: String,
    #[serde(default)]
    pub size: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCheckResult {
    pub current_version: String,
    pub latest_version: String,
    pub has_update: bool,
    pub release_url: String,
    pub release_name: String,
    pub published_at: String,
    pub notes: String,
    pub download_url: Option<String>,
    pub download_name: Option<String>,
    pub download_size: Option<u64>,
    pub checked_at: String,
}

#[allow(dead_code)]
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Platform {
    Windows,
    Android,
    Ios,
    Macos,
    Linux,
}

fn current_platform() -> Platform {
    #[cfg(target_os = "windows")]
    {
        Platform::Windows
    }
    #[cfg(target_os = "android")]
    {
        Platform::Android
    }
    #[cfg(target_os = "ios")]
    {
        Platform::Ios
    }
    #[cfg(target_os = "macos")]
    {
        Platform::Macos
    }
    #[cfg(all(
        not(target_os = "windows"),
        not(target_os = "android"),
        not(target_os = "ios"),
        not(target_os = "macos")
    ))]
    {
        Platform::Linux
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
enum PrereleaseIdentifier {
    Numeric(String),
    Alphanumeric(String),
}

#[derive(Debug, Clone, PartialEq, Eq)]
struct SemVer {
    major: u64,
    minor: u64,
    patch: u64,
    prerelease: Vec<PrereleaseIdentifier>,
}

fn parse_version(text: &str) -> Option<SemVer> {
    let trimmed = text.trim();
    if trimmed.is_empty() {
        return None;
    }
    let version = trimmed
        .strip_prefix('v')
        .or_else(|| trimmed.strip_prefix('V'))
        .unwrap_or(trimmed);
    let (before_build, build) = match version.split_once('+') {
        Some((head, tail)) => (head, Some(tail)),
        None => (version, None),
    };
    if let Some(build) = build {
        if build.is_empty()
            || build.split('.').any(|identifier| {
                identifier.is_empty()
                    || !identifier
                        .bytes()
                        .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
            })
        {
            return None;
        }
    }
    let (core, prerelease_raw) = match before_build.split_once('-') {
        Some((head, tail)) => (head, Some(tail)),
        None => (before_build, None),
    };
    let core_parts = core.split('.').collect::<Vec<_>>();
    if core_parts.len() != 3 {
        return None;
    }
    let parse_core = |part: &str| -> Option<u64> {
        if part.is_empty()
            || !part.bytes().all(|byte| byte.is_ascii_digit())
            || (part.len() > 1 && part.starts_with('0'))
        {
            return None;
        }
        part.parse::<u64>().ok()
    };
    let major = parse_core(core_parts[0])?;
    let minor = parse_core(core_parts[1])?;
    let patch = parse_core(core_parts[2])?;
    let mut prerelease = Vec::new();
    if let Some(raw) = prerelease_raw {
        for identifier in raw.split('.') {
            if identifier.is_empty()
                || !identifier
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
            {
                return None;
            }
            let numeric = identifier.bytes().all(|byte| byte.is_ascii_digit());
            if numeric && identifier.len() > 1 && identifier.starts_with('0') {
                return None;
            }
            prerelease.push(if numeric {
                PrereleaseIdentifier::Numeric(identifier.to_string())
            } else {
                PrereleaseIdentifier::Alphanumeric(identifier.to_string())
            });
        }
    }
    Some(SemVer { major, minor, patch, prerelease })
}

fn compare_prerelease(latest: &[PrereleaseIdentifier], current: &[PrereleaseIdentifier]) -> Ordering {
    match (latest.is_empty(), current.is_empty()) {
        (true, true) => return Ordering::Equal,
        (true, false) => return Ordering::Greater,
        (false, true) => return Ordering::Less,
        (false, false) => {}
    }
    for (left, right) in latest.iter().zip(current) {
        let comparison = match (left, right) {
            (
                PrereleaseIdentifier::Numeric(left),
                PrereleaseIdentifier::Numeric(right),
            ) => left.len().cmp(&right.len()).then_with(|| left.cmp(right)),
            (PrereleaseIdentifier::Numeric(_), PrereleaseIdentifier::Alphanumeric(_)) => {
                Ordering::Less
            }
            (PrereleaseIdentifier::Alphanumeric(_), PrereleaseIdentifier::Numeric(_)) => {
                Ordering::Greater
            }
            (
                PrereleaseIdentifier::Alphanumeric(left),
                PrereleaseIdentifier::Alphanumeric(right),
            ) => left.cmp(right),
        };
        if comparison != Ordering::Equal {
            return comparison;
        }
    }
    latest.len().cmp(&current.len())
}

fn version_is_newer(latest: &str, current: &str) -> bool {
    let (Some(latest), Some(current)) = (parse_version(latest), parse_version(current)) else {
        return false;
    };
    let latest_core = (latest.major, latest.minor, latest.patch);
    let current_core = (current.major, current.minor, current.patch);
    if latest_core != current_core {
        return latest_core > current_core;
    }
    compare_prerelease(&latest.prerelease, &current.prerelease) == Ordering::Greater
}

fn asset_priority(name: &str, platform: Platform) -> Option<u8> {
    let lower = name.to_ascii_lowercase();
    match platform {
        Platform::Windows => {
            if lower.ends_with(".exe") && lower.contains("setup") {
                Some(0)
            } else if lower.ends_with(".zip") && lower.contains("portable") {
                Some(1)
            } else if lower.ends_with(".msi") {
                Some(2)
            } else {
                None
            }
        }
        Platform::Android => lower.ends_with(".apk").then_some(0),
        Platform::Ios => {
            if lower.ends_with(".ipa") && !lower.contains("unsigned") {
                Some(0)
            } else if lower.ends_with(".ipa") {
                Some(1)
            } else {
                None
            }
        }
        Platform::Macos => {
            if lower.ends_with(".dmg") {
                Some(if lower.contains("universal") { 0 } else { 1 })
            } else {
                None
            }
        }
        Platform::Linux => {
            if lower.ends_with(".appimage") {
                Some(0)
            } else if lower.ends_with(".deb") {
                Some(1)
            } else {
                None
            }
        }
    }
}

fn select_asset(assets: &[UpdateAsset], platform: Platform) -> Option<&UpdateAsset> {
    assets
        .iter()
        .filter_map(|asset| {
            asset_priority(&asset.name, platform)
                .filter(|_| asset.browser_download_url.starts_with(DOWNLOAD_PREFIX))
                .map(|priority| (priority, asset))
        })
        .min_by_key(|(priority, _)| *priority)
        .map(|(_, asset)| asset)
}

fn build_result(
    current: &str,
    release: &Value,
    platform: Platform,
    checked_at: String,
) -> Result<UpdateCheckResult, String> {
    let tag = release
        .get("tag_name")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|tag| !tag.is_empty())
        .ok_or_else(|| "GitHub 发布信息缺少版本号".to_string())?;
    let latest_version = tag.trim_start_matches(['v', 'V']).to_string();
    let html_url = release
        .get("html_url")
        .and_then(Value::as_str)
        .filter(|url| url.starts_with(&format!("https://github.com/{REPO_SLUG}/")))
        .unwrap_or(RELEASE_FALLBACK);
    let release_name = release
        .get("name")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|name| !name.is_empty())
        .map(str::to_string)
        .unwrap_or_else(|| format!("MIKASA OPTIMIZER v{latest_version}"));
    let published_at = release
        .get("published_at")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .to_string();
    let notes = release
        .get("body")
        .and_then(Value::as_str)
        .unwrap_or_default()
        .trim()
        .chars()
        .take(3000)
        .collect::<String>();
    let assets = release
        .get("assets")
        .and_then(Value::as_array)
        .map(|items| {
            items
                .iter()
                .filter_map(|item| {
                    let name = item.get("name")?.as_str()?.trim();
                    let url = item.get("browser_download_url")?.as_str()?.trim();
                    if name.is_empty() || url.is_empty() {
                        return None;
                    }
                    Some(UpdateAsset {
                        name: name.to_string(),
                        browser_download_url: url.to_string(),
                        size: item.get("size").and_then(Value::as_u64).unwrap_or(0),
                    })
                })
                .collect::<Vec<_>>()
        })
        .unwrap_or_default();
    let selected = select_asset(&assets, platform);
    Ok(UpdateCheckResult {
        current_version: current.to_string(),
        latest_version: latest_version.clone(),
        has_update: version_is_newer(&latest_version, current),
        release_url: html_url.to_string(),
        release_name,
        published_at,
        notes,
        download_url: selected.map(|asset| asset.browser_download_url.clone()),
        download_name: selected.map(|asset| asset.name.clone()),
        download_size: selected.map(|asset| asset.size),
        checked_at,
    })
}

#[tauri::command]
pub async fn check_for_update(state: State<'_, AppState>) -> Result<UpdateCheckResult, String> {
    let current = env!("CARGO_PKG_VERSION");
    let proxy = state
        .settings
        .lock()
        .ok()
        .map(|settings| settings.proxy.trim().to_string())
        .unwrap_or_default();
    let mut builder = reqwest::Client::builder()
        .use_rustls_tls()
        .user_agent(format!("MikasaOptimizer/{current}"))
        .timeout(Duration::from_secs(15))
        .connect_timeout(Duration::from_secs(8));
    if !proxy.is_empty() {
        let proxy = reqwest::Proxy::all(&proxy)
            .map_err(|error| format!("更新检测代理配置无效: {error}"))?;
        builder = builder.proxy(proxy);
    }
    let client = builder
        .build()
        .map_err(|error| format!("创建更新检测客户端失败: {error}"))?;
    let response = client
        .get(RELEASE_API)
        .header(reqwest::header::ACCEPT, "application/vnd.github+json")
        .header("X-GitHub-Api-Version", "2022-11-28")
        .send()
        .await
        .map_err(|error| format!("连接 GitHub 失败，请检查网络或代理: {error}"))?;
    let status = response.status();
    if !status.is_success() {
        let body = response.text().await.unwrap_or_default();
        let detail = serde_json::from_str::<Value>(&body)
            .ok()
            .and_then(|value| value.get("message").and_then(Value::as_str).map(str::to_string))
            .unwrap_or_default();
        if status.as_u16() == 404 {
            return Err("未找到公开的版本发布记录（404）".to_string());
        }
        if status.as_u16() == 403 && detail.to_ascii_lowercase().contains("rate limit") {
            return Err("GitHub API 请求过于频繁，请稍后再试".to_string());
        }
        let suffix = if detail.is_empty() {
            String::new()
        } else {
            format!(" · {detail}")
        };
        return Err(format!("检查更新失败：GitHub 返回 HTTP {}{suffix}", status.as_u16()));
    }
    let release: Value = response
        .json()
        .await
        .map_err(|error| format!("解析 GitHub 发布信息失败: {error}"))?;
    build_result(
        current,
        &release,
        current_platform(),
        Utc::now().to_rfc3339_opts(SecondsFormat::Secs, true),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn sample_assets() -> Vec<UpdateAsset> {
        vec![
            UpdateAsset {
                name: "MIKASA_OPTIMIZER_1.2.0_android.apk".to_string(),
                browser_download_url: format!("{DOWNLOAD_PREFIX}v1.2.0/android.apk"),
                size: 30_000_000,
            },
            UpdateAsset {
                name: "MIKASA_OPTIMIZER_1.2.0_x64_setup.exe".to_string(),
                browser_download_url: format!("{DOWNLOAD_PREFIX}v1.2.0/setup.exe"),
                size: 12_000_000,
            },
            UpdateAsset {
                name: "MIKASA_OPTIMIZER_1.2.0_x64_portable.zip".to_string(),
                browser_download_url: format!("{DOWNLOAD_PREFIX}v1.2.0/portable.zip"),
                size: 11_000_000,
            },
            UpdateAsset {
                name: "MIKASA_OPTIMIZER_1.2.0_ios.ipa".to_string(),
                browser_download_url: format!("{DOWNLOAD_PREFIX}v1.2.0/ios.ipa"),
                size: 16_000_000,
            },
            UpdateAsset {
                name: "MIKASA_OPTIMIZER_1.2.0_ios-unsigned.ipa".to_string(),
                browser_download_url: format!("{DOWNLOAD_PREFIX}v1.2.0/ios-unsigned.ipa"),
                size: 16_000_000,
            },
            UpdateAsset {
                name: "SHA256SUMS.txt".to_string(),
                browser_download_url: format!("{DOWNLOAD_PREFIX}v1.2.0/SHA256SUMS.txt"),
                size: 256,
            },
        ]
    }

    #[test]
    fn version_compare_handles_prefixes_and_multiple_digits() {
        assert!(version_is_newer("v1.2.0", "1.1.1"));
        assert!(version_is_newer("1.10.0", "1.9.9"));
        assert!(version_is_newer("2.0.0", "1.99.99"));
        assert!(!version_is_newer("v1.1.1", "1.1.1"));
        assert!(!version_is_newer("1.1.0", "1.1.1"));
        assert!(!version_is_newer("invalid", "1.1.1"));
        assert!(version_is_newer("1.2.0", "1.2.0-rc.1"));
        assert!(!version_is_newer("1.2.0-rc.1", "1.2.0"));
        assert!(version_is_newer("1.2.0-rc.10", "1.2.0-rc.2"));
        assert!(version_is_newer("1.2.0-alpha.beta", "1.2.0-alpha.1"));
        assert!(version_is_newer("1.2.0-alpha.1", "1.2.0-alpha"));
        assert!(!version_is_newer("1.2.0+build.9", "1.2.0+build.1"));
    }

    #[test]
    fn version_compare_rejects_non_semver_tags() {
        for invalid in [
            "1.2",
            "1",
            "1.2.3.4",
            "1..3",
            "01.2.3",
            "1.2.3-",
            "1.2.3-alpha..1",
            "1.2.3+bad!",
            "vv1.2.3",
        ] {
            assert!(parse_version(invalid).is_none(), "应拒绝 {invalid}");
            assert!(!version_is_newer(invalid, "1.1.2"));
        }
    }

    #[test]
    fn selects_platform_asset_by_priority() {
        let assets = sample_assets();
        let windows = select_asset(&assets, Platform::Windows).expect("windows asset");
        assert_eq!(windows.name, "MIKASA_OPTIMIZER_1.2.0_x64_setup.exe");
        let android = select_asset(&assets, Platform::Android).expect("android asset");
        assert_eq!(android.name, "MIKASA_OPTIMIZER_1.2.0_android.apk");
        let ios = select_asset(&assets, Platform::Ios).expect("ios asset");
        assert_eq!(ios.name, "MIKASA_OPTIMIZER_1.2.0_ios.ipa");
        assert!(select_asset(&assets, Platform::Macos).is_none());
    }

    #[test]
    fn prefers_signed_ios_asset_and_falls_back_to_unsigned() {
        let mut assets = sample_assets();
        assets.retain(|asset| !asset.name.ends_with("_ios.ipa"));
        let unsigned = select_asset(&assets, Platform::Ios).expect("unsigned ios asset");
        assert_eq!(unsigned.name, "MIKASA_OPTIMIZER_1.2.0_ios-unsigned.ipa");
    }

    #[test]
    fn rejects_assets_outside_the_official_release_repo() {
        let assets = vec![UpdateAsset {
            name: "MIKASA_OPTIMIZER_1.2.0_x64_setup.exe".to_string(),
            browser_download_url: "https://example.com/setup.exe".to_string(),
            size: 1,
        }];
        assert!(select_asset(&assets, Platform::Windows).is_none());
    }

    #[test]
    fn builds_update_result_from_release_payload() {
        let release = json!({
            "tag_name": "v1.2.0",
            "name": "MIKASA OPTIMIZER v1.2.0",
            "html_url": "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/tag/v1.2.0",
            "published_at": "2026-12-15T10:00:00Z",
            "body": "## 更新\n- 全新主题",
            "assets": [
                {
                    "name": "MIKASA_OPTIMIZER_1.2.0_x64_setup.exe",
                    "browser_download_url": format!("{DOWNLOAD_PREFIX}v1.2.0/setup.exe"),
                    "size": 123
                }
            ]
        });
        let result = build_result(
            "1.1.1",
            &release,
            Platform::Windows,
            "2026-12-15T12:00:00Z".to_string(),
        )
        .expect("result");
        assert!(result.has_update);
        assert_eq!(result.latest_version, "1.2.0");
        assert_eq!(result.download_name.as_deref(), Some("MIKASA_OPTIMIZER_1.2.0_x64_setup.exe"));
        assert_eq!(result.release_url, "https://github.com/guyue1337/MIKASA-OPTIMIZER/releases/tag/v1.2.0");
    }

    #[test]
    fn falls_back_to_latest_release_url_for_unexpected_hosts() {
        let release = json!({
            "tag_name": "v1.1.1",
            "html_url": "https://evil.example/release",
            "assets": []
        });
        let result = build_result("1.1.1", &release, Platform::Windows, String::new()).expect("result");
        assert!(!result.has_update);
        assert_eq!(result.release_url, RELEASE_FALLBACK);
    }
}
