"""Builds CMF Watch Pro 2 firmware with custom widget backgrounds.

Input is the stock firmware image JX402_V1.0.0.73.bin (checked by SHA-256; nothing else is
accepted). Output is the same image with only these changes:

  * bt_watch.res in res.bin: the five widget background pictures (PIC1-5) are replaced with
    new art of the same byte span, so the resource file keeps its stock size;
  * res.bin's version in ota.xml goes from 0x49 to 0x4a, so the watch installs it;
  * app.bin: the res.bin version it expects (one byte) goes from 73 to 74, otherwise the watch
    starts in safe mode after the update;
  * every checksum layer is repaired: the app's ACTH sums, TEMP.bin's ota.xml entry, and the
    data and header CRCs of both the nested TEMP.bin container and the outer image.

With --sounds the app also gets a small sound player (sound_hooks.py, sound_player.c) that lets
CMF Bridge replace the alarm, message, call, reminder and find-my-watch sounds at any time,
without flashing again. With --maps it gets a directions screen (maps_hooks.py, maps_screen.c)
that CMF Bridge fills while a navigation app is running. With --theme the phone can choose the
interface's colours (theme_hooks.py, theme.c).

Requires fwkit from cmf-watch-utils (https://github.com/fmctools/cmf-watch-utils) and Pillow;
--sounds, --maps and --theme also need the ziglang package (a C compiler).

usage:
  uv run --project CMF_WATCH_UTILS --with pillow python build_widget_firmware.py \\
      STOCK.bin OUT.bin [--art DIR] [--res BT_WATCH.res] [--preview DIR] [--sounds] [--maps] [--hide APP,APP] [--theme]

  --art DIR      1.png ... 5.png to use instead of the built-in plain theme
                 (1 wide pill 344x166, 2 grey circle, 3 grey square, 4 red circle, 5 red square,
                 166x166 each; anything outside the shape is cut to black)
  --res FILE     a finished bt_watch.res of the stock size, used as is
  --preview DIR  saves the five backgrounds as PNG files to look at before flashing
  --sounds       adds the replaceable-sound hooks (add --with ziglang to the command)
  --maps         adds the directions screen (add --with ziglang to the command)
  --hide LIST    hides up to 6 apps from the watch's app menu (menu_hooks.py has the names)
  --theme        lets the phone choose the interface's colours (add --with ziglang to the command)
"""
import argparse
import hashlib
import io
import struct
import sys

from PIL import Image as PILImage, ImageDraw

from fwkit import aota, picres, sdfs
from fwkit.image import Image

STOCK_SHA256 = "30903fc8ce6db4f8860bb554366635db3d2bcbb2d43827b3b50fbbac22b59353"
RES_A_PARTITION = 0xA00000          # res.bin partition on the watch's NOR flash: 10 MiB
APP_RES_VERSION = 0x1EAF1C          # app.bin offset of the res.bin version the app expects
STOCK_RES_VERSION, NEW_RES_VERSION = 0x49, 0x4A

SHAPES = {1: (344, 166, "pill"), 2: (166, 166, "circle"), 3: (166, 166, "square"),
          4: (166, 166, "circle"), 5: (166, 166, "square")}

# Plain theme: dark crimson-plum bases keep the watch's white numbers readable; the
# accent shapes (the watch's "red" widgets) run from crimson into pink.
BASE = ((0x2A, 0x12, 0x1E), (0x4A, 0x18, 0x2E))
ACCENT = ((0xA8, 0x1C, 0x3C), (0xE0, 0x6A, 0x8A))


# ---- art ---------------------------------------------------------------------------------

def mask(w, h, shape):
    m = PILImage.new("L", (w * 4, h * 4), 0)
    d = ImageDraw.Draw(m)
    if shape == "pill":
        d.rounded_rectangle((0, 0, w * 4 - 1, h * 4 - 1), radius=h * 2, fill=255)
    elif shape == "circle":
        d.ellipse((0, 0, w * 4 - 1, h * 4 - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, w * 4 - 1, h * 4 - 1), radius=int(w * 4 * 0.2), fill=255)
    return m.resize((w, h), PILImage.LANCZOS)


def gradient(w, h, a, b):
    g = PILImage.new("RGB", (w, h))
    px = g.load()
    for y in range(h):
        for x in range(w):
            t = min(1.0, max(0.0, 0.65 * x / w + 0.35 * y / h))
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return g


def cut(img, shape):
    w, h = img.size
    out = PILImage.new("RGB", (w, h), (0, 0, 0))
    out.paste(img, (0, 0), mask(w, h, shape))
    return out


def plain_theme():
    return {k: cut(gradient(w, h, *(ACCENT if k in (4, 5) else BASE)), s) for k, (w, h, s) in SHAPES.items()}


def art_from(folder):
    art = {}
    for k, (w, h, s) in SHAPES.items():
        img = PILImage.open(f"{folder}/{k}.png").convert("RGB")
        if img.size != (w, h):
            img = img.resize((w, h), PILImage.LANCZOS)
        art[k] = cut(img, s)
    return art


def jpeg_body(img, quality, pad_to=None):
    """Picture body as the watch stores it. The watch's decoder needs 4:2:0 JPEG."""
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=quality, subsampling=2)
    jpeg = buf.getvalue()
    body = (b"JPEG" + struct.pack("<5H", img.width, img.height, img.width, img.height, 1)
            + struct.pack("<HH", 18, len(jpeg)) + jpeg)
    if pad_to is not None:
        assert len(body) <= pad_to
        body += bytes(pad_to - len(body))
    return body


def themed_res(stock_res, art):
    """bt_watch.res with PIC1-5 replaced; JPEG quality is lowered until the five fit the stock span."""
    res = picres.parse(stock_res)
    span = sum(picres.align4(4 + len(res.get(k).body)) for k in range(1, 6))
    for q in range(90, 20, -2):
        bodies = {k: jpeg_body(img, q) for k, img in art.items()}
        for k in (1, 2, 3, 4):
            bodies[k] += bytes(-len(bodies[k]) % 4)
        used = sum(4 + len(bodies[k]) for k in (1, 2, 3, 4))
        if used + 4 + len(bodies[5]) <= span:
            bodies[5] = jpeg_body(art[5], q, pad_to=span - used - 4)
            break
    else:
        raise SystemExit("the pictures do not fit in the stock space even at low quality")
    for k in range(1, 6):
        res.get(k).body = bodies[k]
    new = picres.build(res)
    assert len(new) == len(stock_res)
    print(f"widget art: JPEG quality {q}")
    return new


# ---- checksums ---------------------------------------------------------------------------

def _sum32(b):
    b = b + bytes(-len(b) % 4)
    return sum(struct.unpack(f"<{len(b) // 4}I", b)) & 0xFFFFFFFF


_FORMS = {"v": lambda v: v, "not": lambda v: ~v & 0xFFFFFFFF, "neg": lambda v: -v & 0xFFFFFFFF}


def _acth(d):
    size, c1c, c20, hsz = struct.unpack_from("<IIIH", d, 0x18)
    h = bytearray(d[:hsz]); h[0x20:0x24] = bytes(4)
    return _sum32(bytes(d[hsz:hsz + size])), c1c, _sum32(bytes(h)), c20


def acth_fix(app, stock_app):
    """Repairs app.bin's ACTH header sums (0x1c body, 0x20 header) in the form the stock app uses."""
    sb, c1c, sh, c20 = _acth(stock_app)
    f1 = next(f for f in _FORMS.values() if f(sb) == c1c)
    f2 = next(f for f in _FORMS.values() if f(sh) == c20)
    d = bytearray(app)
    struct.pack_into("<I", d, 0x1C, f1(_acth(d)[0]))
    struct.pack_into("<I", d, 0x20, f2(_acth(d)[2]))
    b, c1c, h, c20 = _acth(d)
    assert f1(b) == c1c and f2(h) == c20
    return bytes(d)


def seal(container):
    """Recomputes an AOTA container's data CRC (0x18) and header CRC; fwkit's builder keeps the
    data CRC of the original header, and the watch's installer rejects a stale one."""
    d = bytearray(container)
    s = struct.unpack_from("<H", d, 0x12)[0]
    e = struct.unpack_from("<I", d, 0x14)[0]
    struct.pack_into("<I", d, 0x18, aota.crc32(d[s:e]))
    h = bytearray(d[:aota.HDR_SIZE]); aota.fix_header(h); d[:aota.HDR_SIZE] = h
    return bytes(d)


def data_crc_ok(blob):
    s = struct.unpack_from("<H", blob, 0x12)[0]
    e, crc = struct.unpack_from("<II", blob, 0x14)
    return aota.crc32(blob[s:e]) == crc


# ---- package -----------------------------------------------------------------------------

def replace_app(img, app):
    raw = img.decompressed("TEMP.bin")
    hdr, ents = aota.parse(raw)
    xml = ents[0].stored(raw)
    parts = [(e.name, e.stored(raw)) for e in ents if e.name != "ota.xml"]
    pmap = dict(parts); pmap["app.bin"] = app
    xml = aota.xml_set(xml, {"app.bin": {"file_size": len(app), "orig_size": len(app), "checksum": aota.crc32(app)}})
    agps = raw[aota.agps_offset(hdr):]
    img.set_decompressed("TEMP.bin", seal(aota.build(hdr, xml, [(n, pmap[n]) for n, _ in parts], agps)))


def set_res_version(img):
    xml = img.xml.decode()
    old, new = f"<version>{STOCK_RES_VERSION:#x}</version>", f"<version>{NEW_RES_VERSION:#x}</version>"
    i = xml.index("<file_name>res.bin</file_name>")
    j = xml.index(old, i)
    assert j - i < 200, "res.bin entry layout not as expected"
    img.xml = (xml[:j] + new + xml[j + len(old):]).encode()


def build(stock_path, out_path, res_bytes, sounds=False, maps=False, hide=(), theme=False):
    img = Image.open(stock_path)
    old = img.decompressed("res.bin")
    files = sdfs.unpack(old)
    assert len(res_bytes) == len(files["bt_watch.res"]), "bt_watch.res must keep the stock size"
    files["bt_watch.res"] = res_bytes
    raw = sdfs.pack(list(files.items()))
    assert len(raw) <= len(old) <= RES_A_PARTITION
    img.set_decompressed("res.bin", raw)
    set_res_version(img)

    stock_app = img.app_image()
    assert stock_app[APP_RES_VERSION] == STOCK_RES_VERSION, "unexpected app.bin"
    app = bytearray(stock_app)
    app[APP_RES_VERSION] = NEW_RES_VERSION
    if sounds:
        import sound_hooks
        app = sound_hooks.add_sounds(app)
    if maps:
        import maps_hooks
        app = maps_hooks.add_maps(app)
    if hide:
        import menu_hooks
        app = menu_hooks.hide_apps(app, hide)
    if theme:
        import theme_hooks
        app = theme_hooks.add_theme(app, res_bytes)
    app = acth_fix(bytes(app), stock_app)
    replace_app(img, app)
    img.save(out_path)
    with open(out_path, "rb") as f:
        sealed = seal(f.read())
    with open(out_path, "wb") as f:
        f.write(sealed)

    # Read the result back and check every layer the watch checks.
    chk = Image.open(out_path)
    assert chk.app_image() == app
    assert sdfs.unpack(chk.decompressed("res.bin"))["bt_watch.res"] == res_bytes
    assert data_crc_ok(sealed) and data_crc_ok(chk.decompressed("TEMP.bin")), "stale AOTA data CRC"
    changed = sum(x != y for x, y in zip(app, stock_app))
    print(f"app.bin: {changed} stock bytes changed, {len(app) - len(stock_app)} added; res.bin version {NEW_RES_VERSION:#x}")


def main():
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    p.add_argument("stock"); p.add_argument("out")
    p.add_argument("--art"); p.add_argument("--res"); p.add_argument("--preview")
    p.add_argument("--sounds", action="store_true"); p.add_argument("--maps", action="store_true")
    p.add_argument("--hide", default=""); p.add_argument("--theme", action="store_true")
    a = p.parse_args()

    with open(a.stock, "rb") as f:
        digest = hashlib.sha256(f.read()).hexdigest()
    if digest != STOCK_SHA256:
        sys.exit("This is not the stock JX402_V1.0.0.73.bin (SHA-256 differs). Nothing was written.")

    stock_res = sdfs.unpack(Image.open(a.stock).decompressed("res.bin"))["bt_watch.res"]
    if a.res:
        with open(a.res, "rb") as f:
            res_bytes = f.read()
    else:
        art = art_from(a.art) if a.art else plain_theme()
        if a.preview:
            for k, img in art.items():
                img.save(f"{a.preview}/widget{k}.png")
        res_bytes = themed_res(stock_res, art)
    build(a.stock, a.out, res_bytes, a.sounds, a.maps, [n.strip() for n in a.hide.split(",") if n.strip()], a.theme)
    print(f"wrote {a.out}")


if __name__ == "__main__":
    main()
