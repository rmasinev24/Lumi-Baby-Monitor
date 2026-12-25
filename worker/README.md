# Lumi Baby Monitor 0.5.0 — signaling service

## Deploy the signaling worker

1. Install Node.js and open a terminal in this folder.
2. Run `npx wrangler login` and authorize Cloudflare.
3. Deploy with `npx wrangler deploy`.
4. Copy the deployed Worker URL. The endpoint is `wss://YOUR-WORKER.workers.dev/signal`.
5. In the repository, edit `signal-config.js` and replace `YOUR-WORKER.workers.dev` with the deployed hostname.
6. Publish the `local-0.5.0` branch with GitHub Pages (Settings → Pages → Deploy from a branch → `local-0.5.0` → `/`), or configure a separate Pages project for this branch.

## Test

Open `/local-v05.html` on both iPhones, set the same 12-character room code, choose Camera on iPhone 11 and Parent on iPhone 15 Pro, then press Start on both.

The Worker only relays WebRTC session descriptions. Media is intended to travel directly between the phones. The current client uses `iceServers: []`, so it is intended for a shared local Wi-Fi network.

## Important limitations

- This is an experimental beta, not a certified baby monitor.
- iOS may suspend Safari/PWA when backgrounded or the screen is locked.
- No STUN/TURN means no reliable connection across separate networks or many carrier/Wi-Fi NAT configurations.
- The room code is a bearer secret. Keep it private; anyone who knows it may attempt to join that room.
