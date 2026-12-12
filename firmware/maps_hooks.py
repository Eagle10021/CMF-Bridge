"""Adds a directions screen to the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).

maps_screen.c holds the code and describes the message the phone sends; maps_assets/ holds its
characters and arrows, made by make_maps_assets.py. Changes to the app:

  * find-my-watch messages with command number 0x4E go to the added code. The stock app ignores
    that number, so sending directions to an unpatched watch changes nothing;
  * the DEMO3D popup, which nothing in the stock app opens, gets the added code as its handler.

Requires the ziglang package, used as the C compiler.
"""
import struct

from sound_hooks import BASE, branch, compile_code

COMMAND_SITE, COMMAND_STOCK = 0x100D46AC, bytes.fromhex("b5f80930")   # ldrh.w r3, [r5, #9]
POPUP_ROW = 0x100013E8                       # popup id, bytes of memory, 0, handler
POPUP_STOCK = struct.pack("<4I", 0xF8, 0xA4, 0, 0x10065CFD)
POPUP_TIMES = 0x101F4AF0 + 16 * (0xF8 - 0xF5) + 4
SCREEN_SECONDS, POPUP_SECONDS = 15, 1023     # 1023: stays until closed


def add_maps(app):
    """Returns app with the screen added; the caller repairs the ACTH checksums."""
    app = bytearray(app)
    app += bytes(-len(app) % 16)
    code, functions = compile_code("maps_screen.c", BASE + len(app), "maps_popup")
    app += code + bytes(-len(code) % 16)
    at = COMMAND_SITE - BASE
    assert app[at:at + 4] == COMMAND_STOCK, "command site differs"
    app[at:at + 4] = branch(COMMAND_SITE, functions["command_hook"], False)
    at = POPUP_ROW - BASE
    assert app[at:at + 16] == POPUP_STOCK, "popup row differs"
    app[at + 12:at + 16] = struct.pack("<I", functions["maps_popup"] | 1)
    at = POPUP_TIMES - BASE
    assert app[at:at + 3] == bytes.fromhex("ffff0f"), "popup times differ"
    app[at:at + 3] = (POPUP_SECONDS | SCREEN_SECONDS << 10).to_bytes(3, "little")
    # ACTH body size at 0x18 covers everything after the header (its length is at 0x24).
    struct.pack_into("<I", app, 0x18, len(app) - struct.unpack_from("<H", app, 0x24)[0])
    return bytes(app)
