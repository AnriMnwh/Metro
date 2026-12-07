#!/usr/bin/env bash
# Snap probe (docs/SNAP.md, phase 2c slice 1). Finds how far a normal app can split the RP6 screen and records the
# link handlers phase 2c relies on. Read-only probes run with the screen off; each device step runs in a subshell
# that wakes the screen and puts it back to sleep on exit (no keep-awake loop).
#   1. Static: wm size/density, split config (framework-res, settings, overlays), Recents owner, resize modes of
#      Dolphin, Eden, Chrome, YouTube and the test game, installed link handlers and obtainium:// resolution.
#   2. (A) LAUNCH_ADJACENT|NEW_TASK from a standard, translucent trampoline in its own task, over a running game.
#      Also: a hidden pair left by Home, exit by Home + relaunch, exit by Back.
#   3. (B) AccessibilityService.GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN, then a normal start.
#   4. (C) Moving the divider to 2/3 with input events from adb, then the same swipe as root through PServer.
# (A)-(C) need the throwaway SnapProbe APK (never committed), passed with --apk.
# It is installed for the run and uninstalled by the restore. Without it only step 1 runs.
#
# Usage: scripts/probe/snap-probe.sh [--apk <snapprobe.apk>] [--game <pkg>] [--side <pkg>]
# Output: $METRO_OUT/snap-probe-<stamp>/ (report.txt, raw dumps, screenshots).
# Restore (trap): leave split, restore every saved setting and verify it by string compare, uninstall the probe
# APK, force-stop only the apps this run started, and end with `input keyevent 223`.
METRO_OUT="${METRO_OUT:-${TMPDIR:-/tmp}/metro-bench}"
source "$(dirname "$0")/../perf/common.sh"

APK=""; GAME="org.dolphinemu.dolphinemu"; SIDE="com.android.chrome"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --apk) APK="$2"; shift 2 ;;
        --game) GAME="$2"; shift 2 ;;
        --side) SIDE="$2"; shift 2 ;;
        -h|--help) sed -n '2,19p' "$0"; exit 0 ;;
        *) die "unknown argument $1" ;;
    esac
done

OUT="$METRO_OUT/snap-probe-$STAMP"; mkdir -p "$OUT"
SAVE_DIR="$OUT/save"
REPORT="$OUT/report.txt"
PROBE_PKG="probe.snap"
PROBE_A11Y="$PROBE_PKG/$PROBE_PKG.SplitService"
EDEN_PKG=""
# The trampoline plan proven by this probe: side plain, main, side adjacent, main, finish, main (ms between steps).
SNAP_PLAN="0:X;500:M;700:S;800:M;0:F;700:M"
RESET_NEW_TASK=270532608   # FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
SAVED_KEYS="secure.enabled_accessibility_services secure.accessibility_enabled system.performance_mode system.fan_mode
system.screen_brightness system.screen_brightness_mode system.screen_off_timeout system.accelerometer_rotation
system.user_rotation global.enable_non_resizable_multi_window global.force_resizable_activities"

rep() { printf '%s\n' "$*" | tee -a "$REPORT" >&2; }
# Read into a variable first: `grep -q` closing the pipe early fails the adb side under pipefail.
installed() { local l; l="$(ash pm list packages)"; grep -qx "package:$1" <<<"$l"; }
wmshell() { ash dumpsys activity service SystemUIService WMShell "$@"; }

# Screen helpers: wake + dismiss the swipe lock (A), and sleep. No keep-awake loop; every step is well under the
# 60 s screen timeout.
probe_wake() {
    adbs shell input keyevent KEYCODE_WAKEUP; sleep 0.8
    local i
    for ((i = 0; i < 4; i++)); do keyguard_showing || break; adbs shell input keyevent KEYCODE_BUTTON_A; sleep 1; done
    ! keyguard_showing || die "the lock screen did not dismiss"
}
probe_sleep() { adbs shell input keyevent 223 >/dev/null 2>&1 || true; }
# step <title> <function>: one screen-on window per step.
step() { local t="$1"; shift; log "step: $t"; ( trap probe_sleep EXIT; probe_wake; "$@" ); }

# Split state: "split=<0|1> main=<pkg> [l,t][r,b] side=<pkg> [l,t][r,b] focus=<pkg/cls>".
split_state() {
    local d main side vis focus
    d="$(wmshell)"
    vis="$(grep -m1 -oE 'mDividerVisible=(true|false)' <<<"$d" | cut -d= -f2 || true)"
    main="$(grep -E '^ *#[0-9]+ task=.*MainStage@.*running=true visible=true' <<<"$d" | grep -vE 'task=[0-9] ' | head -n 1 \
        | sed -E 's/.*pkg=([^ ]*) bounds=Rect\(([0-9]+), ([0-9]+) - ([0-9]+), ([0-9]+)\).*/\1 [\2,\3][\4,\5]/' || true)"
    side="$(grep -E '^ *#[0-9]+ task=.*SideStage@.*running=true visible=true' <<<"$d" | grep -vE 'task=[0-9] ' | head -n 1 \
        | sed -E 's/.*pkg=([^ ]*) bounds=Rect\(([0-9]+), ([0-9]+) - ([0-9]+), ([0-9]+)\).*/\1 [\2,\3][\4,\5]/' || true)"
    focus="$(ash dumpsys window | grep -m1 -oE 'mCurrentFocus=Window\{[^}]*\}' | awk '{print $3}' | tr -d '}' || true)"
    if [[ "$vis" == true && -n "$main" && -n "$side" ]]; then
        echo "split=1 main=$main side=$side focus=$focus"
    else
        echo "split=0 focus=$focus"
    fi
}
# Ratio of the screen width a "[l,t][r,b]" rect covers.
ratio() { sed -E 's/\[([0-9]+),[0-9]+\]\[([0-9]+),[0-9]+\]/\1 \2/' <<<"$1" | awk -v w="$2" '{printf "%.3f", ($2 - $1) / w}'; }

# Leaves split if it is visible or hidden: removes every running side-stage task (WMShell shell command).
leave_split() {
    local t
    for t in $(wmshell | grep -E '^ *#[0-9]+ task=[0-9]+ .*SideStage@.*running=true' | grep -oE 'task=[0-9]+' \
            | cut -d= -f2 | sort -u); do
        ((t > 9)) || continue   # the stage roots themselves
        wmshell splitscreen removeFromSideStage "$t" >/dev/null || true
    done
    sleep 1.5
}

start_plain() { ash monkey -p "$1" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || die "cannot launch $1"; }
go_home() { ash am start -W -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null; sleep 1.5; }
trampoline() { # trampoline <side> <main> <plan>
    ash am start -n "$PROBE_PKG/.Trampoline" --es side "$1" --es main "$2" --ei mainFlags "$RESET_NEW_TASK" \
        --es plan "'$3'" >/dev/null
    sleep 4.5
}
shot() { ash screencap -p "/sdcard/$1.png"; adbs pull "/sdcard/$1.png" "$OUT/$1.png" >/dev/null; ash rm "/sdcard/$1.png"; }

# ---- save, restore ----
WAS_RUNNING=""
STARTED_APPS=""
save_all() {
    local k p
    for k in $SAVED_KEYS; do setting_save "${k%%.*}" "${k#*.}"; done
    for p in $GAME $SIDE org.dolphinemu.dolphinemu $EDEN_PKG com.android.settings; do
        [[ -n "$(pid_of "$p")" ]] && WAS_RUNNING="$WAS_RUNNING $p"
    done
    return 0
}
restore_all() {
    local rc=$? k bad="" now want p
    trap - EXIT
    set +e
    leave_split
    ( a11y_restore ) || { bad="$bad a11y"; rep "RESTORE MISMATCH: accessibility services (see above)"; }
    for k in $SAVED_KEYS; do setting_restore "${k%%.*}" "${k#*.}"; done
    for k in $SAVED_KEYS; do
        want="$(cat "$SAVE_DIR/$k")"; now="$(ash settings get "${k%%.*}" "${k#*.}")"
        if [[ "$now" == "$want" ]]; then rep "restore ok: $k=$now"; else bad="$bad $k"; rep "RESTORE MISMATCH: $k saved=$want now=$now"; fi
    done
    if installed "$PROBE_PKG"; then adbs uninstall "$PROBE_PKG" >/dev/null && rep "restore ok: $PROBE_PKG uninstalled"; fi
    for p in $STARTED_APPS; do
        case " $WAS_RUNNING " in *" $p "*) ;; *) ash am force-stop "$p"; rep "restore ok: force-stopped $p (not running before)" ;; esac
    done
    rep "default home: $(current_home)"
    [[ -z "$bad" ]] || rc=1
    probe_sleep   # last device action: input keyevent 223
    exit "$rc"
}

# ---- 1. static ----
static_probe() {
    local p f res aapt
    rep "== snap-probe $STAMP device=$ANDROID_SERIAL"
    rep "sdk=$(ash getprop ro.build.version.sdk) build=$(ash getprop ro.build.display.id)"
    rep "$(ash wm size | tr '\n' ' ') $(ash wm density | tr '\n' ' ')"
    ash dumpsys window >"$OUT/dumpsys-window.txt"
    rep "display: $(grep -m1 -oE 'init=.*rng=[^ ]*' "$OUT/dumpsys-window.txt" || true)"
    rep "split lines (dumpsys window | grep -i split, deduplicated):"
    { grep -iE 'split|multi-window' "$OUT/dumpsys-window.txt" | sed -E 's/^ +//' | sort | uniq -c | sort -rn | head -n 8 \
        | while read -r line; do rep "  $line"; done; } || true
    rep "am supports-multiwindow=$(ash am supports-multiwindow) supports-split-screen-multi-window=$(ash am supports-split-screen-multi-window)"
    rep "recents owner: $(ash dumpsys activity recents | grep -m1 -oE 'mRecentsComponent=.*' || true)"
    rep "settings: enable_non_resizable_multi_window=$(ash settings get global enable_non_resizable_multi_window)" \
        "force_resizable_activities=$(ash settings get global force_resizable_activities)" \
        "enable_freeform_support=$(ash settings get global enable_freeform_support)" \
        "development_settings_enabled=$(ash settings get global development_settings_enabled)"
    rep "enabled overlays: $(ash cmd overlay list | grep -E '^\[x\]' | awk '{print $2}' | paste -sd' ' -)"
    aapt="${ANDROID_HOME:-}/build-tools/37.0.0/aapt2"
    if [[ -x "$aapt" ]]; then
        adbs pull /system/framework/framework-res.apk "$OUT/framework-res.apk" >/dev/null
        "$aapt" dump resources "$OUT/framework-res.apk" >"$OUT/framework-res.txt" 2>/dev/null || true
        for res in config_supportsMultiWindow config_supportsSplitScreenMultiWindow config_supportsNonResizableMultiWindow \
                config_dockedStackDividerSnapMode config_dockedStackDividerFreeSnapMode config_freeformWindowManagement \
                default_minimal_size_resizable_task docked_stack_divider_thickness docked_stack_divider_insets; do
            rep "framework-res $res=$(grep -A1 -E "/$res\$" "$OUT/framework-res.txt" | tail -n 1 | sed -E 's/^ *\(\) *//')"
        done
    fi
    rep "eden package: ${EDEN_PKG:-none}"
    rep "resize modes (app privateFlags; activity resizeableActivity/screenOrientation from the base APK manifest):"
    for p in org.dolphinemu.dolphinemu $EDEN_PKG com.android.chrome com.google.android.youtube $GAME; do
        if ! installed "$p"; then rep "  $p: not installed"; continue; fi
        f="$(ash dumpsys package "$p" | grep -m1 -oE 'RESIZE_MODE_[A-Z_]+|RESIZEABLE_ACTIVITY_[A-Z_]+' || true)"
        local manifest="" attrs=""
        if [[ -x "$aapt" ]]; then
            adbs pull "$(ash pm path "$p" | grep -m1 base.apk | sed 's/^package://')" "$OUT/$p.apk" >/dev/null
            manifest="$("$aapt" dump xmltree --file AndroidManifest.xml "$OUT/$p.apk" 2>/dev/null || true)"
            rm -f "$OUT/$p.apk"
            attrs="$(grep -oE '(resizeableActivity|screenOrientation)\(0x[0-9a-f]+\)=[^ ]+' <<<"$manifest" | sort | uniq -c \
                | awk '{printf "%s x%s; ", $2, $1}' || true)"
        fi
        rep "  $p: ${f:-no flag} ${attrs:-(no resizeableActivity/screenOrientation attributes)}"
    done
    rep "packages: $(ash pm list packages | grep -iE 'obtainium|fdroid|droidify|neostore|youtube|newpipe|aurora' | sed 's/^package://' | paste -sd' ' -)"
    rep "VIEW obtainium://add/…: $(ash cmd package query-activities --brief -a android.intent.action.VIEW \
        -c android.intent.category.BROWSABLE -d 'obtainium://add/https://github.com/dolphin-emu/dolphin' | grep -E '/' | paste -sd' ' -)"
    rep "VIEW market://details: $(ash cmd package query-activities --brief -a android.intent.action.VIEW \
        -d 'market://details?id=org.fdroid.fdroid' | grep -E '/' | paste -sd' ' -)"
    rep "VIEW https youtube: $(ash cmd package query-activities --brief -a android.intent.action.VIEW \
        -c android.intent.category.BROWSABLE -d 'https://www.youtube.com/watch?v=x' | grep -E '/' | paste -sd' ' -)"
    rep "CustomTabsService: $(ash cmd package query-services --brief -a android.support.customtabs.action.CustomTabsService \
        | grep -E '/' | paste -sd' ' -)"
}

# ---- 2. mechanism A ----
mech_a() {
    local s w=1920 main side
    leave_split
    start_plain "$GAME"; sleep 3
    trampoline "$SIDE" "$GAME" "$SNAP_PLAN"
    s="$(split_state)"; rep "A over running $GAME: $s"
    ash dumpsys activity activities | grep -iE 'bounds' >"$OUT/A-activity-bounds.txt" || true
    wmshell | grep -E 'bounds1=|bounds2=|dividerBounds=' | sed -E 's/^ +//' | sort -u | while read -r l; do rep "  $l"; done
    shot A-split
    if [[ "$s" == split=1* ]]; then
        main="$(sed -E 's/.*main=[^ ]+ (\[[^ ]+\]).*/\1/' <<<"$s")"; side="$(sed -E 's/.*side=[^ ]+ (\[[^ ]+\]).*/\1/' <<<"$s")"
        rep "A ratios: main $(ratio "$main" $w), side $(ratio "$side" $w), divider $(awk -v a="$(ratio "$main" $w)" -v b="$(ratio "$side" $w)" 'BEGIN {printf "%.3f", 1 - a - b}')"
    fi
    rep "A game window: $(ash dumpsys activity activities | grep -A60 "ActivityRecord{.*$GAME" | grep -m1 -oE 'mBounds=Rect\([^)]*\)' || true)"
}
mech_a_exits() {
    local s
    go_home; rep "exit: Home -> $(split_state) (pair kept hidden: $(wmshell | grep -cE 'Stage@.*running=true' || true) stage tasks)"
    start_plain org.dolphinemu.dolphinemu; sleep 2.5
    rep "hidden pair + third app (Dolphin) launched: $(split_state) stage tasks=$(wmshell | grep -E 'Stage@.*running=true' | grep -cvE 'task=[0-9] ' || true)"
    trampoline "$SIDE" org.dolphinemu.dolphinemu "0:S;800:M;0:F;800:M"
    rep "A without the leading X/M while the side app is in a hidden pair: $(split_state)"
    trampoline "$SIDE" org.dolphinemu.dolphinemu "$SNAP_PLAN"
    rep "A (full plan) same case: $(split_state)"
    go_home; start_plain org.dolphinemu.dolphinemu; sleep 2.5
    rep "exit: Home, then launch the main app from home -> $(split_state)"
    trampoline "$SIDE" com.android.settings "$SNAP_PLAN"
    s="$(split_state)"; rep "A with Settings as main: $s"
    ash input keyevent KEYCODE_BACK; sleep 2
    rep "exit: Back on the focused main app's root activity -> $(split_state)"
}

# ---- 3. mechanism B ----
mech_b() {
    local cur
    leave_split
    start_plain "$GAME"; sleep 2
    a11y_save
    cur="$(ash settings get secure enabled_accessibility_services)"
    # An unset list reads back as "null": never append to it (that would enable a service named "null").
    [[ "$cur" == null || -z "$cur" ]] && cur=""
    case ":$cur:" in *":$PROBE_A11Y:"*) ;; *) cur="${cur:+$cur:}$PROBE_A11Y" ;; esac
    ash settings put secure enabled_accessibility_services "$cur"
    ash settings put secure accessibility_enabled 1
    sleep 3
    adbs logcat -c
    ash am broadcast -a probe.snap.GLOBAL --ei a 7 >/dev/null; sleep 3
    rep "B GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN: $(adbs logcat -d -s SnapProbe:I | grep -oE 'globalAction 7 -> [a-z]+' | tail -n 1) -> $(split_state)"
    start_plain "$SIDE"; sleep 2.5
    rep "B then a normal start of $SIDE: $(split_state)"
    a11y_restore
    rep "B a11y restored: $(ash settings get secure enabled_accessibility_services)"
}

# ---- 4. mechanism C ----
mech_c() {
    local x=960
    leave_split; start_plain "$GAME"; sleep 2
    trampoline "$SIDE" "$GAME" "$SNAP_PLAN"
    rep "C start: $(split_state)"
    ash input motionevent DOWN 960 540; sleep 0.3
    while ((x < 1290)); do x=$((x + 40)); ash input motionevent MOVE "$x" 540; sleep 0.05; done
    sleep 0.5
    rep "C adb drag held at x=1290 (2/3): $(wmshell | grep -m2 -E 'bounds1=|bounds2=' | tr -s ' ' | paste -sd' ' -)"
    ash input motionevent UP "$x" 540; sleep 1.5
    rep "C adb drag released: $(split_state)"
    x=960; ash input motionevent DOWN 960 540; sleep 0.3
    while ((x > 520)); do x=$((x - 40)); ash input motionevent MOVE "$x" 540; sleep 0.05; done
    sleep 0.5; ash input motionevent UP "$x" 540; sleep 1.5
    rep "C adb drag released at x=520 (0.27): $(split_state)"
    adbs logcat -c
    # Root through PServer: one constant command, under 256 bytes.
    ash am start -n "$PROBE_PKG/.Launch" --es pserver "'input swipe 960 540 1290 540 1500'" --ez finish true >/dev/null
    sleep 5
    rep "C PServer 'input swipe 960 540 1290 540 1500': $(adbs logcat -d -s SnapProbe:I | grep -c 'pserver \[' || true) call(s) -> $(split_state)"
    # The divider dismisses the split when released past its dismiss threshold (seen once by hand with this swipe).
    ash input swipe 960 540 1500 540 800; sleep 2
    rep "C swipe 960->1500 in 800 ms (dismiss threshold): $(split_state)"
}

require_device
EDEN_PKG="$(ash pm list packages | grep -i eden | head -n 1 | sed 's/^package://' || true)"
save_all
trap restore_all EXIT
trap 'exit 130' INT TERM
static_probe
if [[ -n "$APK" ]]; then
    [[ -f "$APK" ]] || die "no APK at $APK"
    adbs install -r "$APK" >/dev/null
    installed "$GAME" || GAME="$DEFAULT_GAME"
    STARTED_APPS="$GAME $SIDE org.dolphinemu.dolphinemu $EDEN_PKG com.android.settings"
    step "A: LAUNCH_ADJACENT trampoline" mech_a
    step "A: exit paths and hidden pairs" mech_a_exits
    step "B: accessibility global action" mech_b
    step "C: divider drag" mech_c
else
    rep "no --apk: mechanisms A-C skipped"
fi
rep "output: $OUT"
