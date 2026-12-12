"""Hides apps from the app menu of the stock CMF Watch Pro 2 app.bin (JX402 1.0.0.73).

The menu is a table of 25 rows (icon, name, what to open). Hidden rows move to its end and the
two layouts offered in the watch's settings, list and three columns, are told a smaller count.
The apps' code stays in the firmware, and so do the things they share with other screens.
"""
import struct

BASE = 0x10000000
TABLE, ROWS, ROW = 0x101EAF40, 25, 12
# name: (row, what the stock row opens)
APPS = {
    "exercise-records": (1, 0x101AF65B), "blood-oxygen": (3, 0x73), "stress": (7, 0x101B30C9), "cycles": (8, 0x101AD225),
    "world-clock": (9, 0x101B05CF), "reminder": (10, 0xDC), "phone-call": (11, 0xC5), "music": (12, 0x90),
    "camera-remote": (13, 0x88), "breathing": (15, 0x8C), "voice-assistant": (16, 0xCF), "stopwatch": (17, 0x1C),
    "timers": (18, 0x61), "calculator": (20, 0xCD), "calendar": (21, 0xCE), "flashlight": (22, 0x86),
}
# Places that hold the number of rows: address, stock code, code for n rows.
COUNTS = [
    (0x1005ECB8, "192b", lambda n: bytes((n, 0x2B))),             # list, pictures: cmp r3, #25
    (0x1005ED02, "192b", lambda n: bytes((n, 0x2B))),             # list, names
    (0x1005F134, "192b", lambda n: bytes((n, 0x2B))),             # columns, pictures
    (0x1005F218, "4ff01903", lambda n: bytes((0x4F, 0xF0, n, 3))),  # columns, count: mov.w r3, #25
    (0x1005F2CE, "b8f1190f", lambda n: bytes((0xB8, 0xF1, n, 0x0F))),  # columns, buttons: cmp.w r8, #25
]
# Height of the three columns: r2 = r3 (one line) * number of lines.
HEIGHT, HEIGHT_STOCK = 0x1005F206, "03ebc302"
HEIGHTS = {9: "03ebc302", 8: "4feac302", 7: "c3ebc302"}


def hide_apps(app, names):
    """Returns app without the named menu entries; the caller repairs the ACTH checksums."""
    app = bytearray(app)
    names = set(names)
    unknown = names - set(APPS)
    if unknown:
        raise ValueError(f"unknown app: {', '.join(sorted(unknown))}; known: {', '.join(APPS)}")
    count = ROWS - len(names)
    lines = -(-count // 3)
    if lines not in HEIGHTS:
        raise ValueError("at most 6 apps can be hidden")
    at = TABLE - BASE
    rows = [bytes(app[at + i * ROW:at + (i + 1) * ROW]) for i in range(ROWS)]
    for row, opens in APPS.values():
        assert struct.unpack_from("<I", rows[row], 8)[0] == opens, "menu table differs"
    hidden = {APPS[name][0] for name in names}
    order = [i for i in range(ROWS) if i not in hidden] + sorted(hidden)
    app[at:at + ROWS * ROW] = b"".join(rows[i] for i in order)
    for address, stock, code in [*COUNTS, (HEIGHT, HEIGHT_STOCK, lambda n: bytes.fromhex(HEIGHTS[lines]))]:
        at, stock = address - BASE, bytes.fromhex(stock)
        assert app[at:at + len(stock)] == stock, f"menu code differs at {address:#x}"
        app[at:at + len(stock)] = code(count)
    return bytes(app)
