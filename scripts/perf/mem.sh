#!/usr/bin/env bash
# RAM in game (docs/PERF.md). For each Metro in-game mode: put the game in front, wait 60 s, then take five
# `dumpsys meminfo` TOTAL PSS samples of the home process 10 s apart and report the median.
# --baseline also measures the default home, which must be the stock launcher (Quickstep), as it is. The default
# home is never changed: Metro is brought in front with a Home intent to its component.
#
# Usage: scripts/perf/mem.sh [game] [--modes warm,deep] [--baseline]
#   game   package or pkg/.Activity of a long-running game (default: org.dolphinemu.dolphinemu, Dolphin)
# Pass: every Metro median < the baseline median.
source "$(dirname "$0")/common.sh"

GAME="$DEFAULT_GAME"; MODES="warm,deep"; BASELINE=0
while [[ $# -gt 0 ]]; do
    case "$1" in
        --modes) MODES="$2"; shift 2 ;;
        --baseline) BASELINE=1; shift ;;
        -h|--help) sed -n '2,9p' "$0"; exit 0 ;;
        *) GAME="$1"; shift ;;
    esac
done

SETTLE_S=60; SAMPLES=5; INTERVAL_S=10
CSV="$METRO_OUT/mem-$STAMP.csv"
SUMMARY="$METRO_OUT/mem-$STAMP.txt"
echo "run,home_package,sample,total_pss_kb" >"$CSV"

require_device
screen_on
if ash dumpsys package "$METRO_PKG" | grep -q 'pkgFlags=\[.*DEBUGGABLE'; then
    log "WARNING: installed $METRO_PKG is DEBUGGABLE (debug APK inflates RAM vs benchmarkRelease)"
fi

# TOTAL PSS in KB of a package's process, 0 when it is not running.
total_pss_kb() {
    ash dumpsys meminfo "$1" | awk '
        /TOTAL PSS:/ { for (i = 1; i <= NF; i++) if ($i == "PSS:") { print $(i + 1); found = 1; exit } }
        /^ *TOTAL +[0-9]+/ && !row { row = $2 }
        END { if (!found) print (row ? row : 0) }'
}

# measure <run-name> <home-package> <command that shows that home>: game in front, settle, sample, print the median.
measure() {
    local run="$1" home_pkg="$2" show="$3" kb i
    ash am force-stop "$(game_package "$GAME")"
    "$show"; sleep 3
    launch_game "$GAME"
    log "$run: game in front, settling ${SETTLE_S}s"
    sleep "$SETTLE_S"
    for ((i = 1; i <= SAMPLES; i++)); do
        kb="$(total_pss_kb "$home_pkg")"
        [[ "$kb" == 0 ]] && log "$run: $home_pkg is not running at sample $i (counted as 0 KB)"
        echo "$run,$home_pkg,$i,$kb" >>"$CSV"
        log "$run sample $i: $kb KB"
        if ((i < SAMPLES)); then sleep "$INTERVAL_S"; fi
    done
    awk -F, -v r="$run" '$1 == r {print $4}' "$CSV" | median
}

# bash 3.2 (macOS /bin/bash) has no associative arrays: medians go to "run median_kb" lines.
MEDIANS="$METRO_OUT/mem-$STAMP.medians"
: >"$MEDIANS"
for mode in ${MODES//,/ }; do
    show_metro; sleep 2
    set_ingame_mode "$mode"
    echo "$mode $(measure "$mode" "$METRO_PKG" show_metro)" >>"$MEDIANS"
done

if ((BASELINE)); then
    stock="$(require_stock_home)"
    echo "baseline $(measure baseline "${stock%%/*}" press_home)" >>"$MEDIANS"
fi
median_of() { awk -v r="$1" '$1 == r {print $2}' "$MEDIANS"; }

{
    echo "mem.sh $STAMP  device=$ANDROID_SERIAL  game=$GAME"
    while read -r run kb; do
        printf '%-9s median TOTAL PSS %8s KB (%s MB)\n' "$run" "$kb" "$(awk -v k="$kb" 'BEGIN {printf "%.1f", k / 1024}')"
    done <"$MEDIANS"
    base="$(median_of baseline)"
    if [[ -n "$base" ]]; then
        for mode in ${MODES//,/ }; do
            if awk -v m="$(median_of "$mode")" -v b="$base" 'BEGIN {exit !(m < b)}'; then
                echo "GATE $mode: PASS (< baseline)"
            else
                echo "GATE $mode: FAIL (>= baseline)"
            fi
        done
    else
        echo "GATE: run with --baseline to compare against the stock launcher"
    fi
    echo "samples: $CSV"
} | tee "$SUMMARY"
