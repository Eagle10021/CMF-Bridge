"""CMF Face Studio server: serves the editor and builds, previews and sends faces.

usage: python server.py [--port 47190]
"""
import argparse
import base64
import io
import json
import os
import urllib.parse
import re
import shutil
import subprocess
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import facegen
import faceimport
from fwkit import wfdl
from PIL import Image

HERE = Path(__file__).resolve().parent
STATIC = HERE / "static"
DATA = Path(os.environ.get("FACE_STUDIO_DATA") or HERE.parent)                                    # where saved work goes
PROJECTS = DATA / "projects"
UTILS = Path(os.environ.get("CMF_WATCH_UTILS") or Path.home() / ".local/share/cmf-watch-utils")
# Launched from the app menu, PATH lacks ~/.local/bin, so uv is looked up there too.
UV = shutil.which("uv") or str(Path.home() / ".local" / "bin" / "uv")
def _watch_address():
    """Watch Bluetooth address from ~/.config/face-studio/config.json ("watch_address")."""
    try:
        return json.loads((Path.home() / ".config" / "face-studio" / "config.json").read_text()).get("watch_address", "")
    except (OSError, ValueError):
        return ""


WATCH = _watch_address()
FONT_DIRS = [Path("/usr/share/fonts"), Path.home() / ".local/share/fonts"]
TYPES = {".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".png": "image/png",
         ".svg": "image/svg+xml", ".json": "application/json"}
emu_lock = threading.Lock()

RUNS = DATA / "runs"


def decode_layout(body):
    def screen(s):
        if not s:
            return None
        data = s["background"].split(",", 1)[-1]
        return {"background": base64.b64decode(data), "widgets": s.get("widgets", [])}
    return {"name": body.get("name") or "Custom", "main": screen(body["main"]), "aod": screen(body.get("aod"))}


def aod_as_main(blob):
    w = wfdl.parse(blob)
    main = next(n for n in w.tree if n.tag == 0x21)
    aod = next((n for n in w.tree if n.tag == 0x22), None)
    if aod is None:
        raise ValueError("this face has no AOD screen")
    main.children = [next(n for n in main.children if n.tag == 0x86)] + aod.children
    w.sync()
    return w.build()


def emulate(blob):
    """Renders a face on the watch firmware in the local emulator and returns a PNG."""
    import shutil
    import time
    if not (UTILS / "runtime").is_dir() or not (UTILS / "fixtures").is_dir():
        raise RuntimeError("preview needs the cmf-watch-utils emulator, which is not set up; "
                           "faces can still be downloaded and sent without it")
    with emu_lock:
        RUNS.mkdir(exist_ok=True)
        face = RUNS / "studio.bin"
        out = RUNS / "studio"
        face.write_bytes(blob)
        shutil.rmtree(out, ignore_errors=True)
        proc = subprocess.Popen(
            [UV, "run", "cmf-watch-utils", "emu", "run", "--fixtures", "fixtures", "--watch-face", str(face),
             "--qemu", "runtime/qemu-system-arm", "--rom", "runtime/compat.bin", "--headless",
             "--seconds", "22", "--output", str(out)],
            cwd=UTILS, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        deadline = time.time() + 180
        while proc.poll() is None and time.time() < deadline:
            time.sleep(3)
            inp = out / "input.txt"
            if inp.exists():
                with inp.open("a") as f:
                    f.write("t 1 40 233\n")
                time.sleep(0.1)
                with inp.open("a") as f:
                    f.write("t 0 40 233\n")
        if proc.poll() is None:
            proc.kill()
        frame = out / "frame.ppm"
        if not frame.exists():
            raise RuntimeError("emulator produced no frame")
        buf = io.BytesIO()
        Image.open(frame).save(buf, "PNG")
        return buf.getvalue()


def flash(blob, old_id):
    with tempfile.NamedTemporaryFile(suffix=".bin", delete=False) as f:
        f.write(blob)
    subprocess.run(["bluetoothctl", "disconnect", WATCH], capture_output=True, timeout=15)
    out = subprocess.run([UV, "run", "python", "tools/cmf_watch.py", "--address", WATCH, "wf-flash",
                          "--file", f.name, "--old-id", str(int(old_id))],
                         cwd=UTILS, capture_output=True, text=True, timeout=900)
    Path(f.name).unlink(missing_ok=True)
    tail = [line for line in out.stdout.splitlines() if not line.startswith("  ")][-3:]
    return out.returncode == 0 and any(line.startswith("OK:") for line in tail), "\n".join(tail) or out.stderr[-400:]


def phone_token(token):
    """The token typed in the studio, else the one saved in ~/.config/face-studio/phone.token."""
    if token:
        return token
    try:
        return (CONFIG_DIR / "phone.token").read_text().strip()
    except OSError:
        return ""


def send_phone(blob, url, token, name, old_id=0):
    import urllib.request
    req = urllib.request.Request(url.rstrip("/") + "/face", data=blob, method="POST",
                                 headers={"Authorization": "Bearer " + token, "X-Face-Name": name, "X-Old-Id": str(int(old_id)),
                                          "Content-Type": "application/octet-stream"})
    with urllib.request.urlopen(req, timeout=30) as r:
        result = r.read().decode("utf-8", "replace")
    send_phone_preview(url, token, name)
    return result


def send_phone_preview(url, token, name):
    """Sends the project's thumbnail, cut to a circle, so CMF Bridge can show the face in its list."""
    import io
    import urllib.request
    from PIL import Image, ImageDraw
    thumb = PROJECTS / (safe_name(name) + ".png")
    if not thumb.exists():
        return
    size = 160
    im = Image.open(thumb).convert("RGBA").resize((size, size), Image.LANCZOS)
    mask = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size * 4 - 1, size * 4 - 1), fill=255)
    out = Image.new("RGBA", (size, size))
    out.paste(im, (0, 0), mask.resize((size, size), Image.LANCZOS))
    buf = io.BytesIO()
    out.save(buf, "PNG", optimize=True)
    req = urllib.request.Request(url.rstrip("/") + "/preview", data=buf.getvalue(), method="POST",
                                 headers={"Authorization": "Bearer " + token, "X-Face-Name": urllib.parse.quote(name),
                                          "Content-Type": "image/png"})
    try:
        urllib.request.urlopen(req, timeout=15).close()
    except OSError:
        pass  # older CMF Bridge builds have no /preview; the face itself was already sent


CONFIG_DIR = Path.home() / ".config" / "face-studio"
FIRMWARE_HOSTS = ["nothingx.nothingtech.link", "dc-api.nothingtech.link"]


def nextdns(method, path, body=None):
    """Calls the NextDNS API for the profile named in ~/.config/face-studio/config.json."""
    import urllib.request
    key = (CONFIG_DIR / "nextdns.key").read_text().strip()
    profile = json.loads((CONFIG_DIR / "config.json").read_text())["nextdns_profile"]
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(f"https://api.nextdns.io/profiles/{profile}{path}", data=data, method=method,
                                 headers={"X-Api-Key": key, "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=20) as r:
        raw = r.read()
    return json.loads(raw) if raw else {}


def firmware_block_status():
    entries = {e["id"]: e.get("active", True) for e in nextdns("GET", "/denylist").get("data", [])}
    hosts = {h: bool(entries.get(h)) for h in FIRMWARE_HOSTS}
    return {"blocked": all(hosts.values()), "partial": any(hosts.values()) and not all(hosts.values()), "hosts": hosts}


def set_firmware_block(on):
    current = {e["id"] for e in nextdns("GET", "/denylist").get("data", [])}
    for h in FIRMWARE_HOSTS:
        if on and h not in current:
            nextdns("POST", "/denylist", {"id": h, "active": True})
        elif on:
            nextdns("PATCH", f"/denylist/{h}", {"active": True})
        elif h in current:
            nextdns("DELETE", f"/denylist/{h}")
    return firmware_block_status()


PICTURES = Path.home() / "Pictures"
SKIP_DIRS = {"Screenshots", "Webcam", "lib", "conf"}
THUMBS = Path.home() / ".cache" / "face-studio" / "thumbs"
IMAGE_EXT = {".jpg", ".jpeg", ".png", ".webp"}


def b64path(p):
    return base64.urlsafe_b64encode(str(p).encode()).decode()


def picture_from(token):
    p = Path(base64.urlsafe_b64decode(token.encode()).decode()).resolve()
    if PICTURES.resolve() not in p.parents or p.suffix.lower() not in IMAGE_EXT or not p.is_file():
        raise FileNotFoundError("not a picture in ~/Pictures")
    return p


def wallpapers():
    out = []
    for p in sorted(PICTURES.rglob("*")):
        if p.suffix.lower() in IMAGE_EXT and not (SKIP_DIRS & set(p.relative_to(PICTURES).parts[:-1])):
            out.append({"id": b64path(p), "name": p.stem, "folder": str(p.parent.relative_to(PICTURES)) if p.parent != PICTURES else "Pictures"})
    return out


def picture_jpeg(token, size):
    p = picture_from(token)
    import hashlib
    digest = hashlib.sha1(f"{p}|{p.stat().st_mtime}".encode()).hexdigest()[:20]
    cache = THUMBS / f"{size}-{digest}.jpg"
    if not cache.exists():
        THUMBS.mkdir(parents=True, exist_ok=True)
        im = Image.open(p).convert("RGB")
        im.thumbnail((size, size), Image.LANCZOS)
        im.save(cache, "JPEG", quality=88)
    return cache.read_bytes()


def phone_faces(url, token):
    import urllib.request
    req = urllib.request.Request(url.rstrip("/") + "/watch-faces", headers={"Authorization": "Bearer " + token})
    with urllib.request.urlopen(req, timeout=15) as r:
        return json.loads(r.read())


def phone_colors(url, token, page, style=None):
    """Reads colours from the phone, or sends new ones (page: maps, maps-test or colors, see FaceStudio.kt)."""
    import urllib.error
    import urllib.request
    data = None if style is None else json.dumps(style).encode()
    req = urllib.request.Request(url.rstrip("/") + "/" + page, data=data,
                                 headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            text = r.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        if e.code == 404:
            raise RuntimeError("the phone needs a newer CMF Bridge") from None
        raise RuntimeError(e.read().decode("utf-8", "replace")) from None
    return {"phone": text} if page == "maps-test" else json.loads(text)


def fonts():
    found = {}
    for d in FONT_DIRS:
        for p in d.rglob("*"):
            if p.suffix.lower() in (".ttf", ".otf") and "Nerd" not in p.name:
                found[p.stem] = str(p)
    return [{"name": k, "path": v} for k, v in sorted(found.items())]


def safe_name(name):
    return re.sub(r"[^A-Za-z0-9 _.-]", "", name).strip()[:60] or "untitled"


def dial_id(name):
    """Face id the watch gives a face, from its name (FNV-1a over UTF-16 units)."""
    h = 0x811C9DC5
    for i in range(0, len(name.encode("utf-16-le")), 2):
        h ^= int.from_bytes(name.encode("utf-16-le")[i:i + 2], "little")
        h = (h * 0x01000193) & 0xFFFFFFFF
    return 10000 + h % (0x7FFFFFFF - 10000)


def name_own_faces(listing):
    """Names faces the watch reports only by number when they match a gallery project."""
    # Updates alternate between two ids per name (see Protocol.dialIds in the phone app).
    own = {i: p for p in PROJECTS.glob("*.json") for i in (dial_id(p.stem), dial_id(p.stem + "\u0001"))}
    for f in listing.get("faces", []):
        p = own.get(f["id"])
        if p and (not f.get("name") or f["name"].startswith("Face ")):
            f["name"], f["ours"] = p.stem, True
            thumb = p.with_suffix(".png")
            if thumb.exists() and not f.get("preview"):
                f["thumb"] = "/api/thumb/" + urllib.parse.quote(p.stem)
    return listing


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def reply(self, code, body, ctype="application/json"):
        if isinstance(body, (dict, list)):
            body = json.dumps(body).encode()
        elif isinstance(body, str):
            body = body.encode()
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        path = self.path.split("?")[0]
        if path == "/api/firmware-block":
            try:
                return self.reply(200, firmware_block_status())
            except Exception as e:  # noqa: BLE001
                return self.reply(500, {"error": f"{type(e).__name__}: {e}"})
        if path == "/api/wallpapers":
            return self.reply(200, wallpapers())
        if path.startswith("/api/wallpaper-thumb/") or path.startswith("/api/wallpaper/"):
            try:
                big = path.startswith("/api/wallpaper/")
                return self.reply(200, picture_jpeg(path.rsplit("/", 1)[1], 1400 if big else 260), "image/jpeg")
            except Exception as e:  # noqa: BLE001
                return self.reply(404, {"error": str(e)})
        if path == "/api/fonts":
            return self.reply(200, fonts())
        if path == "/api/projects":
            PROJECTS.mkdir(exist_ok=True)
            items = sorted(PROJECTS.glob("*.json"), key=lambda p: p.stat().st_mtime, reverse=True)
            return self.reply(200, [{"name": p.stem, "modified": int(p.stat().st_mtime)} for p in items])
        if path.startswith("/api/thumb/"):
            from urllib.parse import unquote
            p = PROJECTS / (safe_name(unquote(path.rsplit("/", 1)[1])) + ".png")
            return self.reply(200, p.read_bytes(), "image/png") if p.exists() else self.reply(404, {"error": "no thumb"})
        if path.startswith("/api/projects/"):
            from urllib.parse import unquote
            p = PROJECTS / (safe_name(unquote(path.rsplit("/", 1)[1])) + ".json")
            return self.reply(200, p.read_bytes()) if p.exists() else self.reply(404, {"error": "not found"})
        if path.startswith("/api/font/"):
            p = Path(base64.urlsafe_b64decode(path.rsplit("/", 1)[1]).decode())
            if p.suffix.lower() in (".ttf", ".otf") and any(d in p.parents for d in FONT_DIRS) and p.exists():
                return self.reply(200, p.read_bytes(), "font/ttf")
            return self.reply(404, {"error": "no font"})
        f = (STATIC / (path.lstrip("/") or "index.html")).resolve()
        if STATIC in f.parents and f.is_file():
            return self.reply(200, f.read_bytes(), TYPES.get(f.suffix, "application/octet-stream"))
        self.reply(404, {"error": "not found"})

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        path = self.path.split("?")[0]
        try:
            if path == "/api/projects":
                PROJECTS.mkdir(exist_ok=True)
                name = safe_name(body["name"])
                (PROJECTS / (name + ".json")).write_text(json.dumps(body["project"]))
                if body.get("thumb"):
                    (PROJECTS / (name + ".png")).write_bytes(base64.b64decode(body["thumb"].split(",", 1)[-1]))
                return self.reply(200, {"ok": True})
            if path == "/api/import":
                return self.reply(200, faceimport.import_face(base64.b64decode(body["file"].split(",", 1)[-1])))
            if path == "/api/phone-config":
                return self.reply(200, {"saved_token": bool(phone_token("")), "url": "http://lynx:47191"})
            if path == "/api/phone-faces":
                return self.reply(200, name_own_faces(phone_faces(body["url"], phone_token(body.get("token")))))
            if path == "/api/phone-maps":
                return self.reply(200, phone_colors(body["url"], phone_token(body.get("token")),
                                                     "maps-test" if body.get("test") else "maps", body.get("style")))
            if path == "/api/phone-colors":
                return self.reply(200, phone_colors(body["url"], phone_token(body.get("token")), "colors", body.get("style")))
            if path == "/api/firmware-block":
                return self.reply(200, set_firmware_block(bool(body.get("on"))))
            if path == "/api/projects/delete":
                name = safe_name(body["name"])
                for ext in (".json", ".png"):
                    (PROJECTS / (name + ext)).unlink(missing_ok=True)
                return self.reply(200, {"ok": True})
            blob = facegen.build(decode_layout(body["layout"]))
            if path == "/api/build":
                return self.reply(200, blob, "application/octet-stream")
            if path == "/api/preview":
                screen = body.get("screen", "main")
                png = emulate(aod_as_main(blob) if screen == "aod" else blob)
                return self.reply(200, png, "image/png")
            if path == "/api/flash":
                ok, log = flash(blob, body.get("old_id", 0))
                return self.reply(200 if ok else 500, {"ok": ok, "log": log})
            if path == "/api/send-phone":
                return self.reply(200, {"ok": True, "phone": send_phone(blob, body["url"], phone_token(body.get("token")), body["layout"]["name"], body["layout"].get("old_id", 0))})
            self.reply(404, {"error": "unknown endpoint"})
        except Exception as e:  # noqa: BLE001
            self.reply(500, {"error": f"{type(e).__name__}: {e}"})


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=47190)
    args = ap.parse_args()
    print(f"CMF Face Studio on http://127.0.0.1:{args.port}")
    ThreadingHTTPServer(("127.0.0.1", args.port), Handler).serve_forever()


if __name__ == "__main__":
    main()
