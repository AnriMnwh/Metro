#!/usr/bin/env bash
# CPU and wakeups while a game is in front (docs/PERF.md). For each Metro in-game mode: put the game in front,
# settle 15 s, then over a 300 s window measure Metro's utime+stime delta (/proc/<pid>/stat, jiffies) and its
# context switches per thread (voluntary + nonvoluntary from /proc/<pid>/task/*/status), and list Metro's alarms
# (`dumpsys alarm`) and wakelocks (`dumpsys batterystats`, reset at the window start).
#
# Usage: scripts/perf/idle.sh [game] [--modes warm,deep] [--window 300]
#   game   package or pkg/.Activity of a long-running game (default: org.dolphinemu.dolphinemu, Dolphin)
# Pass: <= 2 jiffies; <= 10 context switches; no alarms; no wakelocks.
source "$(dirname "$0")/common.sh"

GAME="$DEFAULT_GAME"; MODES="warm,deep"; WINDOW_S=300
while [[ $# -gt 0 ]]; do
    case "$1" in
        --modes) MODES="$2"; shift 2 ;;
        --window) WINDOW_S="$2"; shift 2 ;;
        -h|--help) sed -n '2,10p' "$0"; exit 0 ;;
        *) GAME="$1"; shift ;;
    esac
done

SUMMARY="$METRO_OUT/idle-$STAMP.txt"
require_device
screen_on

# utime+stime of the process (fields 14 and 15; parsed after the ")" closing the command name).
cpu_jiffies() { ash cat "/proc/$1/stat" | sed 's/.*) //' | awk '{print $12 + $13}'; }

# "<tid> <name> <voluntary + nonvoluntary switches>" for every thread of the process.
thread_switches() {
    ash "for t in /proc/$1/task/*; do s=\$(grep -h ctxt_switches \$t/status 2>/dev/null) && echo \"\${t##*/} \$(tr ' ' _ <\$t/comm) \$(echo \"\$s\" | awk '{n += \$2} END {print n}')\"; done"
}

# Context switches over the window from two thread_switches files: the delta of each thread alive at both ends, the
# whole count of each thread started in the window, and at least one for each thread that exited (its count left with
# it; a sum over the threads alive now would even go negative). Prints the total, then each active thread.
ctx_delta() {
    awk 'NR == FNR { a[$1] = $3; name[$1] = $2; next }
         { seen[$1] = 1; d = ($1 in a) ? $3 - a[$1] : $3; if (d) { t += d; s = s sprintf(" %s/%s+%d", $2, $1, d) } }
         END { for (k in a) if (!(k in seen)) { t++; s = s sprintf(" %s/%s:exited", name[k], k) } print t + 0 s }' "$1" "$2"
}

# Pending alarms owned by Metro ("…Alarm{… app.metro.launcher}"); the since-boot stats section is ignored.
metro_alarms() { { ash dumpsys alarm | grep -cE "Alarm\{[^}]*$METRO_PKG" ; } || true; }

# Wakelock lines ("    Wake lock <tag> …") since the reset in Metro's own uid section. `dumpsys batterystats <pkg>`
# also prints the system uid's section ("  1000:"), whose wakelocks are not Metro's; kernel wakelocks are not either.
metro_wakelocks() {
    local app_id
    app_id="$(ash dumpsys package "$METRO_PKG" | grep -m1 -oE 'userId=[0-9]+' | cut -d= -f2)"
    ash dumpsys batterystats "$METRO_PKG" \
        | awk -v uid="  u0a$((app_id - 10000)):" '/^  [^ ].*:$/ { mine = ($0 == uid) } mine && /^ +Wake lock / { print }'
}

{
    echo "idle.sh $STAMP  device=$ANDROID_SERIAL  game=$GAME  window=${WINDOW_S}s"
    for mode in ${MODES//,/ }; do
        show_metro; sleep 2
        set_ingame_mode "$mode"
        ash am force-stop "$(game_package "$GAME")"
        show_metro; sleep 3
        launch_game "$GAME"
        sleep 15
        pid="$(pid_of "$METRO_PKG")"
        [[ -n "$pid" ]] || die "$METRO_PKG is not running"
        ash dumpsys batterystats --reset >/dev/null
        threads0="$METRO_OUT/idle-$STAMP-$mode-threads0.txt"; threads1="$METRO_OUT/idle-$STAMP-$mode-threads1.txt"
        cpu0="$(cpu_jiffies "$pid")"; thread_switches "$pid" >"$threads0"
        log "$mode: measuring pid $pid for ${WINDOW_S}s"
        sleep "$WINDOW_S"
        [[ "$(pid_of "$METRO_PKG")" == "$pid" ]] || die "$mode: Metro restarted or died during the window"
        cpu=$(($(cpu_jiffies "$pid") - cpu0))
        thread_switches "$pid" >"$threads1"
        read -r ctx ctx_threads <<<"$(ctx_delta "$threads0" "$threads1")"
        alarms="$(metro_alarms)"
        wakelocks="$(metro_wakelocks)"
        verdict=PASS
        ((cpu <= 2)) || verdict=FAIL
        ((ctx <= 10)) || verdict=FAIL
        ((alarms == 0)) || verdict=FAIL
        [[ -z "$wakelocks" ]] || verdict=FAIL
        echo "$mode: cpu ${cpu} jiffies, context switches ${ctx}${ctx_threads:+ (${ctx_threads})}, alarm lines ${alarms}, wakelocks: ${wakelocks:-none}"
        echo "GATE $mode: $verdict"
        if [[ "$alarms" != 0 ]]; then ash dumpsys alarm | grep -E "Alarm\{[^}]*$METRO_PKG" || true; fi
    done
} | tee "$SUMMARY"
