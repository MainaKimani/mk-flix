#!/bin/bash
# Builds the Football mini app's UI (Blendy Sports' React UI, in
# ~/dev/blendy-sports) and copies what this app serves into football/:
#   football/web/     the UI (blendy-sports-desktop, `vite build`)
#   football/player/  player.css, player-bridge.js and blocked-hosts.txt, which
#                     football.js injects into the source's match page
# Run it before `npm start` or a release build. The copies are git-ignored:
# the code lives in the blendy-sports repo, never edit it here.
#
#   ./sync-football.sh                 # sibling checkout ../../blendy-sports
#   SPORTS=/path/to/blendy-sports ./sync-football.sh
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SPORTS="${SPORTS:-$HERE/../../blendy-sports}"
UI="$SPORTS/blendy-sports-desktop"
OUT="$HERE/football"

[ -d "$UI/src" ] || { echo "No Blendy Sports UI at $UI (set SPORTS=...)" >&2; exit 1; }

echo "==> build the UI ($UI)"
(cd "$UI" && npx vite build --logLevel warn)

echo "==> copy into $OUT"
rm -rf "$OUT"
mkdir -p "$OUT/player"
cp -r "$UI/dist" "$OUT/web"
cp "$UI/electron/player.css" "$UI/electron/player-bridge.js" "$UI/electron/blocked-hosts.txt" "$OUT/player/"
echo "    from blendy-sports $(git -C "$SPORTS" rev-parse --short HEAD 2>/dev/null || echo '?')$(git -C "$SPORTS" diff --quiet 2>/dev/null || echo ' (uncommitted changes)')"
echo "    web: $(find "$OUT/web" -type f | wc -l) files, player: $(ls "$OUT/player" | wc -l) files"
