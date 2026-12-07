#!/usr/bin/env bash
# Visual sign-off screenshots (docs/PERF.md, "Visual sign-off"). Drives Metro with key events only (no uiautomator,
# which cannot dump Metro's window while it animates) and writes one PNG per state to
# $METRO_OUT/shots/<prefix>-<state>.png; scripts/shots/compare.sh pairs them with the reference frames.
#
# Usage: scripts/shots/capture.sh [--prefix NAME] [state ...]
#   states: home pins activity whats-on store menu notifications collection (default: all)
#   --prefix  file prefix (default "rp6"); e.g. --prefix backdrop after switching OLED black off, then `capture.sh home`.
# Expects every feature on, at least one pin, a recent app and media playing, so that the panes are, left to right:
# Pins, Home, Activity, What's on, Store. Metro need not be the default home: it is shown with a Home intent.
source "$(dirname "$0")/../perf/common.sh"

PREFIX=rp6; STATES=()
while [[ $# -gt 0 ]]; do
    case "$1" in
        --prefix) PREFIX="$2"; shift 2 ;;
        -h|--help) sed -n '2,11p' "$0"; exit 0 ;;
        *) STATES+=("$1"); shift ;;
    esac
done
((${#STATES[@]})) || STATES=(home pins activity whats-on store menu notifications collection)

SHOTS="$METRO_OUT/shots"
mkdir -p "$SHOTS"
require_device
screen_on

# Home pressed from another app resets Metro to a clean Home pane with the hero focused. Pressing Home while Metro
# is already clean would open Quick settings instead, hence the detour through Settings.
clean_home() {
    ash am start -W -a android.settings.SETTINGS >/dev/null
    sleep 1
    show_metro
    sleep 1.5
}

shot() {
    sleep 0.8
    adbs exec-out screencap -p >"$SHOTS/$PREFIX-$1.png"
    log "captured $SHOTS/$PREFIX-$1.png"
}

for state in "${STATES[@]}"; do
    clean_home
    case "$state" in
        home) ;;
        pins) key KEYCODE_BUTTON_L1 ;;
        activity) key KEYCODE_BUTTON_R1 ;;
        whats-on) key KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 ;;
        store) key KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 ;;
        # The first recent app sits under the hero.
        menu) key KEYCODE_DPAD_DOWN KEYCODE_BUTTON_START ;;
        # The menu keeps focus inside it and its last row is Notifications: Down until it stops there.
        notifications)
            key KEYCODE_BUTTON_START
            for ((i = 0; i < 10; i++)); do adbs shell input keyevent KEYCODE_DPAD_DOWN; done
            key KEYCODE_BUTTON_A ;;
        # Quick settings is right of the hero, Games & apps under it; Right then focuses the grid.
        collection) key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_DOWN KEYCODE_BUTTON_A; sleep 1; key KEYCODE_DPAD_RIGHT ;;
        *) die "unknown state $state" ;;
    esac
    shot "$state"
    key KEYCODE_BACK KEYCODE_BACK
done
clean_home
log "done; next: scripts/shots/compare.sh --prefix $PREFIX"
