#!/usr/bin/env bash
# Guide over games cost (docs/PERF.md, phase 2b). Metro's accessibility service filters every key in a game, so this
# measures what that costs and how fast the in-game Guide opens. The trigger is holding M2 (BTN_C) on the built-in pad;
# keys are sent with `sendevent` on the pad node (pad_key), so they carry the pad's real device id.
#   1. PSS in game (median of 5, like mem.sh): service off, service on, and service on after one overlay open/close.
#   2. Idle with the service on: idle.sh for the DEEP mode (300 s, no input).
#   3. Key load: 1000 BTN_A presses (2000 key events) at about 20 Hz in game; Metro's CPU jiffies and context-switch
#      deltas, and the service's filter delay P50/P99 (`dumpsys activity service`, internal tools on).
#   4. 20 M2 holds of 1 s: guide_open_ms (timer fire → first overlay frame) and guide_press_to_frame_ms P50/P90.
#   5. The overlay's frames (`dumpsys gfxinfo`) over those opens.
# "Service off" removes Metro from enabled_accessibility_services (the same unbinding as the feature Off); the saved
# value is restored on exit. Needs Launcher settings > Internal unlocked once (key stats and the latency log).
#
# Usage: scripts/perf/guide.sh [game] [--skip-idle]
# Pass: key load <= 20 jiffies per 2000 events; filter delay P99 <= 4 ms; overlay open P90 <= 120 ms.
source "$(dirname "$0")/common.sh"

GAME="$DEFAULT_GAME"; SKIP_IDLE=0
while [[ $# -gt 0 ]]; do
    case "$1" in
        --skip-idle) SKIP_IDLE=1; shift ;;
        -h|--help) sed -n '2,16p' "$0"; exit 0 ;;
        *) GAME="$1"; shift ;;
    esac
done

SUMMARY="$METRO_OUT/guide-$STAMP.txt"
CSV="$METRO_OUT/guide-$STAMP.csv"
echo "case,sample,total_pss_kb" >"$CSV"
SAVE_DIR="$METRO_OUT/guide-$STAMP-save"
require_device
a11y_save
restore_guide() { a11y_restore || log "a11y restore failed: check enabled_accessibility_services"; screen_off; }
trap restore_guide EXIT
trap 'exit 130' INT TERM
SCREEN_GUARD=1   # screen_on must not replace the trap above
screen_on
PAD_NODE="$(pad_node)"; export PAD_NODE
pkg="$(game_package "$GAME")"

total_pss_kb() {
    ash dumpsys meminfo "$1" | awk '
        /TOTAL PSS:/ { for (i = 1; i <= NF; i++) if ($i == "PSS:") { print $(i + 1); found = 1; exit } }
        /^ *TOTAL +[0-9]+/ && !row { row = $2 }
        END { if (!found) print (row ? row : 0) }'
}
service_bound() { ash dumpsys accessibility | grep -q 'label=Metro Guide'; }
service_off() {
    local cur
    cur="$(ash settings get secure enabled_accessibility_services)"
    cur="$(tr ':' '\n' <<<"$cur" | grep -vxF "$METRO_A11Y" | paste -sd: -)"
    ash settings put secure enabled_accessibility_services "$cur"
    sleep 2
}
# pss_case <name> [open]: game in front, settle 60 s, five samples 10 s apart; "open" opens and closes the overlay first.
pss_case() {
    local name="$1" i kb
    ash am force-stop "$pkg"
    show_metro; sleep 3
    launch_game "$GAME"; sleep 5
    if [[ "${2:-}" == open ]]; then
        pad_key BTN_C 1000; sleep 1.5
        adbs shell input keyevent KEYCODE_BACK; sleep 1
    fi
    log "$name: settling 60s"; sleep 60
    for ((i = 1; i <= 5; i++)); do
        kb="$(total_pss_kb "$METRO_PKG")"
        echo "$name,$i,$kb" >>"$CSV"
        if ((i < 5)); then sleep 10; fi
    done
    awk -F, -v r="$name" '$1 == r {print $3}' "$CSV" | median
}
cpu_jiffies() { ash cat "/proc/$1/stat" | sed 's/.*) //' | awk '{print $12 + $13}'; }
ctx_total() { ash "cat /proc/$1/task/*/status 2>/dev/null" | awk '/ctxt_switches/ {n += $2} END {print n + 0}'; }
filter_delay() { guide_dump | grep -oE "p$1=[0-9-]+" | cut -d= -f2; }
mb() { awk -v k="$1" 'BEGIN {printf "%.1f", k / 1024}'; }

{
    echo "guide.sh $STAMP  device=$ANDROID_SERIAL  game=$GAME  pad=$PAD_NODE"

    # 1. PSS
    service_off
    ! service_bound || die "Metro's service is still bound after removing it from the enabled list"
    off="$(pss_case service_off)"
    a11y_enable_metro; sleep 3
    service_bound || die "Metro's service did not bind"
    on="$(pss_case service_on)"
    opened="$(pss_case service_on_after_open open)"
    echo "PSS median: service off $(mb "$off") MB, on $(mb "$on") MB, on after one open $(mb "$opened") MB;" \
        "on - off = $(mb $((on - off))) MB, after open - off = $(mb $((opened - off))) MB"

    # 2. Idle with the service on
    if ((SKIP_IDLE == 0)); then
        "$(dirname "$0")/idle.sh" "$GAME" --modes deep | sed 's/^/idle: /'
        screen_on   # idle.sh puts the device to sleep on exit
    fi

    # 3. Key load
    ash am force-stop "$pkg"; show_metro; sleep 3
    launch_game "$GAME"; sleep 15
    pid="$(pid_of "$METRO_PKG")"; [[ -n "$pid" ]] || die "$METRO_PKG is not running"
    keys0="$(guide_dump | grep -oE 'keys_seen=[0-9]+' | cut -d= -f2)"
    cpu0="$(cpu_jiffies "$pid")"; ctx0="$(ctx_total "$pid")"; t0="$(date +%s)"
    adbs shell "for i in \$(seq 1 1000); do sendevent $PAD_NODE 1 304 1; sendevent $PAD_NODE 0 0 0; sleep 0.025;" \
        "sendevent $PAD_NODE 1 304 0; sendevent $PAD_NODE 0 0 0; sleep 0.025; done"
    secs=$(($(date +%s) - t0)); sleep 1
    [[ "$(pid_of "$METRO_PKG")" == "$pid" ]] || die "Metro restarted during the key load"
    cpu=$(($(cpu_jiffies "$pid") - cpu0)); ctx=$(($(ctx_total "$pid") - ctx0))
    keys=$(($(guide_dump | grep -oE 'keys_seen=[0-9]+' | cut -d= -f2) - keys0))
    p50="$(filter_delay 50)"; p99="$(filter_delay 99)"
    echo "key load: 1000 presses in ${secs}s, keys seen by the filter $keys; Metro cpu $cpu jiffies, context switches $ctx;" \
        "filter delay P50 $p50 ms, P99 $p99 ms (last 4096 keys)"
    ((cpu <= 20)) && echo "GATE key load: PASS ($cpu <= 20 jiffies per 2000 events)" \
        || echo "GATE key load: FAIL ($cpu > 20 jiffies per 2000 events)"
    [[ "$p99" =~ ^[0-9]+$ ]] && ((p99 <= 4)) && echo "GATE filter delay: PASS (P99 $p99 <= 4 ms)" \
        || echo "GATE filter delay: FAIL (P99 $p99 > 4 ms or not recorded)"

    # 4 and 5. Overlay open latency and frames
    ash dumpsys gfxinfo "$METRO_PKG" reset >/dev/null
    ash logcat -c
    for ((i = 1; i <= 20; i++)); do
        pad_key BTN_C 1000; sleep 1.2
        adbs shell input keyevent KEYCODE_BACK; sleep 0.8
    done
    sleep 1
    log_lines="$(ash logcat -d -s MetroPerf:I)"
    grep -oE 'guide_open_ms=[0-9]+' <<<"$log_lines" | cut -d= -f2 >"$METRO_OUT/guide-$STAMP-open.txt" || true
    grep -oE 'guide_press_to_frame_ms=[0-9]+' <<<"$log_lines" | cut -d= -f2 >"$METRO_OUT/guide-$STAMP-press.txt" || true
    n="$(wc -l <"$METRO_OUT/guide-$STAMP-open.txt" | tr -d ' ')"
    o50="$(percentile 50 <"$METRO_OUT/guide-$STAMP-open.txt")"; o90="$(percentile 90 <"$METRO_OUT/guide-$STAMP-open.txt")"
    f50="$(percentile 50 <"$METRO_OUT/guide-$STAMP-press.txt")"; f90="$(percentile 90 <"$METRO_OUT/guide-$STAMP-press.txt")"
    echo "overlay open ($n of 20 logged): guide_open_ms P50 $o50, P90 $o90; guide_press_to_frame_ms P50 $f50, P90 $f90"
    [[ "$o90" =~ ^[0-9]+$ ]] && ((n == 20 && o90 <= 120)) && echo "GATE overlay open: PASS (P90 $o90 <= 120 ms)" \
        || echo "GATE overlay open: FAIL (P90 $o90, $n of 20 logged)"
    ash dumpsys gfxinfo "$METRO_PKG" | grep -E 'Total frames rendered|Janky frames|^50th|^90th|^95th|^99th|Number Missed Vsync' \
        | sed 's/^/overlay frames: /'
    ash am force-stop "$pkg"
} | tee "$SUMMARY"
