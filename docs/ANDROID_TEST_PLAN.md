# MIKASA OPTIMIZER Android Test Plan

## Build gate

- `./gradlew assembleDebug` succeeds.
- The APK is generated at `android/app/build/outputs/apk/debug/app-debug.apk`.
- Manifest contains INTERNET, ACCESS_NETWORK_STATE, foreground-service and
  notification permissions.

## Manual smoke checklist

- Launch the app and confirm the default theme is dark.
- Switch to light theme in Settings and confirm text, cards, navigation and
  empty states remain readable.
- Navigate through all nine destinations on a phone-sized viewport.
- Rotate the device and confirm the layout does not crash.
- Open the "More" sheet on compact width and select each secondary screen.
- Confirm no screen shows example IPs, speeds, progress or upload history.
- Tap scan, source, export and GitHub actions while the core is unavailable
  and confirm the UI reports "核心未接入" instead of fabricating success.
- Save a credential and confirm it is not printed in Logcat or UI.
- Confirm the Settings credential fields are not restored from
  `rememberSaveable`.

## Future integration checklist

- Start a scan, background the app, and confirm the foreground notification
  remains visible.
- Pause/resume/cancel from both the notification and the Scan screen.
- Confirm progress/log callbacks stop after cancellation.
- Export to a user-selected document URI.
- Upload to a disposable test repository and verify returned raw/blob links.
- Verify IPv4 and long IPv6 rows wrap without covering other columns.

## Current status

The debug APK build gate passes and `lintDebug` reports no issues. The Android
project is still a UI/client skeleton:

- The Rust `.so` and UniFFI-generated Kotlin binding are not present.
- `MikasaEngineBridge` is wired to `CoreNotReadyEngineBridge`.
- Every business operation returns `BridgeResult.Unavailable`; no scan,
  source refresh, export, GitHub upload or history result is fabricated.
- No emulator system image or physical Android device was available for
  visual, lifecycle or foreground-service testing.
- Nine-page navigation compiles; the dark default and light theme render from
  the same Material 3 color scheme; compact width uses four primary tabs plus
  a "More" sheet, while widths at or above 760dp use a navigation rail.
- Unit tests cover destination uniqueness/partitioning and core defaults for
  export and scan requests.
