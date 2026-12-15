#!/bin/bash
# Copies the Football mini app's files into the APK's assets/football/
# (web/ for the UI, player/ for what FootballActivity injects into the
# source's match page). The desktop's sync-football.sh builds them from the
# blendy-sports repo; this reuses its output so both apps ship the same UI.
# The copy is git-ignored. build-apk.sh runs this first.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
"$HERE/../mk-flix-desktop/sync-football.sh"
DEST="$HERE/app/src/main/assets/football"
rm -rf "$DEST"
cp -r "$HERE/../mk-flix-desktop/football" "$DEST"
echo "    copied into $DEST"
