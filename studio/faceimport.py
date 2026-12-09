"""Turns a watch-face file back into an editable Face Studio project.

The background image becomes a wallpaper layer; number, weekday and ring widgets
become live layers again. Widget types the studio can't edit (hands, image pickers)
stay baked into nothing and are listed in the returned notes.
"""
import base64
import io
import struct
import uuid

from fwkit import wfdl
from PIL import Image

SIZE = 466
DEFAULT_FONT = "/usr/share/fonts/noto/NotoSans-Bold.ttf"
HANDS = {0x0A: "hour", 0x70: "hour", 0x0E: "minute", 0x71: "minute", 0x0F: "second", 0x12: "second", 0x72: "second"}
PICKS = {0x18: ("weekday", 7), 0x15: ("month", 12), 0x16: ("month", 12), 0x13: ("ampm", 2), 0x01: ("hour", 12)}
SOURCES = {0x01: "hour", 0x04: "hour24", 0x0B: "minute", 0x0F: "second", 0x15: "month", 0x17: "day", 0x24: "battery"}


def uid():
    return uuid.uuid4().hex[:7]


def png_url(img):
    buf = io.BytesIO()
    img.save(buf, "PNG")
    return "data:image/png;base64," + base64.b64encode(buf.getvalue()).decode()


def glyph_style(w, index):
    gw, gh, rgba = w.decode_rgba(index)
    im = Image.frombytes("RGBA", (gw, gh), rgba)
    px = [p for p in im.getdata() if p[3] > 128]
    if not px:
        return "#ffffff", 1.0
    r, g, b = (sum(p[i] for p in px) // len(px) for i in range(3))
    alpha = max(p[3] for p in px) / 255
    return "#%02x%02x%02x" % (r, g, b), round(alpha, 2)


def struct_fields(n):
    v = n.value
    x, y = struct.unpack_from("<hh", v, 0)
    w, h = struct.unpack_from("<HH", v, 4)
    return x, y, w, h, v[13], int.from_bytes(v[15:18], "little"), v[8:11]


def screen(w, root, notes, label):
    layers = [{"id": uid(), "kind": "fill", "color": "#000000"}]

    def walk(nodes, ox, oy, group_w=None):
        for n in nodes:
            if n.tag in (0x86, 0x28):
                continue
            if n.tag == 0x68:
                fx, fy, fw, _ = struct.unpack_from("<hhHH", n.children[0].value, 0)
                walk(n.children[1:], ox + fx, oy + fy, fw)
                continue
            st = next((c for c in n.children or [] if c.tag == 0x01), None)
            if st is None:
                notes.append(f"{label}: skipped an unknown widget (tag {n.tag:#04x})")
                continue
            x, y, ww, hh, source, maximum, rgb = struct_fields(st)
            x, y = x + ox, y + oy
            imgs = st.ref.images if st.ref else []
            if n.tag == 0x70 and source in HANDS and imgs:
                pv = next((c.value for c in n.children if c.tag == 0x05), None)
                gw, gh, rgba = w.decode_rgba(imgs[0])
                px, py = struct.unpack_from("<HH", pv, 1) if pv else (gw // 2, gh // 2)
                layers.append({"id": uid(), "kind": "hand", "source": HANDS[source], "style": "image",
                               "src": png_url(Image.frombytes("RGBA", (gw, gh), rgba)), "length": py, "tail": max(0, gh - py),
                               "width": gw, "cap": 0, "capColor": "#ff5fa2", "color": "#ffffff", "outline": "#000000",
                               "outlineW": 0, "opacity": 1})
                continue
            if n.tag == 0x30 and source in PICKS and len(imgs) == PICKS[source][1] and source != 0x18:
                name, count = PICKS[source]
                pics = {}
                for i, ix in enumerate(imgs):
                    gw, gh, rgba = w.decode_rgba(ix)
                    pics[i] = png_url(Image.frombytes("RGBA", (gw, gh), rgba))
                layers.append({"id": uid(), "kind": "pictures", "source": name, "x": x, "y": y, "w": ww or gw, "h": hh or gh,
                               "fit": "cover", "radius": 0, "images": pics, "opacity": 1})
                continue
            if n.tag == 0x30 and len(imgs) == 1:
                gw, gh, rgba = w.decode_rgba(imgs[0])
                img = Image.frombytes("RGBA", (gw, gh), rgba)
                full = gw >= SIZE - 2 and gh >= SIZE - 2
                layers.append({"id": uid(), "kind": "image", "x": x, "y": y, "w": gw, "h": gh, "src": png_url(img),
                               "shape": "rect", "cut": 0, "radius": 0, "zoom": 1, "panX": 0, "panY": 0, "filter": "none",
                               "opacity": 1, "outline": "#ffffff", "outlineW": 0, "wallpaper": full})
            elif n.tag == 0x30 and source == 0x18 and len(imgs) == 7:
                color, opacity = glyph_style(w, imgs[3])
                if group_w:
                    x = ox + (group_w - ww) // 2
                layers.append({"id": uid(), "kind": "weekday", "x": x, "y": y, "w": ww, "h": hh, "size": max(10, int(hh * 0.68)),
                               "font": DEFAULT_FONT, "color": color, "opacity": opacity})
            elif n.tag == 0x60 and source in SOURCES and imgs:
                fmt = next((c.value[0] for c in n.children if c.tag == 0x40), 0x82)
                digits = max(1, fmt & 0x0F)
                gw, gh, _ = w.decode_rgba(imgs[0])
                color, opacity = glyph_style(w, imgs[8] if len(imgs) > 8 else imgs[0])
                if group_w:
                    x = ox + (group_w - (digits * gw + 4)) // 2
                layers.append({"id": uid(), "kind": "number", "source": SOURCES[source], "x": x, "y": y, "digit_w": gw,
                               "digit_h": gh, "size": int(gh * 0.95), "font": DEFAULT_FONT, "color": color, "digits": digits, "opacity": opacity})
            elif n.tag == 0x81:
                spec = next((c for c in n.children if c.tag in (0x5A, 0x5B)), None)
                if spec is None or source not in SOURCES:
                    notes.append(f"{label}: skipped a ring with an unknown data source")
                    continue
                _, mx, start, end, width = struct.unpack_from("<iihhH", spec.value, 0)
                name = "hour12" if SOURCES[source] == "hour" and mx == 12 else SOURCES[source]
                layers.append({"id": uid(), "kind": "ring", "source": name, "d": ww, "width": width,
                               "start": start / 10, "end": end / 10, "color": "#%02x%02x%02x" % tuple(rgb)})
            else:
                notes.append(f"{label}: skipped a widget the studio can't edit yet (tag {n.tag:#04x}, data {source:#04x})")

    walk(root.children, 0, 0)
    return layers


def import_face(blob):
    w = wfdl.parse(blob)
    notes = []
    main = next(n for n in w.tree if n.tag == 0x21)
    aod = next((n for n in w.tree if n.tag == 0x22), None)
    project = {"name": w.name or "Imported", "screens": {
        "main": screen(w, main, notes, "Main"),
        "aod": screen(w, aod, notes, "Always-on") if aod else []}}
    return {"project": project, "notes": notes}
