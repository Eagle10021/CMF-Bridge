# Custom widget art, replaceable sounds, a directions screen and interface colours (modified firmware)

> [!CAUTION]
> **This changes your watch's firmware. Read all of this before you use it.**
>
> - **It can break your watch.** A firmware update that goes wrong can leave the watch stuck in safe mode or, in the
>   worst case, unable to start or connect at all. Nobody can promise a way back from every failure.
> - **It is unofficial.** It is not made, tested or supported by Nothing or CMF. Installing it may void your warranty,
>   and Nothing support cannot help you with it.
> - **CMF Watch Pro 2 only, firmware 1.0.0.73 only.** The script refuses any other input file. Never put the output
>   on a CMF Watch Pro 3, a Watch Pro (first model) or any other watch.
> - **Tested on one watch.** The package build was flashed on one Watch Pro 2 and works there. The plain theme's
>   pictures, built by the same steps, have not been flashed by anyone yet.
> - **You do this at your own risk.** The code is provided as is, without warranty, under the AGPL-3.0 (see
>   [Licence](#licence)). If you are not comfortable restoring a watch over Bluetooth from a computer, don't use it.

## What it changes

The widget screens you swipe to from the watch face draw their widgets on five background pictures stored in the
firmware's resources. This script swaps those five pictures and nothing else that you can see:

| Picture | Used by | Size |
|---|---|---|
| 1 | Every wide widget | 344×166 pill |
| 2 | Round small widgets | 166×166 circle |
| 3 | Square small widgets | 166×166 rounded square |
| 4 | Round small widgets with a coloured background (for example blood oxygen) | 166×166 circle |
| 5 | Square small widgets with a coloured background (for example contacts) | 166×166 rounded square |

The built-in **plain theme** uses dark crimson-plum backgrounds and a crimson-to-pink accent. You can also give the
script five pictures of your own.

The numbers, icons and text on the widgets are drawn by the watch on top of the picture and do not change.
Keep your pictures dark enough for white text to stay readable.

Under the hood, the output is the stock firmware with these changes:

- `bt_watch.res` (inside `res.bin`): pictures 1–5 replaced, re-encoded as 4:2:0 JPEG (the watch's decoder garbles
  4:4:4) and fitted into the same bytes as the stock pictures, so the file keeps its exact size;
- `res.bin`'s version raised from `0x49` to `0x4a`, so the watch installs the new resources;
- one byte in `app.bin`: the resource version the app expects, 73 → 74. Without it the watch starts in safe mode
  ("connect to the app to upgrade again") after the update;
- every checksum the watch checks, repaired: the app's two header sums, the `TEMP.bin` file list, and the data and
  header CRCs of both the inner `TEMP.bin` container and the outer image.

## Replaceable sounds (`--sounds`)

With `--sounds`, the build also lets CMF Bridge change the watch's sounds at any time, without another firmware
update: alarm, notifications, incoming call, reminders and find my watch. Until you send a sound, the watch plays its
stock one.

Replaced alarm and find-my-watch sounds are confirmed on a real Watch Pro 2. Notifications, calls and reminders use the
same player and have been tested on an emulated watch. **Use stock sound** in CMF Bridge goes back to the watch's own
sound.

- The watch's own sounds are `.act` files in an undocumented format, so replaced sounds do not use it. They are stored
  as IMA ADPCM (16 kHz mono, about 8 kB per second) and played by [`sound_player.c`](sound_player.c), which is added to
  the app. A missing or unreadable sound falls back to the stock one. Repeats, volume, vibration and silent mode stay
  stock.
- Sounds arrive as watch-face uploads with a reserved face id. Stock firmware refuses that id and changes nothing.
- [`sound_hooks.py`](sound_hooks.py) compiles it and adds it: about 1.7 kB after the app, plus three jumps into it and
  two entries of the notification table. Notifications get a sound slot of their
  own, which stock firmware shares with reminders.
- The ringtone preview in the watch's settings still plays the stock ringtones.

Add `--with ziglang` after `uv run` and `--sounds` at the end of the build command below.

## Directions screen (`--maps`)

With `--maps`, the watch can show turn-by-turn directions: the next turn's arrow, the distance, the street and the
arrival time. CMF Bridge reads them from Google Maps' notification and opens the screen by itself. It buzzes for each
new turn and once more just before it. The crown hides it until the next turn, and calls and alarms go over it.

Switch it on under **Directions** on the watch's card. The colours follow the phone's Material You theme, or come from
Face Studio (**Directions screen**), along with the shape behind the arrow. They travel with every message, so changing
them needs no firmware update.

Confirmed on a real Watch Pro 2.

- [`maps_screen.c`](maps_screen.c) holds the screen and describes the message. [`maps_hooks.py`](maps_hooks.py) compiles
  it and adds it after the app: about 416 kB, nearly all of it letters and arrows, which the watch reads straight from
  flash.
- The screen takes over a demo popup that nothing in the stock app opens, and its message uses a command number the
  stock app ignores.
- The letters and arrows in [`maps_assets/`](maps_assets) are drawn by [`make_maps_assets.py`](make_maps_assets.py)
  from Google Sans Flex (SIL Open Font License) and Material Symbols (Apache 2.0).

Add `--with ziglang` after `uv run` and `--maps` at the end of the build command below. It can be combined with
`--sounds`.

## Hiding apps (`--hide`)

`--hide cycles,reminder,voice-assistant,camera-remote` takes those apps out of the watch's app menu, in both the list
and the three-column layout. Up to six can be hidden; [`menu_hooks.py`](menu_hooks.py) lists the names. Their code
stays in the firmware, so this frees no space, and health tracking, widgets and pop-ups are not changed. Building again
without `--hide` brings them back. Confirmed on a real Watch Pro 2.

## Interface colours (`--theme`)

With `--theme`, the phone chooses the colours of the watch's menus, buttons and icons. CMF Bridge (**Colours** on the
watch's card) can follow the phone's Material You colours or use a colour of your own, and Face Studio
(**Watch colours**) sets each one separately. Nothing has to be flashed again to change them, and the watch keeps them
after a restart.

The stock interface uses three colours: a dark grey, a light grey and an orange. [`theme.c`](theme.c) exchanges them in
pictures as they are loaded, and where the app's own code asks for them. White text stays white, red warnings stay red,
and watch faces, widget pictures and other apps' logos are not touched; [`theme_hooks.py`](theme_hooks.py) makes the
list by looking at the colours in every picture. A picture is changed once, when it is loaded, so this does not add
work while scrolling. By instruction count, opening the app menu takes about 20 ms longer.

Add `--with ziglang` after `uv run` and `--theme` at the end of the build command below. It can be combined with the
other options. Without CMF Bridge's colours the watch looks stock. Confirmed on a real Watch Pro 2.

## What you need

- A computer with Bluetooth that [cmf-watch-utils](https://github.com/fmctools/cmf-watch-utils) supports, set up as
  in its [workspace setup](https://cmf.arnv.dev/getting-started/setup/). That project provides the firmware tools
  (`fwkit`), the stock firmware image and the Bluetooth update client this guide uses. Thank you to its authors.
- [Git LFS](https://git-lfs.com), to download the stock image.
- The watch charged, and your phone's Bluetooth off during the update.

## Build

1. Get the stock image from cmf-watch-utils and check it:

   ```bash
   cd cmf-watch-utils
   git lfs pull --include="dumps/binaries/firmware/JX402_V1.0.0.73.bin"
   sha256sum dumps/binaries/firmware/JX402_V1.0.0.73.bin
   # 30903fc8ce6db4f8860bb554366635db3d2bcbb2d43827b3b50fbbac22b59353
   ```

2. Build your firmware. From the cmf-watch-utils folder, with `CMF_BRIDGE` as the path to this repository:

   ```bash
   mkdir -p preview
   uv run --with pillow python "$CMF_BRIDGE/firmware/build_widget_firmware.py" \
       dumps/binaries/firmware/JX402_V1.0.0.73.bin widgets.bin --preview preview
   ```

   Look at the five pictures in `preview/` first. To use your own art instead, put `1.png` to `5.png` in a folder
   (sizes as in the table above; anything outside the shape is cut to black) and add `--art FOLDER`.

3. Check the file:

   ```bash
   uv run fwkit verify widgets.bin
   ```

## Flash

Follow cmf-watch-utils' guide [Flash an AOTA image](https://cmf.arnv.dev/devices/cmf-watch-pro-2/guides/ota-flash/),
with `widgets.bin` as the package. Read its [flashing risks](https://cmf.arnv.dev/devices/cmf-watch-pro-2/limitations/)
page first. The transfer takes a few minutes, and the watch restarts by itself when it has installed the update.

Then pick widgets in CMF Bridge (**Widgets** on the watch's card) and swipe from the watch face to see them.

## Going back to stock

Flash the untouched `JX402_V1.0.0.73.bin` the same way. That restores the stock pictures and versions.

If the watch shows a QR code and **"Please connect to the app to upgrade again"** after an update, it is in safe
mode. It still runs the stock update service, so flashing the stock image as above brings it back. This happened
once during development, with an earlier build that left a stale checksum, and the stock image fixed it.

## Licence

This folder is part of CMF Bridge and licensed under the [GNU AGPL-3.0](../LICENSE), which includes its
disclaimer of warranty. The stock firmware is Nothing's and is **not** in this repository: the script only changes a
copy you download yourself.

Made with an LLM. No graphics or images were generated: the plain theme's backgrounds are gradients drawn by the
script.
