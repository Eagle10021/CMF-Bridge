"""Lets the phone choose the interface colours of the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).

theme.c holds the code and describes the message the phone sends. Changes to the app:

  * the step after a picture was unpacked exchanges the picture's colours;
  * lv_style_set_prop and lv_chart_add_series exchange the colours the app's code asks for;
  * find-my-watch messages with command number 0x4F go to the added code. The stock app ignores
    that number, so sending colours to an unpatched watch changes nothing.

Only pictures made of greys, white and the accent are exchanged. They are found by looking at
bt_watch.res, so pictures replaced with --res or --art keep their own colours as well.

Requires the ziglang package, used as the C compiler.
"""
import collections
import io
import struct

from PIL import Image as PILImage

from fwkit import lz4, picres

from sound_hooks import BASE, branch, compile_code

PICTURE_SITE, PICTURE_STOCK = 0x10187C54, 0x101BEE00       # bl cache flush
STYLE_SITE, STYLE_STOCK = 0x1013B0A4, bytes.fromhex("014bfff715bf")
CHART_SITE, CHART_STOCK = 0x10136128, bytes.fromhex("2de9ff41")
COMMAND_SITE, COMMAND_STOCK, COMMAND_NEXT = 0x100D46AC, bytes.fromhex("b5f80930"), 0x100D46B1

# Pictures that look plain but are not part of the interface's own look: the five widget
# backgrounds, watch faces and their previews, legal texts, the X and Gmail logos, a record.
KEEP = {*range(1, 6), 487, 528, *range(617, 627), *range(649, 660), 1149, *range(1702, 1774)}
# Long full-screen animations without any accent: left alone, they have to load quickly.
KEEP |= {*range(1410, 1519), *range(1809, 1858)}


def _rgb(c):
    return (c >> 11 & 31) * 255 // 31, (c >> 5 & 63) * 255 // 63, (c & 31) * 255 // 31


def _colors(p):
    """Counter of the visible colours of a picture."""
    if p.type == 38:
        img = PILImage.open(io.BytesIO(p.body[p.body.index(b"\xff\xd8"):])).convert("RGB")
        return collections.Counter({c: n for n, c in img.getcolors(1 << 24)})
    raw = lz4.decompress(p.body, p.w * p.h * p.bpp)
    if p.type == 5:
        pixels = (raw[i] | raw[i + 1] << 8 for i in range(0, len(raw) - 2, 3) if raw[i + 2] > 100)
    elif p.type == 14:
        pixels = struct.unpack(f"<{p.w * p.h}H", raw)
    else:
        return None
    count = collections.Counter()
    for c, n in collections.Counter(pixels).items():
        count[_rgb(c)] += n
    return count


def _foreign(color):
    r, g, b = color
    if max(color) < 24 or max(color) - min(color) <= 20:
        return False
    share = (r - b) / 231                                   # of the accent, #FF4418
    grey = b - 24 * share
    return not (share > 0 and grey > -30 and abs(g - 68 * share - grey) <= 26)


def plain_pictures(res_bytes):
    """Numbers of the pictures with less than 2 % of colours that are not the interface's own."""
    plain = set()
    for p in picres.parse(res_bytes).pics:
        number = int(p.name.removeprefix("PIC"))
        count = None if number in KEEP else _colors(p)
        if not count:
            continue
        seen = sum(n for c, n in count.items() if max(c) >= 12)
        if seen and sum(n for c, n in count.items() if _foreign(c)) < seen * 0.02:
            plain.add(number)
    return plain


def add_theme(app, res_bytes):
    """Returns app with the hooks added; the caller repairs the ACTH checksums."""
    plain = plain_pictures(res_bytes)
    size = max(plain) + 1
    words = [0] * ((size + 31) // 32)
    for n in plain:
        words[n // 32] |= 1 << n % 32

    app = bytearray(app)
    app += bytes(-len(app) % 16)
    pictures = BASE + len(app)
    app += struct.pack(f"<{len(words) + 1}I", size, *words)
    app += bytes(-len(app) % 16)

    at = COMMAND_SITE - BASE
    here, after = bytes(app[at:at + 4]), COMMAND_NEXT
    if here != COMMAND_STOCK:                               # the directions screen is there already
        a, b = struct.unpack("<HH", here)
        assert a & 0xF800 == 0xF000 and b & 0xD000 == 0x9000, "command site differs"
        s = a >> 10 & 1
        off = (s << 24 | (1 ^ (b >> 13 & 1) ^ s) << 23 | (1 ^ (b >> 11 & 1) ^ s) << 22
               | (a & 0x3FF) << 12 | (b & 0x7FF) << 1) - (s << 25)
        after = COMMAND_SITE + 4 + off | 1
        assert branch(COMMAND_SITE, after & ~1, False) == here
    code, functions = compile_code("theme.c", BASE + len(app), "command_hook", NEXT=after, PICTURES=pictures)
    app += code + bytes(-len(code) % 16)
    app[at:at + 4] = branch(COMMAND_SITE, functions["command_hook"], False)

    for site, stock, name, link in ((PICTURE_SITE, branch(PICTURE_SITE, PICTURE_STOCK, True), "picture_hook", True),
                                    (STYLE_SITE, STYLE_STOCK, "style_hook", False),
                                    (CHART_SITE, CHART_STOCK, "chart_hook", False)):
        at = site - BASE
        assert app[at:at + len(stock)] == stock, f"code at {site:#x} differs"
        app[at:at + 4] = branch(site, functions[name], link)
    # ACTH body size at 0x18 covers everything after the header (its length is at 0x24).
    struct.pack_into("<I", app, 0x18, len(app) - struct.unpack_from("<H", app, 0x24)[0])
    return bytes(app)
