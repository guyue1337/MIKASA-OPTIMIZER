# CORE MIGRATION PLAN

## Current checkpoint

- Core extraction is additive and isolated under `crates/`.
- Agent 01 did not edit `src-tauri` in this stage. The command inventory was
  captured read-only and should be rechecked by the integrator before any
  concurrent workspace changes are committed.
- No root workspace manifest or frontend file has been modified.
- The Tauri command/event inventory is frozen in
  `docs/contracts/tauri-commands.json`.

## Next move-only slices

1. Add characterization fixtures for the current scanner's actual
   `ScanResult` payloads and export files.
2. Move the current `scanner` phase orchestration behind `ScanContext` and
   `ScanObserver` without changing concurrency, timeouts, download windows, or
   pause/cancel semantics.
3. Move SQLite operations behind `ResultRepository`; keep the existing
   `Arc<Mutex<Connection>>` serialization on Windows.
4. Wire the Tauri adapter to the core while preserving all 62 command names,
   parameter names, event names, and camelCase JSON fields.
5. Generate and compile Kotlin UniFFI bindings after the core scan executor is
   connected. The current FFI crate only proves the boundary compiles.

## Windows acceptance gates

- `cargo test --manifest-path src-tauri/Cargo.toml --locked`
- `npm run build`
- NSIS and MSI build
- Page-by-page regression of all nine desktop pages
- Byte-level comparison of TXT and CSV exports
- Event payload comparison for scan progress, logs, and completion
- Keyring service and account-name compatibility

## Explicit non-goals in this checkpoint

- No Tauri source changes.
- No root Cargo workspace changes.
- No Android Gradle project.
- No macOS signing or packaging changes.
- No changes to scoring, region recognition, filtering, sorting, or scan
  parameters.
