# Snap on the Retroid Pocket 6

"Snap" is the internal name (`Feature.SNAP`, `SnapController`). Users see the feature as **Side by side**, and every
entry point as **Open side by side**: the Quick settings flyout, the in-game Quick settings and the app menu.

Measured on Retroid Pocket 6 (Android 13, 1920×1080 landscape) using `scripts/probe/snap-probe.sh`.

## Result

| | |
|---|---|
| **Mechanism** | **(A)**: a translucent Metro trampoline activity in its own task, using `FLAG_ACTIVITY_LAUNCH_ADJACENT \| FLAG_ACTIVITY_NEW_TASK` in the step plan below |
| **`SnapSupport`** | **`HALF`** |
| **Bounds** (1920×1080 landscape) | main (left) `[0,0][949,1080]`, which is **0.494** of the width; divider `[949..972]`, **0.012**; side (right) `[972,0][1920,1080]`, **0.494** |
| **Other ratios** | none. The divider follows a drag but always snaps back to 1/2 when released, whether from adb input or from root input through PServer |
| **Focus after a snap** | the main app (game), using the final main start of the plan |
| **Exit** | Home, then launch an app from Metro (see Exit paths) |

3/4 + 1/4 and 2/3 + 1/3 are not reachable on this device.

## Device and split configuration

| Item | Value |
|---|---|
| `wm size` / `wm density` | physical 1080×1920 (portrait panel), 369 dpi. Current 1920×1080 landscape, app area 1920×1025 |
| Configuration | `sw468dp`; `mMinSizeOfResizeableTaskDp=220` |
| `am supports-multiwindow` / `supports-split-screen-multi-window` | `true` / `true` |
| framework-res | `config_supportsMultiWindow=true`, `config_supportsSplitScreenMultiWindow=true`, `config_supportsNonResizableMultiWindow=0`, `config_dockedStackDividerSnapMode=0` (16:9 mode), `config_dockedStackDividerFreeSnapMode=false`, `config_freeformWindowManagement=false`, `default_minimal_size_resizable_task=220dp`, divider thickness 48 dp and insets 19 dp |
| Settings | `global enable_non_resizable_multi_window=0`, `force_resizable_activities` absent, `enable_freeform_support` absent, `development_settings_enabled=1` |
| Enabled overlays | gestural navbar, SystemUI neutral/accent, SE/Wi-Fi/Settings/SystemUI common overlays. None touch multi-window |
| Split implementation | WMShell `StageCoordinator` with MainStage (position 0, left) and SideStage (position 1, right) root tasks #4 and #5 under root #3, which always exist |
| Recents owner | `com.android.launcher3/com.android.quickstep.RecentsActivity` (Quickstep) |
| `dumpsys window \| grep -i split` | only window flags (`SPLIT_TOUCH`); no split state. Split state is read from `dumpsys activity service SystemUIService WMShell` |

## Per-app resizability

`dumpsys package` shows the app-level `privateFlags`. The base APK manifest (`aapt2 dump xmltree`) has no
activity-level `resizeableActivity` in any of these apps. The runtime value is `resizeMode` in
`dumpsys activity activities`.

| App | Package | Resize mode | Orientation lock | In split |
|---|---|---|---|---|
| Dolphin | `org.dolphinemu.dolphinemu` | `RESIZE_MODE_RESIZEABLE_VIA_SDK_VERSION` (target 37) | none | works as main and as side |
| Eden | `dev.eden.eden_emulator.nightly` | `RESIZE_MODE_RESIZEABLE_VIA_SDK_VERSION` (target 36) | none | works as side |
| Chrome | `com.android.chrome` | `RESIZE_MODE_RESIZEABLE_VIA_SDK_VERSION`; runtime `RESIZE_MODE_RESIZEABLE` | none | works as side |
| YouTube | `com.google.android.youtube` | not installed | – | – |
| Fullscreen landscape game | (example sensorLandscape game) | `RESIZE_MODE_RESIZEABLE_VIA_SDK_VERSION` | `screenOrientation=6` (sensorLandscape) | works as main, letterboxed to window bounds |
| Settings | `com.android.settings` | `RESIZE_MODE_RESIZEABLE_VIA_SDK_VERSION` | none | works as main and as side |

No non-resizable app was available to test. With `config_supportsNonResizableMultiWindow=0` and the setting `0`,
Android refuses to put one in split `[INFERENCE]`. `candidates()` must therefore filter those apps out.

## Mechanisms tried

### (A) `LAUNCH_ADJACENT | NEW_TASK` from a standard activity: works, 1/2

- **Basic form.** An opaque standard activity starts the side app with `0x10001000`. The source's own task becomes
  the main stage, and the side app goes into the side stage at the bounds above.
- **Shell starts.** An `am start -f 0x10001000` from the shell is not tried: with no source activity, the flag is
  dropped.
- **Trampoline.** The proven form is a translucent trampoline (`@android:style/Theme.Translucent.NoTitleBar`,
  `taskAffinity=""`, `configChanges` so it is not recreated). It starts the side app adjacent while another app is
  in front. Its own translucent task and the app under it become the main stage.
- **The main start before finishing is required.** It puts the main app's task into the main stage. If the
  trampoline finishes first, the main stage empties and the split is dismissed.
- **Focus.** It needs one more main start after `finish()`; without it the side app keeps focus, and the pad drives
  the side app.
- **Hidden pairs.** Home leaves the pair alive but hidden. If the side app is still in such a pair, an adjacent
  start brings the old pair back. The next main start then hides the pair again, so the game ends fullscreen. A
  plain (non-adjacent) start of the side app first dismisses the hidden pair. The report shows "A without the
  leading X/M" with `split=0` and the full plan with `split=1`.
- **Proven step plan** (ms from the trampoline's `onCreate`):

  | t (ms) | Step | Intent flags | Context |
  |---|---|---|---|
  | 0 | X: side app, plain | `NEW_TASK \| RESET_TASK_IF_NEEDED` (`0x10200000`) | trampoline activity |
  | 500 | M: main app | `0x10200000` | trampoline activity |
  | 1200 | S: side app, adjacent | `LAUNCH_ADJACENT \| NEW_TASK` (`0x10001000`) | trampoline activity |
  | 2000 | M: main app, then `finish()` and `overridePendingTransition(0, 0)` | `0x10200000` | trampoline activity |
  | 2700 | M: main app (gives the main app focus) | `0x10200000` | the same, now finished, activity (worked on device; why Android allows it is `[INFERENCE]`) |

- **Scenarios passed with this plan.** Every row below ended with main on the left, side on the right, and main
  focused:
  - over a running game;
  - from Home, including a cold app;
  - from Home with a hidden pair;
  - over a different app while a hidden pair held the side app;
  - re-snapping a different side app while a split was visible (it replaces the side app).
- **Visible cost.** The side app is shown fullscreen for about 0.5 s, and the main app is briefly covered. In split
  the status bar is visible.

### (B) `GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN`: not supported

- A probe accessibility service, enabled next to Game Assistant, calls `performGlobalAction(7)` over the running
  game. The call returns **`false`** and nothing changes.
- A normal start of Chrome afterwards opens fullscreen.

### (C) Moving the divider: snaps back to 1/2

- **Drag held.** An adb `input motionevent` drag held at x=1290 gives `[0,0][1269,1080]` and `[1292,0][1920,1080]`
  while held. On release it returns to `[0,0][949,1080]`.
- **Other release points.** Releases at x=1290 (2/3), 760 and 520 (0.27) all snap back to 1/2. The only other
  targets are the dismiss edges: a swipe from 960 to 1500 in 800 ms dismissed the split once by hand.
- **Through PServer.** The same swipe as root, with the constant command `input swipe 960 540 1290 540 1500` (sent
  from an app with transaction 0), runs and also ends at 1/2. Root input changes nothing, because the shell's divider
  snap algorithm decides the position.
- **Root shell commands.** WMShell's shell commands are `splitscreen moveToSideStage <taskId> <pos>`,
  `removeFromSideStage <taskId>` and `setSideStagePosition <pos>`. None of them sets a ratio, and the first two need
  a runtime task id, so they cannot be a compile-time-constant PServer command.

## Exit paths

| Action while split | Result |
|---|---|
| Home (Metro is the home) | Home shows; the pair stays **hidden**, with both tasks still in their stages |
| After Home, launch the main or side app from the launcher | that app opens **fullscreen** and the pair is dismissed |
| After Home, launch a third app | it opens fullscreen and the pair stays hidden. The next Snap's first step clears it |
| B / Back on the focused main app's root activity | the split is dismissed and the side app becomes fullscreen. In a game, B goes to the game first |
| Drag the divider to an edge (touch) | dismissed |
| Home intent, then a trampoline start of the main app (`0x10200000`) | split dismissed and main fullscreen. This is the app-side "Unsnap" |
| A trampoline start of the main or side app while the split is visible, without Home first | no change: the trampoline joins the main stage |
| `GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN` | not supported (`false`) |

## Link handlers (for slices 3 and 6)

| Check | Result |
|---|---|
| Obtainium | installed as **`dev.imranr.obtainium.fdroid`** |
| `VIEW obtainium://add/https://github.com/dolphin-emu/dolphin` (with or without BROWSABLE) and `obtainium://refresh` | resolve to `dev.imranr.obtainium.fdroid/dev.imranr.obtainium.MainActivity` |
| F-Droid | installed as `org.fdroid.fdroid`. Aurora Store `com.aurora.store` is also installed |
| `VIEW market://details?id=…` | **two** handlers, F-Droid `org.fdroid.MainActivity` and Aurora `.DeepLinkConfirmActivity`. Set the package to `org.fdroid.fdroid` to avoid a chooser |
| `VIEW https://f-droid.org/packages/…` (BROWSABLE) | F-Droid and Chrome |
| YouTube | not installed. `https://www.youtube.com/watch?…` resolves to Chrome only, so `OpenWith.VIDEO_APP` opens Chrome |
| Custom Tabs service | `com.android.chrome/org.chromium.chrome.browser.customtabs.CustomTabsConnectionService` |
| `VIEW https://` BROWSABLE | Chrome only |

## What slice 6 implements

- **Support.** `SnapController.support` is `SnapSupport.HALF` when `Feature.SNAP` is on.
- **No PServer.** No PServer command is used.
- **SnapActivity** (`system/snap/SnapActivity.kt`):
  - It is a plain `android.app.Activity`, not Compose, so it inflates nothing.
  - In `onCreate`, if `savedInstanceState != null`, it calls `finish()` and returns.
  - It reads the extras `side` and `main`: `AppKey.value`, i.e. flattened components.
  - It builds each launch intent as `Intent(ACTION_MAIN).addCategory(CATEGORY_LAUNCHER).setComponent(...)`, or uses
    `packageManager.getLaunchIntentForPackage(pkg)`, which is what was tested. The two are equivalent
    `[INFERENCE]`.
  - It posts the five steps of the plan above on a main-thread `Handler`, using its own activity context. The 2700 ms
    step runs after `finish()`.
- **Starting it.** Both call sites use `Intent(context, SnapActivity::class.java).addFlags(FLAG_ACTIVITY_NEW_TASK)`,
  with no other flags:
  - **From Metro's Quick settings or app menu** (`MainActivity` context): `main` = `graph.usage.lastForegroundApp(packageName)`,
    otherwise `library.recents[0]` (the app menu uses its own app). The picker shows "Beside <label>" and closes
    only once `snap()` returns `true`; a failure stays in the picker with its reason. The tested equivalent ran from the stock home with the trampoline started from
    the shell.
  - **From the in-game Quick settings** (`MetroGuideService` context, in `InGameActionsImpl`): `main` =
    `overlay.currentSession?.packageName`. Close the overlay first. A start from an accessibility service is allowed
    in the background `[INFERENCE]`. The tested equivalent was a shell `am start` over the game.
- **`snap()` result.** `snap()` returns `true` once SnapActivity is started. Android gives no public read-back of
  split state.
- **`candidates()`.**
  - Resizable, non-hidden apps, pins first, excluding `main` and Metro.
  - Resizable means `applicationInfo.targetSdkVersion >= 24` and the launcher activity's `ActivityInfo.resizeMode`
    is not `0` (RESIZE_MODE_UNRESIZEABLE).
  - `resizeMode` is a hidden field: read it reflectively inside `runCatching`, and treat a failed read as resizable.
- **Unsnap.** If slice 6 offers one, it is a Home intent (`GLOBAL_ACTION_HOME` from the Guide) followed by a
  SnapActivity-style start of `main` with `0x10200000`.

### Manifest entries

```xml
<!-- Snap trampoline (docs/SNAP.md): own task, translucent, never recreated, not in Recents. -->
<activity
    android:name=".system.snap.SnapActivity"
    android:configChanges="keyboard|keyboardHidden|navigation|orientation|screenSize|screenLayout|smallestScreenSize|density|uiMode"
    android:excludeFromRecents="true"
    android:exported="false"
    android:taskAffinity=""
    android:theme="@android:style/Theme.Translucent.NoTitleBar" />
```

- **Attributes to leave out:**
  - `noHistory`: it would finish the trampoline as soon as the X step covers it;
  - `screenOrientation`: a fixed orientation letterboxes inside a stage;
  - `launchMode`.
- **Resizability.** `resizeableActivity` stays at its default (true for target 37). The trampoline must be resizable
  to join the main stage.
- **Permissions.** Snap needs none. `<queries>` MAIN/LAUNCHER, already in the manifest, covers resolving the side and
  main apps.
- **Link-handler `<queries>` from the plan, confirmed above:**

```xml
<package android:name="org.fdroid.fdroid" />
<package android:name="com.google.android.youtube" />
<intent>
    <action android:name="android.intent.action.VIEW" />
    <data android:scheme="obtainium" />
</intent>
<intent>
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="https" />
</intent>
<intent>
    <action android:name="android.support.customtabs.action.CustomTabsService" />
</intent>
```

## Restore

The probe's trap ran and every saved key compared equal as a string afterwards:

| Key | Saved and restored value |
|---|---|
| `secure enabled_accessibility_services` | `com.rp.gameassistant/com.ro.gameassistant.service.ForegroundAppMonitorV4Service` (Game Assistant on; Metro's service off) |
| `secure accessibility_enabled` | `1` |
| `system performance_mode` / `fan_mode` | `1` / `4` |
| `system screen_brightness` / `screen_brightness_mode` / `screen_off_timeout` | `59` / `0` / `60000` (never changed) |
| `system accelerometer_rotation` / `user_rotation` | `1` / `1` |
| `global enable_non_resizable_multi_window` / `force_resizable_activities` | `0` / absent (`null`) |

Other restore checks:
- No split tasks remain.
- `probe.snap` was uninstalled.
- Test apps were force-stopped after the run; Chrome and Settings were left running.
- The default home is still `com.android.launcher3/.uioverrides.QuickstepLauncher`.
- Metro was not touched.
- No screenshots are left on `/sdcard`.
- The last device action was `input keyevent 223`; the display was `Asleep`.
