#!/usr/bin/env bash
# Pairs each capture.sh screenshot with its reference frame(s) for the visual sign-off (docs/PERF.md). Writes
# $METRO_OUT/shots/compare-<prefix>-<state>.png: one row per reference, the RP6 shot on the left and the reference
# on the right, both at 1280x720 and labelled. Read the PNGs side by side; nothing is scored automatically.
#
# Reference frames: the vid/sheetNN.png files are 2x2 sheets of 640x360 frames (tl, tr, bl, br quadrants).
#
# Usage: scripts/shots/compare.sh [--prefix NAME] [--refs DIR]
#   --refs  folder holding ref1.jpg and vid/sheet01..08.png (default: $METRO_OUT/refs)
# Needs python3 with Pillow.
source "$(dirname "$0")/../perf/common.sh"

PREFIX=rp6; REFS="$METRO_OUT/refs"
while [[ $# -gt 0 ]]; do
    case "$1" in
        --prefix) PREFIX="$2"; shift 2 ;;
        --refs) REFS="$2"; shift 2 ;;
        -h|--help) sed -n '2,11p' "$0"; exit 0 ;;
        *) die "unknown argument $1" ;;
    esac
done
python3 -c 'import PIL' 2>/dev/null || die "python3 Pillow is required (pip install pillow)"

python3 - "$METRO_OUT/shots" "$PREFIX" "$REFS" <<'PY'
import os, sys
from PIL import Image, ImageDraw

shots, prefix, refs = sys.argv[1:4]
# state -> reference frames: (file, quadrant or None for a whole image)
PAIRS = {
    "home": [("vid/sheet01.png", "bl"), ("ref1.jpg", None)],
    "pins": [("vid/sheet01.png", "tl")],
    "activity": [("vid/sheet04.png", "bl"), ("vid/sheet03.png", "tl")],
    "whats-on": [("vid/sheet05.png", "tl")],
    "store": [("vid/sheet07.png", "tr")],
    "menu": [("vid/sheet06.png", "br")],
    "notifications": [("vid/sheet04.png", "tl")],
    "collection": [("vid/sheet05.png", "br")],
}
W, H, BAR = 1280, 720, 36

def frame(path, quadrant):
    img = Image.open(path).convert("RGB")
    if quadrant:
        w, h = img.width // 2, img.height // 2
        x = w if quadrant[1] == "r" else 0
        y = h if quadrant[0] == "b" else 0
        img = img.crop((x, y, x + w, y + h))
    return img.resize((W, H), Image.LANCZOS)

written = 0
for state, references in PAIRS.items():
    shot_path = os.path.join(shots, f"{prefix}-{state}.png")
    if not os.path.exists(shot_path):
        continue
    shot = Image.open(shot_path).convert("RGB").resize((W, H), Image.LANCZOS)
    sheet = Image.new("RGB", (2 * W, len(references) * (H + BAR)), "black")
    draw = ImageDraw.Draw(sheet)
    for row, (ref, quadrant) in enumerate(references):
        top = row * (H + BAR)
        sheet.paste(shot, (0, top + BAR))
        sheet.paste(frame(os.path.join(refs, ref), quadrant), (W, top + BAR))
        draw.text((12, top + 10), f"RP6 {prefix}-{state}", fill="white")
        draw.text((W + 12, top + 10), f"reference {ref}" + (f" [{quadrant}]" if quadrant else ""), fill="white")
    out = os.path.join(shots, f"compare-{prefix}-{state}.png")
    sheet.save(out)
    print(out)
    written += 1
if not written:
    sys.exit(f"no {prefix}-*.png shots in {shots}; run scripts/shots/capture.sh first")
PY
