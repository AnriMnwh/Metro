#!/usr/bin/env bash
# Cold start (docs/PERF.md). Installs and compiles the benchmarkRelease build, then makes ten cold launches with
# `am start -W -S` (the process is killed before each) and reads ActivityTaskManager's own startup lines:
# "Displayed" (time to initial display) and "Fully drawn" (time to full display, from MainActivity's
# reportFullyDrawn). These are the same events macrobenchmark's StartupTimingMetric reads. Metro must not be the
# default home while a cold start is measured (the system would restart it after every kill); the script never
# changes the default home and stops if Metro is it.
#
# Usage: scripts/perf/startup.sh
# Pass: median time to full display < 400 ms.
source "$(dirname "$0")/common.sh"

[[ "${1:-}" == -h || "${1:-}" == --help ]] && { sed -n '2,10p' "$0"; exit 0; }

SUMMARY="$METRO_OUT/startup-$STAMP.txt"
CSV="$METRO_OUT/startup-$STAMP.csv"
require_device
if [[ ! -f "$METRO_ROOT/app/src/main/generated/baselineProfiles/baseline-prof.txt" \
    && ! -f "$METRO_ROOT/app/src/main/baseline-prof.txt" ]]; then
    log "warning: no baseline profile in app/src/main; generate it first (docs/PERF.md)"
fi

stock="$(require_stock_home)"
install_benchmark_build
screen_on
press_home; sleep 2

# "+1s23ms" / "+456ms" -> milliseconds.
to_ms() { sed -E 's/^\+//; s/^([0-9]+)s([0-9]+)ms$/\1 \2/; s/^([0-9]+)ms$/0 \1/' | awk '{print $1 * 1000 + $2}'; }

echo "iteration,total_time_ms,displayed_ms,fully_drawn_ms" >"$CSV"
for ((i = 1; i <= 10; i++)); do
    adbs logcat -c
    out="$(ash am start -W -S -n "$METRO_HOME")"
    sleep 3
    lines="$(ash logcat -d -s ActivityTaskManager:I)"
    total="$(awk -F': *' '/^TotalTime/ {print $2}' <<<"$out")"
    displayed="$({ grep -oE "Displayed $METRO_PKG/[^:]+: \+[0-9sm]+" <<<"$lines" || true; } | tail -n 1 | awk '{print $NF}' | to_ms)"
    drawn="$({ grep -oE "Fully drawn $METRO_PKG/[^:]+: \+[0-9sm]+" <<<"$lines" || true; } | tail -n 1 | awk '{print $NF}' | to_ms)"
    echo "$i,$total,$displayed,$drawn" >>"$CSV"
    log "cold start #$i: TotalTime $total ms, Displayed $displayed ms, Fully drawn ${drawn:-none} ms"
    press_home; sleep 2
done

{
    echo "startup.sh $STAMP  device=$ANDROID_SERIAL  home during run=$stock  build=benchmarkRelease speed-profile"
    col() { tail -n +2 "$CSV" | cut -d, -f"$1" | grep -E '^[0-9]+$'; }
    ttid="$(col 3 | median)"; ttfd="$(col 4 | median)"; n="$(col 4 | wc -l | tr -d ' ')"
    echo "time to initial display median $ttid ms; time to full display median $ttfd ms (min $(col 4 | sort -n | head -n 1), max $(col 4 | sort -n | tail -n 1), $n/10 samples)"
    echo "am start -W TotalTime median $(col 2 | median) ms"
    if [[ "$n" -lt 10 || "$ttfd" == NA ]]; then
        echo "GATE timeToFullDisplay: FAIL (only $n Fully drawn lines; MainActivity must call reportFullyDrawn)"
    elif awk -v m="$ttfd" 'BEGIN {exit !(m < 400)}'; then
        echo "GATE timeToFullDisplay: PASS ($ttfd ms)"
    else
        echo "GATE timeToFullDisplay: FAIL ($ttfd ms)"
    fi
    echo "samples: $CSV"
} | tee "$SUMMARY"
