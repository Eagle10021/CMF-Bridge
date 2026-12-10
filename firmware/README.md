# Custom widget art (modified firmware)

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
