"""Downloads the stock base face from the FMC project and checks it. usage: fetch_base.py DESTINATION"""
import hashlib
import sys
import urllib.request
from pathlib import Path

URL = "https://raw.githubusercontent.com/freethinkel/fmc/HEAD/tests/__fixtures__/Multifunction__366__Combo.bin"
SHA256 = "d991c713ddb0f3fb9848594b6f7b5f12eb029326b74197abfb6c4b4c1a4dddf4"

with urllib.request.urlopen(URL, timeout=60) as r:
    blob = r.read()
if hashlib.sha256(blob).hexdigest() != SHA256:
    sys.exit("the downloaded base face does not match the expected file")
Path(sys.argv[1]).write_bytes(blob)
