#!/usr/bin/env python3
"""Losslessly reduce the embedded banner image in the generated Android HTML."""
from pathlib import Path
from io import BytesIO
import base64
import re
import sys


# Generate the final launcher icon (chosen by Feri) from the base64 source.
try:
    from PIL import Image as _IconImage
    _b64 = Path("app/icon-final.b64")
    if _b64.is_file():
        _raw = base64.b64decode(_b64.read_text(encoding="utf-8"))
        _im = _IconImage.open(BytesIO(_raw)).convert("RGB")
        _w, _h = _im.size
        _inset = int(min(_w, _h) * 0.04)
        _im = _im.crop((_inset, _inset, _w - _inset, _h - _inset))
        _out_dir = Path("app/src/main/res/drawable-nodpi")
        _out_dir.mkdir(parents=True, exist_ok=True)
        _im.resize((512, 512)).save(_out_dir / "ic_launcher_final.png")
        for _density, _size in [("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)]:
            _d = Path(f"app/src/main/res/mipmap-{_density}")
            _d.mkdir(parents=True, exist_ok=True)
            _im.resize((_size, _size)).save(_d / "ic_launcher_final.png")
        print("Launcher icon generated from app/icon-final.b64")
except Exception as _e:
    print(f"Launcher icon generation skipped: {_e}")

path = Path("index.html")
if not path.is_file():
    raise SystemExit("ERROR: index.html not found")

html = path.read_text(encoding="utf-8")
pattern = re.compile(
    r'(?P<before><img\b[^>]*?\bsrc=["\'])data:image/png;base64,'
    r'(?P<data>[A-Za-z0-9+/=]+)(?P<after>["\'][^>]*>)',
    re.IGNORECASE,
)
match = pattern.search(html)
if not match:
    if "data:image/webp;base64," in html:
        print("Embedded banner is already WebP; no conversion needed.")
        sys.exit(0)
    print("No embedded PNG banner; nothing to optimize.")
    sys.exit(0)

try:
    from PIL import Image
except ImportError as exc:
    raise SystemExit("ERROR: Pillow is required for lossless WebP conversion") from exc

original = base64.b64decode(match.group("data"), validate=True)
with Image.open(BytesIO(original)) as image:
    image.load()
    if image.format != "PNG":
        raise SystemExit(f"ERROR: expected PNG banner, found {image.format}")
    output = BytesIO()
    image.save(output, format="WEBP", lossless=True, method=6)
    optimized = output.getvalue()

if len(optimized) >= len(original):
    print(f"Keeping original PNG ({len(original):,} bytes); WebP was not smaller.")
    sys.exit(0)

encoded = base64.b64encode(optimized).decode("ascii")
replacement = (
    match.group("before") + "data:image/webp;base64," +
    encoded + match.group("after")
)
html = html[:match.start()] + replacement + html[match.end():]
path.write_text(html, encoding="utf-8")
saved = len(original) - len(optimized)
print(
    f"Embedded banner converted losslessly: {len(original):,} -> "
    f"{len(optimized):,} bytes (saved {saved:,} bytes, "
    f"{saved / len(original) * 100:.1f}%)."
)
