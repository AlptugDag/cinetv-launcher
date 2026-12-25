#!/usr/bin/env bash
# The phone page on GitHub Pages (docs/remote): the same page the TV serves, with its paths made relative.
# Opened from the TV's QR code, it reaches the TV over a direct WebRTC link instead of the home network.
# Run before each release; GitHub Pages serves docs/ from main.
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SRC="$DIR/app/assets/remote"
[ -d "$SRC" ] || SRC="$DIR/launcher/assets/remote"
OUT="$DIR/docs/remote"
rm -rf "$OUT"
mkdir -p "$OUT/static"
cp -f "$SRC/index.html" "$OUT/index.html"
cp -f "$SRC/sw.js" "$OUT/sw.js"
for f in relay.html remote-core.mjs remote-core.test.mjs jsqr.min.js manifest.webmanifest; do
  [ -f "$SRC/$f" ] && cp -f "$SRC/$f" "$OUT/$f"
done
cp -f "$SRC/manifest.webmanifest" "$OUT/static/manifest.webmanifest"
for f in "$SRC"/*.png "$SRC"/*.jpg; do
  [ -f "$f" ] || continue
  base="$(basename "$f")"
  cp -f "$f" "$OUT/$base"
  cp -f "$f" "$OUT/static/$base"
done
for root_icon in cinetv-ios-icon-180.png cinetv-touch-icon-180.png apple-touch-icon.png apple-touch-icon-precomposed.png icon-192.png icon.png; do
  [ -f "$SRC/$root_icon" ] && cp -f "$SRC/$root_icon" "$DIR/docs/$root_icon"
done
touch "$DIR/docs/.nojekyll"
echo "docs/remote ready"
