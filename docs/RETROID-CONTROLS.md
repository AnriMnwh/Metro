# Retroid controls on the RP6: keys, values and how they take effect

Notes on `Settings.System` keys used by `PerfCommands` and `RootRetroidControls` on Retroid Pocket 6 (Android 13, SDK 33).

Abbreviations used below:
- `SUI` = `/system_ext/priv-app/SystemUI/SystemUI.apk`
- `RPS` = `/system/app/RPSettings/RPSettings.apk` (`com.rp.settings`)
- `RSM` = `/system/app/RsMapping/RsMapping.apk` (`com.rp.mapping`)

## How the stock tiles work

The QS specs `peak_refresh_rate, controllerStyle, triggerInputMode, ledlights, charging, charge_limit` (plus `performancemode` and `fan`) are built-in SystemUI tiles, not `TileService`s. They are registered in `SUI/com/android/systemui/dagger/DaggerReferenceGlobalRootComponent.java:5952-5960`. `QSFactoryImpl` also drops the vendor `custom(...ControllerStyleTileService)` and `custom(...TriggerInputModeTileService)` tiles (`SUI/.../qs/tileimpl/QSFactoryImpl.java:34`).

Every tile click handler does exactly one thing: it writes `Settings.System` through `MoorechipSettingsBase` (`putInt`/`putString`/`putFloat`; `SUI/com/android/settingslib/MoorechipSettingsBase.java`). The hardware is driven afterwards, either by `system_server` (refresh rate) or by `ContentObserver` triggers that `com.rp.settings` registers for all users (`RPS/D1/a.java:31-44`, `RPS/com/ro/settings/application/SettingsApplication.java:160-195`). On the RP6 (`ro.product.model` = `Retroid Pocket 6`), `W0.f.s()` and `W0.f.u()` are true, so every trigger below is registered.

`dumpsys content` (`S/content.txt:528-618`) shows the live observers for these keys:
- `com.rp.settings`, pid 2610: `trigger_input_mode` (×2), `joystick_light_enabled`, `joystick_led_light_picker_color`, `led_light_brightness_percent`, `percent_80_charge_limit`, `charging_limit_power_limit`, `flip_button_layout`, `no_create_gamepad_button_layout`, `is_charging_separation`.
- `system_server`, pid 2128: `peak_refresh_rate`, `min_refresh_rate`.
- No process observes `temp_abxy_layout_mode`. It is only the tile's label state.

A root `settings put` of the same literal therefore follows the same path as the tile. Writes from the effect checks went through the identical observers: `PServiceBridgeV2` log lines come from pid 2610 (com.rp.settings) and pid 2673 (com.rp.mapping).

**Decision rule result:**
- Every control only needs constant `settings put system …` commands. None needs an extra broadcast, setprop or sysfs write.
- No control depends on a vendor binder that a root shell cannot reach. The binder calls (RsMapping `IServerApi`) are made by `com.rp.settings` in reaction to the setting.

## Controls

Read the "Raw literal" column like this:
- Literals are exact `settings put system <key> <literal>` strings, in the order the stock tile writes them.
- *absent* means the key is not in the table. Read it as the default given in the column, and restore it with `settings delete system <key>`.

| control | table | key(s) | raw literal per RetroidValue | extra apply step | effect check | stock tile class | verdict |
|---|---|---|---|---|---|---|---|
| REFRESH_RATE | system | `min_refresh_rate`, then `peak_refresh_rate` (read: `peak_refresh_rate`) | HZ_60: `60.0`, `60.0`<br>HZ_120: `120.00001`, `120.00001`<br>The tile uses `Settings.System.putFloat`; 120 is the highest supported mode, `fps=120.00001` (`S/display_before.txt:65`). The current value is `120.00001` for both.<br>Parse: float ≥ 90 → HZ_120. | none. `DisplayModeDirector` votes `PRIORITY_USER_SETTING_{MIN,PEAK}_REFRESH_RATE`. | `dumpsys display \| grep -E "mActiveSfDisplayMode\|mDesiredDisplayModeSpecs"`: `refreshRate=120.00001` → `60.000004`, `primaryRefreshRateRange=[60 60]`, and back after the restore. This works with the screen off (`S/effects/refresh.{before,during,after}.display.txt`). | `com.android.systemui.qs.tiles.PeakRefreshRateTile`, `handleClick` (`SUI/.../qs/tiles/PeakRefreshRateTile.java`). Available because `ro.software.has.120fps=true`. | **SUPPORTED** |
| CONTROLLER_STYLE | system | `temp_abxy_layout_mode`, `flip_button_layout`, `no_create_gamepad_button_layout` (read: `temp_abxy_layout_mode`; absent default = `1`) | STYLE_XBOX: `0`, `1`, `0`<br>STYLE_RETRO: `1`, `0`, `0`<br>Mode `2` ("Disconnect") writes `2`, `0`, `1`. Never write it.<br>Current values: `0`, `1`, `0` (Xbox). | none. `com.rp.settings` triggers `m` (`flip_button_layout`) and `C0188d` (`no_create_…`) call `L1.b.c()` (`RPS/L1/b.java`). That calls RsMapping `IServerApi.setGamepadConfig` (`Flipped`/`StandardGamepadConfig`) and renames the pad. RsMapping then recreates its uinput pad and runs `setprop persist.sys.gamepad.type 0\|1` through PServer itself (logcat 00:56:28 and 00:56:32). | `getevent -pl /dev/input/event7` changes `name: "Xbox Wireless Controller"` → `"Retroid Pocket Controller"` and back (`S/effects/style.{before,during,after}.getevent.txt`). EventHub/InputReader log "Device removed / Device added" with a new device id and descriptor (`c575e892…` Retro, `ee6d26f8…` Xbox). | `com.android.systemui.qs.tiles.ControllerStyleTile`, `handleClick` (`SUI/.../qs/tiles/ControllerStyleTile.java`). Labels from `array_odin_controller_style`: XBox, Retro, Disconnect. | **SUPPORTED** |
| TRIGGER_MODE | system | `trigger_input_mode` (absent default = `2`, Both; it is absent now) | TRIGGER_ANALOG: `0`<br>TRIGGER_DIGITAL: `1`<br>TRIGGER_BOTH: `2` | none. `com.rp.settings` trigger `C` (`RPS/com/ro/settings/trigger/C.java`) calls RsMapping `IServerApi` tx 32 `setTriggerAnalogEnabled(mode==0\|\|mode==2)` and tx 33 `setTriggerDigitalEnabled(mode==1\|\|mode==2)` (`RPS/p018e1/a.java:111-126,351-366`; `RSM/com/ro/mapping/service/ApiService.java:305,397`; both native in `RSM/com/ro/mapping/core/Mapping.java:267-269`). | Nothing a shell can see: `getevent -pl /dev/input/event7` capabilities and `dumpsys input` stay identical, and nothing is logged (`S/effects/trigger*.txt`). The checks that pass are the observer registration (`S/content.txt:582-583`) and the read-back (`0`, `1`). The physical effect needs a press of L2 under `getevent -lt /dev/input/event7`: Analog should give only `ABS_BRAKE` and Digital only `BTN_TL2` [INFERENCE from the method names]. Not done; this needs a person. | `com.android.systemui.qs.tiles.TriggerInputModeTile`, `handleClick` (`SUI/.../qs/tiles/TriggerInputModeTile.java`). Labels from `array_trigger_input_mode`: Analog, Digital, Both. | **SUPPORTED** (the tile only writes this key, so the path is identical; the physical effect is unconfirmed) |
| CHARGE_LIMIT | system | `percent_80_charge_limit` | CHARGE_LIMIT_OFF: `0`<br>CHARGE_LIMIT_ON: `1`<br>Current: `0` | none. `com.rp.settings` trigger `C0186b` runs PServer `echo 1\|0 > /sys/class/qcom-battery/limit_capacity_charge` (`RPS/com/ro/settings/trigger/C0186b.java`). | `cat /sys/class/qcom-battery/limit_capacity_charge` goes `0` → `1` → `0`. Logcat shows `PServiceBridgeV2(2610): … [echo 1 > /sys/class/qcom-battery/limit_capacity_charge, 0]` (`S/effects/limit.*`). | `charge_limit` → `ChargeLimitTile` (`SUI/base/packages/SystemUI/src/com/android/systemui/qs/tiles/ChargeLimitTile.java`) opens `ChargeLimitDataDialog`, whose checkbox toggles `percent_80_charge_limit` (`SUI/.../qs/tiles/dialog/ChargeLimitDataDialog.java:56-69`). | **SUPPORTED** |
| BYPASS_CHARGING | system | `is_charging_separation` | BYPASS_OFF: `0`<br>BYPASS_ON: `1`<br>Current: `0` | none. `com.rp.settings` `ChargeSeparationTrigger` (`RPS/com/ro/settings/trigger/C0187c.java`) runs PServer `echo 0 > /sys/class/qcom-battery/usb_charge_now` for ON and `echo 1` for OFF. | `cat /sys/class/qcom-battery/usb_charge_now` goes `1` → `0` → `1`. Logcat shows `ChargeSeparationTrigger: onChange … is_charging_separation` and then `PServiceBridgeV2: [echo 0 > /sys/class/qcom-battery/usb_charge_now, 0]` (`S/effects/bypass.*`). `dumpsys battery` stayed `status: 5` (Full, level 100, AC powered), so "Not charging" could not show. | `charging` → `com.android.systemui.qs.tiles.ChargingSeparationTile`, `handleClick` (`SUI/.../qs/tiles/ChargingSeparationTile.java`). | **SUPPORTED** (see the caveats below) |
| LED_LIGHTS | system | `joystick_light_enabled` (absent default = `0,0`; it is absent now) | LED_OFF: `0,0`<br>LED_ON: `1,1`<br>The values are left and right sticks. The tile writes both the same. | none. `com.rp.settings` trigger `J1.c` → `o1.c.d()` (`RPS/p057o1/c.java`) writes `/sys/class/sn3112{l,r}/led/enable` and `/brightness` (`1-R:G:B`). Colour comes from `joystick_led_light_picker_color` (default `#2BE0D8,#2BE0D8`), scaled by `led_light_brightness_percent` (default `0.5`). | The nodes are write-only (`cat` → I/O error), so the check uses `stat -c %y /sys/class/sn3112{l,r}/led/{enable,brightness}`. All four mtimes advanced on the write and again on the restore (`S/effects/led.{before,during,after}.sysfs.txt`). | `ledlights` → `com.android.systemui.qs.tiles.LightTile`, `handleClick` (`SUI/.../qs/tiles/LightTile.java`). | **SUPPORTED** |

## Caveats for slices 3 and 7

**Bypass charging is screen-bound.** `ChargeSeparationTrigger` behaves as follows:
- It turns charging back on (`usb_charge_now` = 1) at SCREEN_OFF and at power disconnect.
- It re-applies the setting at SCREEN_ON.
- It writes `is_charging_separation=0` on shutdown and reboot. SystemUI's `ChargingSeparationTile` also sets it to 0 at boot.

So bypass is effectively "while the screen is on". Read-back of the key stays truthful.

**LEDs and screen-off.**
- At SCREEN_OFF the trigger forces the LEDs off using the default, and it re-applies the setting 500 ms after SCREEN_ON (`RPS/J1/b.java`).
- A write while the screen is off lights the LEDs until the next SCREEN_OFF.

**Controller style recreates the pad.** Every change of `flip_button_layout`/`no_create_gamepad_button_layout` destroys and recreates the uinput pad, which gets a new `InputDevice` id and descriptor. The node stayed `/dev/input/event7`. Consequences:
- The pad's name is "Retroid Pocket Controller" in Retro mode, so do not identify it by name.
- The slice 7 `pad_node` helper must accept both names.

**External gamepads.** `ExternalGamepadConnectTrigger` forces mode 2 (Disconnect) when an external pad connects, and restores `temp_abxy_layout_mode` afterwards (`RPS/com/ro/settings/trigger/ExternalGamepadConnectTrigger.java`). That is why Metro never offers Disconnect.

**Restoring absent keys.** `trigger_input_mode` and `joystick_light_enabled` are absent on this unit, so an exact restore is `settings delete system <key>`, not a put of the default.

**`charging_limit_power_limit`** (0 = 5 V/3 A with `soh_protect`, 1 = 9 V/3 A `force_5v`) sits in the same dialog. It is not a Metro control, so leave it alone.

**Performance and fan, for reference:**
- `PerformanceTile` and `FanTile` also write only `performance_mode`/`fan_mode`. SystemUI names the performance values `NORMAL(0) STANDARD(1) HIGH(2)`.
- The RP6 fan default is `1` (QUIET). This unit has `fan_mode=4`.
- Game Assistant keeps a per-package `application_config(performance_mode, fan_mode, …)` table (`S/src/GameAssistant/sources/E0/a.java:44,84,215`). It may re-apply its own values when a game comes to the front [INFERENCE].

## Gamepad and input

**`dumpsys input` block** (`S/input.txt:31-43,170-179`; again after the checks in `S/input_after.txt:57-69,170-179`):

```
Xbox Wireless Controller
  Classes: KEYBOARD | GAMEPAD | JOYSTICK | VIBRATOR | EXTERNAL
  Path: /dev/input/event7
  Descriptor: ee6d26f8ce1cc60310155713f3660225d7d89557
  ControllerNumber: 1
  Identifier: bus=0x0003, vendor=0x2022, product=0x3002, version=0x0000
  KeyLayoutFile: /system/usr/keylayout/Generic.kl   KeyCharacterMapFile: /system/usr/keychars/Generic.kcm
InputReader Device <n>: IsExternal: true, Sources: KEYBOARD | GAMEPAD | JOYSTICK, KeyboardType: 1, ControllerNum: 1
```

What this means:
- **Vendor/product:** `0x2022` / `0x3002`, bus USB (0x0003).
- **Virtual?** No. It has a positive `InputDevice` id (8 at the first probe, 15 after the style checks), so `InputDevice.isVirtual()` (id < 0) is false.
- **What it really is:** a uinput device that `com.rp.mapping`'s native `rsinput` creates (logcat `rsinput: gp_create … local gamepad`). It reports **External: true**, so do not rely on `isExternal`.
- **Sources:** KEYBOARD | GAMEPAD | JOYSTICK.
- **Axes:** X, Y, Z, RZ, GAS, BRAKE, HAT_X, HAT_Y.

**`getevent -pl`** (`S/getevent_pl.txt:9-28`):
- `/dev/input/event7` reports `KEY_HOME KEY_VOLUMEDOWN KEY_VOLUMEUP KEY_BACK KEY_F24 BTN_GAMEPAD BTN_EAST BTN_C BTN_NORTH BTN_WEST BTN_Z BTN_TL BTN_TR BTN_TL2 BTN_TR2 BTN_SELECT BTN_START BTN_MODE BTN_THUMBL BTN_THUMBR BTN_DPAD_* KEY_APPSELECT`.
- It also reports ABS_X/Y/Z/RZ ±32767, ABS_GAS/BRAKE 0..32767, and HAT0X/Y ±1.
- The other nodes are: event8 "Retroid Pocket Virtual Mouse" (MOUSE, also External), event4 `fts_ts`, event6/5 sound-card jacks, event3 `qcom-hv-haptics`, event2 `gpio-keys`, event1 `pmic_resin` and event0 `pmic_pwrkey`.

**`prevent_press_home_accidentally`:**
- `settings get system prevent_press_home_accidentally` → `null`. `com.rp.settings` treats the absent key as **true** (`RPS/Y0/a.java` `f1307k` default `true`).
- Trigger `y` (`RPS/com/ro/settings/trigger/y.java`) registers an RsMapping input hook on `InputId.HOME`. In any foreground app that is not a HOME activity and not in its exclusion list, it **consumes the first Home press**, shows the toast "press Home again", and lets a second press within 2 s through.
- This matters for slice 4 [INFERENCE, not yet observed]: in a game the first gamepad-Home press may never reach Android, so Metro's long-press would only see the second press. Confirm in the slice 7 overlay steps, with `getevent -lt /dev/input/event7` and the service `dump()`.
- Metro itself is a HOME activity, so it is exempt.

## Accessibility (`dumpsys accessibility`, `S/a11y.txt`)

Only one service is enabled and bound: `com.rp.gameassistant/com.ro.gameassistant.service.ForegroundAppMonitorV4Service`, label "Game Assistant". `dumpsys` shows it with:
- `capabilities=0`
- `eventTypes=TYPE_WINDOW_STATE_CHANGED`
- all feedback types
- `notificationTimeout=0`

Its config `res/xml/foreground_accessibility_service_config.xml` contains:
- `accessibilityFlags="flagDefault"`
- `packageNames="com.android.systemui,com.android.launcher3"`
- `feedbackAllMask`
- no `canRequestFilterKeyEvents`

So **Game Assistant does not filter key events**. Metro's service would be the only key filter, and the in-game Home latency is new cost that slice 7 must measure. A second, unused config (`res/xml/accessibility.xml`, `flagRequestFilterKeyEvents`) exists in the APK but is not the one enabled.

`enabled_accessibility_services` = `com.rp.gameassistant/com.ro.gameassistant.service.ForegroundAppMonitorV4Service`, and `accessibility_enabled=1`.

## Mario Odyssey port

The package is `org.nx2a.sampleport`:
- label "SUPER MARIO ODYSSEY", version 1.4.1 (393217);
- launch activity `android.app.NativeActivity`;
- installed 2026-11-28.

The other nx2a port is `org.nx2a.t0100d9f01d474000`, "Rhythm Heaven Groove". Source: `aapt2 dump badging` on the pulled base APKs in `S/apk/`.
