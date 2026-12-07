#!/bin/bash
# Fetches every starter source (app/src/main/assets/content/starter.json) and every checkable emulator release URL
# (emulators.json) with curl, as Metro would, and reports the HTTP status, size and which image field each feed
# actually carries. Also checks that a conditional GET (If-None-Match) is answered with 304 where an ETag is sent.
# Network only; nothing touches a device. bash 3.2 compatible.
#
# Environment: SCRATCH  scratch root; output goes to $SCRATCH/feeds-smoke
#              (default ${TMPDIR:-/tmp}/metro-feeds-smoke)

set -u

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
ASSETS="$ROOT/app/src/main/assets/content"
OUT="${SCRATCH:-${TMPDIR:-/tmp}/metro-feeds-smoke}/feeds-smoke"
UA="Metro"
mkdir -p "$OUT"

# fetch <url> <outfile> [etag] → prints "<status> <bytes>"; headers go to <outfile>.h
fetch() {
    if [ -n "${3:-}" ]; then
        curl -sS -L -m 30 -A "$UA" -H "If-None-Match: $3" -D "$2.h" -o "$2" -w '%{http_code} %{size_download}' "$1" 2>/dev/null
    else
        curl -sS -L -m 30 -A "$UA" -D "$2.h" -o "$2" -w '%{http_code} %{size_download}' "$1" 2>/dev/null
    fi
}

etag_of() { grep -i '^etag:' "$1.h" 2>/dev/null | tail -1 | sed 's/^[^:]*: *//' | tr -d '\r'; }

count() { grep -o "$1" "$2" 2>/dev/null | wc -l | tr -d ' '; }

# Image fields the parser reads, in its order of preference.
image_fields() {
    f="$1"
    out=""
    n=$(count '<media:thumbnail' "$f"); [ "$n" != 0 ] && out="$out media:thumbnail=$n"
    n=$(count '<imageurl>' "$f"); [ "$n" != 0 ] && out="$out imageurl=$n"
    n=$(grep -oE '<media:content[^>]*(medium="image"|type="image/)' "$f" 2>/dev/null | wc -l | tr -d ' ')
    [ "$n" != 0 ] && out="$out media:content(image)=$n"
    n=$(grep -oE '<enclosure[^>]*type="image/' "$f" 2>/dev/null | wc -l | tr -d ' ')
    [ "$n" != 0 ] && out="$out enclosure(image)=$n"
    n=$(grep -oiE '(<|&lt;)img[^>]*src' "$f" 2>/dev/null | wc -l | tr -d ' ')
    [ "$n" != 0 ] && out="$out html-img=$n"
    [ -z "$out" ] && out=" none"
    echo "$out"
}

items() { echo $(( $(count '<item>' "$1") + $(count '<item ' "$1") + $(count '<entry>' "$1") )); }

echo "== starter sources ($(date -u +%Y-%m-%dT%H:%M:%SZ))"
grep -o '{[^}]*}' "$ASSETS/starter.json" | while read -r row; do
    id=$(echo "$row" | sed -n 's/.*"id": *"\([^"]*\)".*/\1/p')
    kind=$(echo "$row" | sed -n 's/.*"kind": *"\([^"]*\)".*/\1/p')
    url=$(echo "$row" | sed -n 's/.*"url": *"\([^"]*\)".*/\1/p')
    out="$OUT/$id"
    case "$kind" in
        RSS|YOUTUBE|ITCH)
            r=$(fetch "$url" "$out.xml")
            tag=$(etag_of "$out.xml")
            cond="no ETag"
            [ -n "$tag" ] && cond="conditional=$(fetch "$url" "$out.304" "$tag" | cut -d' ' -f1)"
            echo "$id [$kind] $url -> status ${r% *}, ${r#* } bytes, items $(items "$out.xml"), image:$(image_fields "$out.xml"), $cond"
            ;;
        FDROID|IZZY)
            r=$(fetch "${url%/}/entry.json" "$out.entry.json")
            tag=$(etag_of "$out.entry.json")
            cond="no ETag"
            [ -n "$tag" ] && cond="conditional=$(fetch "${url%/}/entry.json" "$out.304" "$tag" | cut -d' ' -f1)"
            smallest=$(grep -oE '"size": *[0-9]+, *"numPackages"' "$out.entry.json" | grep -oE '[0-9]+' | sort -n | head -1)
            echo "$id [$kind] ${url%/}/entry.json -> status ${r% *}, ${r#* } bytes, smallest diff ${smallest:-?} bytes, $cond"
            ;;
        EMU_UPDATES)
            echo "$id [$kind] release sources from emulators.json:"
            grep -o '{[^}]*}' "$ASSETS/emulators.json" | while read -r e; do
                pkg=$(echo "$e" | sed -n 's/.*"pkg": *"\([^"]*\)".*/\1/p')
                ekind=$(echo "$e" | sed -n 's/.*"kind": *"\([^"]*\)".*/\1/p')
                case "$ekind" in
                    github) rurl="https://github.com/$(echo "$e" | sed -n 's/.*"repo": *"\([^"]*\)".*/\1/p')/releases.atom" ;;
                    eden) rurl=$(echo "$e" | sed -n 's/.*"url": *"\([^"]*\)".*/\1/p') ;;
                    *) continue ;;
                esac
                rr=$(fetch "$rurl" "$OUT/emu-$pkg")
                tag=$(etag_of "$OUT/emu-$pkg")
                cond="no ETag"
                [ -n "$tag" ] && cond="conditional=$(fetch "$rurl" "$OUT/emu-$pkg.304" "$tag" | cut -d' ' -f1)"
                if [ "$ekind" = github ]; then
                    newest=$(grep -o '/releases/tag/[^"]*' "$OUT/emu-$pkg" | head -1 | sed 's#/releases/tag/##')
                    upd=$(grep -o '<updated>[^<]*' "$OUT/emu-$pkg" | sed -n 2p | sed 's/<updated>//')
                else
                    newest=$(grep -o '"tag_name": *"[^"]*"' "$OUT/emu-$pkg" | sed 's/.*: *"//; s/"$//')
                    upd=$(grep -o '"published_at": *"[^"]*"' "$OUT/emu-$pkg" | sed 's/.*: *"//; s/"$//')
                fi
                echo "  $pkg $rurl -> status ${rr% *}, newest ${newest:-none} ${upd:-}, $cond"
            done
            ;;
        *)
            echo "$id [$kind] unknown kind"
            ;;
    esac
done
echo "== files in $OUT"
