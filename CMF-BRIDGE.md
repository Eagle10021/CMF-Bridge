# CMF Bridge

A personal build of [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) for the CMF Watch Pro 2,
used instead of Nothing X. It keeps everything Gadgetbridge does (health data, Health Connect, notifications,
settings) and adds:

- **Face Studio receiver**: faces made in `face-studio/` are sent to the phone over Tailscale and installed on the
  watch. HTTP on port 47191 with a bearer token (watch settings → Face Studio token): `POST /face` (header
  `X-Old-Id` = face to replace, 0 for a free slot), `GET /watch-faces`, `POST /refresh`.
- **Watch Pro 2 face upload**: the 13-byte init (`0x9075`) with the face id to replace, and the installed-face
  list (`0xa055`). Updates alternate between two face ids per name, since the watch refuses to replace a face
  with one that has the same id.
- **Look**: Material 3 Expressive dynamic themes, a dim rose-tinted dark theme, and its own launcher icon.

Build the `cmf` flavor (installs as `nodomain.freeyourgadget.gadgetbridge.cmf`, next to a normal Gadgetbridge):

```
./gradlew assembleCmfDebug
```

Needs JDK 21. Upstream lives in the `upstream` remote; merge it to pick up Gadgetbridge fixes.

Not included: Nothing's stock face previews (`app/src/cmf/assets/stock-faces.json`, rebuilt with
`face-studio/tools/make_stock_assets.py`). Without them the watch's stock faces show by number.

Licensed like Gadgetbridge, under the AGPL-3.0.

Made with an LLM. No graphics or images were generated.
