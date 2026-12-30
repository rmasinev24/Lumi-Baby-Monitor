# Lumi Baby for iOS — native 1.0.0 candidate

Native SwiftUI application for Lumi Baby Monitor. This project lives in the `ios-native-development` branch and is isolated under `ios-native/`. It does not modify the PWA or its stable 1.0.36 baseline.

## Implemented in this candidate

- SwiftUI interface with native material / Liquid Glass-style surfaces.
- Parent Monitor and Child Camera roles.
- Native AVFoundation camera and microphone permission flow.
- WebRTC media engine using the WebRTC iOS binary framework.
- Direct WebRTC pairing through the same Metered Realtime channel and wire protocol used by the PWA (`lumi-room-<8-character-code>`).
- Cloudflare Realtime SFU transport using the existing Lumi Worker API.
- Parent-to-camera DataChannel commands in Direct mode: camera flip, quality, child microphone, and torch.
- Camera quality presets (480p / 720p / 1080p), camera switching, torch control, local night-vision preview enhancement.
- Temporary 8-character pairing code, five-minute expiry, share sheet.
- Native Picture in Picture for incoming WebRTC video using AVSampleBufferDisplayLayer.
- Local and native-to-native remote screen dim controls.
- Audio background mode for ongoing parent-side audio playback where iOS permits it.
- Unit tests for pairing-code validation and generation.

## PWA interoperability

Choose the same transport mode on both devices:

- **Direct · Wi-Fi:** use when the iPhone and PWA device are on the same local network. Signalling uses the public Metered Realtime key already used by the PWA; media uses WebRTC peer-to-peer.
- **Cloudflare · Internet:** use when devices are on different networks. The app calls the existing Worker endpoints at `https://lumi-baby-sfu.rmasinev24.workers.dev` and publishes `camera-video`, `camera-audio`, and `parent-audio` tracks using the PWA's existing SFU contract.

The pairing code is temporary and is not an account credential. The Metered key embedded in the app is the same publishable key present in the public PWA source; no server secret is embedded.

## Not yet release-complete

This is a working implementation candidate, not a signed or device-validated App Store release. The following items still require implementation and/or physical-device validation before declaring 1.0.0 stable:

- Physical-device verification of Picture in Picture across Home / lock-screen transitions.
- Remote screen-dim control parity with the PWA and Cloudflare transport.
- Verified child-camera operation while the app is backgrounded or the screen is locked. iOS may suspend camera capture when the app is not active; the audio background entitlement does not guarantee background video.
- Persistent event history and automated cry / motion detection.
- End-to-end tests against a real PWA camera and a second iPhone on Wi-Fi and cellular networks.
- Signed archive / IPA export using the owner's Apple Developer signing identity.

Do not rely on this candidate as the only child-monitoring method until the connection has been tested on the actual devices and the remaining limitations are resolved.

## Build

Requirements: macOS, Xcode 16+, XcodeGen, and an iOS signing team for device installation.

```bash
cd ios-native
xcodegen generate
xcodebuild -project LumiBaby.xcodeproj -scheme LumiBaby -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
swift test --package-path .
```

Open `LumiBaby.xcodeproj` in Xcode and select the developer Team under Signing & Capabilities to run on a physical iPhone.

## Architecture

- SwiftUI for navigation and interface.
- AVFoundation for camera, torch, microphone permissions and audio session.
- WebRTC for native media capture, peer connections and DataChannel.
- Metered Realtime WebSocket wire protocol for Direct signalling.
- Existing Cloudflare Worker + Realtime SFU for relay mode.
- PWA remains independent and unchanged.
