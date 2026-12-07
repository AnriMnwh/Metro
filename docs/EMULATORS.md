# Emulator definitions

Metro launches a game by building an explicit Android intent from a definition. The
bundled definitions are data, not code:

- `app/src/main/assets/emulators/default.ini` — built in, shipped in the APK.
- `SD:/Emulation/Metro/emulators.ini` — the user's overlay, read from the first games
  folder. When a folder is added, Metro also writes `Metro/emulators.default.ini` next
  to it as a read-only reference copy of the built-ins.

An overlay section with the same id replaces the bundled section. An invalid section is
dropped, the bundled section is kept, and the error (with its source and line) is shown
on the Emulators settings page. Unknown ids add new systems or emulators. The overlay is
plain text, so it can be edited on a PC and copied to the SD card; there is no in-app
editor.

For example, to add an installed emulator and make it the PlayStation 1 default, append:

```ini
[emulator my-emulator]
name = My Emulator
packages = com.example.emulator
activity = com.example.emulator.MainActivity
action = android.intent.action.VIEW
data = {uri}

[system psx]
name = Sony PlayStation
folders = psx, ps1
extensions = .bin, .cue, .chd, .iso, .pbp, .m3u
emulators = my-emulator, duckstation, armsx1, retroarch
```

The second section replaces the bundled `psx` section, so it must repeat every key that
should survive. A section that only changes one key would lose the others.

Console and emulator names identify compatibility targets only; Metro is not affiliated
with their owners.

## Format

The file is INI-like:

- `#` starts a comment.
- `[system <id>]`, `[emulator <id>]` and the single `[ports]` open a section. `<id>` is a
  stable identifier used by the overlay and by the system's `emulators` list.
- `key = value`, one per line. Values are not quoted.
- Lists are comma-separated. Surrounding spaces are ignored.
- Placeholders are substituted at launch. They never throw: a definition that needs a
  value which is missing at launch produces no launch.

### `[system <id>]`

| Key | Meaning |
|---|---|
| `name` | Display name, for example `Nintendo Switch`. |
| `folders` | Folder names under the games root, matched case-insensitively. Include aliases here. A folder is not scanned by two systems. |
| `extensions` | Dotted file extensions, for example `.nsp, .xci`. A file outside this set is not a game. |
| `ignore` | Optional regular expression. A file or folder whose name matches is skipped. |
| `emulators` | Emulator ids from this file, in preference order. The first one installed becomes the system default unless the user picks another. |

### `[emulator <id>]`

| Key | Meaning |
|---|---|
| `name` | Display name, for example `Dolphin`. |
| `packages` | Package names. A trailing `*` makes it a prefix, so `org.nx2a.*` matches `org.nx2a.t0100d9f01d474000`. The first installed package in the list is used. |
| `activity` | Fully qualified activity class. The intent is always explicit. |
| `action` | Optional intent action. |
| `category` | Optional comma-separated categories. |
| `data` | Optional intent data URI/path. |
| `type` | Optional MIME type. When set with `data`, the intent uses `setDataAndType`. |
| `flags` | Optional launch flags: `CLEAR_TASK`, `CLEAR_TOP`. `NEW_TASK` is always added. |
| `resume` | `true` (default) or `false`. When `false`, A always launches a fresh intent instead of bringing the running emulator task forward. |
| `extra.<name>` | String extra. Example: `extra.AutoStartFile = {uri}`. |
| `extra-array.<name>` | String-array extra. The value is split on `,` **before** substitution. Example: `extra-array.AppStartParameters = -r,{titleid}` becomes `["-r", "<id>"]`. |
| `extra-bool.<name>` | Boolean extra (`true`/`false`). Example: `extra-bool.resumeState = false`. |

Every `{uri}` anywhere in a definition also adds that document URI to the intent's
ClipData and grants read access to it.

### `[ports]`

`packages` lists package prefixes for native game ports. A matching installed app is
listed as a game:

```ini
[ports]
packages = org.nx2a.*
```

### Placeholders

| Placeholder | Value |
|---|---|
| `{uri}` | The game's Storage Access Framework document URI. |
| `{path}` | A raw filesystem path derived from the document id, for emulators that cannot read a SAF URI. |
| `{name}` | The display name without its extension. |
| `{file}` | The display name with its extension. |
| `{titleid}` | The Vita title id read from a `.psvita` file. |
| `{package}` | The launching emulator's package name. |

## The bundled defaults

They are translated from ES-DE (EmulationStation Desktop Edition) Android
`resources/systems/android/es_systems.xml` and `es_find_rules.xml`, pinned at commit
`cc1683d5c97e9dfdd84174a1ee5a41d3b0f6030c` (2026-12-02):

- ES-DE `%ROMSAF%` / `%ROMPROVIDER%` → `{uri}`
- ES-DE `%ROM%` → `{path}`
- ES-DE `%INJECT%=%BASENAME%.psvita` → `{titleid}`
- ES-DE `%ANDROIDPACKAGE%` → `{package}`

The file defines 147 ES-DE systems and 26 emulators. It contains every ES-DE system
that at least one of these emulators can launch, except two desktop-OS systems whose
ES-DE display names carry a corporate vendor name. Systems whose only launchers are
outside this set (MAME4droid, desktop and Android frontends, and so on) are not
present. Extensions are lower-cased and de-duplicated; the system display names are
ES-DE's, except that the two `xbox`/`xbox360` names are the short console names.

System ids and folder aliases: `gc` also matches `gamecube`, `psx` also matches `ps1`,
`n3ds` also matches `3ds`, and `psvita` also matches `vita`. Folder matching is
case-insensitive, so `SD:/Emulation/Switch` uses the `switch` system.

### Emulators

| Id | Name | Packages |
|---|---|---|
| `aps3e` | aPS3e | `aenu.aps3e`, `aenu.aps3e.premium` |
| `armsx1` | ARMSX1 | `com.nanodata.armsx` |
| `armsx2` | ARMSX2 | `com.armsx2`, `com.armsx2.nightly` |
| `armsx3` | ARMSX3 | `com.armsx3` |
| `azahar` | Azahar | `org.azahar_emu.azahar` |
| `cemu` | Cemu | `info.cemu.cemu` |
| `citra-mmj` | Citra MMJ | `org.citra.emu` |
| `dolphin` | Dolphin | `org.dolphinemu.dolphinemu` |
| `dolphin-mmjr2` | Dolphin MMJR2 | `org.dolphinemu.mmjr` |
| `duckstation` | DuckStation | `com.github.stenzek.duckstation` |
| `eden` | Eden | `dev.eden.eden_emulator`, `dev.eden.eden_emulator.nightly`, `dev.eden.eden_nightly` |
| `flycast` | Flycast | `com.flycast.emulator` |
| `hakux` | Hakux | `com.rfandango.haku_x` |
| `melonds` | MelonDS | `me.magnum.melonds` |
| `melonds-nightly` | MelonDS Nightly | `me.magnum.melonds.nightly` |
| `nethersx2` | NetherSX2 | `xyz.aethersx2.android` |
| `nethersx2-turnip` | NetherSX2 Turnip | `xyz.aethersx2.tturnip` |
| `pico8` | PICO-8 | `io.wip.pico8` |
| `play` | Play! | `com.virtualapplications.play` |
| `ppsspp` | PPSSPP | `org.ppsspp.ppsspp`, `org.ppsspp.ppssppgold` |
| `retroarch` | RetroArch | `com.retroarch.aarch64`, `com.retroarch.ra32`, `com.retroarch` |
| `scummvm` | ScummVM | `org.scummvm.scummvm` |
| `vita3k` | Vita3K | `org.vita3k.emulator`, `org.vita3k.emulator.ikhoeyZX` |
| `watermelonds` | WatermelonDS | `me.magnum.melondualds` |
| `x1-box` | X1 BOX | `com.izzy2lost.x1box` |
| `xendroid` | XenDroid | `xendroid.compose` |

Wrappers that share a launch command share one emulator id: the stable and nightly
Eden builds are one entry with three packages, and ARMSX2 and ARMSX2 Nightly are one
entry with two.

Standalone emulators are listed before RetroArch for every system, so a system with both
installed defaults to the standalone. A system with only RetroArch still uses it.
Within that order the ES-DE command order is kept.

### Switch

Switch files are `.nsp`, `.xci`, `.nsz` and `.xcz`; `.nca`, `.nro` and `.nso` are not
games. Updates and DLC are never games and are never launched separately. The system's
`ignore` drops explicit `[UPD]` / `[DLC]` tags, and `classifySwitchTitle()` in
`RomNames.kt` classifies 16-hex title IDs (including bit-12 DLC such as `...300x`):

```ini
ignore = (?i)\[(UPD|DLC)\]
```

A base game has the low 12 bits clear, so it ends in `000`; an update ends in `800`
and DLC sets bit 12 (`& 0x800L == 0L && & 0xF00L != 0L` / bit 12). When a Switch folder
contains a base `.nsp`/`.xci`/`.nsz`/`.xcz` alongside updates/DLC, `SafRomScanner`
treats the folder as a single game named from the folder and launches its largest base
file.

### Deliberate differences from ES-DE

These come from the 2d research and from Metro's intent model:

- **Eden** uses `android.intent.action.VIEW` with `type = application/octet-stream`.
  ES-DE uses `android.nfc.action.TECH_DISCOVERED` with a FileProvider URI. The VIEW form
  is the one that works directly with a SAF URI; ES-DE's form is the documented fallback.
- **Dolphin** (and **Dolphin MMJR**) uses `extra.AutoStartFile = {uri}` without setting
  `data = {uri}` (Amendment 5: Dolphin expects the URI in `AutoStartFile` only).
- **Switch extensions** are restricted to the four formats the loader accepts.
- **RetroArch** has no per-system core or config extra in this format. It receives
  `extra.ROM = {path}` and uses its own configured core. Add a core per system through
  the overlay only if that core is resolvable by path on the device.
- **ScummVM** passes `data = {path}`. ES-DE uses an injected file for the `.scummvm`
  short name; that file form has no placeholder in this format.
- **aPS3e** uses `extra.iso_uri = {uri}` for `.iso` files and `extra.game_dir = {path}`
  for `.ps3` directory games (via `buildLaunchPlan` in `LaunchPlan.kt`).
- **ARMSX3** uses the directory-or-ISO form (`extra.path = {path}`). The injected serial
  form is not represented.

### Left out

These emulators in `app/src/main/assets/content/emulators.json` have no launch command
in the pinned ES-DE files, so they are not defined and never appear as a game's
launcher:

| Package | Name |
|---|---|
| `org.citron.citron_emu` | Citron Neo |
| `io.github.gopher64.gopher64` | Gopher64 |
| `net.rpcsx` | RPCSX |
| `io.navivani.swiff` | Swiff |
| `emu.x360mobile.com` | X360 Mobile |

They can still be opened from their own tiles; they just cannot receive a ROM from
Metro. The console frontends later in `emulators.json` (Argosy, Cocoon, Daijishō and so
on) are not emulators and are not definitions either.

## Attribution

The bundled definitions are a translation of ES-DE's Android system and find-rule
configuration. ES-DE is Copyright (c) 2014 Alec Lofquist, 2020-2024 Leon Styhre and
2024-2026 Northwestern Software AB, and is distributed under the MIT licence. The
licence text in the pinned tree (`LICENSE`) is MIT, so the translation may be
redistributed with that notice.

Upstream: <https://gitlab.com/es-de/emulationstation-de>, files
`resources/systems/android/es_systems.xml` and `es_find_rules.xml` at
`cc1683d5c97e9dfdd84174a1ee5a41d3b0f6030c`.
