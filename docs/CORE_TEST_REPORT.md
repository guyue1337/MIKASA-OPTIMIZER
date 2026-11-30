# CORE TEST REPORT

## Commands run

```text
cargo test --manifest-path crates/mikasa-core/Cargo.toml --locked
cargo check --manifest-path crates/mikasa-ffi/Cargo.toml --locked
```

## Results

- `mikasa-core`: 25 tests passed, 0 failed, 0 ignored.
- `mikasa-ffi`: independent `cargo check` passed after the unused import was
  removed.

The core test suite covers:

- Fixed score golden values and the 3x speed cap.
- Frozen region order and preferred/global/unknown grouping.
- Colo mapping and display names.
- IPv4/IPv6/port/CSV/JSON/JSONL/CIDR candidate parsing and deduplication.
- Per-group download shortlist sorted by TCP latency.
- Score-descending formal result ranking and per-region quota.
- TXT line exactly matching the client-facing format.
- CSV header and column order.
- Per-region export limit, passed-only filtering, global/unknown partition, and
  GitHub ASCII file names.
- Serde camelCase compatibility for `ScanResult`.

## Known remaining work

- The UniFFI crate exposes the contract and control session, but the real scan
  executor is not wired yet.
- Kotlin binding generation and Android smoke loading are not claimed complete.
- Windows Tauri commands still use the original implementation and must be
  migrated only after move-only golden comparison.
