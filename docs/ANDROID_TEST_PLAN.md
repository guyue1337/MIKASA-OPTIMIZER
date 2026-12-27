# MIKASA OPTIMIZER Android Test Plan

## Automated build gate

- `./gradlew testDebugUnitTest assembleDebug assembleRelease` passes.
- `scripts/sign-android.ps1` runs `zipalign`, signs with the release keystore and verifies the APK with `apksigner` and `zipalign -c 4`.
- The release APK reports `versionName = 1.2.0`, `versionCode = 6`, `minSdk = 26` and `targetSdk = 35`.
- Packaged `arm64-v8a` and `x86_64` `libmikasa_ffi.so` files match `android/app/src/main/jniLibs`.
- Packaged `assets/donation/wechat.bin` and `alipay.bin` match the encrypted resources used by the official release build.
- Manifest declares INTERNET, ACCESS_NETWORK_STATE, foreground-service, notification and `REQUEST_INSTALL_PACKAGES`, and registers the update `FileProvider`.

## Manual smoke checklist

- Launch the app and confirm the fixed dark theme, readable contrast and no accidental white panels.
- Navigate through all nine destinations at phone and tablet widths; rotate the device and confirm the layout remains usable.
- On compact width, open the "More" sheet and verify every secondary destination is reachable.
- Confirm empty states contain no fabricated IPs, speeds, progress, history or upload results.
- Start a scan with a large source (10,000+ candidates): confirm the UI stays responsive, progress advances, and the foreground notification remains visible after backgrounding.
- Confirm the Overview and Scan logs refresh in batches, stay aligned and auto-scroll without blocking input.
- Pause, resume and cancel from both the notification and the Scan screen; confirm in-flight work stops and late callbacks cannot overwrite the terminal state.
- Verify Settings loads existing values before allowing saves, and that a failed load cannot overwrite saved settings.
- Verify global regions, named regions and "未知地区" remain separate and sortable in Rankings.
- Run single and batch retests from Rankings and confirm latency, stability and double-download speed states update without blocking the UI.
- Save a credential and confirm it is not printed in Logcat or UI; confirm credential fields are not restored from `rememberSaveable`.
- Export results and database backup, then confirm files are written to the user-selected document URI.
- Upload to a disposable test repository and verify the repository, branch, commit, files and raw links shown after success.
- Trigger an update check; verify the GitHub Releases entry, version comparison, optional in-app APK download, SHA-256 verification and system installer handoff when an update is available.
- Confirm automatic update checks can be disabled and remain disabled after restart.

## Device coverage and current status

- Automated status for v1.2.0: 34 Android JVM unit tests pass; Debug and bundled Rust `arm64-v8a` / `x86_64` libraries build successfully; Release APK is aligned and signed with APK Signature Scheme v2/v3.
- No physical Android device or emulator system image was available on this Windows build host, so notification lifecycle, system installer handoff, rotation and visual checks remain manual smoke-test items.
- The APK embeds the real UniFFI bridge and Rust core; it is no longer a UI-only skeleton.
