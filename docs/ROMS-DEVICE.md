# ROM Library & Scanner Notes

Technical notes on how Metro's SAF ROM scanner (`SafRomScanner`, `RomScanRules`, `RomNames`) organizes handheld game folders and launches emulators.

## Storage Layout

- Supports internal storage and removable SD cards granted via Android Storage Access Framework (SAF), e.g. `<storage>/Emulation/<system>/`.
- Per-game folders containing base files alongside updates/DLC are deduplicated so each game appears once, launching the base image while ignoring helper folders (e.g. `ProdKeys`).

## Scanner & Safety Rules

- **ROM & Multi-Disc Rules (`RomNames.kt`, `RomScanRules.kt`, `SafRomScanner.kt`)**:
  - Folder-as-game grouping with base/update/DLC filtering.
  - Multi-disc `.m3u` / `.cue` / `.gdi` companion hiding (including subdirectory paths referenced by `.m3u`).
  - Directory-based titles (Dreamcast folders, `.ps3` directories, `.psvita` title-ID launcher files).
- **Security & Robustness (`SafRomScanner.kt`, `RomIntents.kt`, `AndroidRomLibrary.kt`)**:
  - Bounded scan budgets (`MAX_QUERIES=500`, `MAX_ROWS_PER_DIR=2000`, `MAX_TOTAL_GAMES=5000`, `MAX_SCAN_MS=30s`) and failed-root index preservation.
  - Strict `content://` and `/storage/<vol>/...` path validation, overlay ReDoS/vocabulary guards, and persistent URI permission cleanup when a root is removed.

## Emulator Definitions

Bundled emulator launch definitions live in `app/src/main/assets/emulators/default.ini` and can be overridden with a plain-text `Metro/emulators.ini` overlay inside your games folder. See [docs/EMULATORS.md](EMULATORS.md) for the full schema and supported placeholders.
