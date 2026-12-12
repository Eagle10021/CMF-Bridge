"""Adds user-replaceable sounds to the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).

A sound is a file in the watch's own storage, /NAND:/snd<type>.adp. Changes to the app:

  * play: just before the ring player starts a sound, the matching file is played instead when it
    exists; otherwise the stock sound plays. Repeats, vibration and dismissing stay stock;
  * stop: the ring player's stop also stops a replaced sound;
  * upload: a watch-face upload whose "face to replace" is MAGIC_OLD is stored as a sound instead
    of being installed as a face. Stock firmware has no face with that id and refuses the upload,
    so sending a sound to an unpatched watch changes nothing.

sound_player.c holds the code and describes the sound file (IMA ADPCM, 16 kHz mono).

New id of a sound upload: ID_BASE + type to store it, ID_BASE + type + 8 to go back to the stock
sound (the file sent along is then only filler).

Types: 1 incoming call, 2 alarm, 4 to-do reminder, 5 find my watch, 7 message. Messages share
type 4 with reminders in the stock app; the popup table is changed so they use type 7, and the
power-saving popup, which had 7, uses 4. Both types have the same stock sound.

Requires the ziglang package, used as the C compiler.
"""
import pathlib
import struct
import subprocess
import sys
import tempfile

BASE = 0x10000000
MAGIC_OLD = 0x534E4431               # "1DNS"
ID_BASE = 0x534E4400
TYPES = (1, 2, 4, 5, 7)

# Patched place: (stock bytes, function in sound_player.c, call or jump)
SITES = {
    0x100C1D86: (None, "play_hook", True),       # bl tts_play in the ring player
    0x100C1C8E: (None, "stop_hook", True),       # bl tts_stop in the ring player
    0x100EB8FE: (bytes.fromhex("1b4bd3f80510d3f8010036e7"), "finish_hook", False),   # upload finished
}
STOCK_CALLS = {0x100C1D86: 0x10149CB4, 0x100C1C8E: 0x10149E0C}
POPUP_SOUND = {0x1F4AF7 + 16 * (0x105 - 0xF5): (4, 7),   # message
               0x1F4AF7 + 16 * (0x0FE - 0xF5): (7, 4)}   # power saving

LAYOUT = """
SECTIONS {
  . = %#x;
  .text : { *(.text*) *(.rodata*) }
  .none : { *(.data*) *(.bss*) *(.got*) }
  ASSERT(SIZEOF(.none) == 0, "added code must not have static variables")
  /DISCARD/ : { *(.ARM.*) *(.comment) *(.note*) }
}
"""


def branch(src, dst, link):
    off = dst - (src + 4)
    s, i1, i2 = (off >> 24) & 1, (off >> 23) & 1, (off >> 22) & 1
    h1 = 0xF000 | (s << 10) | ((off >> 12) & 0x3FF)
    h2 = (0xD000 if link else 0x9000) | ((~i1 ^ s) & 1) << 13 | ((~i2 ^ s) & 1) << 11 | ((off >> 1) & 0x7FF)
    return struct.pack("<HH", h1, h2)


def compile_code(name, address, entry, **defines):
    """Returns the code of a C file for this address, and where its functions are."""
    source = pathlib.Path(__file__).with_name(name)
    with tempfile.TemporaryDirectory() as d:
        d = pathlib.Path(d)
        (d / "layout.ld").write_text(LAYOUT % address)
        subprocess.run([sys.executable, "-m", "ziglang", "cc", "-target", "thumb-freestanding-eabi",
                        "-mcpu=cortex_m33", "-Os", "-g", "-ffreestanding", "-nostdlib", "-fno-builtin", "-fno-stack-protector",
                        "-fno-sanitize=all", "-fno-unwind-tables", "-std=c23", "-Wall", "-Wextra", "-Werror", "-Wl,-T," + str(d / "layout.ld"),
                        "-Wl,--entry=" + entry, *(f"-D{k}={v:#x}" for k, v in defines.items()), "-o", str(d / "player.elf"), str(source)], check=True)
        elf = (d / "player.elf").read_bytes()
    shoff, (shentsize, shnum, shstr) = struct.unpack_from("<I", elf, 32)[0], struct.unpack_from("<HHH", elf, 46)
    sections = [struct.unpack_from("<10I", elf, shoff + i * shentsize) for i in range(shnum)]
    text = lambda section, at: elf[section[4] + at:elf.index(b"\0", section[4] + at)].decode()
    named = {text(sections[shstr], s[0]): s for s in sections}
    code, symbols = named[".text"], named[".symtab"]
    assert code[3] == address
    functions = {}
    for at in range(symbols[4], symbols[4] + symbols[5], 16):
        name, value = struct.unpack_from("<II", elf, at)
        functions[text(sections[symbols[6]], name)] = value & ~1
    return elf[code[4]:code[4] + code[5]], functions


def add_sounds(app):
    """Returns app with the hooks added; the caller repairs the ACTH checksums."""
    app = bytearray(app)
    app += bytes(-len(app) % 16)
    code, functions = compile_code("sound_player.c", BASE + len(app), "play_hook")
    app += code + bytes(-len(code) % 16)
    for site, (stock, name, link) in SITES.items():
        at = site - BASE
        stock = stock or branch(site, STOCK_CALLS[site], True)
        assert app[at:at + len(stock)] == stock, f"code at {site:#x} differs"
        app[at:at + 4] = branch(site, functions[name], link)
    for off, (old, new) in POPUP_SOUND.items():
        assert app[off] == old, "popup table differs"
        app[off] = new
    # ACTH body size at 0x18 covers everything after the header (its length is at 0x24).
    struct.pack_into("<I", app, 0x18, len(app) - struct.unpack_from("<H", app, 0x24)[0])
    return bytes(app)
