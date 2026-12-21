# CMF Face Studio

Custom watch faces for the CMF Watch Pro 2 (firmware 1.0.0.73).

- **studio/**: a drag-and-drop face editor for Linux, served on `127.0.0.1:47190`. It previews faces on the real
  watch firmware in an emulator, keeps a gallery of saved faces, and can open existing face files as editable copies.
- Faces reach the watch through CMF Bridge (the Android app in this repository), which receives them from the
  studio over Tailscale and installs them over Bluetooth, along with a picture for the app's face list. The
  earlier Face Sender app was replaced by it.
- **tools/**: helpers, such as building the stock face catalogue.

## AppImage

`tools/build_appimage.sh` builds a single-file `CMF_Face_Studio-x86_64.AppImage`. On first run it downloads the stock
base face from the FMC project and adds a menu entry. Saved work goes in `~/.local/share/face-studio`. It does not
include the emulator preview. It uses the system's GTK 3 and WebKitGTK 4.1 for its own window, or the browser if those
are missing.

## Running the studio

```
cd studio
uv run --project ~/.local/share/cmf-watch-utils python server.py
```

Needs [cmf-watch-utils](https://github.com/fmctools/cmf-watch-utils) in `~/.local/share/cmf-watch-utils` (or set
`CMF_WATCH_UTILS` to its folder), its emulator runtime for previews, and a stock base face in
`studio/base/` (not included: it is Nothing's file). Local settings live in `~/.config/face-studio/config.json`
(`watch_address`, `nextdns_profile`); the NextDNS key sits beside it in `nextdns.key`.

Not included: Nothing's stock face previews (`stock-faces.json`, rebuilt with `tools/make_stock_assets.py`),
saved projects and emulator runs.

Made with an LLM. No graphics or images were generated.
