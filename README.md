# CMF Bridge

**The CMF Watch Pro 2 without Nothing X.** CMF Bridge is an Android app built on
[Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) that does everything Nothing X does for the watch,
with no account and no data sent to Nothing. It adds watch-face installing, built-in weather and a Material 3
Expressive look. This repository also holds **Face Studio**, a watch-face editor for Linux that sends faces straight
to the phone.

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-a3243b)](LICENSE)
![Android 7+](https://img.shields.io/badge/Android-7.0%2B-a3243b)
![Watch: CMF Watch Pro 2](https://img.shields.io/badge/watch-CMF%20Watch%20Pro%202-a3243b)
[![Built on Gadgetbridge](https://img.shields.io/badge/built%20on-Gadgetbridge-a3243b)](https://gadgetbridge.org)

<p align="center">
  <img src="docs/screenshots/dashboard.png" width="200" alt="Dashboard with steps, sleep, heart rate and SpO2">
  <img src="docs/screenshots/devices.png" width="200" alt="The watch's card on the Devices tab">
  <img src="docs/screenshots/watch-faces.png" width="200" alt="Watch faces screen listing the faces on the watch">
</p>

## Contents

- [What it does](#what-it-does)
- [Screenshots](#screenshots)
- [What's in this repository](#whats-in-this-repository)
- [Getting started](#getting-started)
- [Watch faces](#watch-faces)
- [Widgets](#widgets)
- [Custom widget art](#custom-widget-art)
- [Home-screen widget](#home-screen-widget)
- [Colours](#colours)
- [Sounds](#sounds)
- [Weather](#weather)
- [Face Studio](#face-studio)
- [How face uploads work](#how-face-uploads-work)
- [Building](#building)
- [Keeping up with Gadgetbridge](#keeping-up-with-gadgetbridge)
- [Not included](#not-included)
- [Thank you, Gadgetbridge](#thank-you-gadgetbridge)
- [How this was made](#how-this-was-made)
- [Licence](#licence)

## What it does

| | |
|---|---|
| **Health** | Steps, heart rate, SpO2, stress, sleep and workouts are synced from the watch and kept on the phone. They can be shared with Health Connect. |
| **Notifications and calls** | Notifications from the apps you pick, and incoming calls, show on the watch. |
| **Watch settings** | All-day SpO2 and stress, heart-rate and SpO2 alerts, raise to wake, alarms, contacts, time format, and the rest of the watch's settings. |
| **Watch faces** | Lists the faces on the watch with pictures, and installs face files into a free slot or over a face, including one that is already custom. |
| **Weather** | Fetches weather for where the phone is and sends it to the watch every hour, when you travel, and when the watch connects. No weather app needed. |
| **Face Studio link** | Faces made in Face Studio on a computer reach the watch through the phone, over the network, without pairing again. |
| **Simpler** | Menus, settings and the watch's card show only what the Watch Pro 2 uses. Gadgetbridge's other settings are hidden, not removed. |
| **Look** | Material 3 Expressive with Material You colours, a dim rose-tinted dark theme that is easier on the eyes than pure black, and its own icon. |

Everything else Gadgetbridge offers still works. CMF Bridge installs as its own app
(`nodomain.freeyourgadget.gadgetbridge.cmf`), so it can sit next to a normal Gadgetbridge.

## Screenshots

| Dashboard | Watch card | Watch faces |
|:---:|:---:|:---:|
| <img src="docs/screenshots/dashboard.png" width="240" alt="Dashboard"> | <img src="docs/screenshots/devices.png" width="240" alt="Watch card"> | <img src="docs/screenshots/watch-faces.png" width="240" alt="Watch faces"> |
| **Colours** | **Directions** | **Sounds** |
| <img src="docs/screenshots/colours.png" width="240" alt="Choosing the colours of the watch's menus"> | <img src="docs/screenshots/directions.png" width="240" alt="Directions screen settings with a preview of the watch"> | <img src="docs/screenshots/sounds.png" width="240" alt="Replacing the watch's sounds"> |
| **Menu** | **Settings** | **Watch settings** |
| <img src="docs/screenshots/menu.png" width="240" alt="Side menu"> | <img src="docs/screenshots/settings.png" width="240" alt="Settings"> | <img src="docs/screenshots/watch-settings.png" width="240" alt="Watch settings"> |
| **About** | | |
| <img src="docs/screenshots/about.png" width="240" alt="About CMF Bridge"> | | |

**Face Studio** on Linux, editing a face built from the Endfield HUD template:

<img src="docs/screenshots/face-studio.png" alt="Face Studio editor with the watch canvas, elements and layers">

> [!CAUTION]
> **Do not flash the firmware from [`firmware/`](firmware/README.md) onto a CMF Watch 3 Pro.** It is built for the
> CMF Watch Pro 2 (firmware 1.0.0.73) only, and could leave any other watch unable to start. The app itself does
> not need modified firmware to install watch faces.

## What's in this repository

| Path | What it is |
|---|---|
| `app/src/cmf/` | CMF Bridge's own name, icon, artwork, colours and wording |
| `app/src/main/.../cmfwatchpro/` | Watch support, with CMF Bridge's additions: `FaceStudio.kt` (face list, installs, the Face Studio receiver), `CmfWeather.kt`, `CmfWatchFacesActivity.kt`, `CmfWidgets.kt` + `CmfWidgetsActivity.kt` (widget screens), `CmfWatchIcon.kt`, `CmfSounds.kt` + `CmfSoundsActivity.kt` + `CmfSoundFile.kt` (watch sounds) |
| `firmware/` | The optional firmware patcher for [widget art](#custom-widget-art) and [sounds](#sounds) |
| `face-studio/` | Face Studio, the face editor for Linux (see [Face Studio](#face-studio)) |
| `GADGETBRIDGE.md` | Gadgetbridge's own README |
| everything else | Gadgetbridge, as upstream ships it |

## Getting started

1. **Free the watch from Nothing X.** In Nothing X, remove the watch. Then, in Android's Bluetooth settings, forget
   it. The watch only talks to one app at a time.
2. **Install CMF Bridge.** Download the APK from the [releases page](https://github.com/Eagle10021/CMF-Bridge/releases/latest), or build it (see [Building](#building)), and open it.
3. **Add the watch.** Tap **+** on the Devices tab and pick the watch. CMF Bridge reads the watch's pairing key
   itself, so there is no code to type.
4. **Grant permissions.** It needs notifications, nearby devices, and location. For weather, choose "Allow all the
   time" for location.
5. **Set up your profile.** In Settings → About you, enter height, weight, birthday and goals. These feed the
   calorie and distance numbers.
6. **Optional: Health Connect.** Settings → External integrations → Health Connect settings.
7. **Optional: calls.** The watch also has a second Bluetooth link, a headset, for calls. Connect it in Android's
   Bluetooth settings if you want to answer calls on the watch.

To keep the watch connected, it helps to exempt CMF Bridge from battery optimisation.

## Watch faces

On the Devices tab, the **watch-face button** on the watch's card opens the list of faces on the watch:

- **Install a face file** puts a `.bin` face file into a free slot. When the watch is full, you pick a face to
  replace first.
- **Tap a face** to replace that one with a file.
- **Hold a face** to delete it from the watch. The watch won't delete the face on its screen, so switch faces first.
- **Refresh** updates the screen. The watch sends its full face list only when it connects, so reconnect to
  re-read it.
- The **Face Studio** card at the bottom copies the token that lets Face Studio send faces to this phone.

Stock faces show Nothing's previews, if the preview catalogue is present (see [Not included](#not-included)).
Faces from Face Studio show the picture the studio sends with them. Others show their initials.

The watch on the device card shows the face that is on the watch's screen. The watch reports it when it connects,
so a face changed on the watch itself shows after the next reconnect.

## Widgets

**Widgets** on the watch's card opens the widget screens you swipe to from the watch face. Each screen is drawn round,
in the watch's proportions:

- **Tap a widget** to pick another one and its style. Wide styles take a whole row; small ones are round or square,
  as on the watch.
- **↑ ↓** reorder screens, and **✕** removes one.
- **Send to watch** writes the layout; **Undo changes** goes back to what the watch has.

The widget ids and shapes come from the watch firmware's own widget table (firmware 1.0.0.73). Widget pictures appear
when the Nothing X app is installed on the phone (see [Not included](#not-included)).

## Custom widget art

The pictures behind the widgets are part of the watch's firmware. [`firmware/`](firmware/README.md) has a script that
builds a firmware image with new widget backgrounds, from a stock image you download yourself. **It modifies your
watch's firmware, can break the watch and is entirely at your own risk**: read [its README](firmware/README.md) in
full first.

## Home-screen widget

**Watch at a glance** is an Android widget with everything in one place: steps against your goal, distance, the latest
heart rate and today's curve, last night's sleep, blood oxygen, stress and the watch's battery.

- It has four layouts and picks one for the size you give it, from one low row to a full card.
- Tap a number to open its chart. The round buttons sync the watch and make it ring.
- The colours come from your wallpaper (Android 12 and later) and follow the dark theme.

It works in any launcher that can show Android widgets.

## Colours

**Colours** on the watch's card changes the greys and the orange of the watch's own menus, settings and apps: to match
your phone's wallpaper, to a colour you pick, or back to the original. Face Studio has the same choices. Watch faces,
photos and warnings keep their colours. This needs a firmware image built with `--theme`; see
[its README](firmware/README.md). The stock firmware ignores it.

## Sounds

**Sounds** on the watch's card replaces the watch's alarm, notification, call, reminder and find-my-watch sounds. Pick
one of the phone's sounds or any audio file, choose up to 30 seconds of it, listen, and send it. **Use stock sound**
puts the original back.

This needs a watch with the modified firmware from [`firmware/`](firmware/README.md), built with `--sounds`. A watch
without it refuses the sound and keeps its own. Alarms and find
my watch are confirmed on a real Watch Pro 2; the other sounds use the same player.

## Weather

CMF Bridge fetches weather from [Open-Meteo](https://open-meteo.com), which needs no account or key. It sends the
current conditions, a 6-day forecast and the next 24 hours to the watch. It refreshes:

- every hour,
- when the phone has moved more than 5 km, which it learns from location fixes other apps already asked for, so this
  costs no extra battery,
- when the watch connects, if the last update is more than 30 minutes old.

Before the location leaves the phone, it is rounded to two decimals (about 1 km). The place name shown on the watch
comes from Android's own geocoder. Weather apps that send weather to Gadgetbridge, such as Breezy Weather, still
work alongside it.

## Face Studio

Face Studio is a drag-and-drop editor for watch faces that runs on Linux. It is in [`face-studio/`](face-studio/README.md).
It keeps a gallery of saved faces, opens existing face files as editable copies, and sends finished faces to CMF Bridge.

### Install

1. Download `CMF_Face_Studio-x86_64.AppImage` from the [releases page](https://github.com/Eagle10021/CMF-Bridge/releases)
   (the release called "CMF Bridge + Face Studio" also has the Android app).
2. Make it executable and open it:
   ```
   chmod +x CMF_Face_Studio-x86_64.AppImage
   ./CMF_Face_Studio-x86_64.AppImage
   ```
3. The first run downloads Nothing's stock base face from the FMC project (it is not shipped here) and adds a menu entry
   with an icon. Saved faces live in `~/.local/share/face-studio`, so updating the AppImage keeps them.

It opens in its own window when the system has GTK 3 and WebKitGTK 4.1 (on Arch: `python-gobject` and
`webkit2gtk-4.1`), and in the browser otherwise. Fonts come from `/usr/share/fonts` and `~/.local/share/fonts`
(`.ttf` and `.otf` only); restart the studio after adding fonts.

### Getting a face onto the watch

**Without linking anything:** press **Download .bin**, copy the file to the phone, and add it under **Watch faces** in
CMF Bridge.

**Straight from the studio:** the phone and the computer must be on the same Wi-Fi, with CMF Bridge open and the watch
connected.

1. On the phone, open **Watch faces** in CMF Bridge and tap **Copy token** on the **Face Studio** card. Move the token
   to the computer.
2. Find the phone's IP address (Android Settings, Wi-Fi, your network). It looks like `192.168.1.23`.
3. In the studio, click **Send to watch** and keep **Phone app** selected under **Send through**.
4. Set **Phone address** to `http://` followed by the phone's IP and `:47191`, for example `http://192.168.1.23:47191`.
   Paste the token into **Phone token**.
5. Click **Load from phone**. The faces on the watch appear; if they do, the link works.
6. Pick the face to replace and press **Send**. Keep CMF Bridge open until it finishes.

If **Load from phone** fails, check the address and that both devices are on the same network (a guest network or
"AP isolation" on the router blocks it). The connection is not encrypted and is meant for a home network or a private
network such as Tailscale. Every request except `/ping` needs the token.

### Emulator preview (optional)

The AppImage does not include the **Preview in emulator** button's emulator. To add it, set up
[cmf-watch-utils](https://github.com/fmctools/cmf-watch-utils) in `~/.local/share/cmf-watch-utils` (or set
`CMF_WATCH_UTILS`). On Arch:

```
sudo pacman -S --needed git git-lfs uv glib2 pixman dtc libpulse arm-none-eabi-gdb
git lfs install
git clone https://github.com/fmctools/cmf-watch-utils ~/.local/share/cmf-watch-utils
cd ~/.local/share/cmf-watch-utils && uv sync --locked
mkdir -p runtime
base=https://github.com/fmctools/cmf-watch-utils/releases/download/emulator-v0.1.0-preview.12
for f in cmf-emulator-linux-x64 cmf-emulator-wp2-rom; do curl -L $base/$f.tar.gz | tar -xz -C runtime --strip-components 1; done
curl -L -o runtime/nand_id_all.bin https://raw.githubusercontent.com/lvgl/lv_port_actions_technology/26f51e584940d5b141cd1d09d2629d69b595f579/action_technology_sdk/zephyr/tools/prebuilt/leopard/common/bin/nand_id_all.bin
uv run cmf-watch-utils emu prepare-fixtures --fixtures fixtures --stock dumps/binaries/firmware/JX402_V1.0.0.73.bin --nand-id runtime/nand_id_all.bin --qemu runtime/qemu-system-arm --rom runtime/compat.bin --provisioner runtime --gdb arm-none-eabi-gdb
```

The preview shows a virtual Watch Pro 2 and takes about 25 seconds.

### Watch 3 Pro

Faces were made for the Watch Pro 2. The same faces display correctly on a virtual Watch 3 Pro, and the 3 Pro takes
faces over Bluetooth the same way, but CMF Bridge and Face Studio have not been tried on a real 3 Pro. **Do not flash
the firmware from [`firmware/`](firmware/README.md) onto a 3 Pro.** The app itself does not need modified firmware.

### Running from source

`face-studio/studio/app.py` opens the window and `server.py` serves the editor on `127.0.0.1:47190`. They need
cmf-watch-utils as above, and the base face in `face-studio/studio/base/Combo-366.bin`. See
[face-studio/README.md](face-studio/README.md).

### The phone's side

The phone listens on port 47191 for these requests (all but `/ping` need the token):

| Request | Does |
|---|---|
| `GET /ping` | Checks that CMF Bridge is running |
| `GET /watch-faces` | Lists the faces on the watch (JSON), with previews |
| `POST /refresh` | Asks the watch for its face list again |
| `POST /face` | Installs the face file in the body; the `X-Old-Id` header gives the face to replace, or 0 for a free slot |
| `POST /preview` | Saves a PNG picture for the face named in `X-Face-Name`, shown in the app's list |

## How face uploads work

Upstream Gadgetbridge only knows the first Watch Pro's face upload. The Watch Pro 2 needs a different start
message, and has one rule that tripped up earlier attempts:

1. `0x8052` starts the transfer. Then `0x9075` sends 13 bytes: type `3`, the id of the face to replace, the new
   face's id, and the file size (little-endian).
2. The watch asks for chunks (`0xa064`), which are sent unencrypted (`0x9064`). It then reports the result (`0xa065`).
3. `0xa055` returns the installed faces: the number of slots, then each face id.

A face's id is an FNV-1a hash of its name. **The watch refuses to replace a face with one that has the same id**
(result code `0x0a`), which is why re-sending an edited face used to fail. CMF Bridge alternates between two ids
per name, so updating a face always works.

## Building

You need JDK 21 and the Android SDK.

```sh
./gradlew assembleCmfDebug
adb install -r app/build/outputs/apk/cmf/debug/app-cmf-debug.apk
```

The `cmf` flavour is what makes it CMF Bridge. It adds network access, which upstream builds leave out, for
weather and Face Studio.

## Keeping up with Gadgetbridge

Gadgetbridge is the `upstream` remote. To pick up its fixes and new features:

```sh
git remote add upstream https://codeberg.org/Freeyourgadget/Gadgetbridge.git   # once
git fetch upstream && git merge upstream/master
```

CMF Bridge's changes are mostly in new files and the `cmf` flavour, to keep merges small.

## Not included

Nothing's own artwork stays out of git:

- **Stock face previews**: `app/src/cmf/assets/stock-faces.json` and `face-studio/studio/static/stock-faces.json`.
  Rebuild both with `face-studio/tools/make_stock_assets.py`. Without them, stock faces show by name only.
- **Face Studio's base face**: `face-studio/studio/base/`.

Saved projects and emulator runs are also kept out.

## Thank you, Gadgetbridge

CMF Bridge would not exist without [Gadgetbridge](https://gadgetbridge.org). Its community spent years
reverse-engineering watches, writing the Bluetooth code, the health database, Health Connect sync, the charts and
almost every screen in this app. That includes the CMF Watch Pro support CMF Bridge started from, and the pairing
that works without Nothing's servers. CMF Bridge is a small layer on top of that work.

Thank you to everyone who has contributed to it. They are listed in [CONTRIBUTORS.rst](CONTRIBUTORS.rst), and
Gadgetbridge's own README is in [GADGETBRIDGE.md](GADGETBRIDGE.md). If CMF Bridge is useful to you, please
[support Gadgetbridge](https://liberapay.com/Gadgetbridge/donate) and report bugs that are not specific to CMF
Bridge to them, on [Codeberg](https://codeberg.org/Freeyourgadget/Gadgetbridge).

Face Studio builds on [cmf-watch-utils](https://github.com/fmctools/cmf-watch-utils) (the watch's Bluetooth tools,
face format library and firmware emulator) and on the stock face catalogue from
[FMC](https://github.com/freethinkel/fmc). Thank you to both projects.

## How this was made

CMF Bridge and Face Studio were developed with the help of an LLM (Claude, by Anthropic), working with the project's
author on their own watch, phone and computers. The author, a computer engineering student, followed and understood the technical
side throughout, directed the work, made the decisions and tested on the real watch. The LLM did much of the investigation and wrote most of the new code.

**The author's part.** The ideas and direction came from the author, who also worked out how to fix several problems
and steered the LLM towards those fixes. Where the LLM got stuck and could not work out a fix on its own, the author
showed it how to solve the problem, often by trying things on the real watch and phone. For example:

- the project itself: custom faces for a watch its maker stopped updating, and then replacing Nothing X altogether
  so no company app tracks the watch;
- forking Gadgetbridge and building the face tools into it, instead of keeping a separate sender app, so faces no
  longer needed a fresh pairing each time;
- spotting that the face shown on the watch could be overwritten, which helped pin down the real reason uploads
  were refused (a repeated face id, not the face being on screen);
- keeping the emulated watch awake through its screen-timeout setting, and blocking Nothing's update servers so
  firmware updates cannot replace the version the faces are built for;
- what the app should feel like: Material 3 Expressive without going overboard, a dim dark theme instead of pure
  black, simpler menus, weather every hour, the crown drawn where it really is, and Affinity art dropped straight
  into Face Studio.

**The LLM's part:**

- **Backing up the watch.** Before anything was written to the watch, the LLM used cmf-watch-utils to make a full,
  verified dump of the watch's NOR flash (firmware 1.0.0.73) as a recovery backup. It did this read-only and
  skipped the NAND dump, because that mode writes to the watch. Along the way it found and patched a Linux
  Bluetooth issue in the tool (every short notification arrived twice, which corrupted transfers).
- **Working out the face format.** It ran faces on the real watch firmware in the cmf-watch-utils emulator, to learn
  how the watch draws rings, numbers, hands and picture switchers before anything went near the watch.
- **Reverse-engineering the upload.** It worked out the Watch Pro 2's face-upload messages and the installed-face
  list from the tools and from Bluetooth logs. Then it proved the rule that the watch refuses a face with the same
  id as the one it replaces, and designed the alternating-id fix.
- **Writing the code.** It wrote Face Studio (editor, face builder, importer, desktop window) and CMF Bridge's
  additions to Gadgetbridge: the Pro 2 upload, the watch-face screen, the Face Studio receiver, built-in weather, the
  theme and the branding.
- **Testing.** It built and installed test versions on the author's phone over USB, read the app's logs and took
  screenshots to check each change. Every write to the watch was confirmed by the author first.
- **Widgets and firmware.** It decoded the widget-layout messages from Bluetooth logs and read the widget table out of
  the firmware. It also built the widget-art patcher and tested packages in the cmf-watch-utils emulator. The first real
  flash, of a package that had not been through the emulator's install path, ended in safe mode, and the stock image
  restored the watch. The LLM
  then traced the cause in the emulator (a stale checksum inside the update) and fixed the patcher. The author chose
  every flash, asked for the art, delete and watch-icon features, and spotted that the first editor showed the wrong
  widgets.
- **Artwork.** The icons and the line drawing are vector shapes the LLM wrote by hand as code. No graphics or images
  were generated by an image model.

The protocol notes in this README come from that work, and are best-effort: the watch's makers have not published
them.

## Licence

CMF Bridge is not affiliated with Nothing or CMF. Like Gadgetbridge, it is licensed under the
[GNU AGPL-3.0](LICENSE).

Made with an LLM. No graphics or images were generated.
