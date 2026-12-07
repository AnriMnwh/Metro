<p align="center">
  <img src="docs/images/hero-banner.svg" alt="Metro — Unified Android Launcher" width="100%" />
</p>

<p align="center">
  <a href="https://github.com/AnriMnwh/Metro/releases/latest">
    <img src="https://img.shields.io/github/v/release/AnriMnwh/Metro?style=flat-square&color=1BA1E2&label=Release" alt="Latest Release" />
  </a>
  <img src="https://img.shields.io/badge/Android-13%E2%80%9317-008A00?style=flat-square" alt="Android 13-17" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-0050EF?style=flat-square" alt="Kotlin & Jetpack Compose" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/License-MIT-222226?style=flat-square" alt="MIT License" />
  </a>
</p>

<p align="center">
  <b>One native Android launcher — pairing a live-tile Start screen for phones &amp; foldables with a controller-first landscape dashboard for gaming handhelds.</b>
</p>

<p align="center">
  <a href="#install">Install</a> •
  <a href="#phone-start">Phone Start</a> •
  <a href="#handheld-dashboard">Handheld Dashboard</a> •
  <a href="#controls">Controls</a> •
  <a href="#build--test">Build</a>
</p>

---

## Experience Modes

On first launch, Metro detects your hardware and recommends the best mode — switchable anytime from Settings or Quick Settings.

| Mode | Best For | How It Works |
|---|---|---|
| **Hybrid** *(auto)* | Phones &amp; foldables with USB-C / Bluetooth gamepads | Phone Start daily; switches to Handheld Dashboard when a controller connects *(instant or ask first)* |
| **Phone Start** | Android phones &amp; foldables | Live-tile Start screen, All Apps, Hubs, Wallpaper Styles &amp; optional on-device AI |
| **Handheld Dashboard** | Gaming handhelds &amp; controller setups | Landscape 16:9 dashboard with ROMs, Pins, Captures, Live Tiles &amp; Quick Settings |

---

## Phone Start

<p align="center">
  <img src="docs/images/showcase-phone.svg" alt="Metro Phone Start on smartphone and unfolded foldable" width="100%" />
</p>

Built for high-refresh AMOLED phones and foldables — **no AccessibilityService required** in phone mode.

<table>
<tr>
<td width="50%" valign="top">

### Live Tiles &amp; Customization
- **20 Metro accent colors**, custom `#RRGGBB` hex picker, or match your system wallpaper color.
- **5 wallpaper styles:** Photo inside tiles, Frosted glass, See-through tiles, Phone's live wallpaper, or Solid color.
- **Wallpaper adjuster:** Pinch-to-zoom, drag-to-frame, dim control, and separate folded/unfolded wallpapers.
- **Direct tile editing:** Drag to move, resize (`1×1`, `2×2`, `4×2`, `4×4`), live folders, custom photos, custom tile colors, and 15-step undo.
- **Icons:** Uses Android 13+ native monochrome icons when supported, full-color icons otherwise, plus external icon pack support.

</td>
<td width="50%" valign="top">

### Foldables, Hubs &amp; Optional AI
- **3 unfolded layouts:** Split `6 + 6`, full `12`-column wall, or Tiles + Today sidebar (`Glance` · `Music` · `Inbox`).
- **Built-in Live Tiles:** Weather, Music, Calendar, Photos, People, Clock &amp; Battery, Screen Time, Focus Mode, Live Activity, and Android widgets.
- **Tile Shutters:** Tap `⌃` on any tile for app shortcuts, notifications, 1-tap code copy, and inline reply.
- **AI + Updated features** *(optional)*: Local on-device Daily Briefing, Next Up suggestions, and Layout Helper with zero cloud calls — turn off anytime for a classic Start screen.
- **Privacy &amp; Backup:** Fingerprint/PIN tile locks (shared with Handheld mode), JSON backups, and Wi-Fi QR setup copy.

</td>
</tr>
</table>

---

## Handheld Dashboard

<p align="center">
  <img src="docs/images/showcase-handheld.svg" alt="Metro Handheld Dashboard on 16:9 gaming handheld" width="100%" />
</p>

A fast, controller-first landscape dashboard tuned for 16:9 gaming handhelds and phones with attached gamepads.

- **Handheld Live Tiles on Home:** Flipping game/app tiles (art, unread alerts, playtime), plus a **Live** column with Music, Weather (synced with Phone Start), Clock + Controller battery, Captures, custom Web Bookmarks (up to 3), and a 1-tap **Phone Start** tile.
- **Full Theme Parity:** 20-color palette, custom `#RRGGBB` hex picker, **Match system accent**, OLED pure-black mode, procedural backdrops, or custom photos — synced with Phone Start when enabled.
- **Console Panes &amp; ROM Library:** `Home`, `Pins`, `Activity`, `What's on`, `Store`, and `Games & apps`, with bundled ES-DE emulator definitions, `.m3u` multi-disc support, SteamGridDB art, side-by-side split view, and OLED burn-in protection.
- **Low Overhead In-Game:** Deep sleep mode frees launcher memory while you play so games get full performance.

---

## Install

Metro ships as a single signed, R8-minified APK (`app.metro.launcher`) on [GitHub Releases](https://github.com/AnriMnwh/Metro/releases/latest).

1. Download **`Metro-<version>.apk`** from the latest release and install it.
2. Open Metro and pick **Hybrid**, **Phone Start**, or **Handheld Dashboard**.

### Auto-Updates with Obtainium
1. Open [Obtainium](https://github.com/ImranR98/Obtainium) and add `https://github.com/AnriMnwh/Metro`.
2. Set **Filter APKs by Regular Expression** to `Metro-.*\.apk`.

---

## Controls

| Gamepad Input | Action |
|---|---|
| **D-pad / Left stick** | Move focus |
| **A** | Launch / select |
| **B** | Back / close flyouts |
| **Start** | Tile menu (pin, art, emulator, side by side) |
| **Select** or **Y** | Quick settings (brightness, volume, Wi-Fi, Bluetooth, Live tiles &amp; mode) |
| **L1 / R1** | Previous / next pane |
| **L2 / R2** | Page *Games &amp; apps* |
| **Home** | Jump to Home hero · press again for Quick settings · double-press for previous app |

---

## Architecture

```text
Metro/
├── core/            Shared library (:core) — hardware detection, Live Tile primitives,
│                    Selawik fonts, palette, app catalog, icon loader, system services
├── phone/           Phone Start (:phone) — Start grid, All Apps, Mini-Hubs,
│                    foldable layouts, wallpaper adjuster, optional on-device AI
├── app/             Unified app (:app) — Hybrid auto-switch, onboarding,
│                    Handheld Dashboard, ROM scanner, Quick settings & Live Tiles
├── macrobenchmark/  Startup and 120 Hz frame-timing benchmarks
└── docs/            Release, performance, emulator, and hardware guides
```

---

## Build &amp; Test

**Requirements:** JDK 21, Android SDK `android-37.2`, build-tools `37.0.0`, NDK `29.0.14206865`, CMake `4.1.2`.

```bash
# Run unit tests across all modules
./gradlew :core:testDebugUnitTest :phone:testDebugUnitTest :app:testDebugUnitTest

# Build debug APK
./gradlew :app:assembleDebug

# Build signed release APK (set METRO_KEYSTORE_PROPERTIES or place keystore.properties at repo root)
./gradlew :app:assembleRelease -PmetroVersion=1.0.0
```

### Documentation
- [docs/RELEASE.md](docs/RELEASE.md) — Versioning, keystore signing, CI, and Obtainium setup
- [docs/PERF.md](docs/PERF.md) — Performance gates, baseline profiles, and benchmark scripts
- [docs/EMULATORS.md](docs/EMULATORS.md) &amp; [docs/ROMS-DEVICE.md](docs/ROMS-DEVICE.md) — Emulator definitions and ROM scanner rules
- [docs/ONLINE.md](docs/ONLINE.md) &amp; [docs/SNAP.md](docs/SNAP.md) — Stores/feeds security and side-by-side split screen
- [docs/DEVICE.md](docs/DEVICE.md) &amp; [docs/RETROID-CONTROLS.md](docs/RETROID-CONTROLS.md) — Handheld hardware notes

---

## License &amp; Attribution

> **Independent Project Notice:** Metro is an independent open-source project. All vector glyphs, marks, procedural backdrops, and synthesized UI audio are original.

- **Source code:** [MIT License](LICENSE).
- **Typography:** Bundled **Selawik** font (`core/src/main/res/font/selawik_*.ttf`) is © Microsoft Corporation, licensed under the **SIL Open Font License 1.1** (`core/src/main/assets/licenses/Selawik-OFL.txt`). The MIT License does not apply to the font.
- **Emulator definitions:** Bundled `app/src/main/assets/emulators/default.ini` is derived from **ES-DE** (EmulationStation Desktop Edition) under the MIT License (`app/src/main/assets/licenses/ES-DE-MIT.txt`).
