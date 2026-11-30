# MIKASA CORE ARCHITECTURE

## Scope

This document describes the first cross-platform core extraction only. The
Tauri desktop adapter remains in `src-tauri` and is intentionally not wired to
the new crates yet.

## Crates

- `crates/mikasa-core`: platform-neutral business types, region mapping,
  scoring, candidate parsing, probe primitives, pure export formatting, scan
  contracts, and database/repository traits.
- `crates/mikasa-ffi`: UniFFI export boundary. The current API creates a scan
  control session but does not claim to run a scan; `scan_executor_wired` is
  explicitly false until the Windows scanner is moved behind the core boundary.

## Boundaries

`mikasa-core` has no dependency on Tauri, `AppHandle`, `rusqlite::Connection`,
desktop windows, or platform key storage. Platform services are injected
through these traits:

- `PlatformPaths`
- `SecretStore`
- `NetworkHintProvider`
- `ExternalOpener`
- `ScanLogger`

Database access is represented by `ResultRepository` and pure DTOs. A SQLite
adapter must remain outside the core until the move-only migration is verified.

Scan execution is represented by `ScanObserver`, `ScanHandle`, and
`ScanControl`. The Windows Tauri adapter will translate these callbacks back to
the existing event names:

- `scan-progress`
- `scan-log`
- `scan-finished`

## Preserved behavior

The following Windows rules were copied, not redesigned:

- Region order: `hk, tw, jp, sg, kr, fr, us`.
- Region/colo mapping and global/unknown grouping.
- Score weights: speed 60%, latency 30%, loss 10%.
- Download-shortlist selection: per group, TCP average latency ascending.
- Final score ordering: descending.
- Export TXT format: `IP:port#三笠优选 | region | 下载 xMB/s`.
- Export CSV header and column order.
- Per-region export limit and passed-only formal exports.
- Serde `camelCase` field names.

## Not wired yet

The Windows Tauri commands still call the existing `src-tauri` implementation.
This is deliberate: the next step is a move-only adapter migration with golden
comparison tests, not a simultaneous rewrite of scanner, database, and UI.
