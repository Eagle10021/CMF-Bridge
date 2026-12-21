#!/bin/sh
# Builds CMF_Face_Studio-x86_64.AppImage in face-studio/dist/.
# Needs git, uv, a cmf-watch-utils checkout (CMF_WATCH_UTILS) and appimagetool (APPIMAGETOOL).
set -eu
ROOT=$(cd "$(dirname "$0")/.." && pwd)
UTILS=${CMF_WATCH_UTILS:-$HOME/.local/share/cmf-watch-utils}
TOOL=${APPIMAGETOOL:-appimagetool}
UV=$(command -v uv || echo "$HOME/.local/bin/uv")
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
APP=$WORK/AppDir
mkdir -p "$APP/studio" "$ROOT/dist"

# A relocatable Python with the face format library and Pillow.
"$UV" python install 3.12 --install-dir "$WORK/pythons" --no-bin
mv "$(find "$WORK/pythons" -mindepth 1 -maxdepth 1 -type d -name 'cpython-*')" "$APP/python"
"$UV" pip install --python "$APP/python/bin/python3" --break-system-packages "$UTILS/tooling"

# Only files tracked by git: no saved projects, base face or stock artwork.
(cd "$ROOT/studio" && git ls-files . | while read -r f; do mkdir -p "$APP/studio/$(dirname "$f")"; cp "$f" "$APP/studio/$f"; done)
cp "$ROOT/packaging/AppRun" "$ROOT/packaging/fetch_base.py" "$ROOT/packaging/cmf-face-studio.desktop" "$APP/"
cp "$ROOT/studio/static/icon.svg" "$APP/cmf-face-studio.svg"
cp "$ROOT/../LICENSE" "$APP/"
chmod +x "$APP/AppRun"
find "$APP" -name __pycache__ -type d -exec rm -rf {} +

ARCH=x86_64 "$TOOL" "$APP" "$ROOT/dist/CMF_Face_Studio-x86_64.AppImage"
