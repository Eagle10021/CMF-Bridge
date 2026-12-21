#!/usr/bin/env python3
"""CMF Face Studio as a native window (GTK 3 + WebKitGTK), separate from any browser.

Starts server.py if nothing is listening on the port yet, shows the studio in its own
window, and stops the server again on close if this window started it.
Needs python-gobject and webkit2gtk-4.1 from the system packages.
"""
import os
import socket
import subprocess
import sys
import time
from pathlib import Path

import gi

gi.require_version("Gtk", "3.0")
gi.require_version("WebKit2", "4.1")
from gi.repository import GLib, Gtk, WebKit2  # noqa: E402

HERE = Path(__file__).resolve().parent
PORT = 47190
URL = f"http://127.0.0.1:{PORT}/"
VENV_PY = Path(os.environ.get("CMF_WATCH_UTILS") or Path.home() / ".local/share/cmf-watch-utils") / ".venv/bin/python3"


def listening():
    with socket.socket() as s:
        s.settimeout(0.3)
        return s.connect_ex(("127.0.0.1", PORT)) == 0


def start_server():
    """Starts the studio server and waits for it, returning the process (or None if one was already up)."""
    if listening():
        return None
    py = os.environ.get("FACE_STUDIO_PYTHON") or (str(VENV_PY) if VENV_PY.exists() else sys.executable)
    log = open(Path(os.environ.get("XDG_RUNTIME_DIR", "/tmp")) / "cmf-face-studio.log", "w")
    proc = subprocess.Popen([py, "server.py", "--port", str(PORT)], cwd=HERE, stdout=log, stderr=subprocess.STDOUT)
    for _ in range(50):
        if listening():
            break
        time.sleep(0.1)
    return proc


class Studio(Gtk.Window):
    def __init__(self):
        super().__init__(title="CMF Face Studio")
        self.set_default_size(1500, 950)
        self.set_icon_name("cmf-face-studio")

        ctx = WebKit2.WebContext.get_default()
        ctx.connect("download-started", self.on_download)
        self.view = WebKit2.WebView.new_with_context(ctx)
        settings = self.view.get_settings()
        settings.set_enable_developer_extras(True)
        settings.set_javascript_can_access_clipboard(True)
        settings.set_enable_webgl(True)
        self.view.connect("decide-policy", self.on_policy)
        self.view.load_uri(URL)
        self.add(self.view)

    def on_policy(self, view, decision, kind):
        """Keeps the studio in this window; links to other sites open in the default browser."""
        if kind in (WebKit2.PolicyDecisionType.NAVIGATION_ACTION, WebKit2.PolicyDecisionType.NEW_WINDOW_ACTION):
            uri = decision.get_navigation_action().get_request().get_uri()
            if not uri.startswith((URL, "blob:", "data:", "about:")):
                Gtk.show_uri_on_window(self, uri, Gtk.get_current_event_time())
                decision.ignore()
                return True
        return False

    def on_download(self, ctx, download):
        download.connect("decide-destination", self.on_destination)

    def on_destination(self, download, suggested):
        dialog = Gtk.FileChooserNative.new("Save face", self, Gtk.FileChooserAction.SAVE, "_Save", "_Cancel")
        dialog.set_do_overwrite_confirmation(True)
        dialog.set_current_folder(str(Path.home() / "Downloads"))
        dialog.set_current_name(suggested or "face.bin")
        if dialog.run() == Gtk.ResponseType.ACCEPT:
            download.set_destination(dialog.get_uri())
        else:
            download.cancel()
        return True


def main():
    GLib.set_prgname("cmf-face-studio")
    GLib.set_application_name("CMF Face Studio")
    server = start_server()
    win = Studio()
    win.connect("destroy", Gtk.main_quit)
    win.show_all()
    try:
        Gtk.main()
    finally:
        if server:
            server.terminate()
            try:
                server.wait(5)
            except subprocess.TimeoutExpired:
                server.kill()


if __name__ == "__main__":
    main()
