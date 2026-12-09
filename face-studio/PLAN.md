# CMF Watch Pro 2 face studio + phone sender

Status 2026-12-09: Endfield HUD face installed and confirmed on the real watch (main + AOD).
Next: the two projects below.

## Proven facts (firmware 1.0.0.73, all verified in the emulator and/or on the watch)

- Faces are WFDL files: header(36) + tree (TLV: tag u8, len u16 LE) + resources + header copy.
  `fwkit.wfdl` in `../cmf-watch-utils/tooling/src` parses and builds them. After editing nodes,
  call `w.sync()` and then `w.build()`. It recomputes all offsets.
- Base template: `base/Combo-366.bin` (stock). `build_face.py` and `endfield_face.py` show how to
  replace the background, add rings, number widgets and the AOD.
- Screen 466x466. Images are at most 480 px. cf=4 RGB565 (opaque), cf=5 RGB565+A8 (alpha).
- `0x21` main and `0x22` aod screens. Children: `0x86` name (64 B), `0x28` preview (270x270),
  `0x30` image, `0x60` number, `0x68` group (`0x48` frame x,y,w,h), `0x81` ring.
- Struct `0x01`: x i16, y i16, meta[14] (w u16, h u16, rgb[3] at 4..6, flags at 7, 0xff at 8,
  source id at 9, max u24 at 11..13), then the image ref (`0x61`, count u16, first offset u32,
  stride u16 x count).
- Number `0x60` = struct (11 glyphs, 0-9 and '-') + `0x40` fmt (0x82 = 2 digits zero-padded,
  0x03 = up to 3 digits). The firmware centres the digits in a group, so children's x is ignored.
- Ring `0x81` = struct (meta flags 1 = explicit RGB, 4 = accent colour) + `0x5b` spec
  (min i32, max i32, start i16, end i16 in 0.1 degrees, width u16, then bytes `010068`).
  0 degrees = 12 o'clock, clockwise.
- Source ids: 0x01 hour (follows the 12/24 setting), 0x04 hour (24h), 0x0b minute, 0x0f second,
  0x15 month, 0x17 day, 0x18 weekday (7-image picker), 0x24 battery %.
  Battery voltage is not exposed to faces.
- Emulator (Phrolova `~/cmf-watch-utils`):
  `emu run --fixtures fixtures --watch-face F --qemu runtime/qemu-system-arm --rom runtime/compat.bin --headless --seconds 22 --output runs/X`
  with `LD_LIBRARY_PATH=local-deps/root/usr/lib/x86_64-linux-gnu`. Append taps
  `t 1 40 233` / `t 0 40 233` to `runs/X/input.txt` every 3 s, or the screen sleeps. The result
  is `runs/X/frame.ppm`. To preview the AOD, copy the aod children into main.
  `--watch-face` only works with the stock NOR.
- Upload: `tools/cmf_watch.py --address <watch-mac> wf-flash --file F --old-id ID`
  replaces a slot (0 = free slot). Keys are in `tools/.watch_state.json` (private).
  BlueZ doubles short notifications; the patched dedupe in `wf_upload` handles it.
  The Watch Pro 2 omits side-loaded faces from `wf-dials`.

## Project 1: Face Studio (Linux)

- A local web app: a Python server (fwkit build + emulator over ssh) on 127.0.0.1, with a
  browser UI. Same pattern as the other local tools.
- Canvas 466x466 (round mask). Drag and drop art (crop and resize only, plus optional filters:
  line art, scanlines, vignette).
- Widget palette: big time (HH:MM number widgets), hour/minute/second rings, date, weekday,
  battery, text labels and shapes (baked into the background), corner brackets.
- Separate AOD tab: auto-generate it from the main layout (black, dimmed, line art).
- Buttons: "Preview in emulator" (Phrolova, shows frame.ppm), "Save .bin",
  "Send to phone" (POST to the phone app over Tailscale), "Send over laptop BLE" (wf-flash).
- Projects saved as JSON + assets, so faces can be re-edited.

## Project 2: Phone sender (Android, Pixel 7a)

- Kotlin + Compose, Material 3 Expressive, Material You colours (like Soundboard/Longarm).
- Small HTTP listener on the Tailscale address; accepts a face .bin with a shared token.
- BLE: port the fff1/fff2 framing, AES-CBC, CRC32, auth (authkey/sessionKey), the a055 list and
  the wf upload (init2, 3072-byte chunks, a064/a065 acks) from `cmf_watch.py`.
- UI: incoming face preview, a slot picker (which face to replace), a progress bar, a history.
- The official CMF app must be disconnected during an upload.
