# Shared helpers for scripts/perf/*.sh and scripts/shots/*.sh. Source it; do not run it.
#
# Environment:
#   ANDROID_SERIAL  adb device serial (optional if only one device is connected)
#   METRO_OUT       output folder (default: ${TMPDIR:-/tmp}/metro-bench)
#   METRO_ENV       optional env script sourced first

set -euo pipefail

METRO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
METRO_ENV="${METRO_ENV:-}"
# shellcheck disable=SC1090
[[ -n "$METRO_ENV" && -f "$METRO_ENV" ]] && source "$METRO_ENV"
set -euo pipefail   # the env script may reset shell options

export ANDROID_SERIAL="${ANDROID_SERIAL:-}"
METRO_OUT="${METRO_OUT:-${TMPDIR:-/tmp}/metro-bench}"
METRO_PKG="app.metro.launcher"
METRO_HOME="$METRO_PKG/.MainActivity"
DEFAULT_GAME="org.dolphinemu.dolphinemu"
STAMP="$(date +%Y%m%d-%H%M%S)"
mkdir -p "$METRO_OUT"

log() { printf '[%s] %s\n' "$(date +%H:%M:%S)" "$*" >&2; }
die() { log "error: $*"; exit 1; }

adbs() {
    if [[ -n "${ANDROID_SERIAL:-}" ]]; then adb -s "$ANDROID_SERIAL" "$@"; else adb "$@"; fi
}
# adb shell output without the trailing CR some firmwares add.
ash() { adbs shell "$@" | tr -d '\r'; }

require_device() {
    adbs get-state >/dev/null 2>&1 || die "device $ANDROID_SERIAL is not on adb (set ANDROID_SERIAL)"
}

# The RP6 has an OLED panel: the screen is on only while a measurement or screenshot runs. screen_on wakes and
# unlocks it (A on the swipe lock screen; there is no PIN) and, as the runs outlast the 60 s screen timeout, sends a
# key no app handles (F12) every 20 s instead of changing the timeout setting. screen_off stops that loop and puts
# the device to sleep; a trap runs it on every exit (normal, error, Ctrl-C), so the screen is never left on.
# Call screen_on after any build or install, right before the step that needs the display.
screen_on() {
    if [[ -z "${SCREEN_GUARD:-}" ]]; then
        SCREEN_GUARD=1
        trap 'screen_off' EXIT
        trap 'exit 130' INT TERM
    fi
    adbs shell input keyevent KEYCODE_WAKEUP
    sleep 0.8
    local i
    for ((i = 0; i < 4; i++)); do
        keyguard_showing || break
        # The first key after a wake can be swallowed: retry.
        adbs shell input keyevent KEYCODE_BUTTON_A
        sleep 1
    done
    ! keyguard_showing || die "the lock screen did not dismiss (a PIN? stop and check)"
    if [[ -z "${KEEP_AWAKE_PID:-}" ]]; then
        ( while sleep 20; do adbs shell input keyevent KEYCODE_F12 >/dev/null 2>&1 || true; done ) &
        KEEP_AWAKE_PID=$!
    fi
}
screen_off() {
    if [[ -n "${KEEP_AWAKE_PID:-}" ]]; then
        kill "$KEEP_AWAKE_PID" 2>/dev/null || true
        KEEP_AWAKE_PID=
    fi
    adbs shell input keyevent KEYCODE_SLEEP >/dev/null 2>&1 || true
}
# Read into a variable first: `ash … | grep -q` fails under pipefail when grep stops reading early.
keyguard_showing() { local w; w="$(ash dumpsys window)"; [[ "$w" == *isKeyguardShowing=true* ]]; }

pid_of() { { ash pidof "$1" || true; } | awk '{print $1}'; }

# The current default home component, e.g. app.metro.launcher/.MainActivity.
current_home() {
    ash cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME \
        | tail -n 1
}

# The scripts never change the default home. Metro is brought to the front with the same intent the Home button
# sends (MAIN + HOME, to Metro's component), so it behaves as a Home press whether or not Metro is the default home.
show_metro() {
    ash am start -W -n "$METRO_HOME" -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null
}

# Dies unless the default home is a stock launcher (needed where Home must leave Metro, e.g. cold starts and the
# baseline); prints its component.
require_stock_home() {
    local home
    home="$(current_home)"
    [[ -n "$home" && "$home" != "$METRO_PKG/"* ]] \
        || die "the default home is $home; this measurement needs the stock launcher as the default home"
    echo "$home"
}

press_home() { adbs shell input keyevent KEYCODE_HOME; }

# Puts the game in front. Accepts a package (launched through its LAUNCHER entry) or a pkg/.Activity component.
launch_game() {
    local game="$1"
    if [[ "$game" == */* ]]; then
        ash am start -W -n "$game" >/dev/null
    else
        ash monkey -p "$game" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 \
            || die "cannot launch $game (is it installed?)"
    fi
}

game_package() { echo "${1%%/*}"; }

# Sets Metro's in-game mode through the launch extra (needs Launcher settings > Internal unlocked once).
set_ingame_mode() {
    local mode="$1"
    ash am start -W -n "$METRO_HOME" --es metro.inGameMode "$mode" >/dev/null
    sleep 1
}

# Median of numbers on stdin (one per line).
median() { sort -n | awk '{a[NR]=$1} END {if (NR==0) {print "NA"; exit} if (NR%2) print a[(NR+1)/2]; else print (a[NR/2]+a[NR/2+1])/2}'; }

# Percentile (nearest rank) of numbers on stdin: percentile 90.
percentile() {
    sort -n | awk -v p="$1" '{a[NR]=$1} END {if (NR==0) {print "NA"; exit} r=int((p/100)*NR+0.999999); if (r<1) r=1; print a[r]}'
}

# Installs the benchmarkRelease build of Metro and compiles it the way an install from Play would: the bundled
# baseline profile is applied, then the app is compiled speed-profile. `install -r` keeps Metro's data.
# Measurements are taken from the shell (ActivityTaskManager startup lines, gfxinfo framestats) rather than through
# macrobenchmark: on the RP6 firmware perfetto records no ftrace/atrace data (traces of ~20 KB), so macrobenchmark
# metrics cannot be computed, and below API 34 its compilation reset uninstalls the app, wiping Metro's data.
install_benchmark_build() {
    (cd "$METRO_ROOT" && ./gradlew :app:assembleBenchmarkRelease >&2)
    adbs install -r "$METRO_ROOT/app/build/outputs/apk/benchmarkRelease/app-benchmarkRelease.apk" >&2
    ash am broadcast -a androidx.profileinstaller.action.INSTALL_BASELINE_PROFILE \
        -n "$METRO_PKG/androidx.profileinstaller.ProfileInstallReceiver" >/dev/null
    sleep 2
    ash cmd package compile -f -m speed-profile "$METRO_PKG" >/dev/null
}

game_arg() { echo "${1:-$DEFAULT_GAME}"; }

key() { local k; for k in "$@"; do adbs shell input keyevent "$k"; sleep 0.4; done; }

# Active display refresh rate in Hz (integer), empty when the firmware prints neither known form.
refresh_rate() {
    local r
    r="$(ash dumpsys display | grep -m1 -oE 'mActiveSfDisplayMode=.*' | grep -oE 'refreshRate=[0-9.]+' | head -n 1 \
        | cut -d= -f2 || true)"
    [[ -n "$r" ]] || r="$(ash dumpsys SurfaceFlinger | grep -m1 -oE 'refresh-rate *: *[0-9.]+' | grep -oE '[0-9.]+$' || true)"
    if [[ -n "$r" ]]; then printf '%.0f\n' "$r"; fi
}

# ---- Phase 2b: Guide over games, Retroid controls (docs/RETROID-CONTROLS.md) ----
# Saved values go one file per key under $SAVE_DIR (macOS /bin/bash 3.2 has no associative arrays). A saved "null"
# means the key was absent: it is restored with `settings delete`, never with a put of the default.
SAVE_DIR="${SAVE_DIR:-$METRO_OUT/save}"
METRO_A11Y="$METRO_PKG/$METRO_PKG.guide.MetroGuideService"
GAME_ASSISTANT_A11Y="com.rp.gameassistant/com.ro.gameassistant.service.ForegroundAppMonitorV4Service"
# Restore order matters: min_refresh_rate before peak_refresh_rate; the controller style triple together.
RETROID_KEYS="min_refresh_rate peak_refresh_rate temp_abxy_layout_mode flip_button_layout no_create_gamepad_button_layout
trigger_input_mode percent_80_charge_limit is_charging_separation joystick_light_enabled"

# setting_save <table> <key>: writes $SAVE_DIR/<table>.<key> once (a second save never overwrites the first).
setting_save() {
    mkdir -p "$SAVE_DIR"
    local f="$SAVE_DIR/$1.$2"
    [[ -f "$f" ]] || ash settings get "$1" "$2" >"$f"
}
# setting_restore <table> <key>: puts the saved value back (delete when it was absent); skips an unchanged value.
setting_restore() {
    local f="$SAVE_DIR/$1.$2" want now
    [[ -f "$f" ]] || return 0
    want="$(cat "$f")"; now="$(ash settings get "$1" "$2")"
    [[ "$now" == "$want" ]] && return 0
    if [[ "$want" == null ]]; then ash settings delete "$1" "$2" >/dev/null; else ash settings put "$1" "$2" "$want"; fi
}
# setting_diff <table> <key>...: prints "<key> saved=<v> now=<v>" for every key that differs from its save.
setting_diff() {
    local table="$1" k want now; shift
    for k in "$@"; do
        [[ -f "$SAVE_DIR/$table.$k" ]] || continue
        want="$(cat "$SAVE_DIR/$table.$k")"; now="$(ash settings get "$table" "$k")"
        [[ "$now" == "$want" ]] || echo "$k saved=$want now=$now"
    done
}

a11y_save() { setting_save secure enabled_accessibility_services; setting_save secure accessibility_enabled; }
# Appends Metro's service to the enabled list, keeping every service already there (Game Assistant's included).
a11y_enable_metro() {
    local cur
    cur="$(ash settings get secure enabled_accessibility_services)"
    [[ "$cur" == null || -z "$cur" ]] && cur=""
    case ":$cur:" in *":$METRO_A11Y:"*) ;; *) cur="${cur:+$cur:}$METRO_A11Y" ;; esac
    ash settings put secure enabled_accessibility_services "$cur"
    ash settings put secure accessibility_enabled 1
}
# Restores both keys exactly, then dies unless they string-compare equal to the save and Game Assistant is listed.
a11y_restore() {
    setting_restore secure enabled_accessibility_services
    setting_restore secure accessibility_enabled
    local d
    d="$(setting_diff secure enabled_accessibility_services accessibility_enabled)"
    [[ -z "$d" ]] || die "a11y restore mismatch: $d"
    [[ "$(ash settings get secure enabled_accessibility_services)" == *"$GAME_ASSISTANT_A11Y"* ]] \
        || die "Game Assistant's accessibility service is not enabled"
}

retroid_save() { local k; for k in $RETROID_KEYS; do setting_save system "$k"; done; }
retroid_restore() { local k; for k in $RETROID_KEYS; do setting_restore system "$k"; done; }
# Prints nothing when every Retroid key equals its save.
retroid_diff() { setting_diff system $RETROID_KEYS; }

# The built-in pad's event node. Its name is "Xbox Wireless Controller", or "Retroid Pocket Controller" in Retro
# style (the pad is recreated on a style change); otherwise matched by vendor 0x2022 / product 0x3002.
pad_node() {
    local info node
    info="$(ash getevent -il 2>/dev/null)"
    node="$(awk '/^add device/ {dev = $NF}
        /name:/ && /"(Xbox Wireless Controller|Retroid Pocket Controller)"/ {print dev; exit}' <<<"$info")"
    [[ -n "$node" ]] || node="$(awk '/^add device/ {dev = $NF}
        /vendor 2022/ && /product 3002/ {print dev; exit}' <<<"$info")"
    [[ -n "$node" ]] || die "built-in pad not found in getevent -il"
    echo "$node"
}
# pad_key <code> <hold_ms>: presses a key on the real pad node with sendevent (EV_KEY + SYN_REPORT, down, hold, up),
# so the event carries the pad's real device id. <code> is a Linux name (HOME, BTN_A, BTN_Z, BTN_C, …) or a number.
pad_key() {
    local code="$1" hold="${2:-100}" node
    case "$code" in
        HOME) code=102 ;; BACK) code=158 ;; BTN_A|BTN_SOUTH) code=304 ;; BTN_B|BTN_EAST) code=305 ;;
        BTN_C) code=306 ;; BTN_X|BTN_NORTH) code=307 ;; BTN_Y|BTN_WEST) code=308 ;; BTN_Z) code=309 ;;
        BTN_START) code=315 ;; BTN_SELECT) code=314 ;;
        BTN_DPAD_UP) code=544 ;; BTN_DPAD_DOWN) code=545 ;; BTN_DPAD_LEFT) code=546 ;; BTN_DPAD_RIGHT) code=547 ;;
    esac
    node="${PAD_NODE:-$(pad_node)}"
    adbs shell "sendevent $node 1 $code 1; sendevent $node 0 0 0; sleep $(awk -v h="$hold" 'BEGIN {printf "%.3f", h / 1000}'); sendevent $node 1 $code 0; sendevent $node 0 0 0"
}

# Metro's accessibility service dump: keys_seen, guide_holds, filter_delay_ms p50/p99, overlay_open.
guide_dump() { ash dumpsys activity service "$METRO_PKG/.guide.MetroGuideService" | grep -E '^ *(keys_seen|guide_holds|filter_delay_ms|overlay_open)' | sed 's/^ *//'; }
