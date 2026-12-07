# Online Features & Security Architecture

Metro ships optional, feature-gated online and companion capabilities (`Feature.STORE_ONLINE`, `Feature.NEWS`, `Feature.GAME_ART`, `Feature.LAN_SETUP`, `Feature.SNAP`, `Feature.PLAY_STATS`, `Feature.ROMS`). Every feature defaults to off or unconfigured until explicitly enabled, and disabling a feature immediately wipes its persisted cache/files via `FeatureEnforcer` and returns its `Off` no-op implementation from `RealAppGraph`.

## Features Overview

| Feature | Storage / Network | Notes |
|---|---|---|
| `STORE_ONLINE` | `filesDir/content/store/` | Emulator update feeds (GitHub Releases, F-Droid) and store items. |
| `NEWS` | `filesDir/content/news/` | RSS / Atom / YouTube feeds for the **What's on** pane. |
| `GAME_ART` | `noBackupFilesDir/sgdb.key`, `cacheDir/game_art/` | SteamGridDB wide/square artwork for games & ROMs; skipped on metered networks. |
| `LAN_SETUP` | Ephemeral local HTTP server | Phone-based QR setup for pasting a SteamGridDB API key or adding/removing feeds. |
| `SNAP` | System split-screen / `SnapActivity` | Opens two apps side by side from Quick settings, App menu, or in-game Guide. |

## Security & Network Hardening

- **HTTP Client (`data/net/Http.kt`)**:
  - HTTPS-only in release builds (`allowLoopbackHttp = BuildConfig.DEBUG` only, for `scripts/dev/fake-sgdb.py`).
  - Manual redirect loop (`MAX_REDIRECTS = 4`) validating every hop via `isPublicAddress()` to block SSRF to loopback, link-local, RFC 1918 private, CGNAT (`100.64.0.0/10`), and IPv6 ULA/multicast addresses.
  - Strips `Authorization` and `Cookie` headers on redirects and enforces strict response byte caps (`readCapped` / `copyCapped`).
- **Feed & Repo Parsers (`FeedParser.kt`, `FdroidDiff.kt`)**:
  - XML pull parser rejects `DOCDECL` and non-predefined `ENTITY_REF` tokens (billion-laughs / XXE defense).
  - Linear-time HTML `<img>` scanner (`findHtmlImgSrc`) and strict `YouTube` `videoId` validation (`^[A-Za-z0-9_-]{11}$`).
  - `FdroidDiff` validates repository relative paths (`isSafeRepoRelPath`) against path traversal.
- **Credential Storage (`KeyVault.kt`, `GameArtStore.kt`)**:
  - SteamGridDB API key is encrypted at rest using AndroidKeyStore AES-256-GCM (`noBackupFilesDir/sgdb.key`, excluded from cloud/ADB backups via `android:allowBackup="false"` and `res/xml/data_extraction_rules.xml`), with transparent migration from legacy plaintext keys.
- **LAN Setup Server (`LanServer.kt`, `LanHttp.kt`)**:
  - Binds an ephemeral port on the device's site-local Wi-Fi IPv4 address only while `LanSetupScreen` is active and on top.
  - Protected by a 128-bit `SecureRandom` URL token, RFC 1918 peer check, strict `Host` header validation, duplicate-header & `Transfer-Encoding` rejection, `X-Frame-Options: DENY`, `Cache-Control: no-store`, CSP headers, per-peer connection cap (`MAX_PER_PEER = 2`, `MAX_CONNECTIONS = 8`), and a 5-minute / single-commit lifetime.
- **In-Game Isolation**:
  - `FeedGateEffect`, `GameArtEffect`, and `LanSetupContent` are gated on `Lifecycle.State.RESUMED` (`whileAtLeast`), ensuring zero network fetches, image downloads, or listening sockets while a game is in front.

## Testing

- Unit tests: `HttpTest`, `FeedParserTest`, `FdroidDiffTest`, `LanServerTest`, `KeyVaultTest`, `GameArtStoreTest`.
- Device tests: `FeedParserDeviceTest` (production `XmlPullParserFactory` billion-laughs test).
- Verification script: `scripts/perf/online.sh` + `scripts/dev/fake-sgdb.py`.
