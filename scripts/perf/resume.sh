#!/usr/bin/env bash
# Return to home (docs/PERF.md). For each Metro in-game mode, 20 times: put the game in front, wait until the mode
# has taken effect (DEEP drops the composition 5 s after onStop), send Metro the Home intent (as the Home button does
# when Metro is the default home; the default home is never changed) and read the first-frame time Metro logs.
#
# Log contract (MainActivity, written when Launcher settings > Internal is unlocked):
#   logcat tag "MetroPerf", message containing "home_return_ms=<integer>" — Home intent received to first frame drawn —
#   and "art_pending=<integer>": tiles still without art on that frame (> 0 after DEEP: the art hold ran out).
#
# Usage: scripts/perf/resume.sh [game] [--modes warm,deep] [--runs 20]
#   game   package or pkg/.Activity of a long-running game (default: org.dolphinemu.dolphinemu, Dolphin)
# Reports P50 and P90 per mode and how often the art hold ran out. DEEP is the default only if its P90 is <= 250 ms
# (and there is no black flash, which is checked by eye).
source "$(dirname "$0")/common.sh"

GAME="$DEFAULT_GAME"; MODES="warm,deep"; RUNS=20
while [[ $# -gt 0 ]]; do
    case "$1" in
        --modes) MODES="$2"; shift 2 ;;
        --runs) RUNS="$2"; shift 2 ;;
        -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
        *) GAME="$1"; shift ;;
    esac
done

CSV="$METRO_OUT/resume-$STAMP.csv"
SUMMARY="$METRO_OUT/resume-$STAMP.txt"
echo "mode,run,home_return_ms,art_pending" >"$CSV"
require_device
screen_on

# Waits up to 5 s for the MetroPerf line and prints "<home_return_ms> <art_pending>".
read_return() {
    local t line
    for ((t = 0; t < 25; t++)); do
        line="$({ ash logcat -d -s MetroPerf:I | grep -E 'home_return_ms=[0-9]+' | tail -n 1; } || true)"
        if [[ -n "$line" ]]; then
            echo "$(grep -oE 'home_return_ms=[0-9]+' <<<"$line" | cut -d= -f2)" \
                "$({ grep -oE 'art_pending=[0-9]+' <<<"$line" || echo =0; } | cut -d= -f2)"
            return 0
        fi
        sleep 0.2
    done
    return 1
}

for mode in ${MODES//,/ }; do
    show_metro; sleep 2
    set_ingame_mode "$mode"
    settle=5; [[ "$mode" == deep ]] && settle=8
    for ((i = 1; i <= RUNS; i++)); do
        launch_game "$GAME"
        sleep "$settle"
        ash logcat -c
        show_metro
        if read -r ms pending < <(read_return); then
            echo "$mode,$i,$ms,$pending" >>"$CSV"
            log "$mode #$i: $ms ms, art pending $pending"
        else
            log "$mode #$i: no MetroPerf home_return_ms line (is Internal unlocked?)"
        fi
        sleep 2
    done
done

{
    echo "resume.sh $STAMP  device=$ANDROID_SERIAL  game=$GAME  runs=$RUNS"
    for mode in ${MODES//,/ }; do
        n="$(awk -F, -v m="$mode" '$1 == m' "$CSV" | wc -l | tr -d ' ')"
        p50="$(awk -F, -v m="$mode" '$1 == m {print $3}' "$CSV" | percentile 50)"
        p90="$(awk -F, -v m="$mode" '$1 == m {print $3}' "$CSV" | percentile 90)"
        held_out="$(awk -F, -v m="$mode" '$1 == m && $4 > 0' "$CSV" | wc -l | tr -d ' ')"
        echo "$mode: P50 ${p50} ms, P90 ${p90} ms ($n of $RUNS runs logged; art still pending in $held_out)"
    done
    echo "samples: $CSV"
} | tee "$SUMMARY"
