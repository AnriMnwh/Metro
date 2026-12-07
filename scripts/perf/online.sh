#!/usr/bin/env bash
# Phase 2c checks (docs/ONLINE.md): SteamGridDB art against scripts/dev/fake-sgdb.py, the LAN set-up page, Store /
# What's on content, the LAN page lifetime, Side by side, the in-game network/socket/thread gate and the slice 9
# "features off" heap check. Needs the DEBUG build (run-as, the debug SteamGridDB base-URL override and loopback
# cleartext); the in-game step also works on benchmarkRelease.
#
# Usage: scripts/perf/online.sh [step ...]
#   steps: metered art lan content lifetime snap ingame heap   (default: art lan content lifetime snap)
#   metered   on a metered network: focusing Store / What's on downloads nothing (no feed, no image)
#   art       fake server + `adb reverse`, key (LAN page on Wi-Fi, else run-as), automatic art for games only, Change art
#   lan       LAN page: wrong token 404, right token 200 without the key, POST saves, refused after leaving
#   content   Store / What's on: fill, no refetch within the hour, Refresh refetches, source off collapses
#   lifetime  LAN page then Home, LAN page then sleep: no listening socket for Metro's uid either time
#   snap      Side by side from Quick settings with the game as main: bounds, then leave split
#   ingame    game in front 300 s: Metro uid rx/tx unchanged, no listening socket, no 2c threads
#   heap      all five 2c features off, Metro used, `am dumpheap`: no 2c class instantiated (slice 9 acceptance)
# Env: METRO_ART_DOWN=1 runs Change art on the first recent tile instead of the hero. METRO_SGDB_KEY=<key> makes the lan step post that key (default: a fake one); METRO_ART_REAL=1 runs the art step
#   against the real SteamGridDB (no fake server; Metro's art folder is emptied first so automatic art is visible).
# Options: --game PKG (default Dolphin), --port N (fake server, default 8765), --window S (ingame, default 300)
# The LAN requests are sent with toybox `nc` from the device's own shell to its Wi-Fi address (a site-local peer);
# with no Wi-Fi the lan/lifetime steps report NOT RUN.
# Exit trap: fake server stopped, `adb reverse --remove-all`, files/debug-sgdb-base removed, Metro's prefs file put
# back (feature and source toggles), a11y / Retroid / perf / fan / brightness keys restored, screen off last.
source "$(dirname "$0")/common.sh"

ART_REAL="${METRO_ART_REAL:-0}"
GAME="$DEFAULT_GAME"; PORT=8765; WINDOW_S=300; STEPS=()
while [[ $# -gt 0 ]]; do
    case "$1" in
        --game) GAME="$2"; shift 2 ;;
        --port) PORT="$2"; shift 2 ;;
        --window) WINDOW_S="$2"; shift 2 ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) STEPS+=("$1"); shift ;;
    esac
done
((${#STEPS[@]})) || STEPS=(art lan content lifetime snap)

OUT="$METRO_OUT/online-$STAMP"
SUMMARY="$OUT/summary.txt"
SAVE_DIR="$OUT/save"
mkdir -p "$OUT" "$SAVE_DIR"
FAKE_PID=""
PREFS_SAVED=0
PREFS_FILE="files/datastore/metro.preferences_pb"
require_device

result() { echo "$*" | tee -a "$SUMMARY" >&2; }

# ---- device helpers ----

metro_uid() { ash dumpsys package "$METRO_PKG" | grep -m1 -oE '(userId|appId)=[0-9]+' | cut -d= -f2; }
debuggable() { ash dumpsys package "$METRO_PKG" | grep -q 'pkgFlags=\[.*DEBUGGABLE'; }
runas() { adbs shell run-as "$METRO_PKG" "$@"; }
# runas_sh '<script>': one sh -c script in Metro's sandbox (no single quotes inside).
runas_sh() { adbs shell "run-as $METRO_PKG sh -c '$1'"; }

# The visible UI as uiautomator XML (empty if the dump does not finish in 15 s, e.g. while Metro animates).
ui_dump() {
    sleep "${1:-0.6}"
    # --windows: on the RP6 the plain dump fails ("null root node") over Metro; the per-window dump works.
    ash "timeout 15 uiautomator dump --windows /sdcard/metro-ui.xml >/dev/null 2>&1 || timeout 15 uiautomator dump /sdcard/metro-ui.xml >/dev/null 2>&1; cat /sdcard/metro-ui.xml 2>/dev/null; rm -f /sdcard/metro-ui.xml"
}
# Centre of the first node whose text is exactly $1 ("x y"), from the dump in $2.
text_centre() {
    python3 -c "$(cat <<'PY'
import re, sys, html
want = sys.argv[1]
for m in re.finditer(r'text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sys.stdin.read()):
    if html.unescape(m.group(1)) == want:
        x1, y1, x2, y2 = map(int, m.groups()[1:])
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)" "$1" <<<"$2"
}
# Scrolls the focused list with $2 (DPAD_DOWN/UP, 6 keys a time, up to 6 times) until a node with text $1 is on
# screen; prints its centre "x y" (nothing if never found).
find_text() {
    local want="$1" dir="${2:-KEYCODE_DPAD_DOWN}" i j xy
    for ((i = 0; i < 7; i++)); do
        xy="$(text_centre "$want" "$(ui_dump)")"
        if [[ -n "$xy" ]]; then echo "$xy"; return 0; fi
        for ((j = 0; j < 6; j++)); do adbs shell input keyevent "$dir"; done
    done
    return 1
}
# focus_state <text> <dump>: "focused" when a focused node contains the node with that text, else "shown"/"absent".
focus_state() {
    python3 -c "$(cat <<'PY4'
import re, sys
s = sys.stdin.read(); b = r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
row = [tuple(map(int, m.groups())) for m in re.finditer(r'text="' + re.escape(sys.argv[1]) + '"[^>]*?' + b, s)]
foc = [tuple(map(int, m.groups())) for m in re.finditer(r'focused="true"[^>]*?' + b, s)]
print("focused" if any(f[0] <= r[0] and f[1] <= r[1] and f[2] >= r[2] and f[3] >= r[3] for r in row for f in foc)
      else ("shown" if row else "absent"))
PY4
)" "$1" <<<"$2"
}
# Moves D-pad focus (DPAD_DOWN, up to 40 presses) onto the row with text $1; the way a pad user gets there.
focus_text() {
    local i
    for ((i = 0; i < 40; i++)); do
        [[ "$(focus_state "$1" "$(ui_dump 0.3)")" == focused ]] && return 0
        adbs shell input keyevent KEYCODE_DPAD_DOWN
    done
    log "could not focus: $1"; return 1
}
# Taps the node with text $1 (see find_text).
tap_text() {
    local xy
    xy="$(find_text "$@")" || { log "not found on screen: $1"; return 1; }
    adbs shell input tap $xy
    sleep 0.8
}
has_text() { grep -qE "text=\"$1\"" <<<"$(ui_dump)"; }
shot() { sleep 0.8; adbs exec-out screencap -p >"$OUT/$1.png"; log "captured $OUT/$1.png"; }

# Home pressed from another app resets Metro to a clean Home pane (see scripts/shots/capture.sh).
# Waits (up to ~20 s, e.g. a cold start) until the Home pane's "Quick settings" tile is on screen.
clean_home() {
    ash am start -W -a android.settings.SETTINGS >/dev/null; sleep 1; show_metro
    local i; for ((i = 0; i < 10; i++)); do has_text "Quick settings" && { sleep 0.5; return 0; }; sleep 1; done
    log "warning: Home not seen after show_metro"
}
# Start on the focused tile; the first key after a touch only restores focus, so press again if no menu shows.
open_app_menu() {
    key KEYCODE_BUTTON_START
    has_text "Manage app" || key KEYCODE_BUTTON_START
}
open_launcher_settings() {
    clean_home
    tap_text "Quick settings" || die "no Quick settings tile on Home"
    tap_text "Launcher settings" || die "no Launcher settings row"
}
# open_settings_page <row text>: Launcher settings, then the row (searching down, then up).
open_settings_page() {
    open_launcher_settings
    tap_text "$1" KEYCODE_DPAD_DOWN || tap_text "$1" KEYCODE_DPAD_UP || die "no '$1' row in Launcher settings"
}
# feature_set <title> on|off: switches a Features row if needed, confirming "Turn off" when Off deletes data.
feature_set() {
    local title="$1" want="$2" state
    open_settings_page "Features"
    find_text "$title" >/dev/null || find_text "$title" KEYCODE_DPAD_UP >/dev/null || die "no Features row $title"
    state="$(python3 -c "$(cat <<'PY2'
import re, sys, html
want = sys.argv[1]; nodes = []
for m in re.finditer(r'text="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', sys.stdin.read()):
    nodes.append((html.unescape(m.group(1)), int(m.group(3)), int(m.group(5))))
row = [n for n in nodes if n[0] == want]
if row:
    _, y1, y2 = row[0]
    for t, a, b in nodes:
        if t in ("On", "Off") and a < y2 + 40 and b > y1 - 40:
            print(t.lower()); break
PY2
)" "$title" <<<"$(ui_dump)")"
    if [[ "$state" != "$want" ]]; then
        tap_text "$title" || die "cannot switch $title"
        if has_text "Turn off"; then tap_text "Turn off"; fi
    fi
    result "feature: $title was ${state:-unknown}, wanted $want"
    key KEYCODE_BACK KEYCODE_BACK KEYCODE_BACK
}

prefs_save() {
    debuggable || return 0
    adbs exec-out run-as "$METRO_PKG" cat "$PREFS_FILE" >"$OUT/metro.preferences_pb" && PREFS_SAVED=1
}
prefs_restore() {
    ((PREFS_SAVED)) || return 0
    ash am force-stop "$METRO_PKG"
    adbs exec-in "run-as $METRO_PKG sh -c 'cat > $PREFS_FILE'" <"$OUT/metro.preferences_pb"
    local now; now="$(adbs exec-out run-as "$METRO_PKG" cat "$PREFS_FILE" | shasum | cut -c1-40)"
    [[ "$now" == "$(shasum <"$OUT/metro.preferences_pb" | cut -c1-40)" ]] || log "warning: prefs restore mismatch"
    PREFS_SAVED=0
}

# Listening TCP sockets owned by Metro's uid (/proc/net/tcp{,6}: state 0A, uid in column 8).
metro_listeners() {
    local uid; uid="$(metro_uid)"
    ash "cat /proc/net/tcp /proc/net/tcp6 2>/dev/null" | awk -v u="$uid" '$4 == "0A" && $8 == u {print $2}'
}
# Total rx and tx bytes of Metro's uid over every network ("rx tx"), from `dumpsys netstats --uid`.
metro_netbytes() {
    local uid; uid="$(metro_uid)"
    ash dumpsys netstats --uid | awk -v u="uid=$uid" '
        /ident=/ {on = (index($0, " " u " ") > 0)}
        on && /rb=/ {for (i = 1; i <= NF; i++) {split($i, kv, "="); if (kv[1] == "rb") rx += kv[2]; if (kv[1] == "tb") tx += kv[2]}}
        END {printf "%d %d\n", rx, tx}'
}
wifi_ip() { ash "ip -4 addr show wlan0 2>/dev/null" | awk '/inet / {split($2, a, "/"); print a[1]; exit}'; }

# lan_http <ip> <port> <raw request with \r\n escapes>: sends it with nc from the device shell, prints the response.
lan_http() { ash "printf '$3' | nc -w 5 $1 $2; echo; echo nc_rc=\$?"; }

cleanup() {
    set +e
    [[ -n "$FAKE_PID" ]] && kill "$FAKE_PID" 2>/dev/null
    adbs reverse --remove-all >/dev/null 2>&1
    debuggable && runas rm -f files/debug-sgdb-base
    prefs_restore
    retroid_restore
    # a11y_restore dies when Game Assistant's service is missing (the emulator); a subshell keeps the trap going.
    (a11y_restore) || echo "restore: a11y_restore check failed (no Game Assistant service on this device?)" | tee -a "$SUMMARY" >&2
    setting_restore system performance_mode; setting_restore system fan_mode
    setting_restore system screen_brightness; setting_restore system screen_brightness_mode
    {
        echo "restore: perf=$(ash settings get system performance_mode) fan=$(ash settings get system fan_mode)"
        echo "restore: a11y=$(ash settings get secure enabled_accessibility_services)"
        echo "restore: listeners=$(ash settings get secure enabled_notification_listeners)"
        echo "restore: home=$(current_home) reverse=[$(adbs reverse --list | tr '\n' ' ')]"
        echo "restore: diff=[$(setting_diff system performance_mode fan_mode screen_brightness screen_brightness_mode $RETROID_KEYS)]"
    } | tee -a "$SUMMARY" >&2
    screen_off || true
}
SCREEN_GUARD=1
trap cleanup EXIT
trap 'exit 130' INT TERM

a11y_save; retroid_save
setting_save system performance_mode; setting_save system fan_mode
setting_save system screen_brightness; setting_save system screen_brightness_mode
prefs_save
echo "online.sh $STAMP device=$ANDROID_SERIAL steps=${STEPS[*]} debuggable=$(debuggable && echo yes || echo no)" >"$SUMMARY"

# ---- steps ----

start_fake() {
    [[ -n "$FAKE_PID" ]] && return 0
    python3 "$METRO_ROOT/scripts/dev/fake-sgdb.py" --port "$PORT" --log "$OUT/fake-sgdb.log" &
    FAKE_PID=$!
    sleep 1
    adbs reverse "tcp:$PORT" "tcp:$PORT" >/dev/null
    runas_sh "mkdir -p files && echo http://127.0.0.1:$PORT > files/debug-sgdb-base"
}

# Opens the LAN page and prints its URL (empty, and "nowifi" in LAN_STATE, without Wi-Fi).
lan_open() {
    # Entered with the pad (focus on the row, A), so focus restoration after B is observable.
    open_launcher_settings
    focus_text "Set up from phone" || die "cannot reach 'Set up from phone'"
    key KEYCODE_BUTTON_A
    local ui; ui="$(ui_dump 2)"
    echo "$ui" >"$OUT/lan-page.xml"
    # The address is shown as two lines: "http://<ip>:<port>/" and "<token>/".
    local base token
    base="$(grep -oE 'text="http://[0-9.]+:[0-9]+/"' <<<"$ui" | head -n 1 | sed -E 's/text="(.*)"/\1/' || true)"
    token="$(grep -oE 'text="[A-Za-z0-9_-]{16,}/"' <<<"$ui" | head -n 1 | sed -E 's/text="(.*)"/\1/' || true)"
    LAN_URL=""; [[ -n "$base" && -n "$token" ]] && LAN_URL="$base$token"
    if [[ -n "$LAN_URL" ]]; then LAN_STATE=serving
    elif grep -q 'Connect to Wi-Fi first' <<<"$ui"; then LAN_STATE=nowifi
    else LAN_STATE=unknown; fi
}

step_lan() {
    debuggable || die "lan needs the debug build"
    screen_on
    lan_open
    if [[ "$LAN_STATE" != serving ]]; then result "lan: NOT RUN (page state $LAN_STATE, Wi-Fi $(wifi_ip || echo none))"; shot lan-nowifi; return 0; fi
    shot lan-page
    # The QR code must carry the address shown in text (decoded with OpenCV when QR_PYTHON has cv2).
    local qr
    qr="$("${QR_PYTHON:-python3}" -c 'import sys, cv2; v = cv2.QRCodeDetector().detectAndDecode(cv2.imread(sys.argv[1]))[0]; print(v)' "$OUT/lan-page.png" 2>/dev/null || true)"
    if [[ -z "$qr" ]]; then result "lan: QR decode NOT RUN (no OpenCV, or nothing decoded)"
    elif [[ "$qr" == "$LAN_URL" ]]; then result "lan: QR decodes to the shown address PASS"
    else result "lan: QR decodes to '$qr', page shows '$LAN_URL' FAIL"; fi
    local hostport ip port token r
    hostport="$(sed -E 's#http://([^/]+)/.*#\1#' <<<"$LAN_URL")"; ip="${hostport%%:*}"; port="${hostport##*:}"
    token="$(sed -E 's#http://[^/]+/([^/]+)/#\1#' <<<"$LAN_URL")"
    r="$(lan_http "$ip" "$port" "GET /wrongtoken0000000000000/ HTTP/1.1\\r\\nHost: $hostport\\r\\nConnection: close\\r\\n\\r\\n")"
    echo "$r" >"$OUT/lan-wrong-token.txt"
    [[ "$r" == *"HTTP/1.1 404"* ]] && result "lan: wrong token -> 404 PASS" || result "lan: wrong token -> $(head -n1 <<<"$r") FAIL"
    r="$(lan_http "$ip" "$port" "GET /$token/ HTTP/1.1\\r\\nHost: evil.example:$port\\r\\nConnection: close\\r\\n\\r\\n")"
    [[ "$r" == *"HTTP/1.1 404"* ]] && result "lan: foreign Host -> 404 PASS" || result "lan: foreign Host -> $(head -n1 <<<"$r") FAIL"
    r="$(lan_http "$ip" "$port" "GET /$token/ HTTP/1.1\\r\\nHost: $hostport\\r\\nConnection: close\\r\\n\\r\\n")"
    echo "$r" >"$OUT/lan-get.txt"
    if [[ "$r" == *"HTTP/1.1 200"* && "$r" == *"Key saved:"* && "$r" != *"$SGDB_KEY"* ]]; then
        result "lan: right token -> 200, '$(grep -oE 'Key saved: [a-z]+' <<<"$r")', key not echoed PASS"
    else
        result "lan: right token -> $(head -n1 <<<"$r") FAIL"
    fi
    local body="key=$SGDB_KEY"
    r="$(lan_http "$ip" "$port" "POST /$token/save HTTP/1.1\\r\\nHost: $hostport\\r\\nContent-Type: application/x-www-form-urlencoded\\r\\nContent-Length: ${#body}\\r\\nConnection: close\\r\\n\\r\\n$body")"
    echo "$r" >"$OUT/lan-post.txt"
    [[ "$r" == *"HTTP/1.1 200"* && "$r" == *"Your key is on Metro"* && "$r" != *"$SGDB_KEY"* ]] \
        && result "lan: POST key -> saved PASS" || result "lan: POST key -> $(head -n1 <<<"$r") FAIL"
    shot lan-saved
    # B closes the page back to Launcher settings, with focus on the "Set up from phone" row.
    key KEYCODE_BACK
    sleep 1
    local f; f="$(focus_state "Set up from phone" "$(ui_dump 1)")"
    shot lan-after-back
    [[ "$f" == focused ]] && result "lan: B -> settings flyout, focus on 'Set up from phone' PASS" \
        || result "lan: B -> 'Set up from phone' row $f FAIL"
    key KEYCODE_BACK
    r="$(lan_http "$ip" "$port" "GET /$token/ HTTP/1.1\\r\\nHost: $hostport\\r\\n\\r\\n")"
    [[ "$r" != *"HTTP/1.1"* ]] && result "lan: after leaving -> refused PASS" || result "lan: after leaving -> answered FAIL"
    [[ -z "$(metro_listeners)" ]] && result "lan: no listening socket after leaving PASS" || result "lan: listening socket left FAIL"
}

step_art() {
    debuggable || die "art needs the debug build"
    screen_on
    if ((ART_REAL)); then
        runas rm -f files/debug-sgdb-base
        result "art: real SteamGridDB; art before: $(art_files | wc -l | tr -d ' ') files; wiping files/art"
        runas rm -rf files/art
    else
        start_fake
    fi
    if ! runas test -f no_backup/sgdb.key; then
        lan_open
        if [[ "$LAN_STATE" == serving ]]; then
            step_lan
        else
            key KEYCODE_BACK KEYCODE_BACK
            runas_sh "mkdir -p no_backup && echo $SGDB_KEY > no_backup/sgdb.key"
            result "art: key written with run-as (LAN page state $LAN_STATE)"
        fi
    fi
    # A fresh process re-reads the key and the base-URL override.
    ash am force-stop "$METRO_PKG"
    : >"$OUT/fake-sgdb.log"
    clean_home
    sleep $((ART_REAL ? 45 : 12))
    shot art-home
    if ((ART_REAL)); then
        art_files >"$OUT/art-files.txt"
        result "art: automatic: $(grep -c '\.webp' "$OUT/art-files.txt" || true) art files, $(awk '{n += $2} END {print n + 0}' "$OUT/art-files.txt") bytes ($OUT/art-files.txt)"
    else
        local searched; searched="$(awk -F'\t' '$3 ~ /^\/search\// {print $3}' "$OUT/fake-sgdb.log" | sed 's#.*/##' \
            | python3 -c 'import sys, urllib.parse; [print(urllib.parse.unquote(l.strip())) for l in sys.stdin]')"
        result "art: automatic searches: $(tr '\n' ';' <<<"$searched") images: $(grep -c '/img/' "$OUT/fake-sgdb.log" || true)"
    fi
    # Change art on the hero (a game when one was played last), or with METRO_ART_DOWN=1 on the first recent below it.
    clean_home
    [[ "${METRO_ART_DOWN:-0}" == 1 ]] && key KEYCODE_DPAD_DOWN
    open_app_menu
    if tap_text "Manage app" && tap_text "Change art"; then
        shot art-picker
        local before; before="$(grep -c '/img/' "$OUT/fake-sgdb.log" || true)"
        sleep 2
        # Tap (= A) the second thumbnail: clickable cells between the Shape row and "Use app icon".
        local cell; cell="$(python3 -c "$(cat <<'PY3'
import re, sys
s = sys.stdin.read(); b = r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
top = [int(m.group(4)) for m in re.finditer(r'text="Square"[^>]*?' + b, s)]
use = [tuple(map(int, m.groups())) for m in re.finditer(r'text="Use app icon"[^>]*?' + b, s)]
bottom = [u[1] for u in use]
cells = [tuple(map(int, m.groups())) for m in re.finditer(r'clickable="true"[^>]*?' + b, s)]
if top and bottom:
    left, right = use[0][0] - 120, use[0][0] + 600   # the menu column ("Use app icon" sits at its icon inset)
    cells = [c for c in cells if c[1] >= top[0] and c[3] <= bottom[0] and c[0] >= left and c[2] <= right]
    if cells:
        c = cells[min(1, len(cells) - 1)]; print((c[0] + c[2]) // 2, (c[1] + c[3]) // 2, len(cells))
PY3
)" <<<"$(ui_dump)")"
        result "art: picker cells (x y count): ${cell:-none}"
        [[ -n "$cell" ]] && adbs shell input tap ${cell% *}
        sleep 4
        shot art-changed
        if ((ART_REAL)); then
            result "art: Change art picked a choice; art files now: $(art_files | tr '\n' ' ')"
        else
            result "art: Change art picked a choice; image requests $before -> $(grep -c '/img/' "$OUT/fake-sgdb.log" || true)"
        fi
    else
        result "art: no 'Change art' row on the hero's menu (hero is not a game?)"
        shot art-menu
    fi
    key KEYCODE_BACK KEYCODE_BACK KEYCODE_BACK
    ((ART_REAL)) || cp "$OUT/fake-sgdb.log" "$OUT/fake-sgdb-art.log"
}
# "name bytes mtime" per file in Metro's art folder.
art_files() { { runas_sh 'stat -c "%n %s %Y" files/art/* 2>/dev/null' || true; } | tr -d '\r'; }

content_files() { { runas_sh 'stat -c "%n %Y %s" cache/content/*.json 2>/dev/null' || true; } | tr -d '\r'; }

# content_pane <R1 presses from Home> <name> <marker regex>: focuses the pane's first item and waits for the fetch;
# a pane whose marker (a section that needs no network) is not on screen is entered again once.
content_pane() {
    local try i
    for try in 1 2; do
        clean_home
        for ((i = 0; i < $1; i++)); do key KEYCODE_BUTTON_R1; done
        key KEYCODE_DPAD_DOWN
        sleep 15
        ui_dump 0 >"$OUT/$2.xml"
        grep -qE "text=\"($3)\"" "$OUT/$2.xml" && break
        log "pane $2 not reached (try $try)"
    done
    shot "$2"
}
STORE_MARK="CATEGORIES|EMULATOR UPDATES"
WHATSON_MARK="RECORDINGS|NOTIFICATIONS|VIDEOS"

# store_refresh <prefix>: walks to the Store's Refresh tile (label "Updated <n> ago" or "Refresh", see refreshLabel),
# presses it and reports whether cache/content changed.
store_refresh() {
    local f1; f1="$(content_files)"
    # Refresh in Store: the tail tile's label is "Updated <n> ago" (refreshLabel); walk right until it is on screen.
    content_pane 3 "$1-store-tail" "$STORE_MARK"
    local xy="" n
    for ((n = 0; n < 12; n++)); do
        xy="$(python3 -c 'import re,sys,html
for m in re.finditer(r"text=\"(Updated (just now|[^\"]* ago)|Refresh|Couldn.t update[^\"]*)\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", sys.stdin.read()):
    x1,y1,x2,y2 = map(int, m.groups()[-4:]); print((x1+x2)//2, (y1+y2)//2); break' <<<"$(ui_dump)")"
        [[ -n "$xy" ]] && break
        key KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT KEYCODE_DPAD_RIGHT
    done
    if [[ -n "$xy" ]]; then
        adbs shell input tap $xy; sleep 15
        [[ "$(content_files)" != "$f1" ]] && result "$1: Refresh -> refetched PASS" || result "$1: Refresh -> no refetch FAIL"
    else
        result "$1: Refresh tile not found (no 'Updated … ago' label) FAIL"
    fi
    shot "$1-store-refreshed"
}

step_content() {
    debuggable || die "content needs the debug build"
    screen_on
    local net0 net1 f0 f1
    net0="$(metro_netbytes)"
    content_pane 3 content-store "$STORE_MARK"
    content_pane 2 content-whatson "$WHATSON_MARK"
    net1="$(metro_netbytes)"
    f0="$(content_files)"
    result "content: first open rx/tx $net0 -> $net1; cached feeds: $(wc -l <<<"$f0" | tr -d ' ')"
    result "content: Store sections: $(grep -oE 'text="[A-Z][A-Z .·&]+"' "$OUT/content-store.xml" | sort -u | tr '\n' ' ')"
    result "content: What's on sections: $(grep -oE 'text="[A-Z][A-Z .·&]+"' "$OUT/content-whatson.xml" | sort -u | tr '\n' ' ')"
    # Refocus within the hour: nothing fetched (cache files unchanged, uid bytes unchanged).
    content_pane 3 content-store-again "$STORE_MARK"
    content_pane 2 content-whatson-again "$WHATSON_MARK"
    f1="$(content_files)"; net0="$(metro_netbytes)"
    # Feed fetches rewrite cache/content/*.json (fetchedMs); uid bytes also count images still loading for tiles.
    [[ -n "$f0" && "$f0" == "$f1" ]] && result "content: refocus within the hour -> 0 feed requests PASS (uid rx/tx $net1 -> $net0)" \
        || result "content: refocus within the hour -> feeds refetched FAIL (uid rx/tx $net1 -> $net0)"
    store_refresh content
    shot content-store-refreshed
    # Source off: itch.io's section collapses; back on afterwards (the prefs restore also covers it).
    open_settings_page "Online content"
    tap_text "itch.io" || true
    key KEYCODE_BACK KEYCODE_BACK KEYCODE_BACK
    content_pane 3 content-store-itch-off "$STORE_MARK"
    grep -q 'ITCH.IO' "$OUT/content-store-itch-off.xml" && result "content: itch.io off -> section still shown FAIL" \
        || result "content: itch.io off -> section collapsed PASS"
    open_settings_page "Online content"
    tap_text "itch.io" || true
    key KEYCODE_BACK KEYCODE_BACK KEYCODE_BACK
    # Open a news item (tap = A): a Custom Tab opens and B returns to Metro; then a video: YouTube, else the browser.
    local kind pat top back
    for kind in news video; do
        content_pane 2 "content-whatson-$kind" "$WHATSON_MARK"
        [[ "$kind" == news ]] && pat='(Retro Dodo|Retro Handhelds) · [^"]*' || pat='ETA PRIME · [^"]*'
        # Sections run left to right (NOTIFICATIONS, RECORDINGS, VIDEOS, NEWS, tail) and the strip scrolls with the
        # focus, so step the D-pad right through the pane's items until the wanted section is on screen.
        local xy="" i
        for i in $(seq 1 12); do
            ui_dump 0 >"$OUT/content-whatson-$kind.xml"
            xy="$(python3 -c 'import re,sys
for m in re.finditer(r"text=\"(" + sys.argv[1] + r")\"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", sys.stdin.read()):
    x1,y1,x2,y2 = map(int, m.groups()[-4:]); print((x1+x2)//2, (y1+y2)//2); break' "$pat" <"$OUT/content-whatson-$kind.xml")"
            [[ -n "$xy" ]] && break
            key KEYCODE_DPAD_RIGHT; sleep 0.7
        done
        if [[ -z "$xy" ]]; then result "content: no $kind item on screen FAIL"; continue; fi
        adbs shell input tap $xy; sleep 5
        top="$(ash dumpsys activity activities | grep -m1 -E 'topResumedActivity' | grep -oE '[a-z0-9_.]+/[A-Za-z0-9_.$]+' || true)"
        shot "content-opened-$kind"
        key KEYCODE_BACK
        # Chrome finishes the custom tab a moment after Back; poll instead of checking once.
        for i in 1 2 3 4 5 6; do
            sleep 1
            back="$(ash dumpsys activity activities | grep -m1 -E 'topResumedActivity' | grep -oE '[a-z0-9_.]+/[A-Za-z0-9_.$]+' || true)"
            [[ "$back" == "$METRO_PKG/"* ]] && break
        done
        result "content: $kind item -> ${top:-?}; B -> ${back:-?} $([[ "$back" == "$METRO_PKG/"* ]] && echo PASS || echo '(not Metro)')"
        [[ "$back" == "$METRO_PKG/"* ]] || show_metro
    done
}

# On a metered network nothing downloads by itself: focusing Store and What's on starts no feed fetch and no image
# download (uid bytes and cache/content unchanged). An explicit Refresh is allowed and fetches.
step_metered() {
    debuggable || die "metered needs the debug build"
    screen_on
    local m; m="$(ash dumpsys connectivity | grep -m1 'NetworkAgentInfo{network' | grep -oE 'NOT_METERED|SSID: "[^"]*"' | sort -u | tr '\n' ' ' || true)"
    result "metered: default network $m"
    [[ "$m" == *NOT_METERED* ]] && { result "metered: NOT RUN (the network is not metered)"; return 0; }
    local net0 net1 f0 f1
    f0="$(content_files)"; net0="$(metro_netbytes)"
    content_pane 3 metered-store "$STORE_MARK"
    content_pane 2 metered-whatson "$WHATSON_MARK"
    f1="$(content_files)"; net1="$(metro_netbytes)"
    [[ "$f0" == "$f1" && "$net0" == "$net1" ]] && result "metered: Store + What's on focused -> nothing fetched PASS (rx/tx $net0)" \
        || result "metered: automatic fetch on a metered network FAIL (rx/tx $net0 -> $net1)"
    # An explicit Refresh is the user's choice and runs on a metered network too.
    store_refresh metered
}

step_lifetime() {
    debuggable || die "lifetime needs the debug build"
    screen_on
    lan_open
    if [[ "$LAN_STATE" != serving ]]; then result "lifetime: NOT RUN (page state $LAN_STATE)"; return 0; fi
    local l; l="$(metro_listeners)"
    result "lifetime: page open, listening: ${l:-none}"
    key KEYCODE_BACK; sleep 2
    l="$(metro_listeners)"
    [[ -z "$l" ]] && result "lifetime: after B -> no listening socket PASS" || result "lifetime: after B -> $l FAIL"
    lan_open
    result "lifetime: page reopened, listening: $(metro_listeners | tr '\n' ' ')"
    press_home; sleep 2
    l="$(metro_listeners)"
    [[ -z "$l" ]] && result "lifetime: after Home -> no listening socket PASS" || result "lifetime: after Home -> $l FAIL"
    lan_open
    result "lifetime: page reopened, listening: $(metro_listeners | tr '\n' ' ')"
    adbs shell input keyevent KEYCODE_SLEEP; sleep 3
    l="$(metro_listeners)"
    [[ -z "$l" ]] && result "lifetime: after sleep -> no listening socket PASS" || result "lifetime: after sleep -> $l FAIL"
    screen_on
}

split_bounds() { ash dumpsys activity activities | grep -E 'Task id|bounds=|mBounds=' | grep -iE 'split|bounds' | head -n 20; }

step_snap() {
    screen_on
    local before_running; before_running="$(ash ps -A -o NAME | grep -E "^($(game_package "$GAME")|com.android.settings)$" || true)"
    launch_game "$GAME"; sleep 6
    show_metro; sleep 1.5
    clean_home
    tap_text "Quick settings" || die "no Quick settings tile"
    tap_text "Open side by side" || { result "snap: no 'Open side by side' row (feature off or support NONE)"; return 0; }
    shot snap-picker
    ui_dump 0 >"$OUT/snap-picker.xml"
    tap_text "Settings" || tap_text "Chrome" || die "no side app in the picker"
    sleep 5
    shot snap-split
    ash dumpsys activity service SystemUIService WMShell >"$OUT/snap-wmshell.txt" 2>&1 || true
    ash dumpsys activity activities >"$OUT/snap-activities.txt"
    result "snap: bounds $(grep -oE 'mBounds=Rect\([^)]*\)|bounds=\[[0-9,]+\]\[[0-9,]+\]' "$OUT/snap-activities.txt" | sort -u | tr '\n' ' ')"
    # Leave split: Home, then the main app from the launcher (docs/SNAP.md exit path).
    press_home; sleep 2
    launch_game "$GAME"; sleep 4
    ash dumpsys activity activities >"$OUT/snap-after.txt"
    shot snap-left
    result "snap: after Home + main start: $(grep -m1 -E 'topResumedActivity' "$OUT/snap-after.txt" | sed 's/^ *//')"
    result "snap: running before (left running): ${before_running:-none}"
    grep -q "$(game_package "$GAME")" <<<"$before_running" || ash am force-stop "$(game_package "$GAME")"
    grep -q 'com.android.settings' <<<"$before_running" || ash am force-stop com.android.settings
}

step_ingame() {
    screen_on
    show_metro; sleep 1
    # Use the online panes first, so anything they keep would show up in game.
    key KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_DPAD_DOWN; sleep 3
    key KEYCODE_BUTTON_R1 KEYCODE_DPAD_DOWN; sleep 3
    launch_game "$GAME"; sleep 15
    local pid net0 net1 l threads
    pid="$(pid_of "$METRO_PKG")"
    net0="$(metro_netbytes)"
    log "game in front for $WINDOW_S s"
    sleep "$WINDOW_S"
    net1="$(metro_netbytes)"
    l="$(metro_listeners)"
    threads="$(ash "cat /proc/$pid/task/*/comm 2>/dev/null" | sort | uniq -c | sort -rn)"
    echo "$threads" >"$OUT/ingame-threads.txt"
    result "ingame: Metro pid ${pid:-none}; rx/tx $net0 -> $net1 $([[ "$net0" == "$net1" ]] && echo PASS || echo FAIL)"
    result "ingame: listening sockets: ${l:-none} $([[ -z "$l" ]] && echo PASS || echo FAIL)"
    # 2c code runs on kotlinx Dispatchers (DefaultDispatcher-worker) and HttpURLConnection; no named 2c thread
    # may exist: Okio/OkHttp watchdogs, "Lan…", "Snap…", "Http…".
    local named; named="$(grep -iE 'okhttp|okio|lan|snap|http|content|image' <<<"$threads" || true)"
    result "ingame: 2c threads: ${named:-none} $([[ -z "$named" ]] && echo PASS || echo FAIL); threads in $OUT/ingame-threads.txt"
    show_metro; sleep 1
}

# Instances per class from an Android hprof: prints "count class" for classes under the given prefixes.
hprof_histogram() {
    python3 - "$@" <<'PY'
import struct, sys
path, prefixes = sys.argv[1], sys.argv[2:]
data = open(path, "rb").read()
p = data.index(b"\0") + 1
ids = struct.unpack(">I", data[p:p + 4])[0]; p += 12
rid = lambda o: int.from_bytes(data[o:o + ids], "big")
strings, class_name, counts = {}, {}, {}
size = {2: ids, 4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}
fixed = {0x01: 2 * ids, 0x02: ids + 8, 0x03: ids + 8, 0x04: ids + 4, 0x05: ids, 0x06: ids + 4, 0x07: ids,
         0x08: ids + 8, 0x89: ids, 0x8A: ids, 0x8B: ids, 0x8C: ids, 0x8D: ids, 0x8E: ids + 8, 0x90: ids,
         0xFE: 4 + ids, 0xFF: ids, 0xC3: None}
while p < len(data):
    tag = data[p]; length = struct.unpack(">I", data[p + 5:p + 9])[0]; body = p + 9; end = body + length
    if tag == 0x01:
        strings[rid(body)] = data[body + ids:end].decode("utf-8", "replace")
    elif tag == 0x02:
        class_name[rid(body + 4)] = strings.get(rid(body + 8 + ids), "?").replace("/", ".")
    elif tag in (0x0C, 0x1C):
        q = body
        while q < end:
            st = data[q]; q += 1
            if st in fixed and fixed[st] is not None:
                q += fixed[st]
            elif st == 0x20:
                q += 7 * ids + 8
                n = struct.unpack(">H", data[q:q + 2])[0]; q += 2
                for _ in range(n):
                    t = data[q + 2]; q += 3 + size[t]
                n = struct.unpack(">H", data[q:q + 2])[0]; q += 2
                for _ in range(n):
                    t = data[q + ids]; q += ids + 1 + size[t]
                n = struct.unpack(">H", data[q:q + 2])[0]; q += 2 + n * (ids + 1)
            elif st == 0x21:
                cid = rid(q + ids + 4); n = struct.unpack(">I", data[q + 2 * ids + 4:q + 2 * ids + 8])[0]
                counts[cid] = counts.get(cid, 0) + 1
                q += 2 * ids + 8 + n
            elif st == 0x22:
                n = struct.unpack(">I", data[q + ids + 4:q + ids + 8])[0]; q += 2 * ids + 8 + n * ids
            elif st == 0x23:
                n = struct.unpack(">I", data[q + ids + 4:q + ids + 8])[0]; t = data[q + ids + 8]
                q += ids + 9 + n * size[t]
            else:
                raise SystemExit(f"unknown heap sub-record 0x{st:02x} at {q - 1}")
    p = end
total = sum(counts.values())
print(f"# {total} instances of {len(counts)} classes")
for cid, n in sorted(counts.items(), key=lambda kv: -kv[1]):
    name = class_name.get(cid, "?")
    if any(name.startswith(x) for x in prefixes):
        print(n, name)
PY
}

step_heap() {
    debuggable || die "heap needs the debug build (am dumpheap)"
    screen_on
    local f
    for f in "Game art" "Store feeds" "News and videos" "Set up from phone" "Side by side"; do feature_set "$f" off; done
    ash am force-stop "$METRO_PKG"
    clean_home
    # Use Metro: every pane, Quick settings, the app menu and Launcher settings.
    key KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_BUTTON_R1 KEYCODE_BUTTON_L1 KEYCODE_BUTTON_L1 \
        KEYCODE_BUTTON_L1 KEYCODE_BUTTON_L1
    key KEYCODE_BUTTON_START; sleep 1; key KEYCODE_BACK
    open_launcher_settings; key KEYCODE_BACK KEYCODE_BACK
    shot heap-features-off
    local pid; pid="$(pid_of "$METRO_PKG")"
    ash am dumpheap "$pid" /data/local/tmp/metro-heap.hprof
    sleep 4
    adbs pull /data/local/tmp/metro-heap.hprof "$OUT/metro-heap.hprof" >/dev/null
    adbs shell rm -f /data/local/tmp/metro-heap.hprof
    local p=app.metro.launcher
    hprof_histogram "$OUT/metro-heap.hprof" $p.data.content. $p.data.img. $p.data.net. $p.data.art. $p.lan. \
        $p.system.snap. $p.ui.online. $p.ui.snap. $p.ui.collection.ArtPicker >"$OUT/heap-2c.txt"
    local hits; hits="$(grep -vc '^#' "$OUT/heap-2c.txt" || true)"
    result "heap: $(head -n1 "$OUT/heap-2c.txt"); 2c classes instantiated: $hits $([[ "$hits" == 0 ]] && echo PASS || echo FAIL) ($OUT/heap-2c.txt)"
    grep -v '^#' "$OUT/heap-2c.txt" | head -n 20 >&2 || true
}

# The key the lan step posts: a fake one unless METRO_SGDB_KEY is set (never printed; responses are checked for it).
SGDB_KEY="${METRO_SGDB_KEY:-fakeKey0123456789abcdef}"
for step in "${STEPS[@]}"; do
    case "$step" in
        art|lan|content|metered|lifetime|snap|ingame|heap) log "step $step"; "step_$step" ;;
        *) die "unknown step $step" ;;
    esac
done
log "summary: $SUMMARY"
exit 0
