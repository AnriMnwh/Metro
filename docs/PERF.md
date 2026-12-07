# Performance

Metro must cost a game nothing while the game is in front, start fast and scroll at the panel's 120 Hz. The gates
below are measured on the Retroid Pocket 6 with a release-signed `benchmarkRelease` build and the baseline profile
installed. The perf game is Dolphin (`org.dolphinemu.dolphinemu`); any long-running game works and is passed as
the first argument of the scripts.

## Gates

| Gate | Script and method | Pass |
|---|---|---|
| RAM in game | `mem.sh`: 60 s after the game is in front, five `dumpsys meminfo` TOTAL PSS samples 10 s apart, median. Runs for WARM, for DEEP and, with `--baseline`, for the stock launcher (Quickstep, `com.android.launcher3`) as the default home; the default home is never changed (Quickstep is measured as it is; Metro is brought in front with a Home intent to its component, so it runs as a non-home process) | Metro median < Quickstep median |
| CPU and wakeups | `idle.sh`: 300 s with the game in front. Deltas of utime+stime from `/proc/<pid>/stat`; context switches summed per thread over `/proc/<pid>/task/*/status` (a thread that appears counts in full, one that exits counts 1; the per-thread detail is printed); pending alarms from `dumpsys alarm`; wakelocks from `dumpsys batterystats` (reset at the window start), read from Metro's own uid section only | ≤ 2 jiffies; ≤ 10 context switches; no alarms, no wakelocks |
| Scroll | `scroll.sh`: confirms 120 Hz and 110+ launcher entries, installs and compiles benchmarkRelease, drives the dashboard pan and collection sequences with `input keyevent`, reading `dumpsys gfxinfo framestats` after every key. Overrun = max(FrameCompleted, GpuCompleted) − FrameDeadline. (Macrobenchmark cannot run on the RP6: perfetto records no ftrace/atrace data there, and below API 34 its compilation reset uninstalls Metro, wiping its data) | overrun P99 < 0; zero missed vsyncs |
| Cold start | `startup.sh`: benchmarkRelease compiled speed-profile, 10 × `am start -W -S`; ActivityTaskManager "Displayed" and "Fully drawn" lines (the events StartupTimingMetric reads). Metro must not be the default home; the script stops if it is | median `timeToFullDisplay` < 400 ms |
| Return to home | `resume.sh`: Home from the game ×20 per mode; reads the first-frame time Metro logs and how many tiles still lack art on that frame | reported: P50 and P90 |
| Guide over games: key filter | `guide.sh`: with Metro's accessibility service on (it observes every key to catch an M2 hold and consumes none), 1000 `BTN_A` presses (2000 key events) at about 20 Hz sent with `sendevent` on the pad node, game in front; Metro's utime+stime delta and the service's filter delay (event time to `onKeyEvent`, last 4096 keys) | ≤ 20 jiffies per 2000 events; filter delay P99 ≤ 4 ms |
| Guide over games: open | `guide.sh`: 20 M2 holds of 1 s over the game; `MetroPerf` `guide_open_ms` (hold timer fired → first overlay frame) | P90 ≤ 120 ms |
| Guide over games: RAM and idle | `guide.sh`: TOTAL PSS median in game with the service off, on, and on after one overlay open/close; then `idle.sh --modes deep` with the service on | reported; idle gate as above |

**In-game mode default.** If WARM fails the RAM gate, DEEP is the default. Otherwise DEEP is chosen only if it saves
at least 15 MB and its P90 return is at most 250 ms with no black flash; else WARM.

## Setup

```bash
export ANDROID_SERIAL=<device-serial>      # optional if only one adb device is connected
./gradlew :benchstub:assembleDebug
adb install -r benchstub/build/outputs/apk/debug/benchstub-debug.apk   # 110 launcher entries, ten icon colours
# Baseline profile: on the emulator only (benchstub installed there too). Macrobenchmark resets compilation, which
# below API 34 uninstalls the app: never point it at the RP6.
ANDROID_SERIAL=emulator-5554 ./gradlew :app:generateBaselineProfile   # writes app/src/main/generated/baselineProfiles/
./gradlew :app:assembleBenchmarkRelease  # release code, profileable, signed with the Metro key when configured
adb install -r app/build/outputs/apk/benchmarkRelease/app-benchmarkRelease.apk
```

- The benchmark build installs over a local debug build only when both carry the same key (docs/RELEASE.md).
  Otherwise uninstall first.
- `mem.sh`, `idle.sh` and `resume.sh` switch the in-game mode with the launch extra `metro.inGameMode=warm|deep`.
  Metro honours it only after Launcher settings → Internal has been unlocked once (seven presses of A on the
  version row).
- `resume.sh` reads Metro's log line: tag `MetroPerf`, message containing `home_return_ms=<integer>` (Home intent
  received to first frame drawn) and `art_pending=<integer>` (tiles without art on that frame; above 0 after DEEP
  means the art hold ran out). MainActivity writes it while internal tools are on.
- `StartupBenchmark` reports `timeToFullDisplayMs` only because MainActivity calls `reportFullyDrawn()` once the
  dashboard is ready.

## Running

```bash
scripts/perf/startup.sh
scripts/perf/scroll.sh
scripts/perf/mem.sh org.dolphinemu.dolphinemu --baseline
scripts/perf/idle.sh org.dolphinemu.dolphinemu
scripts/perf/resume.sh org.dolphinemu.dolphinemu
scripts/shots/capture.sh && scripts/shots/compare.sh
scripts/perf/guide.sh org.dolphinemu.dolphinemu   # Guide over games; restores the accessibility setting on exit
```

Every script prints `--help`, writes its samples and a summary with `GATE … PASS|FAIL` lines under `$METRO_OUT`
(default `${TMPDIR:-/tmp}/metro-bench`), and restores the default home it found on exit.
Benchmark JSON is copied there too. On the emulator, add
`-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR` to a direct
`./gradlew :macrobenchmark:connectedBenchmarkReleaseAndroidTest` run; emulator numbers do not count for the gates.

`scripts/shots/capture.sh` drives Metro to each sign-off state (Home, Pins, Activity, What's on, Store, context menu,
notifications panel, collection) with key events and saves `rp6-<state>.png`; `compare.sh` writes
`compare-rp6-<state>.png` with the matching reference frames alongside. OLED black is the default; for the backdrop
look, switch it off and run `capture.sh --prefix backdrop home`.

## Results

Final build, RP6, Dolphin in front; each cell cites its summary under `$METRO_OUT`.

| Gate | WARM | DEEP | Quickstep | Pass |
|---|---|---|---|---|
| RAM in game (median TOTAL PSS) | 45.1 / 46.0 / 46.0 MB | 38.0 / 37.7 / 38.7 MB | 60.4 / 60.4 / 60.4 MB | PASS, three consecutive runs (`mem-20261202-003022`, `-003546`, `-004110`) |
| RAM in game after using Metro first (collection paged, panes panned; then `mem.sh --modes warm --baseline`) | 59.4 MB (`mem-20261202-000906`); 62.0 MB (`mem-20261202-001306`) | — | 60.7; 60.3 MB | WARM PASS once, FAIL once |
| CPU / context switches / alarms / wakelocks (300 s) | 2 jiffies; 4 (FinalizerWatchdog 1, ART Profile Saver 3); none; none | 2 jiffies; 5 (FinalizerWatchdog 1, Profile Saver 4); none; none | — | PASS (`idle-20261201-234824`) |
| Scroll: overrun P99, missed vsyncs (120 Hz, 133 entries) | pan −6.86 ms, collection −4.61 ms; 0 missed (`scroll-20261202-004635`); earlier code: five runs, pan −5.75 to −7.82, collection −4.89 to −5.25, 0 missed | — | — | PASS |
| Cold start, all features on: median timeToFullDisplay | 178 ms (min 170, max 207; TTID 97.5 ms; `startup-20261202-002915`) | — | — | PASS |
| Return to home: P50 / P90 | 23 / 25 ms | 85 / 95 ms; art hold ran out in 0 of 20 | — | (`resume-20261202-000055`) |
| Re-check after review fixes (DEEP only; a benchmark stub app was installed, which also raises Quickstep's sample) | — | 42.2 MB | 69.1 MB | PASS |

No black flash on return: screen-recording the return and counting non-black pixels
per frame showed that over three DEEP returns and one WARM return, no frame fell below 1 %. The share goes from 100 % (game)
to about 53 % (Metro in OLED black).

Chosen in-game mode default: **DEEP** (`LauncherPrefs.inGameMode`).
- WARM passes the gate straight after a start, but it fails once Metro has been used: 62.0 MB against 60.3 MB.
  WARM keeps the composition, so its PSS depends on what the player opened before the game.
- DEEP stays 22 MB under Quickstep. Its P90 return of 95 ms is well inside the 250 ms limit, with no black flash.
- The GpuWarmer and UI-core affinity changes leave idle CPU and wakeups unchanged: their threads made 0 context
  switches in the idle window.

### Re-run with Guide over games enabled

benchmarkRelease, Dolphin in front, Metro's Guide service bound next to Game Assistant for every run.

| Gate | Result | Pass |
|---|---|---|
| RAM in game | WARM 47.8, DEEP 40.1, Quickstep 59.8 MB (`mem-20261202-034658`) | PASS |
| CPU / context switches / alarms / wakelocks (300 s) | WARM and DEEP: 0 jiffies; 1 (FinalizerWatchdog); none; none (`idle-20261202-035218`) | PASS |
| Return to home P50 / P90 | WARM 17 / 19 ms; DEEP 78 / 82 ms; art pending 0 of 20 (`resume-20261202-040312`) | — |
| Scroll (133 entries, 120 Hz) | pan P99 −6.07 ms, collection P99 −5.09 ms, 0 missed (`scroll-20261202-041039`) | PASS |
| Cold start | 169.5 ms median timeToFullDisplay with the service unbound (`startup-20261202-041140`). With it bound, `am start -S` is not a cold start: the system rebinds the service and restarts the process at once, so 9 of 10 launches were warm (46 ms, no "Fully drawn"; `startup-20261202-040917`) | PASS (service unbound) |
| PSS with the service | off 34.0, on 35.6, on after one overlay 36.6 MB (`guide-20261202-033540`) | reported |
| Key filter | 73 jiffies and 6339 context switches per 2000 events (0.37 ms CPU per key, about 3 switches: binder in, main thread, result binder out); filter delay P50 1 ms, P99 3 ms | **FAIL** (jiffies); PASS (delay) |
| Overlay open | guide_open_ms P50 62, P90 72 ms; press to frame P50 863, P90 873 ms (includes the 800 ms hold); 857 frames, 20 missed vsyncs, P99 53 ms | PASS |

The key-filter cost is the framework's accessibility key path: `onKeyEvent` itself only reads two fields, and the
per-thread split over 600 events was main thread 12 jiffies, one binder thread 10, nothing else. Android 13 has no
way to filter only one key, so the gate cannot be met while the service is on; turning "Guide over games" off
removes the cost. In-game mode stays **DEEP**: WARM passes straight after a start (DEEP saves only 7.7 MB), but the
after-use WARM failure above was not re-measured here and still applies.

## RAM in game: what held memory

Found with `dumpsys meminfo` categories, `am dumpheap` (Java) and `am dumpheap -g` (native, debug build) across
repeated Home → game cycles.

1. **Every DEEP cycle leaked a whole composition.** Native heap after GC grew 25 → 48 → 59 → 72 MB over four
   cycles. The heap dump held five `AndroidComposeView`s and 191 bitmaps (47.7 MB), each reachable from
   `ViewRootImpl.mAttachInfo.mTreeObserver.mOnTouchModeChangeListeners`.
   - **Cause:** MetroRoot and FocusMemory removed their touch-mode listeners through `view.viewTreeObserver` in
     `onDispose`. At that point the view is already detached, so the call returns a new floating observer, and the
     window's observer kept the listener and the disposed composition behind it.
   - **Fix:** `TouchModeEffect` (input/FocusMemory.kt) keeps the observer it registered on and removes the listener
     from that one.
2. **No garbage collection after the release.** While the game runs, Metro does no work, so nothing triggered a GC
   and the freed art stayed in the heap. A fresh DEEP process kept 17.5 MB native against 11.2 MB after a forced GC.
   - **Fix:** `MainActivity.onStop` starts the release 5 s after Metro leaves the screen. DEEP disposes the
     composition and WARM frees off-screen art. One second later it runs `Runtime.gc()` once, off the main thread.

## Idle: what woke Metro

With the game in front, every kotlinx.coroutines `Dispatchers.Default`/`IO` worker thread woke every 60 s.
- **Cause:** workers park for the scheduler's keep-alive, then find they are core workers and park again, forever.
  Confirmed against the 1.11.0 bytecode.
- **Fix:** `MetroApp` sets `kotlinx.coroutines.scheduler.keep.alive.sec` to one day before any coroutine runs, so idle
  workers sleep until there is work. DataStore and other libraries use the same scheduler, so a private dispatcher
  would not have been enough.
- **Measurement fixes in `idle.sh`:**
  - The old wakelock filter picked up uid 1000's alarm and job lines, so it now reads only Metro's own uid section.
  - The old context-switch sum missed threads that exited during the window, so it is now computed per thread.

## Scroll: what made the first frame after a key late

Each scroll run starts dozens of short animations from idle, about 0.7 s apart. The frame right after a key press
carried three separate costs, found with `simpleperf record --app … --clockid monotonic` against per-key
framestats on the RP6:

1. **Adreno GPU slumber.** The GPU sleeps 80 ms after its last work (`/sys/class/kgsl/kgsl-3d0/idle_timer`). The
   first frame after each key spent 6–8 ms in `eglSwapBuffersWithDamageKHR` → `ioctl_kgsl_gpu_command` while the
   GPU woke (`kgsl:kgsl_pwr_set_state` tracepoints, one per key). `system/GpuWarmer.kt` keeps a 1×1 pbuffer
   EGL context on its own thread and clears it every 50 ms for 1.5 s after any input, so the GPU stays awake while
   the user navigates. It is released in `onStop` and costs about 0.25 ms of CPU per tick, only while
   Metro is in front and being used. Swap time of that frame: median 7.7–8.2 ms → 0.9 ms.
2. **Recomposition on pane changes.** Every pane change recomposed `MetroRoot` and every pane, because the pane
   modifier was rebuilt on each pass. Navigation state is now read through a `State` in narrow scopes, and the pane
   modifier is remembered per pane. App recomposition per key: about 3.5 → 2 ms.
3. **Little cores after idle.** The Snapdragon scheduler (WALT) lets an idle thread's load decay, so after the pause
   between keys it wakes Metro's UI thread on a Cortex-A510 (cpu0–2). There, the key's work (dispatch, recomposition,
   layout, draw recording) took 6–10 ms instead of 1–2 ms on cpu3–6, and the next vsync was missed. The slow first
   frames ran 80–100 % on cpu0–2; the fast ones ran on cpu3–6 (simpleperf CPU field per key window).
   - **Tried first:** an ADPF hint (`PerformanceHintManager`, reporting a long frame on key-down). It changed nothing:
     WALT ignores utilization clamps for tasks below `sched_min_task_util_for_uclamp` (51/1024 on the RP6).
   - **What fixed it:** `system/UiCoreAffinity.kt` with a 4.6 KB JNI library (`app/src/main/cpp`) calls
     `sched_setaffinity` on Metro's UI thread only.
   - **Cores:** every core above the smallest `cpu_capacity`, read at runtime. If the capacities are unreadable or
     all alike (the emulator), it does nothing; any error is a silent no-op.
   - **When:** applied in `onStart` and on each key-down and touch-down. Reset to all cores first thing in
     `onStop` and before DEEP disposal.
   - **Check after Home → Dolphin:** Metro's UI thread and RenderThread are on `0-2`, the background cpuset's whole
     set, the same as Settings in the background. While Metro is in front the UI thread is on `3-7`.
   - **APK size:** the library adds 18.9 KB, stored uncompressed and 16 KB page-aligned. The new arm64-only ABI filter
     also drops the other-ABI copies of androidx's two small native libraries.

## Phase 3–5 RAM Gate Recovery (RP6, `benchmarkRelease`, 2026-12-03)

After Phase 2c/2d, `mem.sh --modes deep --baseline` on the RP6 initially regressed to 93 055 KB (90.9 MB) DEEP due to
37.6 MB of external APK mmaps (`AppEntry.label` loading 100+ external APKs at cold start, off-screen Play Store 642×642
icon decode, and unpurged Scudo slabs / `ApkAssets` finalizers).

- **Fixes:** `AppLabelCache` (`cacheDir/app_labels.tsv` with locale tag), batched `getInstalledPackages(0)`,
  `LocalPaneNear` off-screen decode deferral, `IconTileArtLoader` 0-byte solid adaptive backgrounds / 1/4-res `RGB_565`
  gradients / 12 MB LRU cap, `mallopt(M_PURGE, 0)` + `runFinalization()` + double `Runtime.gc()` in DEEP.
- **Result (`scripts/perf/mem.sh org.dolphinemu.dolphinemu --modes deep --baseline`, `mem-20261203-152453`):**
  - **DEEP median TOTAL PSS:** `41 469 KB` (`40.5 MB`)
  - **Quickstep baseline median TOTAL PSS:** `47 336 KB` (`46.2 MB`)
  - **Verdict:** `GATE deep: PASS (< baseline)`
- **Baseline Profile (`generateBaselineProfile` on `Metro_RP6` emulator):** `17 995` rules (`15 835` unmodified,
  `2 160` added, `3 653` removed).

### Post-Phase-6 RP6 Gate Sweep (`benchmarkRelease`, 2026-12-03)

| Gate | Result | Summary |
|---|---|---|
| RAM in game (WARM) | WARM 39 058 KB (38.1 MB) vs Quickstep 65 684 KB (64.1 MB) | **PASS** (`mem-20261203-205521`) |
| Cold start | median TTID 92 ms, timeToFullDisplay 241 ms (min 216, max 260, 10/10) | **PASS** (`startup-20261203-205854`) |
| Scroll (120 Hz, 133 entries) | collection: 957 frames, P99 −7.67 ms, 0 missed; pan: 678 frames, P99 −8.96 ms, 1 missed (max 13.26 ms) | collection **PASS**; pan 1 missed (`scroll-20261203-210729`) |
| Idle in game (DEEP, 300 s) | 0 jiffies, 2 context switches (`FinalizerWatchd` +1, `OkHttp_Connecti` exited), 0 alarms, no wakelocks | **PASS** (`idle-20261203-210837`) |
| Online in-game (300 s) | `rx/tx` delta 0 / 0, listening sockets none; idle `Okio Watchdog` & `OkHttp Connecti` daemon threads present | rx/tx & sockets **PASS** (`online-20261203-211402`) |
