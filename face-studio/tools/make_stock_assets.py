"""Builds the stock-face catalogue used by Face Studio and CMF Bridge.

Names come from FMC's stock-dials.json; previews are cut from the stock Watch Pro 2
face files in FMC's test fixtures. The outputs contain Nothing's own artwork, so they
stay out of git (see .gitignore) and are rebuilt with this script.

usage: make_stock_assets.py FMC_REPO_DIR
"""
import base64
import io
import json
import os
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(Path(os.environ.get("CMF_WATCH_UTILS") or Path.home() / ".local/share/cmf-watch-utils") / "tooling/src"))
from fwkit import wfdl  # noqa: E402
from PIL import Image, ImageDraw  # noqa: E402

OUTPUTS = [ROOT / "studio" / "static" / "stock-faces.json",
           ROOT.parent / "app" / "src" / "cmf" / "assets" / "stock-faces.json"]  # CMF Bridge, one level up after the merge
NAME_FIXES = {"Sun_Circle_AOD": 274}


def preview_png(blob, size=160):
    w = wfdl.parse(blob)
    main = next(n for n in w.tree if n.tag == 0x21)
    pv = next(n for n in main.walk() if n.tag == 0x08 and n.ref)
    ww, hh, rgba = w.decode_rgba(pv.ref.images[0])
    im = Image.frombytes("RGBA", (ww, hh), rgba).resize((size, size), Image.LANCZOS)
    mask = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
    out = Image.new("RGBA", (size, size))
    out.paste(im, (0, 0), mask.resize((size, size), Image.LANCZOS))
    buf = io.BytesIO()
    out.save(buf, "PNG", optimize=True)
    return base64.b64encode(buf.getvalue()).decode()


def main():
    fmc = Path(sys.argv[1])
    names = json.loads((fmc / "src/lib/modules/device/lib/stock-dials.json").read_text())
    catalog = {k: {"name": v["name"], "group": v.get("group", "")} for k, v in names.items()}
    for f in sorted((fmc / "tests/__fixtures__").glob("*.bin")):
        m = re.match(r"(?:[A-Za-z]+)__(\d+)__", f.name)
        dial = m.group(1) if m else None
        if not dial:
            fixed = next((v for k, v in NAME_FIXES.items() if k in f.name), None)
            dial = str(fixed) if fixed and f.name.startswith("Pro2") else None
        if dial and dial in catalog:
            catalog[dial]["preview"] = preview_png(f.read_bytes())
    for out in OUTPUTS:
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(catalog, separators=(",", ":")))
    print(f"{len(catalog)} stock faces, {sum('preview' in v for v in catalog.values())} with previews")


if __name__ == "__main__":
    main()
