#!/usr/bin/env bash
# Scroll smoothness (docs/PERF.md). Confirms the panel runs at 120 Hz and that 110+ launcher entries exist
# (install :benchstub first), installs and compiles the benchmarkRelease build, then drives two key sequences
# through `input keyevent`: panning the dashboard strip (bumpers, D-pad across panes) and paging/stepping the
# My games & apps grid (L2/R2, D-pad). After every key it reads `dumpsys gfxinfo framestats` (which keeps only the
# last 120 frames) and resets it, so every frame of the sequence is captured.
# Per frame: overrun = max(FrameCompleted, GpuCompleted) - FrameDeadline (negative = finished before its deadline);
# missed vsync = the UI thread started a full frame interval or more after the intended vsync (as hwui counts it).
#
# Usage: scripts/perf/scroll.sh [--allow-any-rate]
# Pass: overrun P99 < 0 ms in both sequences; zero missed vsyncs.
source "$(dirname "$0")/common.sh"

ALLOW_ANY_RATE=0
while [[ $# -gt 0 ]]; do
    case "$1" in
        --allow-any-rate) ALLOW_ANY_RATE=1; shift ;;
        -h|--help) sed -n '2,11p' "$0"; exit 0 ;;
        *) die "unknown argument $1" ;;
    esac
done

SUMMARY="$METRO_OUT/scroll-$STAMP.txt"
require_device

entries="$(ash cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
    | grep -c '/' || true)"
((entries >= 110)) || die "only $entries launcher entries; install benchstub/build/outputs/apk/debug/benchstub-debug.apk"

install_benchmark_build
screen_on
rate="$(refresh_rate)"
if [[ "$rate" != 120 ]]; then
    ((ALLOW_ANY_RATE)) || die "display runs at ${rate:-unknown} Hz, not 120 (set 120 Hz in the quick menu, or --allow-any-rate)"
    log "warning: display runs at ${rate:-unknown} Hz"
fi

# Sends each key, waits for its animation to settle, then appends the frames it produced to $FRAMES.
gfx_key() {
    local k
    for k in "$@"; do
        adbs shell input keyevent "$k"
        sleep 0.5
        ash "dumpsys gfxinfo $METRO_PKG framestats; dumpsys gfxinfo $METRO_PKG reset >/dev/null" >>"$FRAMES"
    done
}
gfx_run() {
    local name="$1"; shift
    FRAMES="$METRO_OUT/framestats-$name-$STAMP.txt"
    : >"$FRAMES"
    ash dumpsys gfxinfo "$METRO_PKG" reset >/dev/null
    "$@"
}
metro_front() { show_metro; sleep 1; key KEYCODE_BACK KEYCODE_BACK KEYCODE_BACK; }
pan_keys() {
    gfx_key KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1
    gfx_key KEYCODE_BUTTON_L1 KEYCODE_BUTTON_L1 KEYCODE_BUTTON_L1 KEYCODE_BUTTON_L1
    local i; for ((i = 0; i < 10; i++)); do gfx_key KEYCODE_DPAD_RIGHT; done
    for ((i = 0; i < 14; i++)); do gfx_key KEYCODE_DPAD_LEFT; done
}
collection_keys() {
    local i
    for ((i = 0; i < 5; i++)); do gfx_key KEYCODE_BUTTON_R2; done
    for ((i = 0; i < 5; i++)); do gfx_key KEYCODE_BUTTON_L2; done
    for ((i = 0; i < 12; i++)); do gfx_key KEYCODE_DPAD_RIGHT; done
    for ((i = 0; i < 12; i++)); do gfx_key KEYCODE_DPAD_LEFT; done
}

metro_front
gfx_run pan pan_keys
metro_front
# The Home intent focuses the hero; My games & apps is right of it, one row down.
key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_DOWN KEYCODE_BUTTON_A; sleep 1; key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_LEFT
gfx_run collection collection_keys
key KEYCODE_BACK

{
    echo "scroll.sh $STAMP  device=$ANDROID_SERIAL  refresh=${rate:-unknown}Hz  launcher entries=$entries  build=benchmarkRelease"
    python3 - "$METRO_OUT/framestats-pan-$STAMP.txt" "$METRO_OUT/framestats-collection-$STAMP.txt" <<'PY'
import sys

def frames(path):
    rows, header = {}, None
    for line in open(path):
        line = line.strip().rstrip(",")
        if line.startswith("Flags,"):
            header = line.split(",")
        elif header and line and line[0].isdigit():
            v = line.split(",")
            if len(v) < len(header):
                continue
            f = dict(zip(header, map(int, v)))
            if f["Flags"] == 0:  # complete, measurable frames only
                rows[f["IntendedVsync"]] = f
    return list(rows.values())

def pct(values, p):
    s = sorted(values)
    return s[max(0, min(len(s) - 1, int(p / 100 * len(s) + 0.999999) - 1))]

ok = True
for path in sys.argv[1:]:
    name = path.rsplit("framestats-", 1)[1].split("-")[0]
    fs = frames(path)
    if not fs:
        print(f"{name}: no frames captured -> FAIL"); ok = False; continue
    over = [(max(f["FrameCompleted"], f.get("GpuCompleted", 0)) - f["FrameDeadline"]) / 1e6 for f in fs]
    cpu = [(f["FrameCompleted"] - f["IntendedVsync"]) / 1e6 for f in fs]
    # The header names FrameInterval and FrameStartTime in the opposite order to the values (Android 13); the
    # interval is whichever of the two is a duration rather than a timestamp.
    missed = sum(1 for f in fs if f["Vsync"] - f["IntendedVsync"] >= min(f["FrameInterval"], f["FrameStartTime"]))
    p99 = pct(over, 99)
    passed = p99 < 0 and missed == 0
    ok &= passed
    print(f"{name}: {len(fs)} frames; overrun ms P50 {pct(over, 50):.2f} P90 {pct(over, 90):.2f} P99 {p99:.2f} "
          f"max {max(over):.2f}; vsync-to-complete P99 {pct(cpu, 99):.2f} ms; missed vsync {missed} "
          f"-> {'PASS' if passed else 'FAIL'}")
print("GATE scroll (overrun P99 < 0, no missed vsync): " + ("PASS" if ok else "FAIL"))
PY
    echo "framestats: $METRO_OUT/framestats-{pan,collection}-$STAMP.txt"
} | tee "$SUMMARY"
