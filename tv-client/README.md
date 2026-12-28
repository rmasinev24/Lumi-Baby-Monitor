# Lumi Baby TV — experimental prototype

This is an isolated Android TV wrapper for the production Lumi Baby PWA (1.0.36).

## What it does

- Loads the existing Lumi Baby web client in Android WebView.
- Uses the same WebView instance when switching into the floating overlay, so the active WebRTC session is not intentionally recreated.
- Uses Android's `SYSTEM_ALERT_WINDOW` permission to show a movable monitor window above other apps.
- Runs a foreground service while the monitor is floating.
- Restores the same WebView when the user chooses **Развернуть**.

## Build

GitHub Actions workflow: **Build Lumi Baby TV APK**.

The debug APK is published as the `lumi-baby-tv-debug` artifact for each successful workflow run.

## First-run test on Hartens Android 9

1. Install the debug APK.
2. Open Lumi Baby TV and connect it to the child camera as usual.
3. Press **ПЛАВАЮЩЕЕ ОКНО** with the remote's OK/Enter button. The button receives initial D-pad focus.
4. Grant the app permission to display over other apps.
5. Press **Плавающее окно** again.
6. Open another TV app and check whether the live video remains visible.
7. Use **Развернуть** to return to the full monitor.

This is a prototype. Real-device validation is required for WebRTC continuity, overlay focus/navigation, audio routing, and TV firmware restrictions. It is not a certified baby-monitoring device and must not replace adult supervision.
