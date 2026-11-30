# MIKASA OPTIMIZER Android Architecture

## Scope

This directory is the Android client skeleton for MIKASA OPTIMIZER. It is a
Kotlin + Jetpack Compose application and does not replace or modify the
existing Windows Tauri/Vue client.

The Android client must not duplicate scoring, region mapping, colo mapping,
candidate filtering or result sorting. Those rules remain in the shared Rust
core.

## Layers

```text
Compose UI
  -> Android platform services
     (Foreground Service, SAF, Keystore, ConnectivityManager, Notification)
  -> MikasaEngineBridge
  -> future UniFFI-generated Kotlin binding
  -> shared Rust core
```

The UI depends only on `com.mikasa.optimizer.core.MikasaEngineBridge`.
`CoreNotReadyEngineBridge` is a deliberate compile-time adapter: every
business operation returns `BridgeResult.Unavailable` and every stream is
empty. It never invents candidates, scan progress, results or upload history.

When the Rust core is ready, install the generated adapter through
`EngineBridgeProvider.install(...)`. No Compose screen needs to know the
UniFFI implementation type.

## Domain contract

`MikasaEngineBridge` covers:

- bootstrap and network detection
- text import
- source status, single-source refresh and refresh-all
- scan start, pause, resume, cancel
- scan progress and log streams
- result retrieval
- settings load/save
- export bundle construction
- GitHub check/upload
- history retrieval

The bridge is asynchronous and exposes no `rusqlite::Connection`, raw database
handle or platform-specific Tauri type.

## Android platform responsibilities

- `ScanForegroundService` holds the foreground lifecycle and notification.
  The Rust scan loop must stay in the shared core.
- Notification actions call the same bridge methods as the Compose UI.
- `AndroidKeystoreCredentialStore` encrypts GitHub, FOFA and Censys secrets
  with a non-exportable AES/GCM key. Only ciphertext is stored in
  SharedPreferences.
- File import/export must use Storage Access Framework. The skeleton export
  action uses `CreateDocument` and does not request broad storage access.
- The Android package is `com.mikasa.optimizer`; `minSdk` is 26 and
  `targetSdk`/`compileSdk` are 35.

## Screens

The first implementation contains nine destinations:

1. Overview
2. IP Sources
3. Scan Task
4. Region Rankings
5. Result Export
6. GitHub Upload
7. History
8. Settings
9. About

Phones use four primary destinations plus a "More" sheet. Wide screens use a
navigation rail with all destinations. All screens show empty states rather
than fabricated data.

## Pending integration

- UniFFI binding generation and `MikasaEngineBridge` adapter.
- Rust database/schema initialization from the Android application context.
- Real scan progress, logs, results and history streams.
- Real export bundle and GitHub upload with token passed transiently.
- Android-specific network detection and proxy diagnostics.
- Device/emulator smoke tests for scan lifecycle and notification behavior.
