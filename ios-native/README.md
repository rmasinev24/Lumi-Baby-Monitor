# Lumi Baby for iOS (native)

Native SwiftUI client for the Lumi Baby Monitor. This project is intentionally isolated in the `ios-native-development` branch and the `ios-native/` directory. The production PWA (main branch, version 1.0.36) is not modified.

## Current milestone

- SwiftUI application shell with Monitor / Events / Settings tabs.
- Parent Monitor and Child Camera role selection.
- Liquid Glass system controls and material surfaces (iOS 26), with iOS 17 deployment compatibility.
- Pairing-code normalization and validation shared core with unit tests.
- Native app project generated with XcodeGen.

**Important:** this is the initial native UI and project foundation. Live camera capture, WebRTC transport, Cloudflare SFU signaling, remote controls, background audio, PiP, and cry/motion analysis are not yet wired to the PWA backend. The pairing sheet is a UI placeholder and must not be used as a working connection yet.

## Build

Requirements: macOS, Xcode 16+, and XcodeGen.

```bash
cd ios-native
xcodegen generate
xcodebuild -project LumiBaby.xcodeproj -scheme LumiBaby -destination 'generic/platform=iOS Simulator' build
swift test
```

Open `LumiBaby.xcodeproj` in Xcode, set your Apple Developer Team under Signing & Capabilities, then run on iPhone.

## Architecture direction

- SwiftUI for native navigation, controls, accessibility, and Liquid Glass.
- AVFoundation for camera capture, microphone permissions, torch, and local preview.
- WebRTC for direct peer-to-peer audio/video.
- Existing Cloudflare Worker + Realtime SFU contract for relay mode.
- Keep the existing PWA and Android TV app independent from this target.
