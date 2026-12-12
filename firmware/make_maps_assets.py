#!/usr/bin/env python3
"""Draws the characters, arrows and shape of the directions screen into maps_assets/.

  uv run --no-project --with pillow python make_maps_assets.py GoogleSansFlex.ttf MaterialSymbolsRounded.ttf

Sources: Google Sans Flex (SIL Open Font License 1.1) and Material Symbols Rounded (Apache 2.0),
both from github.com/google. Output: one 4-bit bitmap file per font and fonts.h with the tables of
LVGL 8.3's built-in font format. Arrows and the shape are characters too, so the watch can draw
them in any colour without keeping a picture in memory.
"""
import math
import pathlib
import sys

from PIL import Image, ImageDraw, ImageFont

ARROW_HEIGHT, SHAPE_SIZE = 156, 184
OUT = pathlib.Path(__file__).with_name("maps_assets")
TEXT = [chr(c) for c in (*range(0x20, 0x7F), *range(0xA0, 0x100))] + list("ŒœŸ–—‘’“”•…→")
DISTANCE = [chr(c) for c in range(0x20, 0x7F)] + list("\xa0¼½¾ÀÉàâçèéêîôöûüß")
# Characters of the arrow font, in the order of NavigationInfoSpec.ACTION_*: "A" is ACTION_CONTINUE.
ARROWS = [0xEB95, 0xEBA6, 0xEBA4, 0xEBA7, 0xEBAB, 0xEB9A, 0xEBAA, 0xEBA0, 0xEBAC, 0xEBA1, 0xEBA2, 0xE87A,
          0xEBA3, 0xEB99, 0xEB95, 0xEBA1, 0xF06E, 0xEB98]


def variable(path, size, **axes):
    font = ImageFont.truetype(path, size)
    names = {b"Optical Size": "opsz", b"Width": "wdth", b"Weight": "wght", b"Roundness": "rond", b"Slant": "slnt",
             b"Fill": "fill", b"Grade": "grad"}
    font.set_variation_by_axes([axes.get(names[a["name"]], a["default"]) for a in font.get_variation_axes()])
    return font


def drawn(font, char):
    """Returns advance, offset of the box from the pen, and the box's grey picture."""
    x0, y0, x1, y1 = font.getbbox(char, anchor="ls")
    if x1 <= x0 or y1 <= y0:
        return font.getlength(char), 0, 0, None
    img = Image.new("L", (x1 - x0, y1 - y0))
    ImageDraw.Draw(img).text((-x0, -y0), char, 255, font, anchor="ls")
    box = img.getbbox()
    if not box:
        return font.getlength(char), 0, 0, None
    return font.getlength(char), x0 + box[0], -(y0 + box[3]), img.crop(box)


def outline(size, radius, scale=8):
    """Draws the shape whose distance from the centre (0 to 1) at each angle is radius(angle)."""
    s = size * scale
    points = [(s / 2 * (1 + radius(a) * math.sin(a)), s / 2 * (1 - radius(a) * math.cos(a)))
              for a in (2 * math.pi * k / 1440 for k in range(1440))]
    img = Image.new("L", (s, s))
    ImageDraw.Draw(img).polygon(points, 255)
    return img.resize((size, size), Image.LANCZOS)


def wavy(sides, depth):
    return lambda a: (1 + depth * math.cos(sides * a)) / (1 + depth)


def superellipse(power):
    return lambda a: (abs(math.sin(a)) ** power + abs(math.cos(a)) ** power) ** (-1 / power)


# Characters of the shape font, "A" first: shapes in the style of Material 3 Expressive.
SHAPES = [wavy(9, 0.055), lambda a: 1, superellipse(4.5), wavy(4, 0.14), wavy(12, 0.04), wavy(6, 0.07)]


def write_font(name, glyphs, line_height, base_line, header):
    """glyphs: {code: (advance, x, y, picture)}"""
    codes = sorted(glyphs)
    bits, table = bytearray(), ["{0, 0, 0, 0, 0, 0}"]
    for code in codes:
        adv, x, y, img = glyphs[code]
        w, h = img.size if img else (0, 0)
        assert w < 256 and h < 256 and -128 <= x < 128 and -128 <= y < 128, (name, code, w, h, x, y)
        table.append(f"{{{len(bits)}, {round(adv * 16)}, {w}, {h}, {x}, {y}}}")
        if img:
            px = [(v + 8) // 17 for v in img.tobytes()]
            px += [0] * (len(px) % 2)
            bits += bytes(a << 4 | b for a, b in zip(px[::2], px[1::2]))
    (OUT / f"{name}.bin").write_bytes(bits)
    first = codes[0]
    header += [
        f"static const u8 {name}_bits[] = {{\n#embed \"{name}.bin\"\n}};",
        f"static const struct glyph {name}_glyphs[] = {{\n    " + ",\n    ".join(table) + "};",
        f"static const u16 {name}_codes[] = {{" + ", ".join(str(c - first) for c in codes) + "};",
        f"static const struct cmap {name}_cmap = {{{first}, {codes[-1] - first + 1}, 1, {name}_codes, 0, {len(codes)}, 3}};",
        f"static const struct font_data {name}_data = {{{name}_bits, {name}_glyphs, &{name}_cmap, 0, 0, 1 | 4 << 9, 0}};",
        f"static const struct font {name} = {{GLYPH_DSC, GLYPH_BITMAP, {line_height}, {base_line}, FONT_FLAGS, &{name}_data, 0, 0}};", ""]
    print(f"{name}: {len(codes)} characters, {len(bits) + 8 * len(table)} bytes")


def main(sans, symbols):
    OUT.mkdir(exist_ok=True)
    header = ["/* Made by make_maps_assets.py. Do not edit. */", ""]
    for name, size, weight, chars in (("font_distance", 84, 700, DISTANCE), ("font_street", 36, 600, TEXT), ("font_small", 28, 500, TEXT)):
        font = variable(sans, size, opsz=min(size, 144), wght=weight, rond=100)
        glyphs = {ord(c): drawn(font, c) for c in chars}
        top = max(y + i.height for _, _, y, i in glyphs.values() if i)
        low = -min(y for _, _, y, i in glyphs.values() if i)
        write_font(name, glyphs, top + low, low, header)
    font = variable(symbols, 156, opsz=48, wght=600, fill=1)
    glyphs = {}
    for n, code in enumerate(ARROWS):
        _, x, y, img = drawn(font, chr(code))
        glyphs[ord("A") + n] = (img.width, 0, (ARROW_HEIGHT - img.height) // 2, img)
    write_font("font_arrow", glyphs, ARROW_HEIGHT, 0, header)
    write_font("font_shape", {ord("A") + n: (SHAPE_SIZE, 0, 0, outline(SHAPE_SIZE, s)) for n, s in enumerate(SHAPES)}, SHAPE_SIZE, 0, header)
    (OUT / "fonts.h").write_text("\n".join(header))


if __name__ == "__main__":
    main(*sys.argv[1:])
