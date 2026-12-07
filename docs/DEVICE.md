# Device notes: Retroid Pocket 6

Hardware and input notes for the Retroid Pocket 6 (Android 13, 1920×1080 120 Hz).

## Identity

| Property | Value |
|---|---|
| Manufacturer / model / board | Moorechip / Retroid Pocket 6 / `kalama` (Snapdragon 8 Gen 2) |
| Android | 13 (SDK 33), build `RP6_V1.0.0.404_20260615_224551_user`, security patch 2024-01-01 |
| Display | panel 1080×1920 (portrait-native; Metro runs landscape at 1920×1080), density 369, `min_refresh_rate` = `peak_refresh_rate` = 120 |
| CPU (`cpu_capacity`) | cpu0–2 280 (little), cpu3–6 855, cpu7 1024 |
| GPU | Adreno 740v2; `kgsl-3d0/idle_timer` 80 ms (see PERF.md, GpuWarmer) |
| Stock home | `com.android.launcher3/.uioverrides.QuickstepLauncher` |
| Vendor packages | `com.rp.settings` (Handheld settings), `com.rp.gameassistant`, `com.rp.mapping`, `com.rp.fota`, `com.rp.factorytest`, `com.retroidpocket.gamelauncher`, `com.retroidpocket.setupwizard` |

## Vendor settings and root binder

- `Settings.System` holds `performance_mode` (0 Standard, 1 Performance, 2 High Performance; was 1) and `fan_mode`
  (was 4, Smart), as on the sister Moorechip devices. Controller style lives in `flip_button_layout` (1) and
  `temp_abxy_layout_mode` (0); the swap happens in firmware, so Metro always treats `BUTTON_A` as confirm.
- `service list` shows `PServerBinder`, the root binder that `RetroidPerformanceController` uses for its `DIRECT`
  mode (write, then read back).

## Input

| Device (`dumpsys input`) | Node | Key layout | Notes |
|---|---|---|---|
| Xbox Wireless Controller | `/dev/input/event7` | `Generic.kl` | built-in pad: KEYBOARD, GAMEPAD, JOYSTICK |
| fts_ts | `/dev/input/event4` | `Generic.kl` | touchscreen |
| pmic_pwrkey, pmic_resin | event0, event1 | `Generic.kl` | power |
| gpio-keys | `/dev/input/event2` | `gpio-keys.kl` | side keys |

- `Generic.kl` maps the pad's `BTN_*` codes to the standard keycodes: 304–308 → `BUTTON_A/B/C/X/Y`, 309 →
  `BUTTON_Z`, 310–313 → `BUTTON_L1/R1/L2/R2`, 314/315 → `BUTTON_SELECT/START`, 316 → `BUTTON_MODE`, 317/318 →
  thumbsticks; the analog triggers also report axes `GAS`/`BRAKE`.
- Recorded with `getevent -lt`: the Home button arrives on the pad node as `KEY_HOME`
  (scancode 102), the rear **M1 is `BTN_Z`** (`KEYCODE_BUTTON_Z`) and **M2 is `BTN_C`** (`KEYCODE_BUTTON_C`, 98, as
  the Guide service's key filter sees it). M1 is unassigned; holding M2 in a game opens the Guide (below).
- **Home is not a Home key to Android.** `Generic.kl` line 124 maps scancode 102 to `MOVE_HOME` (keycode 122), and the
  vendor input stack performs Home itself: on key UP, uid 0 runs `am start` of the HOME intent (logcat
  `ActivityTaskManager: START u0 {act=android.intent.action.MAIN cat=[android.intent.category.HOME] …} from uid 0`,
  4 ms after the UP). An accessibility key filter therefore cannot hold
  or replace Home, which is why the in-game Guide uses an M2 hold and leaves Home untouched.
- Keys sent with `sendevent` on the pad node: `BTN_A`/`BTN_C`/`KEY_HOME` arrive with the pad's device id;
  `BTN_DPAD_*` arrive as keycode 0. Shell `input keyevent` keys come from the virtual keyboard and never reach the
  Guide trigger. A `sendevent` Home over a game went home at once with no "press again" toast, so the vendor's
  `prevent_press_home_accidentally` (absent, default) is probably applied above that path; real-button behaviour
  with it on was not tested.
- With no hardware keyboard, the first D-pad press after a touch only leaves touch mode (standard `ViewRootImpl`
  behaviour); `FocusMemory` then puts focus back on the last tile.
- **Gboard cannot be driven with the pad.** Opened on the profile name field (landscape, full-screen extract
  mode), it shows no key focus; D-pad presses and A change nothing, and B only closes it. Text entry from the pad
  therefore uses Metro's own character grid (Launcher settings → Profile → A on the name: A–Z, 0–9, Space, Delete,
  Done; X deletes, B or Done commits). A tap on the field still opens Gboard.

## Guide over games and Retroid controls

| Check | Result |
|---|---|
| Service enabled next to Game Assistant | both bound; Metro `capabilities=136` (filter keys + screenshot), no event types |
| M2 held 1 s over Dolphin | overlay opens; Dolphin stays resumed at `[0,0][1920,1080]`, bars stay hidden |
| M2 tapped 150 ms | nothing opens; the filter returns false for every key, so the game gets M2 |
| Home short / long over a game | stock behaviour (Quickstep); Metro shows nothing |
| M2 held with Metro in front | the launcher Guide opens instead; no overlay window |
| Overlay Screenshot / Close game (Dolphin) | screenshot shows the game without the overlay; the game's process is gone within 1 s |
| Overlay idle | closes after 120 s (open at 106 s, closed at 124 s); display still sleeps on the 30 s timeout |
| Refresh 60/120, controller style, triggers, limit charge, bypass, lights | each writes its setting and the hardware follows: Retro style renames the pad "Retroid Pocket Controller", limit → sysfs 1/0, bypass → `usb_charge_now` 0/1, lights → both LEDs |
| Feature Off | component disabled and unbound; the enabled-services string still lists Metro, and turning it back On leaves the service in `Crashed services` until the list is rewritten (or Metro is updated). Launcher Guide then shows "Set up Guide over games" (`isEnabled` checks the bound service list) |
| Retroid controls Off | the RETROID rows leave the Guide |
| Burn-in Off / On | Off: no dim after 125 s. On: dimmed at 125 s; the first A only undims (nothing launches); pivot and clock moved 3 px after 3 min; no Metro wakelock, no `FLAG_KEEP_SCREEN_ON`; display sleeps 31 s after the last input with a 30 s timeout |

## Media

- The recordings filter matches user screen recordings in `MediaStore` and ignores unrelated game video assets.
- Stock AOSP builds ship with `com.android.music`, `com.android.gallery3d`, and Chrome; "Now playing" populates automatically when any media player is active.

## Setup on a fresh device

```bash
export ANDROID_SERIAL=<device-serial>
adb install -r app/build/outputs/apk/debug/app-debug.apk        # never uninstall: it wipes pins, stats and settings
adb shell appops set app.metro.launcher WRITE_SETTINGS allow
adb shell appops set app.metro.launcher GET_USAGE_STATS allow
adb shell cmd notification allow_listener app.metro.launcher/app.metro.launcher.system.MetroNotificationListener
```

The setup wizard asks for the same grants through the system screens. To make Metro the home, use Launcher settings
→ "Set as default launcher"; "Switch launcher" goes back to Quickstep.

## Pitfalls

- **Never uninstall or clear Metro on the RP6.** Macrobenchmark and `generateBaselineProfile` reset compilation, which
  below API 34 uninstalls the app; run them on the emulator only. `cmd package compile -m speed-profile -f` is safe.
- **OLED.** Keep the screen off between steps (`input keyevent 223`). Scripts that need it on wake it, scope any
  keep-awake to the run, and put it back to sleep on exit.
- `cmd role get-role-holders` does not exist on this Android 13 build; check the home with
  `cmd package resolve-activity -a android.intent.action.MAIN -c android.intent.category.HOME`.
- `uiautomator dump` cannot read Metro's window while it animates; the scripts drive it with key events only.

## Verification Summary

- RP6 `benchmarkRelease` gates passed: DEEP RAM `40.5 MB` (< Quickstep `46.2 MB`), WARM RAM `38.1 MB` (< Quickstep `64.1 MB`), Cold start `241 ms` (< `400 ms`), DEEP idle `0` jiffies / `2` ctx / `0` alarms / no wakelocks, in-game `rx/tx` `0/0` & `0` listening sockets. Scroll (`120 Hz`, 133 entries): collection `P99 -7.67 ms` (`0` missed), pan `P99 -8.96 ms` (`1` missed vsync).
- Emulator instrumentation suite (`:app:connectedDebugAndroidTest`): `10/10` passing including `PaneNavTest.upToChromeAndBackDownReturnsToPane`.
