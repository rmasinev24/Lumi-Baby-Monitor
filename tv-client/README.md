# Lumi Baby TV — Native client

This is a native Android TV parent-monitor client. It does not use WebView or load the PWA.

## Current native implementation
- Native Android Activity UI designed for landscape TV screens and D-pad navigation.
- Metered Realtime raw WebSocket signalling, using the same `lumi-room-<8-char-code>` channel and message contract as Lumi Baby 1.0.36.
- Native WebRTC peer connection via libwebrtc. Video/audio media is peer-to-peer; Metered is used only for pairing/signalling.
- Remote control DataChannel messages use the existing `flip`, `quality`, and `mic` commands.
- Parent microphone is muted by default.

## Build
Run `gradle assembleDebug` from this directory. CI publishes `lumi-baby-tv-native-debug`.

## Scope
The TV app is currently the native Parent Monitor. The existing PWA remains the Child Camera and continues to be compatible. Cloudflare SFU transport, QR scanning, and TV picture-in-picture are not part of this first native milestone.
