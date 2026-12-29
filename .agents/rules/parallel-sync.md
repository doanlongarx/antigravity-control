# Parallel Android + Windows Sync Rule

Whenever modifying or upgrading **Antigravity Control** (`android-app/`), if any change affects:
- Google Drive sync structure (`AntigravityControl/`), conflict resolution, or ignore rules
- Desktop Bridge HTTP/WebSocket endpoints, auth tokens, QR pairing URI parameters, or `agy` CLI / build execution
- OAuth 2.0 / OIDC Client IDs, Gemini pairing config, or protocol fields
- Release versioning (`versionName` / `versionCode`)

You MUST update ALL of the following in parallel before releasing:
1. `shared/protocol.json` (`appVersion`, `androidVersionCode`, `protocolVersion`, `capabilities`).
2. `pc-agent/` core sync & bridge engine (`pc-agent/src/`).
3. `windows-app/` (**Antigravity Control Support** — sync engine via `npm run sync-engine`, bump `windows-app/package.json` version, update UI/IPC if new settings or controls are added).
4. `android-app/` (`android-app/app/build.gradle.kts` version & compatibility check).
5. Build & test BOTH Android APK and Windows Setup `.exe`, and publish BOTH assets (`antigravity-control-vX.Y.Z.apk` and `Antigravity-Control-Support-Setup-vX.Y.Z.exe`) together to the same GitHub Release tag so both apps auto-update in parallel.
