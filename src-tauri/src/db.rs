use crate::models::*;
use chrono::Local;
use rusqlite::{params, Connection, OptionalExtension};
use std::collections::{BTreeMap, HashMap};
use std::path::Path;

pub fn now_text() -> String {
    Local::now().format("%Y-%m-%d %H:%M:%S").to_string()
}

pub fn open_database(path: &Path) -> Result<Connection, String> {
    if let Some(parent) = path.parent() {
        std::fs::create_dir_all(parent).map_err(|e| format!("创建数据目录失败: {e}"))?;
    }
    let conn = Connection::open(path).map_err(|e| format!("打开数据库失败: {e}"))?;
    conn.execute_batch(
        "PRAGMA journal_mode=WAL;
         PRAGMA synchronous=NORMAL;
         PRAGMA foreign_keys=ON;
         PRAGMA busy_timeout=5000;",
    )
    .map_err(|e| format!("初始化数据库连接失败: {e}"))?;
    init_schema(&conn)?;
    Ok(conn)
}

fn init_schema(conn: &Connection) -> Result<(), String> {
    conn.execute_batch(
        r#"
        CREATE TABLE IF NOT EXISTS meta (
            key TEXT PRIMARY KEY,
            value TEXT NOT NULL
        );
        CREATE TABLE IF NOT EXISTS candidates (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            ip TEXT NOT NULL,
            port INTEGER NOT NULL,
            sources TEXT NOT NULL DEFAULT '[]',
            initial_region TEXT NOT NULL DEFAULT '',
            first_seen TEXT NOT NULL,
            last_seen TEXT NOT NULL,
            last_colo TEXT NOT NULL DEFAULT '',
            last_latency REAL,
            last_download_mb_s REAL,
            last_loss REAL,
            last_stability REAL,
            last_status TEXT NOT NULL DEFAULT 'untested',
            last_tested TEXT NOT NULL DEFAULT '',
            UNIQUE(ip, port)
        );
        CREATE INDEX IF NOT EXISTS idx_candidates_region ON candidates(initial_region);
        CREATE INDEX IF NOT EXISTS idx_candidates_tested ON candidates(last_tested);
        CREATE TABLE IF NOT EXISTS scans (
            scan_id TEXT PRIMARY KEY,
            started_at TEXT NOT NULL,
            finished_at TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL,
            params_json TEXT NOT NULL DEFAULT '{}',
            tested INTEGER NOT NULL DEFAULT 0,
            final_count INTEGER NOT NULL DEFAULT 0,
            avg_latency REAL NOT NULL DEFAULT 0,
            avg_speed REAL NOT NULL DEFAULT 0,
            regions_json TEXT NOT NULL DEFAULT '[]'
        );
        CREATE TABLE IF NOT EXISTS results (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            scan_id TEXT NOT NULL,
            rank INTEGER NOT NULL DEFAULT 0,
            ip TEXT NOT NULL,
            port INTEGER NOT NULL,
            region TEXT NOT NULL,
            colo TEXT NOT NULL,
            latency REAL NOT NULL,
            jitter REAL NOT NULL DEFAULT 0,
            speed_mb_s REAL NOT NULL,
            speed_mbps REAL NOT NULL,
            loss REAL NOT NULL DEFAULT 0,
            stability REAL NOT NULL DEFAULT 100,
            source TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL DEFAULT 'passed',
            tested_at TEXT NOT NULL,
            download_stability REAL NOT NULL DEFAULT 0,
            retested_at TEXT NOT NULL DEFAULT '',
            previous_speed_mb_s REAL,
            speed_delta_pct REAL,
            retest_status TEXT NOT NULL DEFAULT '',
            retest_count INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY(scan_id) REFERENCES scans(scan_id) ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS idx_results_scan ON results(scan_id);
        CREATE INDEX IF NOT EXISTS idx_results_region ON results(region);
        CREATE TABLE IF NOT EXISTS result_retests (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            scan_id TEXT NOT NULL,
            result_id INTEGER NOT NULL,
            ip TEXT NOT NULL,
            port INTEGER NOT NULL,
            latency REAL NOT NULL DEFAULT 0,
            jitter REAL NOT NULL DEFAULT 0,
            speed_mb_s REAL NOT NULL DEFAULT 0,
            speed_mbps REAL NOT NULL DEFAULT 0,
            loss REAL NOT NULL DEFAULT 0,
            stability REAL NOT NULL DEFAULT 0,
            download_stability REAL NOT NULL DEFAULT 0,
            previous_speed_mb_s REAL,
            speed_delta_pct REAL,
            status TEXT NOT NULL,
            retest_status TEXT NOT NULL,
            tested_at TEXT NOT NULL,
            FOREIGN KEY(scan_id) REFERENCES scans(scan_id) ON DELETE CASCADE
        );
        CREATE INDEX IF NOT EXISTS idx_result_retests_scan ON result_retests(scan_id);
        CREATE INDEX IF NOT EXISTS idx_result_retests_node ON result_retests(ip, port);
        CREATE TABLE IF NOT EXISTS url_sources (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            url TEXT NOT NULL UNIQUE,
            enabled INTEGER NOT NULL DEFAULT 1,
            interval_minutes INTEGER NOT NULL DEFAULT 60,
            last_fetch TEXT NOT NULL DEFAULT '',
            last_count INTEGER NOT NULL DEFAULT 0,
            last_status TEXT NOT NULL DEFAULT '未更新'
        );
        CREATE TABLE IF NOT EXISTS cm_records (
            ip TEXT NOT NULL,
            port INTEGER NOT NULL,
            meta_json TEXT NOT NULL DEFAULT '',
            source_format TEXT NOT NULL DEFAULT '',
            data_updated_at TEXT NOT NULL DEFAULT '',
            fetched_at TEXT NOT NULL DEFAULT '',
            PRIMARY KEY(ip, port)
        );
        CREATE INDEX IF NOT EXISTS idx_cm_records_country ON cm_records(source_format);
        CREATE TABLE IF NOT EXISTS source_stats (
            source TEXT PRIMARY KEY,
            last_fetched INTEGER NOT NULL DEFAULT 0,
            last_added INTEGER NOT NULL DEFAULT 0,
            last_duplicates INTEGER NOT NULL DEFAULT 0,
            last_invalid INTEGER NOT NULL DEFAULT 0,
            last_update TEXT NOT NULL DEFAULT '',
            status TEXT NOT NULL DEFAULT '待获取',
            message TEXT NOT NULL DEFAULT ''
        );
        CREATE TABLE IF NOT EXISTS github_history (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            repo TEXT NOT NULL,
            branch TEXT NOT NULL,
            files TEXT NOT NULL,
            status TEXT NOT NULL,
            message TEXT NOT NULL DEFAULT '',
            created_at TEXT NOT NULL
        );
        "#,
    )
    .map_err(|e| format!("创建数据表失败: {e}"))?;
    // 兼容旧数据库：候选表现有的 ip_type/ip_version/成功失败计数通过幂等迁移补齐。
    for (name, ddl) in [
        ("ip_type", "TEXT NOT NULL DEFAULT 'community'"),
        ("ip_version", "INTEGER NOT NULL DEFAULT 4"),
        ("success_count", "INTEGER NOT NULL DEFAULT 0"),
        ("fail_count", "INTEGER NOT NULL DEFAULT 0"),
    ] {
        ensure_column(conn, "candidates", name, ddl)?;
    }
    for (name, ddl) in [
        ("download_stability", "REAL NOT NULL DEFAULT 0"),
        ("retested_at", "TEXT NOT NULL DEFAULT ''"),
        ("previous_speed_mb_s", "REAL"),
        ("speed_delta_pct", "REAL"),
        ("retest_status", "TEXT NOT NULL DEFAULT ''"),
        ("retest_count", "INTEGER NOT NULL DEFAULT 0"),
    ] {
        ensure_column(conn, "results", name, ddl)?;
    }
    // 旧数据没有版本信息，按字符串形式回填一次；IPv6 地址一定包含冒号。
    let _ = conn.execute(
        "UPDATE candidates SET ip_version=6 WHERE instr(ip, ':') > 0 AND ip_version=4",
        [],
    );
    let _ = conn.execute(
        "UPDATE candidates SET ip_type='official' WHERE ip_type='community' AND sources LIKE '%\"cloudflare\"%'",
        [],
    );
    Ok(())
}

fn ensure_column(conn: &Connection, table: &str, name: &str, ddl: &str) -> Result<(), String> {
    let sql = format!("PRAGMA table_info({table})");
    let mut stmt = conn.prepare(&sql).map_err(|e| e.to_string())?;
    let exists = stmt
        .query_map([], |row| row.get::<_, String>(1))
        .map_err(|e| e.to_string())?
        .filter_map(|r| r.ok())
        .any(|column| column == name);
    drop(stmt);
    if !exists {
        conn.execute(
            &format!("ALTER TABLE {table} ADD COLUMN {name} {ddl}"),
            [],
        )
        .map_err(|e| format!("迁移字段 {table}.{name} 失败: {e}"))?;
    }
    Ok(())
}

pub fn get_meta(conn: &Connection, key: &str) -> Option<String> {
    conn.query_row("SELECT value FROM meta WHERE key = ?1", params![key], |r| r.get(0))
        .optional()
        .ok()
        .flatten()
}

pub fn set_meta(conn: &Connection, key: &str, value: &str) -> Result<(), String> {
    conn.execute(
        "INSERT INTO meta(key,value) VALUES(?1,?2)
         ON CONFLICT(key) DO UPDATE SET value=excluded.value",
        params![key, value],
    )
    .map_err(|e| format!("写入设置失败: {e}"))?;
    Ok(())
}

pub fn load_settings(conn: &Connection) -> AppSettings {
    let mut settings = get_meta(conn, "app_settings")
        .and_then(|s| serde_json::from_str::<AppSettings>(&s).ok())
        .unwrap_or_default();
    // 迁移：旧版本默认延迟上限 300ms 会在真实大陆网络下淘汰全部候选（实测 520-941ms），
    // 导致下载测速阶段没有任何 IP 可测。这里一次性把仍是旧默认值的用户提升到 1500ms。
    if get_meta(conn, "migrate.latency_default_v2").is_none() {
        if settings.latency_limit_ms > 0.0 && settings.latency_limit_ms <= 300.0 {
            settings.latency_limit_ms = 1500.0;
            let _ = save_settings(conn, &settings);
        }
        let _ = set_meta(conn, "migrate.latency_default_v2", "1");
    }
    // 迁移：恢复 IP 延迟稳定性复测。旧版本曾一次性把所有用户的复测轮数归零；
    // 现在默认 1 轮（保守值，明显弱于旧版的 2 轮），并在设置页提供 0-5 轮选择。
    // 稳定性只做展示与参考，不参与 pass 判定，因此不会再把可用 IP 清空。
    if get_meta(conn, "migrate.stability_reenable_v1").is_none() {
        if settings.stability_rounds == 0 {
            settings.stability_rounds = 1;
            let _ = save_settings(conn, &settings);
        }
        let _ = set_meta(conn, "migrate.stability_reenable_v1", "1");
    }
    // 迁移：旧版默认候选窗口为 1200，但实际受地区基础配额限制会变成 1020。
    // 用户明确要求深度测试窗口固定为 1024，只迁移旧默认值，保留用户自定义值。
    if get_meta(conn, "migrate.scan_window_1024_v1").is_none() {
        if settings.max_candidates == 1200 {
            settings.max_candidates = 1024;
            let _ = save_settings(conn, &settings);
        }
        let _ = set_meta(conn, "migrate.scan_window_1024_v1", "1");
    }
    settings
}

pub fn save_settings(conn: &Connection, settings: &AppSettings) -> Result<(), String> {
    let json = serde_json::to_string(settings).map_err(|e| e.to_string())?;
    set_meta(conn, "app_settings", &json)
}

#[derive(Debug, Clone)]
pub struct CandidateSeed {
    pub ip: String,
    pub port: u16,
    pub source: String,
    pub region: String,
}

fn classify_ip_type(sources_json: &str) -> &'static str {
    let sources: Vec<String> = serde_json::from_str(sources_json).unwrap_or_default();
    if sources.iter().any(|s| s == "cloudflare") {
        "official"
    } else if sources.iter().any(|s| s == "url" || s == "github") {
        "public"
    } else {
        "community"
    }
}

fn upsert_candidates(
    tx: &rusqlite::Transaction<'_>,
    seeds: Vec<CandidateSeed>,
    now: &str,
) -> Result<(usize, usize, Vec<CandidatePreview>, BTreeMap<String, usize>), String> {
    let mut added = 0usize;
    let mut updated = 0usize;
    let mut unique: HashMap<(String, u16), CandidateSeed> = HashMap::new();
    for seed in seeds {
        let key = (seed.ip.clone(), seed.port);
        unique
            .entry(key)
            .and_modify(|e| {
                if !e.source.split('|').any(|v| v == seed.source) {
                    e.source = format!("{}|{}", e.source, seed.source);
                }
            })
            .or_insert(seed);
    }
    // 一次读出现有索引，避免万级来源逐条 SELECT 造成 N+1 SQLite 往返。
    let existing_index: HashMap<(String, u16), (i64, String, String)> = {
        let mut stmt = tx
            .prepare("SELECT id, ip, port, sources, initial_region FROM candidates")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], |r| {
                Ok((
                    (r.get::<_, String>(1)?, r.get::<_, i64>(2)? as u16),
                    (
                        r.get::<_, i64>(0)?,
                        r.get::<_, String>(3)?,
                        r.get::<_, String>(4)?,
                    ),
                ))
            })
            .map_err(|e| e.to_string())?;
        let mut index = HashMap::with_capacity(16_384);
        for row in rows {
            let (key, value) = row.map_err(|e| e.to_string())?;
            index.insert(key, value);
        }
        index
    };
    let mut update_stmt = tx
        .prepare(
            "UPDATE candidates SET sources=?1, initial_region=?2, last_seen=?3, ip_type=?4 WHERE id=?5",
        )
        .map_err(|e| e.to_string())?;
    let mut insert_stmt = tx
        .prepare(
            "INSERT INTO candidates(ip,port,sources,initial_region,first_seen,last_seen,last_status,ip_type,ip_version)
             VALUES(?1,?2,?3,?4,?5,?5,'untested',?6,?7)",
        )
        .map_err(|e| e.to_string())?;
    let mut preview = Vec::new();
    let mut source_counts: BTreeMap<String, usize> = BTreeMap::new();
    for ((ip, port), seed) in unique {
        let existing = existing_index.get(&(ip.clone(), port));
        let sources: Vec<String> = seed.source.split('|').filter(|s| !s.is_empty()).map(|s| s.to_string()).collect();
        for s in &sources {
            *source_counts.entry(s.clone()).or_insert(0) += 1;
        }
        if let Some((id, old_sources, old_region)) = existing {
            let mut merged: Vec<String> = serde_json::from_str(&old_sources).unwrap_or_default();
            for s in sources {
                if !merged.contains(&s) {
                    merged.push(s);
                }
            }
            let region = if old_region.is_empty() { seed.region.clone() } else { old_region.clone() };
            let merged_text = serde_json::to_string(&merged).unwrap_or_else(|_| "[]".into());
            let ip_type = classify_ip_type(&merged_text);
            update_stmt
                .execute(params![merged_text, region, now, ip_type, id])
            .map_err(|e| e.to_string())?;
            updated += 1;
        } else {
            let sources_text = serde_json::to_string(&sources).unwrap_or_else(|_| "[]".into());
            let ip_type = classify_ip_type(&sources_text);
            let ip_version = if seed.ip.contains(':') { 6i64 } else { 4i64 };
            insert_stmt
                .execute(params![
                    seed.ip,
                    port as i64,
                    sources_text,
                    seed.region,
                    now,
                    ip_type,
                    ip_version
                ])
                .map_err(|e| e.to_string())?;
            added += 1;
        }
        if preview.len() < 60 {
            preview.push(CandidatePreview {
                ip: seed.ip,
                port,
                region: seed.region,
                source: seed.source,
            });
        }
    }
    drop(insert_stmt);
    drop(update_stmt);
    Ok((added, updated, preview, source_counts))
}

/// 删除只由 `scopes` 内来源贡献的候选。若一个 IP 同时来自其他来源
/// （例如本地导入或其他社区源），则保留该行，等待本次 upsert 合并刷新。
fn delete_candidates_scoped(
    tx: &rusqlite::Transaction<'_>,
    scopes: &std::collections::HashSet<&str>,
) -> Result<usize, String> {
    if scopes.is_empty() {
        return Ok(0);
    }
    let stale: Vec<i64> = {
        let mut stmt = tx
            .prepare("SELECT id, sources FROM candidates")
            .map_err(|e| e.to_string())?;
        let rows = stmt
            .query_map([], |r| Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?)))
            .map_err(|e| e.to_string())?;
        let mut stale = Vec::new();
        for row in rows {
            let (id, sources_json) = row.map_err(|e| e.to_string())?;
            let sources: Vec<String> = serde_json::from_str(&sources_json).unwrap_or_default();
            if !sources.is_empty() && sources.iter().all(|source| scopes.contains(source.as_str())) {
                stale.push(id);
            }
        }
        stale
    };
    for id in &stale {
        tx.execute("DELETE FROM candidates WHERE id=?1", params![id])
            .map_err(|e| e.to_string())?;
    }
    Ok(stale.len())
}

pub fn insert_candidates(conn: &mut Connection, seeds: Vec<CandidateSeed>) -> Result<ImportResult, String> {
    insert_candidates_with_scopes(conn, seeds, None)
}

/// 全量刷新某个来源时使用：先清掉该来源的旧候选，再写入本次拉取结果。
/// 多个来源共享的 IP 不会被误删。
pub fn insert_candidates_replacing(
    conn: &mut Connection,
    seeds: Vec<CandidateSeed>,
    replace_scopes: &[String],
) -> Result<ImportResult, String> {
    insert_candidates_with_scopes(conn, seeds, Some(replace_scopes))
}

fn insert_candidates_with_scopes(
    conn: &mut Connection,
    seeds: Vec<CandidateSeed>,
    replace_scopes: Option<&[String]>,
) -> Result<ImportResult, String> {
    let now = now_text();
    let tx = conn.transaction().map_err(|e| e.to_string())?;
    if let Some(scopes) = replace_scopes {
        let scope_set: std::collections::HashSet<&str> =
            scopes.iter().map(String::as_str).filter(|s| !s.is_empty()).collect();
        delete_candidates_scoped(&tx, &scope_set)?;
    }
    let (added, updated, preview, source_counts) = upsert_candidates(&tx, seeds, &now)?;
    tx.commit().map_err(|e| e.to_string())?;
    let total = conn
        .query_row("SELECT COUNT(*) FROM candidates", [], |r| r.get::<_, i64>(0))
        .unwrap_or(0) as usize;
    Ok(ImportResult {
        added,
        updated,
        total,
        preview,
        source_counts,
    })
}

fn row_to_candidate(row: &rusqlite::Row<'_>) -> rusqlite::Result<Candidate> {
    let sources_text: String = row.get(3)?;
    Ok(Candidate {
        id: row.get(0)?,
        ip: row.get(1)?,
        port: row.get::<_, i64>(2)? as u16,
        sources: serde_json::from_str(&sources_text).unwrap_or_default(),
        initial_region: row.get(4)?,
        first_seen: row.get(5)?,
        last_seen: row.get(6)?,
        last_colo: row.get(7)?,
        last_latency: row.get(8)?,
        last_download_mb_s: row.get(9)?,
        last_loss: row.get(10)?,
        last_stability: row.get(11)?,
        last_status: row.get(12)?,
        last_tested: row.get(13)?,
        ip_type: row.get(14)?,
        ip_version: row.get::<_, i64>(15)? as u8,
        success_count: row.get::<_, i64>(16)? as usize,
        fail_count: row.get::<_, i64>(17)? as usize,
    })
}

pub fn list_candidates(
    conn: &Connection,
    limit: usize,
    offset: usize,
    search: &str,
    region: &str,
    source: &str,
) -> Result<(Vec<Candidate>, usize), String> {
    let mut clauses = Vec::new();
    let mut values: Vec<String> = Vec::new();
    if !search.is_empty() {
        clauses.push(format!("ip LIKE ?{}", values.len() + 1));
        values.push(format!("%{}%", search));
    }
    if !region.is_empty() && region != "all" {
        clauses.push(format!("initial_region = ?{}", values.len() + 1));
        values.push(region.to_string());
    }
    if !source.is_empty() && source != "all" {
        clauses.push(format!("sources LIKE ?{}", values.len() + 1));
        values.push(format!("%\"{}\"%", source));
    }
    let where_clause = if clauses.is_empty() {
        String::new()
    } else {
        format!(" WHERE {}", clauses.join(" AND "))
    };
    let total: i64 = conn
        .query_row(
            &format!("SELECT COUNT(*) FROM candidates{}", where_clause),
            rusqlite::params_from_iter(values.iter()),
            |r| r.get(0),
        )
        .unwrap_or(0);
    let sql = format!(
        "SELECT id,ip,port,sources,initial_region,first_seen,last_seen,last_colo,last_latency,
         last_download_mb_s,last_loss,last_stability,last_status,last_tested,ip_type,ip_version,success_count,fail_count
         FROM candidates{} ORDER BY CASE WHEN last_download_mb_s IS NULL THEN 0 ELSE 1 END DESC,
         last_download_mb_s DESC, last_latency ASC, id DESC LIMIT {} OFFSET {}",
        where_clause, limit, offset
    );
    let mut stmt = conn.prepare(&sql).map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map(rusqlite::params_from_iter(values.iter()), |r| row_to_candidate(r))
        .map_err(|e| e.to_string())?;
    let mut out = Vec::new();
    for row in rows {
        if let Ok(item) = row {
            out.push(item);
        }
    }
    Ok((out, total as usize))
}

pub fn get_candidates_for_scan(
    conn: &Connection,
    request: &ScanRequest,
) -> Result<Vec<Candidate>, String> {
    let mut stmt = conn
        .prepare(
            "SELECT id,ip,port,sources,initial_region,first_seen,last_seen,last_colo,last_latency,
             last_download_mb_s,last_loss,last_stability,last_status,last_tested,ip_type,ip_version,success_count,fail_count
             FROM candidates",
        )
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| row_to_candidate(r))
        .map_err(|e| e.to_string())?;
    let all: Vec<Candidate> = rows.filter_map(|r| r.ok()).collect();
    Ok(select_candidates_for_scan(all, request))
}

/// 从完整候选池中选出本轮深度测试窗口。
///
/// 不能直接按导入顺序截断，否则新来源会挤掉历史验证过的高质量节点。
/// 这里按以下规则排序并分配名额：
/// 1. 已有真实历史成绩优先：下载速度、成功次数、低延迟、低丢包；
/// 2. 从未测试的新节点保留探索名额，但排在已验证节点之后；
/// 3. 每个已选地区有独立基础名额，避免候选数多的地区吃光整个窗口；
/// 4. 剩余名额再按全局历史得分补齐。
///
/// 没有历史数据的新节点无法在测速前预知真实下载速度，因此该窗口是
/// “已知最优 + 新节点探索”的结果，而不是把首次导入的前 N 条直接送去测速。
fn select_candidates_for_scan(mut all: Vec<Candidate>, request: &ScanRequest) -> Vec<Candidate> {
    let selected: Vec<String> = if request.regions.iter().any(|x| x == "all") {
        REGION_ORDER.iter().map(|s| s.to_string()).collect()
    } else {
        request.regions.clone()
    };
    if !request.source_filter.is_empty() && !request.source_filter.iter().any(|s| s == "all") {
        all.retain(|c| c.sources.iter().any(|s| request.source_filter.contains(s)));
    }
    // 七地区优先，但绝不丢弃已知属于其他国家的候选：
    // 每轮固定留出一部分探索名额，保证德国、加拿大、澳洲等非首选地区同样能被识别和测速。

    // 深度测试窗口由用户设置决定；默认 1024。不要再叠加动态配额上限，
    // 否则默认参数会从 1024 被压缩成 1020，导致界面数字和设置不一致。
    let limit = request.max_candidates.min(all.len());
    if all.is_empty() || limit == 0 {
        return Vec::new();
    }

    fn history_score(c: &Candidate) -> f64 {
        let speed = c.last_download_mb_s.unwrap_or(0.0).clamp(0.0, 50.0);
        let latency = c
            .last_latency
            .map(|value| (1500.0 - value).clamp(0.0, 1500.0) / 15.0)
            .unwrap_or(0.0);
        let loss = c
            .last_loss
            .map(|value| (100.0 - value).clamp(0.0, 100.0) / 2.0)
            .unwrap_or(0.0);
        let total = c.success_count + c.fail_count;
        let success_ratio = if total == 0 {
            0.0
        } else {
            c.success_count as f64 / total as f64 * 100.0
        };
        let has_speed = speed > 0.0;
        let has_latency = c.last_latency.unwrap_or(0.0) > 0.0;
        let tier = if has_speed {
            1000.0
        } else if has_latency
            && matches!(
                c.last_status.as_str(),
                "latency_ok" | "latency_below" | "download_failed"
            )
        {
            600.0
        } else if c.last_status.is_empty()
            || c.last_tested.is_empty()
            || c.last_status == "never"
        {
            400.0
        } else if matches!(
            c.last_status.as_str(),
            "tcp_failed" | "https_failed" | "latency_failed" | "colo_unmatched"
        ) {
            100.0
        } else {
            300.0
        };
        tier + speed * 30.0 + latency + loss + success_ratio
    }

    fn sort_best_first(items: &mut [Candidate]) {
        items.sort_by(|a, b| {
            history_score(b)
                .partial_cmp(&history_score(a))
                .unwrap_or(std::cmp::Ordering::Equal)
                .then_with(|| b.last_tested.cmp(&a.last_tested))
                .then_with(|| b.id.cmp(&a.id))
        });
    }

    let mut groups: HashMap<String, Vec<Candidate>> = HashMap::new();
    let mut group_order: Vec<String> = selected.clone();
    group_order.push("__unlabeled".to_string());
    group_order.push("__other".to_string());
    for candidate in all {
        let country = mikasa_core::region::candidate_region_for_scheduling(
            &candidate.initial_region,
            &candidate.last_colo,
        );
        let key = if selected
            .iter()
            .any(|region| region.eq_ignore_ascii_case(&country))
        {
            country
        } else if country.is_empty() {
            "__unlabeled".to_string()
        } else {
            "__other".to_string()
        };
        groups.entry(key).or_default().push(candidate);
    }

    // Each non-empty region gets a fair base window, then remaining slots are
    // filled by global historical score, so a large US pool cannot starve JP/HK.
    let group_count = groups.len().max(1);
    let per_group_share = (limit / group_count).max(1);
    let base_quota = (request.per_region_top.max(1) * 2)
        .min(per_group_share)
        .max(1);
    // 非首选地区固定探索配额：窗口越大保留越多，但不超过一半，避免反过来挤掉首选地区。
    let other_quota = (limit / 6).clamp(60, 240).min(limit / 2).max(1);
    let preferred_budget = limit.saturating_sub(other_quota);
    let mut chosen: Vec<Candidate> = Vec::with_capacity(limit);
    let mut leftovers: Vec<Candidate> = Vec::new();
    for key in &group_order {
        let Some(mut group) = groups.remove(key) else {
            continue;
        };
        sort_best_first(&mut group);
        let quota = if key == "__other" { other_quota } else { base_quota };
        let budget = if key == "__other" {
            limit.saturating_sub(chosen.len())
        } else {
            preferred_budget.saturating_sub(chosen.len())
        };
        let take = quota
            .min(group.len())
            .min(budget);
        if key == "__other" && take > 0 {
            // 全球探索名额按真实初始国家轮转，避免某一国家的历史高分节点
            // 吃光全部探索槽位；同一国家内部仍优先历史高分节点，质量不降。
            let mut by_country: HashMap<String, Vec<Candidate>> = HashMap::new();
            let mut country_order: Vec<String> = Vec::new();
            for candidate in group {
                let country = mikasa_core::region::candidate_region_for_scheduling(
                    &candidate.initial_region,
                    &candidate.last_colo,
                );
                let country = if country.is_empty() {
                    "__unknown".to_string()
                } else {
                    country
                };
                if !by_country.contains_key(&country) {
                    country_order.push(country.clone());
                }
                by_country.entry(country).or_default().push(candidate);
            }
            country_order.sort_by(|left, right| {
                region_sort_position(left)
                    .cmp(&region_sort_position(right))
                    .then_with(|| left.cmp(right))
            });
            for rows in by_country.values_mut() {
                sort_best_first(rows);
                rows.reverse();
            }
            let mut picked = Vec::with_capacity(take);
            while picked.len() < take {
                let mut progressed = false;
                for country in &country_order {
                    if picked.len() >= take {
                        break;
                    }
                    if let Some(candidate) = by_country
                        .get_mut(country)
                        .and_then(|rows| rows.pop())
                    {
                        picked.push(candidate);
                        progressed = true;
                    }
                }
                if !progressed {
                    break;
                }
            }
            for country in country_order {
                if let Some(rows) = by_country.remove(&country) {
                    leftovers.extend(rows);
                }
            }
            chosen.extend(picked);
            continue;
        }
        chosen.extend(group.drain(..take));
        leftovers.extend(group);
    }
    sort_best_first(&mut leftovers);
    if chosen.len() < limit {
        let remaining = limit - chosen.len();
        chosen.extend(leftovers.into_iter().take(remaining));
    }
    chosen.truncate(limit);
    chosen
}

pub fn update_candidate_test(
    conn: &Connection,
    ip: &str,
    port: u16,
    status: &str,
    latency: Option<f64>,
    speed: Option<f64>,
    loss: Option<f64>,
    stability: Option<f64>,
    colo: &str,
) -> Result<(), String> {
    conn.execute(
        "UPDATE candidates SET last_status=?1,last_latency=?2,last_download_mb_s=?3,last_loss=?4,
         last_stability=?5,last_colo=?6,last_tested=?7,
         success_count=success_count + CASE WHEN ?1 IN ('passed','latency_below','speed_below') THEN 1 ELSE 0 END,
         fail_count=fail_count + CASE WHEN ?1 IN ('tcp_failed','https_failed','latency_failed','colo_unmatched','download_failed','latency_unstable','speed_unstable') THEN 1 ELSE 0 END
         WHERE ip=?8 AND port=?9",
        params![status, latency, speed, loss, stability, colo, now_text(), ip, port as i64],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn create_scan(conn: &Connection, scan_id: &str, req: &ScanRequest) -> Result<(), String> {
    conn.execute(
        "INSERT INTO scans(scan_id,started_at,status,params_json,regions_json) VALUES(?1,?2,'running',?3,?4)",
        params![
            scan_id,
            now_text(),
            serde_json::to_string(req).unwrap_or_else(|_| "{}".into()),
            serde_json::to_string(&req.regions).unwrap_or_else(|_| "[]".into())
        ],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn finish_scan(
    conn: &Connection,
    scan_id: &str,
    status: &str,
    tested: usize,
    final_count: usize,
    avg_latency: f64,
    avg_speed: f64,
) -> Result<(), String> {
    conn.execute(
        "UPDATE scans SET finished_at=?1,status=?2,tested=?3,final_count=?4,avg_latency=?5,avg_speed=?6 WHERE scan_id=?7",
        params![now_text(), status, tested as i64, final_count as i64, avg_latency, avg_speed, scan_id],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

const RESULT_COLUMNS: &str = "id,scan_id,rank,ip,port,region,colo,latency,jitter,speed_mb_s,speed_mbps,loss,stability,source,status,tested_at,download_stability,retested_at,previous_speed_mb_s,speed_delta_pct,retest_status,retest_count";

pub fn insert_result(conn: &Connection, result: &ScanResult) -> Result<(), String> {
    conn.execute(
        "INSERT INTO results(scan_id,rank,ip,port,region,colo,latency,jitter,speed_mb_s,speed_mbps,loss,stability,source,status,tested_at,download_stability,retested_at,previous_speed_mb_s,speed_delta_pct,retest_status,retest_count)
         VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16,?17,?18,?19,?20,?21)",
        params![
            result.scan_id,
            result.rank as i64,
            result.ip,
            result.port as i64,
            result.region,
            result.colo,
            result.latency,
            result.jitter,
            result.speed_mb_s,
            result.speed_mbps,
            result.loss,
            result.stability,
            result.source,
            result.status,
            result.tested_at,
            result.download_stability,
            result.retested_at,
            result.previous_speed_mb_s,
            result.speed_delta_pct,
            result.retest_status,
            result.retest_count as i64
        ],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

fn row_to_result(row: &rusqlite::Row<'_>) -> rusqlite::Result<ScanResult> {
    let stored_region: String = row.get(5)?;
    let colo: String = row.get(6)?;
    // 旧版本把部分已能通过新 colo 目录识别的节点存成了 unknown/global。
    // 读取时以真实 CF-RAY colo 为准重新映射，历史排名、导出与复测视图
    // 就会自动获得正确国家，而无需改写用户旧数据库。
    let stored_key = stored_region.trim().to_ascii_lowercase();
    let legacy_group = stored_key.is_empty() || stored_key == "unknown" || stored_key == "global";
    let region = if legacy_group && !colo.trim().is_empty() {
        mikasa_core::region_for_any_colo(&colo)
            .filter(|mapped| *mapped != "unknown")
            .map(str::to_string)
            .unwrap_or(stored_region)
    } else {
        stored_region
    };
    Ok(ScanResult {
        id: row.get(0)?,
        scan_id: row.get(1)?,
        rank: row.get::<_, i64>(2)? as usize,
        ip: row.get(3)?,
        port: row.get::<_, i64>(4)? as u16,
        region_name: node_display_name(&region, &colo),
        region,
        colo,
        latency: row.get(7)?,
        jitter: row.get(8)?,
        speed_mb_s: row.get(9)?,
        speed_mbps: row.get(10)?,
        loss: row.get(11)?,
        stability: row.get(12)?,
        source: row.get(13)?,
        status: row.get(14)?,
        tested_at: row.get(15)?,
        download_stability: row.get(16)?,
        retested_at: row.get(17)?,
        previous_speed_mb_s: row.get(18)?,
        speed_delta_pct: row.get(19)?,
        retest_status: row.get(20)?,
        retest_count: row.get::<_, i64>(21)? as usize,
    })
}

pub fn list_results(conn: &Connection, scan_id: &str, region: &str) -> Result<Vec<ScanResult>, String> {
    let sql = format!("SELECT {RESULT_COLUMNS} FROM results WHERE scan_id=?1 ORDER BY region, rank ASC");
    let mut stmt = conn.prepare(&sql).map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map(params![scan_id], |r| row_to_result(r))
        .map_err(|e| e.to_string())?;
    let mut out: Vec<ScanResult> = rows.filter_map(|r| r.ok()).collect();
    let filter = region.trim().to_ascii_lowercase();
    if !filter.is_empty() && filter != "all" {
        out.retain(|row| match filter.as_str() {
            "global" => {
                row.region != "unknown" && !mikasa_core::REGION_ORDER.contains(&row.region.as_str())
            }
            "unknown" => row.region == "unknown",
            _ => row.region == filter,
        });
    }
    out.sort_by(|a, b| {
        region_sort_position(&a.region)
            .cmp(&region_sort_position(&b.region))
            .then_with(|| a.rank.cmp(&b.rank))
    });
    Ok(out)
}

pub fn find_result_for_retest(
    conn: &Connection,
    scan_id: Option<&str>,
    ip: &str,
    port: u16,
) -> Result<Option<ScanResult>, String> {
    let explicit = scan_id.map(str::trim).filter(|value| !value.is_empty());
    if let Some(sid) = explicit {
        return conn
            .query_row(
                &format!(
                    "SELECT {RESULT_COLUMNS} FROM results WHERE scan_id=?1 AND ip=?2 AND port=?3 LIMIT 1"
                ),
                params![sid, ip, port as i64],
                row_to_result,
            )
            .optional()
            .map_err(|e| e.to_string());
    }
    if let Some(latest) = latest_scan_id(conn) {
        if let Some(row) = conn
            .query_row(
                &format!(
                    "SELECT {RESULT_COLUMNS} FROM results WHERE scan_id=?1 AND ip=?2 AND port=?3 LIMIT 1"
                ),
                params![latest, ip, port as i64],
                row_to_result,
            )
            .optional()
            .map_err(|e| e.to_string())?
        {
            return Ok(Some(row));
        }
    }
    conn.query_row(
        &format!(
            "SELECT {RESULT_COLUMNS} FROM results WHERE ip=?1 AND port=?2 ORDER BY id DESC LIMIT 1"
        ),
        params![ip, port as i64],
        row_to_result,
    )
    .optional()
    .map_err(|e| e.to_string())
}

pub fn save_retest_result(conn: &Connection, result: &ScanResult) -> Result<(), String> {
    conn.execute(
        "UPDATE results SET rank=?1,region=?2,colo=?3,latency=?4,jitter=?5,speed_mb_s=?6,
         speed_mbps=?7,loss=?8,stability=?9,source=?10,status=?11,tested_at=?12,
         download_stability=?13,retested_at=?14,previous_speed_mb_s=?15,speed_delta_pct=?16,
         retest_status=?17,retest_count=?18 WHERE id=?19",
        params![
            result.rank as i64,
            result.region,
            result.colo,
            result.latency,
            result.jitter,
            result.speed_mb_s,
            result.speed_mbps,
            result.loss,
            result.stability,
            result.source,
            result.status,
            result.tested_at,
            result.download_stability,
            result.retested_at,
            result.previous_speed_mb_s,
            result.speed_delta_pct,
            result.retest_status,
            result.retest_count as i64,
            result.id,
        ],
    )
    .map_err(|e| format!("保存复测结果失败: {e}"))?;
    conn.execute(
        "INSERT INTO result_retests(scan_id,result_id,ip,port,latency,jitter,speed_mb_s,speed_mbps,
         loss,stability,download_stability,previous_speed_mb_s,speed_delta_pct,status,retest_status,tested_at)
         VALUES(?1,?2,?3,?4,?5,?6,?7,?8,?9,?10,?11,?12,?13,?14,?15,?16)",
        params![
            result.scan_id,
            result.id,
            result.ip,
            result.port as i64,
            result.latency,
            result.jitter,
            result.speed_mb_s,
            result.speed_mbps,
            result.loss,
            result.stability,
            result.download_stability,
            result.previous_speed_mb_s,
            result.speed_delta_pct,
            result.status,
            result.retest_status,
            result.tested_at,
        ],
    )
    .map_err(|e| format!("记录复测历史失败: {e}"))?;
    Ok(())
}

/// 复测可能让正式结果降级，也可能让参考结果重新达标；重新计算该轮各地区
/// 正式结果的排名与汇总，避免界面顺序和历史统计继续使用复测前的旧值。
pub fn rerank_scan_after_retest(
    conn: &Connection,
    scan_id: &str,
    per_region_top: usize,
    speed_limit_mb_s: f64,
) -> Result<Vec<ScanResult>, String> {
    let mut rows = list_results(conn, scan_id, "all")?;
    let per_region_quota = per_region_top.max(1);
    let mut by_region: HashMap<String, Vec<usize>> = HashMap::new();
    for index in 0..rows.len() {
        if matches!(rows[index].status.as_str(), "passed" | "quota_full") {
            by_region
                .entry(rows[index].region.clone())
                .or_default()
                .push(index);
        } else {
            rows[index].rank = 0;
            conn.execute(
                "UPDATE results SET rank=0 WHERE id=?1",
                params![rows[index].id],
            )
            .map_err(|e| e.to_string())?;
        }
    }
    for indices in by_region.values_mut() {
        indices.sort_by(|left, right| {
            let left_score = mikasa_core::score_for(
                rows[*left].speed_mb_s,
                rows[*left].latency,
                rows[*left].loss,
                speed_limit_mb_s,
            );
            let right_score = mikasa_core::score_for(
                rows[*right].speed_mb_s,
                rows[*right].latency,
                rows[*right].loss,
                speed_limit_mb_s,
            );
            right_score
                .partial_cmp(&left_score)
                .unwrap_or(std::cmp::Ordering::Equal)
                .then_with(|| rows[*right].speed_mb_s.total_cmp(&rows[*left].speed_mb_s))
                .then_with(|| rows[*left].latency.total_cmp(&rows[*right].latency))
        });
        let preferred = mikasa_core::region::REGION_ORDER
            .iter()
            .any(|region| region == &rows[indices[0]].region);
        let quota = if preferred {
            per_region_quota
        } else {
            usize::MAX
        };
        for (rank, index) in indices.iter().enumerate() {
            if rank < quota {
                rows[*index].rank = rank + 1;
                rows[*index].status = "passed".to_string();
                conn.execute(
                    "UPDATE results SET rank=?1,status='passed' WHERE id=?2",
                    params![rows[*index].rank as i64, rows[*index].id],
                )
                .map_err(|e| e.to_string())?;
            } else {
                // 复测恢复的候选必须重新受首选地区正式配额约束，超出配额的
                // 节点保留为参考结果，避免正式导出数量悄然膨胀。
                rows[*index].rank = 0;
                rows[*index].status = "quota_full".to_string();
                conn.execute(
                    "UPDATE results SET rank=0,status='quota_full' WHERE id=?1",
                    params![rows[*index].id],
                )
                .map_err(|e| e.to_string())?;
            }
        }
    }
    let passed: Vec<&ScanResult> = rows.iter().filter(|row| row.status == "passed").collect();
    let avg_latency = if passed.is_empty() {
        0.0
    } else {
        passed.iter().map(|row| row.latency).sum::<f64>() / passed.len() as f64
    };
    let avg_speed = if passed.is_empty() {
        0.0
    } else {
        passed.iter().map(|row| row.speed_mb_s).sum::<f64>() / passed.len() as f64
    };
    conn.execute(
        "UPDATE scans SET final_count=?1,avg_latency=?2,avg_speed=?3 WHERE scan_id=?4",
        params![passed.len() as i64, avg_latency, avg_speed, scan_id],
    )
    .map_err(|e| e.to_string())?;
    Ok(rows)
}

pub fn latest_scan_id(conn: &Connection) -> Option<String> {
    conn.query_row(
        "SELECT scan_id FROM scans WHERE status='completed' ORDER BY finished_at DESC LIMIT 1",
        [],
        |r| r.get(0),
    )
    .optional()
    .ok()
    .flatten()
}

pub fn get_scan(conn: &Connection, scan_id: &str) -> Result<Option<ScanHistoryRow>, String> {
    conn.query_row(
        "SELECT scan_id,started_at,finished_at,status,tested,final_count,avg_latency,avg_speed,regions_json
         FROM scans WHERE scan_id=?1",
        params![scan_id],
        |r| {
            let regions_text: String = r.get(8)?;
            Ok(ScanHistoryRow {
                scan_id: r.get(0)?,
                started_at: r.get(1)?,
                finished_at: r.get(2)?,
                status: r.get(3)?,
                tested: r.get::<_, i64>(4)? as usize,
                final_count: r.get::<_, i64>(5)? as usize,
                avg_latency: r.get(6)?,
                avg_speed: r.get(7)?,
                regions: serde_json::from_str(&regions_text).unwrap_or_default(),
            })
        },
    )
    .optional()
    .map_err(|e| e.to_string())
}

pub fn list_history(conn: &Connection, limit: usize) -> Result<Vec<ScanHistoryRow>, String> {
    let mut stmt = conn
        .prepare(
            "SELECT scan_id,started_at,finished_at,status,tested,final_count,avg_latency,avg_speed,regions_json
             FROM scans ORDER BY started_at DESC LIMIT ?1",
        )
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map(params![limit as i64], |r| {
            let regions_text: String = r.get(8)?;
            Ok(ScanHistoryRow {
                scan_id: r.get(0)?,
                started_at: r.get(1)?,
                finished_at: r.get(2)?,
                status: r.get(3)?,
                tested: r.get::<_, i64>(4)? as usize,
                final_count: r.get::<_, i64>(5)? as usize,
                avg_latency: r.get(6)?,
                avg_speed: r.get(7)?,
                regions: serde_json::from_str(&regions_text).unwrap_or_default(),
            })
        })
        .map_err(|e| e.to_string())?;
    Ok(rows.filter_map(|r| r.ok()).collect())
}

pub fn dashboard(conn: &Connection) -> Result<DashboardData, String> {
    let total_candidates: i64 = conn
        .query_row("SELECT COUNT(*) FROM candidates", [], |r| r.get(0))
        .unwrap_or(0);
    let latest = latest_scan_id(conn);
    let mut data = DashboardData {
        total_candidates: total_candidates as usize,
        latest_scan_id: latest.clone().unwrap_or_default(),
        ..Default::default()
    };
    if let Some(ref scan_id) = latest {
        if let Some(scan) = get_scan(conn, scan_id)? {
            data.total_tested = scan.tested;
            data.avg_latency = scan.avg_latency;
            data.avg_speed = scan.avg_speed;
            data.latest_scan_at = scan.finished_at;
        }
        let results = list_results(conn, scan_id, "all")?;
        // dashboard 的“可用 / 地区覆盖”只统计正式通过的节点。
        // 结果表同时保留 latency_below / speed_below 参考记录，不能把这些
        // 仅展示的记录误算成可导出节点。
        let passed_results: Vec<&ScanResult> = results
            .iter()
            .filter(|row| row.status == "passed")
            .collect();
        data.usable = passed_results.len();
        data.recent_results = passed_results.iter().take(12).map(|row| (*row).clone()).collect();
        for key in REGION_ORDER {
            let rr: Vec<&ScanResult> = passed_results
                .iter()
                .copied()
                .filter(|r| r.region == key)
                .collect();
            let avg_latency = if rr.is_empty() { 0.0 } else { rr.iter().map(|r| r.latency).sum::<f64>() / rr.len() as f64 };
            let avg_speed = if rr.is_empty() { 0.0 } else { rr.iter().map(|r| r.speed_mb_s).sum::<f64>() / rr.len() as f64 };
            data.region_stats.push(RegionStats {
                key: key.to_string(),
                name: region_name(key).to_string(),
                flag: region_flag(key).to_string(),
                candidates: 0,
                tcp_ok: 0,
                https_ok: 0,
                colo_ok: 0,
                latency_ok: 0,
                download_ok: rr.len(),
                speed_ok: rr.len(),
                final_count: rr.len(),
                avg_latency,
                avg_speed,
                latency_eliminated: 0,
            });
        }
        // 其他国家的达标结果同样进入总览与图表，而不是被折叠成看不见的“0 / 7”。
        let mut extra_groups: HashMap<String, Vec<&ScanResult>> = HashMap::new();
        for row in passed_results.iter().copied() {
            if !REGION_ORDER.contains(&row.region.as_str()) {
                extra_groups.entry(row.region.clone()).or_default().push(row);
            }
        }
        let mut extra_rows: Vec<(String, Vec<&ScanResult>)> = extra_groups.into_iter().collect();
        extra_rows.sort_by(|a, b| {
            region_sort_position(&a.0)
                .cmp(&region_sort_position(&b.0))
                .then_with(|| a.0.cmp(&b.0))
        });
        for (key, rr) in extra_rows {
            if key.is_empty() {
                continue;
            }
            let avg_latency = rr.iter().map(|r| r.latency).sum::<f64>() / rr.len().max(1) as f64;
            let avg_speed = rr.iter().map(|r| r.speed_mb_s).sum::<f64>() / rr.len().max(1) as f64;
            data.region_stats.push(RegionStats {
                key: key.clone(),
                name: region_name(&key).to_string(),
                flag: region_flag(&key).to_string(),
                candidates: 0,
                tcp_ok: 0,
                https_ok: 0,
                colo_ok: 0,
                latency_ok: 0,
                download_ok: rr.len(),
                speed_ok: rr.len(),
                final_count: rr.len(),
                avg_latency,
                avg_speed,
                latency_eliminated: 0,
            });
        }
    } else {
        for key in REGION_ORDER {
            data.region_stats.push(RegionStats {
                key: key.to_string(),
                name: region_name(key).to_string(),
                flag: region_flag(key).to_string(),
                ..Default::default()
            });
        }
    }
    // fill candidate counts by initial region for context
    for stat in &mut data.region_stats {
        let count: i64 = conn
            .query_row(
                "SELECT COUNT(*) FROM candidates WHERE initial_region=?1",
                params![stat.key],
                |r| r.get(0),
            )
            .unwrap_or(0);
        stat.candidates = count as usize;
    }
    data.network = get_meta(conn, "network_cache").and_then(|s| serde_json::from_str(&s).ok());
    Ok(data)
}

pub fn clear_history(conn: &Connection, scope: &str) -> Result<(), String> {
    let result = match scope {
        "results" => conn.execute("DELETE FROM results", []).map(|_| ()),
        "scans" => conn.execute("DELETE FROM scans", []).map(|_| ()),
        "candidates" => conn.execute("DELETE FROM candidates", []).map(|_| ()),
        _ => conn.execute_batch("DELETE FROM results; DELETE FROM scans; DELETE FROM candidates;"),
    };
    result.map_err(|e| e.to_string())?;
    Ok(())
}

pub fn delete_scan(conn: &Connection, scan_id: &str) -> Result<(), String> {
    conn.execute("DELETE FROM scans WHERE scan_id=?1", params![scan_id])
        .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn backup_database(conn: &Connection, directory: &str) -> Result<String, String> {
    let dir = Path::new(directory);
    std::fs::create_dir_all(dir).map_err(|e| format!("创建备份目录失败: {e}"))?;
    let target = dir.join(format!("mikasa-backup-{}.sqlite", Local::now().format("%Y%m%d-%H%M%S")));
    let target_sql = target.to_string_lossy().replace('\'', "''");
    conn.execute_batch(&format!("VACUUM INTO '{}';", target_sql))
        .map_err(|e| format!("数据库备份失败: {e}"))?;
    Ok(target.to_string_lossy().to_string())
}

pub fn list_url_sources(conn: &Connection) -> Result<Vec<UrlSource>, String> {
    let mut stmt = conn
        .prepare("SELECT id,url,enabled,interval_minutes,last_fetch,last_count,last_status FROM url_sources ORDER BY id")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            Ok(UrlSource {
                id: r.get(0)?,
                url: r.get(1)?,
                enabled: r.get::<_, i64>(2)? != 0,
                interval_minutes: r.get::<_, i64>(3)? as u64,
                last_fetch: r.get(4)?,
                last_count: r.get::<_, i64>(5)? as usize,
                last_status: r.get(6)?,
            })
        })
        .map_err(|e| e.to_string())?;
    Ok(rows.filter_map(|r| r.ok()).collect())
}

pub fn upsert_url_source(conn: &Connection, url: &str, interval_minutes: u64) -> Result<(), String> {
    conn.execute(
        "INSERT INTO url_sources(url,enabled,interval_minutes) VALUES(?1,1,?2)
         ON CONFLICT(url) DO UPDATE SET enabled=1,interval_minutes=excluded.interval_minutes",
        params![url, interval_minutes as i64],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn remove_url_source(conn: &Connection, id: i64) -> Result<(), String> {
    conn.execute("DELETE FROM url_sources WHERE id=?1", params![id])
        .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn update_url_source_status(conn: &Connection, id: i64, count: usize, status: &str) -> Result<(), String> {
    conn.execute(
        "UPDATE url_sources SET last_fetch=?1,last_count=?2,last_status=?3 WHERE id=?4",
        params![now_text(), count as i64, status, id],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn record_source_import(
    conn: &Connection,
    source: &str,
    fetched: usize,
    added: usize,
    duplicates: usize,
    invalid: usize,
    status: &str,
    message: &str,
) -> Result<(), String> {
    conn.execute(
        "INSERT INTO source_stats(source,last_fetched,last_added,last_duplicates,last_invalid,last_update,status,message)
         VALUES(?1,?2,?3,?4,?5,?6,?7,?8)
         ON CONFLICT(source) DO UPDATE SET last_fetched=excluded.last_fetched,last_added=excluded.last_added,
         last_duplicates=excluded.last_duplicates,last_invalid=excluded.last_invalid,last_update=excluded.last_update,
         status=excluded.status,message=excluded.message",
        params![source, fetched as i64, added as i64, duplicates as i64, invalid as i64, now_text(), status, message],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn source_overview(conn: &Connection) -> Result<Vec<SourceOverview>, String> {
    let mut counts: HashMap<String, usize> = HashMap::new();
    let mut stmt = conn.prepare("SELECT sources FROM candidates").map_err(|e| e.to_string())?;
    let rows = stmt.query_map([], |r| r.get::<_, String>(0)).map_err(|e| e.to_string())?;
    for row in rows.flatten() {
        if let Ok(list) = serde_json::from_str::<Vec<String>>(&row) {
            for source in list {
                *counts.entry(source).or_insert(0) += 1;
            }
        }
    }
    let cm = get_meta(conn, "cm_source_status")
        .and_then(|value| serde_json::from_str::<serde_json::Value>(&value).ok());
    let mut result = Vec::new();
    for (key, name) in [
        ("local", "本地文件"),
        ("url", "网络链接"),
        ("fofa", "FOFA 接入"),
        ("cloudflare", "Cloudflare 抓取"),
        ("cm", "CM IP 库"),
        ("github", "GitHub Raw"),
        ("censys", "Censys 平台"),
        ("cf_best_ip", "cf-best-ip 上游聚合"),
        ("bestcf", "BestCF（DustinWin）"),
        ("best_cf_ips", "best-cf-ips（LancelotRar）"),
        ("ipdb", "IPDB（ymyuuu）"),
        ("cloudflare_ip", "cloudflare_ip（svip-s）"),
        ("free_nodes_bestcf", "free-nodes/bestcf 上游源"),
        ("xiu2", "XIU2/CloudflareSpeedTest"),
    ] {
        let mut row = SourceOverview {
            key: key.to_string(),
            name: name.to_string(),
            count: *counts.get(key).unwrap_or(&0),
            ..Default::default()
        };
        if key == "cm" {
            if let Some(status) = &cm {
                row.count = status
                    .get("count")
                    .and_then(|v| v.as_u64())
                    .unwrap_or(row.count as u64) as usize;
                row.fetched = status.get("count").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                row.added = status.get("lastAdded").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                row.duplicates = status.get("lastDuplicates").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                row.invalid = status.get("lastInvalid").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
                row.last_update = status.get("lastFetch").and_then(|v| v.as_str()).unwrap_or("").to_string();
                let st = status.get("status").and_then(|v| v.as_str()).unwrap_or("未连接");
                row.status = if st == "已连接" { "正常".to_string() } else { st.to_string() };
            } else {
                row.status = "未连接".to_string();
            }
        } else {
            let stats: Option<(i64, i64, i64, i64, String, String, String)> = conn
                .query_row(
                    "SELECT last_fetched,last_added,last_duplicates,last_invalid,last_update,status,message FROM source_stats WHERE source=?1",
                    params![key],
                    |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?, r.get(3)?, r.get(4)?, r.get(5)?, r.get(6)?)),
                )
                .optional()
                .map_err(|e| e.to_string())?;
            if let Some((fetched, added, duplicates, invalid, update, status, message)) = stats {
                row.fetched = fetched as usize;
                row.added = added as usize;
                row.duplicates = duplicates as usize;
                row.invalid = invalid as usize;
                row.last_update = update;
                row.status = status;
                row.message = message;
            } else {
                row.status = if row.count > 0 { "已导入".to_string() } else { "待获取".to_string() };
            }
        }
        result.push(row);
    }
    Ok(result)
}

pub fn source_quality(conn: &Connection) -> Result<Vec<SourceQuality>, String> {
    #[derive(Default, Clone)]
    struct Row {
        raw: usize,
        added: usize,
        duplicates: usize,
        last_update: String,
        status: String,
    }
    let mut stats: HashMap<String, Row> = HashMap::new();
    let mut stmt = conn
        .prepare("SELECT source,last_fetched,last_added,last_duplicates,last_update,status FROM source_stats")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            Ok((
                r.get::<_, String>(0)?,
                r.get::<_, i64>(1)? as usize,
                r.get::<_, i64>(2)? as usize,
                r.get::<_, i64>(3)? as usize,
                r.get::<_, String>(4)?,
                r.get::<_, String>(5)?,
            ))
        })
        .map_err(|e| e.to_string())?;
    for row in rows.flatten() {
        stats.insert(
            row.0,
            Row { raw: row.1, added: row.2, duplicates: row.3, last_update: row.4, status: row.5 },
        );
    }
    let mut candidates: Vec<(Vec<String>, String, Option<f64>, String)> = Vec::new();
    let mut stmt = conn
        .prepare("SELECT sources,last_status,last_download_mb_s,last_colo FROM candidates")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map([], |r| {
            let sources: String = r.get(0)?;
            Ok((
                serde_json::from_str::<Vec<String>>(&sources).unwrap_or_default(),
                r.get::<_, String>(1)?,
                r.get::<_, Option<f64>>(2)?,
                r.get::<_, String>(3)?,
            ))
        })
        .map_err(|e| e.to_string())?;
    candidates.extend(rows.flatten());
    let mut result = Vec::new();
    for info in crate::sources::community_sources() {
        let key = info.key.clone();
        let stat = stats.get(&key).cloned().unwrap_or_default();
        let mut count = 0usize;
        let mut valid = 0usize;
        let mut fast = 0usize;
        let mut regions = std::collections::HashSet::new();
        for (sources, status, speed, colo) in &candidates {
            if !sources.iter().any(|s| s == &key) {
                continue;
            }
            count += 1;
            if matches!(status.as_str(), "passed" | "latency_below" | "speed_below" | "latency_ok") {
                valid += 1;
            }
            if speed.unwrap_or(0.0) >= 1.0 {
                fast += 1;
            }
            if !colo.is_empty() {
                if let Some(region) = region_for_any_colo(colo) {
                    regions.insert(region);
                }
            }
        }
        let total = stat.raw.max(stat.added + stat.duplicates);
        let duplicate_rate = if total == 0 {
            0.0
        } else {
            stat.duplicates as f64 / total as f64 * 100.0
        };
        let unique_ratio = if stat.added == 0 && count > 0 { 1.0 } else if stat.added + stat.duplicates == 0 { 0.0 } else { stat.added as f64 / (stat.added + stat.duplicates) as f64 };
        let valid_ratio = if count == 0 { 0.0 } else { valid as f64 / count as f64 };
        let fast_ratio = if count == 0 { 0.0 } else { fast as f64 / count as f64 };
        let region_ratio = (regions.len() as f64 / REGION_ORDER.len() as f64).min(1.0);
        let score = (unique_ratio * 30.0 + valid_ratio * 30.0 + fast_ratio * 20.0 + region_ratio * 10.0 + (1.0 - duplicate_rate / 100.0) * 10.0).clamp(0.0, 100.0);
        result.push(SourceQuality {
            key: key.clone(),
            name: info.name,
            raw_count: stat.raw.max(stat.added + stat.duplicates),
            unique_count: stat.added,
            duplicate_rate,
            valid_connections: valid,
            high_speed_count: fast,
            region_coverage: regions.len(),
            update_frequency: info.frequency,
            last_success: if stat.status == "正常" || stat.status == "部分成功" { stat.last_update } else { String::new() },
            score,
        });
    }
    result.sort_by(|a, b| b.score.partial_cmp(&a.score).unwrap_or(std::cmp::Ordering::Equal));
    Ok(result)
}

pub fn record_github_history(conn: &Connection, repo: &str, branch: &str, files: &[String], status: &str, message: &str) -> Result<(), String> {
    conn.execute(
        "INSERT INTO github_history(repo,branch,files,status,message,created_at) VALUES(?1,?2,?3,?4,?5,?6)",
        params![repo, branch, serde_json::to_string(files).unwrap_or_default(), status, message, now_text()],
    )
    .map_err(|e| e.to_string())?;
    Ok(())
}

pub fn github_history(conn: &Connection, limit: usize) -> Result<Vec<serde_json::Value>, String> {
    let mut stmt = conn
        .prepare("SELECT repo,branch,files,status,message,created_at FROM github_history ORDER BY id DESC LIMIT ?1")
        .map_err(|e| e.to_string())?;
    let rows = stmt
        .query_map(params![limit as i64], |r| {
            let files: String = r.get(2)?;
            let message: String = r.get(4)?;
            let commit_sha = message
                .strip_prefix("commit ")
                .unwrap_or("")
                .trim()
                .to_string();
            Ok(serde_json::json!({
                "repo": r.get::<_, String>(0)?,
                "branch": r.get::<_, String>(1)?,
                "files": serde_json::from_str::<Vec<String>>(&files).unwrap_or_default(),
                "status": r.get::<_, String>(3)?,
                "message": message,
                "commitSha": commit_sha,
                "createdAt": r.get::<_, String>(5)?,
            }))
        })
        .map_err(|e| e.to_string())?;
    Ok(rows.filter_map(|r| r.ok()).collect())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn candidate(
        id: i64,
        region: &str,
        status: &str,
        speed: Option<f64>,
        latency: Option<f64>,
    ) -> Candidate {
        Candidate {
            id,
            ip: format!("10.0.0.{id}"),
            port: 443,
            sources: vec!["test".to_string()],
            initial_region: region.to_string(),
            first_seen: "2026-11-25 00:00:00".to_string(),
            last_seen: "2026-11-25 00:00:00".to_string(),
            last_colo: String::new(),
            last_latency: latency,
            last_download_mb_s: speed,
            last_loss: Some(0.0),
            last_stability: None,
            last_status: status.to_string(),
            last_tested: if status.is_empty() { String::new() } else { "2026-11-25 00:00:00".to_string() },
            ip_type: "ipv4".to_string(),
            ip_version: 4,
            success_count: if speed.is_some() { 3 } else { 0 },
            fail_count: 0,
        }
    }

    fn request(regions: &[&str], per_region_top: usize, max_candidates: usize) -> ScanRequest {
        ScanRequest {
            regions: regions.iter().map(|value| value.to_string()).collect(),
            per_region_top,
            download_top_per_region: 30,
            port: 443,
            concurrency: 64,
            latency_limit_ms: 1500.0,
            speed_limit_mb_s: 1.0,
            download_seconds: 10,
            min_download_bytes: 3 * 1024 * 1024,
            latency_rounds: 4,
            stability_rounds: 0,
            download_threads: 1,
            smart_supplement: false,
            max_candidates,
            source_filter: vec!["all".to_string()],
            download_url: None,
        }
    }

    fn temp_db() -> (Connection, PathBuf) {
        let path = std::env::temp_dir().join(format!(
            "mikasa-db-test-{}-{}.sqlite",
            std::process::id(),
            uuid::Uuid::new_v4()
        ));
        let _ = std::fs::remove_file(&path);
        let conn = open_database(&path).expect("open temp database");
        (conn, path)
    }

    fn scan_result(
        scan_id: &str,
        ip: &str,
        region: &str,
        status: &str,
        latency: f64,
        speed_mb_s: f64,
    ) -> ScanResult {
        ScanResult {
            id: 0,
            scan_id: scan_id.to_string(),
            rank: 1,
            ip: ip.to_string(),
            port: 443,
            region: region.to_string(),
            region_name: String::new(),
            colo: if region == "hk" { "HKG" } else { "LAX" }.to_string(),
            latency,
            jitter: 0.0,
            speed_mb_s,
            speed_mbps: speed_mb_s * 8.0,
            loss: 0.0,
            stability: 100.0,
            source: "test".to_string(),
            status: status.to_string(),
            tested_at: "2026-11-26 00:00:00".to_string(),
            download_stability: 0.0,
            retested_at: String::new(),
            previous_speed_mb_s: None,
            speed_delta_pct: None,
            retest_status: String::new(),
            retest_count: 0,
        }
    }

    #[test]
    fn scan_window_uses_historical_performance_not_import_order() {
        let pool = vec![
            candidate(1, "hk", "passed", Some(12.0), Some(120.0)),
            candidate(2, "hk", "", None, None),
            candidate(3, "hk", "", None, None),
            candidate(4, "hk", "tcp_failed", None, None),
            candidate(5, "hk", "passed", Some(8.0), Some(90.0)),
        ];
        let selected = select_candidates_for_scan(pool, &request(&["hk"], 1, 3));
        let ids: Vec<i64> = selected.iter().map(|item| item.id).collect();
        assert!(ids.contains(&1));
        assert!(ids.contains(&5));
        assert!(!ids.contains(&4));
        assert_eq!(ids.len(), 3);
    }

    #[test]
    fn scan_window_reserves_slots_for_each_selected_region() {
        let mut pool: Vec<Candidate> = (100..120)
            .map(|id| candidate(id, "hk", "", None, None))
            .collect();
        pool.push(candidate(1, "jp", "passed", Some(10.0), Some(80.0)));
        pool.push(candidate(2, "jp", "passed", Some(8.0), Some(90.0)));
        let selected = select_candidates_for_scan(pool, &request(&["hk", "jp"], 2, 4));
        assert_eq!(selected.len(), 4);
        assert!(selected.iter().any(|item| item.initial_region == "jp"));
        assert!(selected.iter().any(|item| item.initial_region == "hk"));
    }

    #[test]
    fn scan_window_rotates_global_slots_across_countries() {
        let mut pool: Vec<Candidate> = (1..=20)
            .map(|id| candidate(id, "de", "passed", Some(12.0), Some(90.0)))
            .collect();
        pool.extend((21..=22).map(|id| candidate(id, "br", "", None, None)));
        pool.extend((23..=24).map(|id| candidate(id, "jp", "", None, None)));

        let selected = select_candidates_for_scan(pool, &request(&["hk"], 2, 10));

        assert_eq!(selected.len(), 10);
        assert!(selected.iter().any(|item| item.initial_region == "de"));
        assert!(selected.iter().any(|item| item.initial_region == "br"));
        assert!(
            selected.iter().any(|item| item.initial_region == "jp"),
            "unselected preferred and non-preferred countries must both get exploration slots"
        );
    }

    #[test]
    fn scan_window_rotates_unresolved_candidates_by_real_colo_country() {
        let mut pool: Vec<Candidate> = (1..=20)
            .map(|id| {
                let mut item = candidate(id, "unknown", "passed", Some(90.0), Some(12.0));
                item.last_colo = "FRA".to_string();
                item
            })
            .collect();
        let mut brazil = candidate(21, "unknown", "never", None, None);
        brazil.last_colo = "GRU".to_string();
        pool.push(brazil);
        let mut japan = candidate(22, "global", "never", None, None);
        japan.last_colo = "NRT".to_string();
        pool.push(japan);

        let selected = select_candidates_for_scan(pool, &request(&["hk"], 2, 10));

        assert_eq!(selected.len(), 10);
        assert!(selected.iter().any(|item| item.last_colo == "GRU"));
        assert!(selected.iter().any(|item| item.last_colo == "NRT"));
        assert!(selected.iter().any(|item| item.last_colo == "FRA"));
    }

    #[test]
    fn default_scan_window_is_exactly_1024_and_migrates_old_default() {
        let defaults = AppSettings::default();
        assert_eq!(defaults.max_candidates, 1024);

        let pool: Vec<Candidate> = (1..=1500)
            .map(|id| candidate(id, "hk", "", None, None))
            .collect();
        let selected = select_candidates_for_scan(
            pool,
            &request(&["all"], defaults.per_region_top, defaults.max_candidates),
        );
        assert_eq!(selected.len(), 1024);

        let (conn, path) = temp_db();
        let old_default = AppSettings {
            max_candidates: 1200,
            ..Default::default()
        };
        save_settings(&conn, &old_default).unwrap();
        let migrated = load_settings(&conn);
        assert_eq!(migrated.max_candidates, 1024);
        drop(conn);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn dashboard_counts_only_passed_results_and_keeps_other_regions() {
        let (conn, path) = temp_db();
        let scan_id = "scan-dashboard-test";
        create_scan(&conn, scan_id, &request(&["hk", "jp", "us"], 2, 8)).unwrap();
        insert_result(
            &conn,
            &scan_result(scan_id, "198.51.100.1", "hk", "passed", 40.0, 20.0),
        )
        .unwrap();
        insert_result(
            &conn,
            &scan_result(scan_id, "198.51.100.2", "jp", "passed", 60.0, 15.0),
        )
        .unwrap();
        insert_result(
            &conn,
            &scan_result(scan_id, "198.51.100.3", "us", "speed_below", 80.0, 0.5),
        )
        .unwrap();
        insert_result(
            &conn,
            &scan_result(scan_id, "198.51.100.4", "de", "passed", 90.0, 12.0),
        )
        .unwrap();
        finish_scan(&conn, scan_id, "completed", 4, 3, 67.5, 15.67).unwrap();

        let dashboard = dashboard(&conn).unwrap();
        assert_eq!(dashboard.usable, 3);
        assert_eq!(dashboard.recent_results.len(), 3);
        assert!(dashboard.recent_results.iter().all(|row| row.status == "passed"));

        let hk = dashboard.region_stats.iter().find(|row| row.key == "hk").unwrap();
        let us = dashboard.region_stats.iter().find(|row| row.key == "us").unwrap();
        let de = dashboard.region_stats.iter().find(|row| row.key == "de").unwrap();
        assert_eq!(hk.final_count, 1);
        assert_eq!(us.final_count, 0, "speed_below must not be counted as usable");
        assert_eq!(de.final_count, 1, "non-preferred regions must remain visible");
        drop(conn);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn legacy_unknown_and_global_results_are_remapped_from_real_colo() {
        let (conn, path) = temp_db();
        let scan_id = "scan-legacy-region-test";
        create_scan(&conn, scan_id, &request(&["hk"], 2, 8)).unwrap();

        let mut lithuania = scan_result(scan_id, "198.51.100.20", "unknown", "passed", 55.0, 9.0);
        lithuania.colo = "VNO".to_string();
        insert_result(&conn, &lithuania).unwrap();

        let mut kazakhstan = scan_result(scan_id, "198.51.100.21", "global", "passed", 65.0, 8.0);
        kazakhstan.colo = "NQZ".to_string();
        insert_result(&conn, &kazakhstan).unwrap();

        let all = list_results(&conn, scan_id, "all").unwrap();
        assert_eq!(all.len(), 2);
        let lt_row = all
            .iter()
            .find(|row| row.ip == "198.51.100.20")
            .expect("lithuania row");
        assert_eq!(lt_row.region, "lt");
        assert!(lt_row.region_name.contains("立陶宛"));
        let kz_row = all
            .iter()
            .find(|row| row.ip == "198.51.100.21")
            .expect("kazakhstan row");
        assert_eq!(kz_row.region, "kz");
        assert!(kz_row.region_name.contains("哈萨克斯坦"));

        let lt = list_results(&conn, scan_id, "lt").unwrap();
        assert_eq!(lt.len(), 1);
        assert_eq!(lt[0].ip, "198.51.100.20");
        assert!(list_results(&conn, scan_id, "unknown").unwrap().is_empty());
        let global = list_results(&conn, scan_id, "global").unwrap();
        assert_eq!(global.len(), 2);
        assert!(global.iter().all(|row| row.region != "global" && row.region != "unknown"));

        drop(conn);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn replacing_scoped_source_preserves_shared_and_unrelated_candidates() {
        let (mut conn, path) = temp_db();
        insert_candidates(
            &mut conn,
            vec![
                CandidateSeed {
                    ip: "198.51.100.10".to_string(),
                    port: 443,
                    source: "url".to_string(),
                    region: "hk".to_string(),
                },
                CandidateSeed {
                    ip: "198.51.100.11".to_string(),
                    port: 443,
                    source: "url".to_string(),
                    region: "hk".to_string(),
                },
                CandidateSeed {
                    ip: "198.51.100.11".to_string(),
                    port: 443,
                    source: "cm".to_string(),
                    region: "hk".to_string(),
                },
                CandidateSeed {
                    ip: "198.51.100.12".to_string(),
                    port: 443,
                    source: "cm".to_string(),
                    region: "jp".to_string(),
                },
            ],
        )
        .unwrap();

        let imported = insert_candidates_replacing(
            &mut conn,
            vec![CandidateSeed {
                ip: "198.51.100.13".to_string(),
                port: 443,
                source: "url".to_string(),
                region: "us".to_string(),
            }],
            &["url".to_string()],
        )
        .unwrap();
        assert_eq!(imported.added, 1);

        let (rows, total) = list_candidates(&conn, 100, 0, "", "all", "all").unwrap();
        assert_eq!(total, 3);
        assert!(!rows.iter().any(|row| row.ip == "198.51.100.10"));
        let shared = rows
            .iter()
            .find(|row| row.ip == "198.51.100.11")
            .expect("shared candidate must be preserved");
        assert!(shared.sources.iter().any(|source| source == "cm"));
        assert!(rows.iter().any(|row| row.ip == "198.51.100.12"));
        assert!(rows.iter().any(|row| row.ip == "198.51.100.13"));

        drop(conn);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn retest_rerank_reapplies_preferred_region_quota() {
        let (conn, path) = temp_db();
        let scan_id = "scan-retest-quota";
        create_scan(&conn, scan_id, &request(&["jp"], 2, 8)).unwrap();
        for (index, (ip, speed)) in [
            ("198.51.100.21", 22.0),
            ("198.51.100.22", 18.0),
            ("198.51.100.23", 12.0),
        ]
        .into_iter()
        .enumerate()
        {
            let mut row = scan_result(scan_id, ip, "jp", "passed", 50.0, speed);
            row.rank = index + 1;
            insert_result(&conn, &row).unwrap();
        }
        insert_result(
            &conn,
            &scan_result(scan_id, "198.51.100.24", "de", "passed", 90.0, 9.0),
        )
        .unwrap();

        let rows = rerank_scan_after_retest(&conn, scan_id, 2, 1.0).unwrap();
        let passed_jp = rows
            .iter()
            .filter(|row| row.region == "jp" && row.status == "passed")
            .count();
        let quota_jp = rows
            .iter()
            .filter(|row| row.region == "jp" && row.status == "quota_full")
            .count();
        assert_eq!(passed_jp, 2);
        assert_eq!(quota_jp, 1);
        assert!(rows
            .iter()
            .find(|row| row.region == "de")
            .is_some_and(|row| row.status == "passed"));

        let scan = get_scan(&conn, scan_id).unwrap().unwrap();
        assert_eq!(scan.final_count, 3);
        drop(conn);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn retest_demotion_refills_preferred_region_quota_from_reference() {
        let (conn, path) = temp_db();
        let scan_id = "scan-retest-refill";
        create_scan(&conn, scan_id, &request(&["jp"], 2, 8)).unwrap();
        let demoted = scan_result(scan_id, "198.51.100.31", "jp", "speed_below", 50.0, 22.0);
        let remaining = scan_result(scan_id, "198.51.100.32", "jp", "passed", 52.0, 18.0);
        let mut reference = scan_result(scan_id, "198.51.100.33", "jp", "quota_full", 60.0, 12.0);
        reference.rank = 0;
        insert_result(&conn, &demoted).unwrap();
        insert_result(&conn, &remaining).unwrap();
        insert_result(&conn, &reference).unwrap();

        let rows = rerank_scan_after_retest(&conn, scan_id, 2, 1.0).unwrap();
        let passed_jp: Vec<&ScanResult> = rows
            .iter()
            .filter(|row| row.region == "jp" && row.status == "passed")
            .collect();
        assert_eq!(passed_jp.len(), 2);
        assert!(passed_jp.iter().any(|row| row.ip == "198.51.100.33"));
        assert_eq!(
            rows.iter()
                .find(|row| row.ip == "198.51.100.33")
                .map(|row| row.rank),
            Some(2)
        );
        assert!(!rows
            .iter()
            .any(|row| row.region == "jp" && row.status == "quota_full"));
        let scan = get_scan(&conn, scan_id).unwrap().unwrap();
        assert_eq!(scan.final_count, 2);
        drop(conn);
        let _ = std::fs::remove_file(path);
    }

    #[test]
    fn bulk_import_twelve_thousand_candidates_stays_fast() {
        let (mut conn, path) = temp_db();
        let seeds: Vec<CandidateSeed> = (0..12_000)
            .map(|index| CandidateSeed {
                ip: format!("198.51.{}.{}", (index / 250) % 256, (index % 250) + 1),
                port: 443,
                source: format!("source-{}", index % 4),
                region: ["hk", "jp", "us", "de", "unknown"][index % 5].to_string(),
            })
            .collect();

        let started = std::time::Instant::now();
        let imported = insert_candidates(&mut conn, seeds).unwrap();
        let import_elapsed = started.elapsed();
        eprintln!("bulk import 12000 candidates took {import_elapsed:?}");
        assert_eq!(imported.added, 12_000);
        assert!(
            import_elapsed < std::time::Duration::from_secs(10),
            "12000 candidate import should not block for long: {import_elapsed:?}"
        );

        let started = std::time::Instant::now();
        let data = dashboard(&conn).unwrap();
        let dashboard_elapsed = started.elapsed();
        eprintln!("dashboard with 12000 candidates took {dashboard_elapsed:?}");
        assert_eq!(data.total_candidates, 12_000);
        drop(conn);
        let _ = std::fs::remove_file(path);
    }
}


