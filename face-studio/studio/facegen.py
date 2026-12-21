"""Builds a CMF Watch Pro 2 face (.bin) from a layout description.

The browser bakes every static element (art, shapes, labels) into one 466x466
background per screen. Live elements are widgets the firmware draws:

    {"type": "number",  "source": "hour", "x": 120, "y": 236, "digit_w": 50, "digit_h": 80,
     "size": 76, "font": "...ttf", "color": "#ffe13a", "digits": 2}
    {"type": "weekday", "x": 180, "y": 366, "w": 106, "h": 32, "size": 22, "color": "#ffe13a",
     "labels": ["SUN", ...]}
    {"type": "ring",    "source": "minute", "x": 9, "y": 9, "d": 448, "start": 180, "end": 360,
     "width": 16, "color": "#eef0f2"}

layout = {"name": str, "main": {"background": PNG bytes, "widgets": [...]},
          "aod": {"background": PNG bytes, "widgets": [...]} or None}
"""
import io
import os
import struct
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
FWKIT = Path(os.environ.get("CMF_WATCH_UTILS") or Path.home() / ".local/share/cmf-watch-utils") / "tooling/src"
sys.path.insert(0, str(FWKIT))
from fwkit import wfdl  # noqa: E402
from PIL import Image, ImageDraw, ImageFont  # noqa: E402

SIZE = 466
BASE = Path(os.environ.get("FACE_STUDIO_DATA") or HERE) / "base" / "Combo-366.bin"
DEFAULT_FONT = "/usr/share/fonts/noto/NotoSans-Bold.ttf"

SOURCES = {
    "hour": (0x01, 24), "hour12": (0x01, 12), "hour24": (0x04, 24), "minute": (0x0B, 60), "second": (0x0F, 60),
    "month": (0x15, 12), "day": (0x17, 31), "weekday": (0x18, 7), "battery": (0x24, 100),
}
WEEKDAYS = ["SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"]
# hand angle sources (second 0x12 sweeps smoothly); every stock hand declares max 60
HAND_SOURCES = {"hour": 0x0A, "minute": 0x0E, "second": 0x12, "second_tick": 0x0F}
# picture switchers: the firmware shows images[value % count]
PICK_SOURCES = {"weekday": (0x18, 7), "month": (0x15, 12), "ampm": (0x13, 2), "hour": (0x01, 12)}


def data_image(url):
    import base64
    return Image.open(io.BytesIO(base64.b64decode(url.split(",", 1)[-1]))).convert("RGBA")


def has_alpha(img):
    return img.getchannel("A").getextrema()[0] < 255


def rgb(hexstr):
    h = hexstr.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def resource(img, cf):
    img = img.convert("RGBA" if cf == 5 else "RGB").convert("RGBA")
    raw = wfdl.encode_pixels(img.tobytes(), cf, img.width, img.height)
    return wfdl.Resource(cf, img.width, img.height, wfdl.lz4.compress(raw))


def glyph(text, w, h, size, color, font, opacity=1.0):
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    f = ImageFont.truetype(font or DEFAULT_FONT, size)
    d = ImageDraw.Draw(im)
    l, t, r, b = d.textbbox((0, 0), text, font=f)
    d.text(((w - (r - l)) / 2 - l, (h - (b - t)) / 2 - t), text, font=f, fill=rgb(color) + (round(255 * opacity),))
    return im


def node(tag, value=b"", children=None, ref=None):
    n = wfdl.Node(tag, bytes(value), children=children, ref=ref)
    if children:
        n.value = b"".join(bytes([c.tag]) + struct.pack("<H", len(c.value)) + c.value for c in children)
    return n


def meta(w, h, source=0, maximum=0, color=None, flags=0):
    m = bytearray(14)
    struct.pack_into("<HH", m, 0, w, h)
    if color is not None:
        m[4:7] = bytes(rgb(color))
        m[7] = flags
        m[8] = 0xFF
    m[9] = source
    m[11:14] = maximum.to_bytes(3, "little")
    return bytes(m)


def image_struct(res, images, x, y, m):
    first = len(res)
    res.extend(images)
    count = len(images)
    value = struct.pack("<hh", x, y) + m + bytes([0x61]) + struct.pack("<HI", count, 0) + bytes(2 * count)
    return node(0x01, value, ref=wfdl.Ref(18, 0x61, list(range(first, first + count))))


def build_widget(wd, res):
    kind = wd["type"]
    if kind == "number":
        source, maximum = SOURCES[wd["source"]]
        dw, dh, digits = wd.get("digit_w", 40), wd.get("digit_h", 64), wd.get("digits", 2)
        imgs = [resource(glyph(c, dw, dh, wd.get("size", 56), wd.get("color", "#ffffff"), wd.get("font"), wd.get("opacity", 1)), 5)
                for c in "0123456789-"]
        st = image_struct(res, imgs, wd["x"], wd["y"], meta(digits * dw + 4, dh, source, maximum))
        fmt = 0x80 | digits if wd.get("pad", True) else digits
        return node(0x60, children=[st, node(0x40, bytes([fmt]))])
    if kind == "weekday":
        w, h = wd.get("w", 106), wd.get("h", 32)
        labels = wd.get("labels") or WEEKDAYS
        imgs = [resource(glyph(t, w, h, wd.get("size", 22), wd.get("color", "#ffffff"), wd.get("font"), wd.get("opacity", 1)), 5)
                for t in labels]
        return node(0x30, children=[image_struct(res, imgs, wd["x"], wd["y"], meta(w, h, 0x18, 7))])
    if kind == "ring":
        source, maximum = SOURCES[wd["source"]]
        d = wd["d"]
        sv = struct.pack("<hh", wd["x"], wd["y"]) + meta(d, d, source, maximum * 1000 if maximum < 1000 else maximum,
                                                         wd.get("color", "#ffffff"), 0x01) + b"\0\0"
        spec = struct.pack("<iihhH", 0, maximum, int(wd["start"] * 10), int(wd["end"] * 10), wd.get("width", 12))
        return node(0x81, children=[node(0x01, sv), node(0x5B, spec + bytes.fromhex("010068"))])
    if kind == "hand":
        img = data_image(wd["image"])
        px, py = int(wd["px"]), int(wd["py"])
        x, y = round(wd.get("cx", SIZE / 2) - px), round(wd.get("cy", SIZE / 2) - py)
        st = image_struct(res, [resource(img, 5)], x, y, meta(0, 0, HAND_SOURCES[wd["source"]], 60))
        return node(0x70, children=[st, node(0x05, struct.pack("<BHH", 1, px, py))])
    if kind == "pictures":
        source, count = PICK_SOURCES[wd["source"]]
        w, h = int(wd["w"]), int(wd["h"])
        imgs = [data_image(u).resize((w, h)) if u else Image.new("RGBA", (w, h)) for u in wd["images"][:count]]
        imgs += [Image.new("RGBA", (w, h))] * (count - len(imgs))
        cf = 5 if any(has_alpha(i) for i in imgs) else 4
        return node(0x30, children=[image_struct(res, [resource(i, cf) for i in imgs], wd["x"], wd["y"], meta(w, h, source, count))])
    raise ValueError("unknown widget type %r" % kind)


def _pv_prefix():
    base = wfdl.parse(BASE.read_bytes())
    pv = next(n for n in base.nodes() if n.tag == 0x08)
    return pv.value[:5]


PV_PREFIX = _pv_prefix()


def screen(tag, spec, res, name_node=None):
    bg = Image.open(io.BytesIO(spec["background"])).convert("RGB").resize((SIZE, SIZE))
    preview = image_struct(res, [resource(bg.resize((270, 270), Image.LANCZOS), 4)], 0, 0, b"")
    preview = node(0x08, PV_PREFIX + preview.value[4:], ref=wfdl.Ref(5, 0x61, preview.ref.images))
    kids = [name_node] if name_node else []
    kids.append(node(0x28, children=[preview]))
    kids.append(node(0x30, children=[image_struct(res, [resource(bg, 4)], 0, 0, meta(SIZE, SIZE))]))
    kids.extend(build_widget(w, res) for w in spec.get("widgets", []))
    return node(tag, children=kids)


def build(layout):
    base = wfdl.parse(BASE.read_bytes())
    name = layout.get("name", "Custom")[:15].encode()
    hdr = bytearray(base.header)
    hdr[8:0x17] = name.ljust(15, b"\0")
    res = []
    tree = [screen(0x21, layout["main"], res, node(0x86, name.ljust(64, b"\0")))]
    if layout.get("aod"):
        tree.append(screen(0x22, layout["aod"], res))
    w = wfdl.Watchface(bytes(hdr), tree, b"", res)
    blob = w.build()
    wfdl.parse(blob)
    return blob
