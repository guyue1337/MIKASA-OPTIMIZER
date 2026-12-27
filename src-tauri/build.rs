use std::path::PathBuf;

const DONATION_ENV_KEY: &str = "MIKASA_DONATE_KEY";

fn read_local_donation_key(manifest_dir: &str) -> Option<String> {
    let path = PathBuf::from(manifest_dir)
        .join("..")
        .join(".env.donation.local");
    let text = std::fs::read_to_string(path).ok()?;
    for raw_line in text.lines() {
        let line = raw_line.trim().trim_start_matches('\u{feff}');
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let line = line.strip_prefix("export ").unwrap_or(line).trim();
        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        if key.trim() != DONATION_ENV_KEY {
            continue;
        }
        let value = value.trim();
        let value = value
            .strip_prefix('"')
            .and_then(|inner| inner.strip_suffix('"'))
            .or_else(|| {
                value
                    .strip_prefix('\'')
                    .and_then(|inner| inner.strip_suffix('\''))
            })
            .unwrap_or(value)
            .trim();
        if !value.is_empty() && !value.contains(['\r', '\n']) {
            return Some(value.to_string());
        }
    }
    None
}

fn inject_donation_key() {
    println!("cargo:rerun-if-env-changed={DONATION_ENV_KEY}");
    println!("cargo:rerun-if-changed=../.env.donation.local");
    let manifest_dir = std::env::var("CARGO_MANIFEST_DIR").unwrap_or_default();
    let key = std::env::var(DONATION_ENV_KEY)
        .ok()
        .map(|value| value.trim().to_string())
        .filter(|value| !value.is_empty())
        .or_else(|| read_local_donation_key(&manifest_dir));
    if let Some(key) = key {
        println!("cargo:rustc-env={DONATION_ENV_KEY}={key}");
        println!("cargo:warning=Donation payload key is embedded for this build");
    }
}

fn main() {
    println!("cargo:rerun-if-changed=icons");
    println!("cargo:rerun-if-changed=tauri.conf.json");
    inject_donation_key();
    tauri_build::build()
}
