#!/usr/bin/env python3
"""Build the SPAZ Radio website (spazradio.greenjon.com) into build/website; scripts/publish_site.sh publishes it.

Landing page: website/templates/index.html + website/assets, with images made from the app's splash logo and
              fastlane/metadata (the store listing's icon and screenshots).
Layout, the web ring strip, header and footer come from greenjon-web's kit (a sibling checkout, or $GREENJON_WEB).

Needs Pillow.
Usage: python3 scripts/build_website.py [--out DIR]
"""
import argparse
import os
import shutil
import sys
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parent.parent
WEB = ROOT / "website"
GITHUB_URL = "https://github.com/greenjon/spazradio"
PLAY_URL = "https://play.google.com/store/apps/details?id=llm.slop.spazradio"
SITE_HOST = "spazradio.greenjon.com"
STORE = ROOT / "fastlane/metadata/android/en-US/images"
KIT = Path(os.environ.get("GREENJON_WEB", ROOT.parent / "greenjon-web")) / "kit"
if not (KIT / "sitekit.py").exists():
    sys.exit(f"greenjon-web's kit not found at {KIT}: clone github.com/greenjon/greenjon-web next to this repo, or set GREENJON_WEB")
sys.path.insert(0, str(KIT))
import sitekit  # noqa: E402

SITE = sitekit.Site(
    id="spazradio", name="SPAZ Radio", host=SITE_HOST,
    nav=[("Features", "#features"), ("Privacy", "#privacy"), ("Source", GITHUB_URL)],
    cta=("Download", "#download"),
    footer=f"""<p>SPAZ Radio is free software. It's an unofficial app: <a href="https://www.spaz.radio/">SPAZ.Radio</a> and its shows belong to their makers.</p>
      <p><a href="{GITHUB_URL}">Source code</a> · <a href="{GITHUB_URL}/issues">Report a problem</a> · <a href="{GITHUB_URL}/blob/main/PRIVACY.md">Privacy policy</a></p>""")


def resize(src: Path, dst: Path, width: int, fmt: str = "WEBP") -> None:
    img = Image.open(src)
    if img.width > width:
        img = img.resize((width, round(img.height * width / img.width)), Image.LANCZOS)
    dst.parent.mkdir(parents=True, exist_ok=True)
    img.save(dst, fmt, quality=85) if fmt == "WEBP" else img.save(dst, fmt, optimize=True)


def build_images(out: Path) -> None:
    img = out / "assets/images"
    resize(ROOT / "app/src/main/res/drawable/splash_logo.png", img / "logo.webp", 640)
    resize(STORE / "icon.png", img / "icon.png", 192, "PNG")
    resize(STORE / "icon.png", img / "favicon.png", 32, "PNG")
    for n in range(2, 7):
        resize(STORE / f"phoneScreenshots/SPAZ_Radio{n}.png", img / f"screen-{n}.webp", 540)
    # Link previews: a 1200x630 crop from the middle of the visuals-only screenshot.
    shot = Image.open(STORE / "phoneScreenshots/SPAZ_Radio1.png").convert("RGB")
    h = round(shot.width * 630 / 1200)
    top = (shot.height - h) // 2
    shot.crop((0, top, shot.width, top + h)).resize((1200, 630), Image.LANCZOS).save(img / "og.jpg", quality=85)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default=str(ROOT / "build/website"))
    out = Path(ap.parse_args().out).resolve()
    if out.exists():
        shutil.rmtree(out)
    out.mkdir(parents=True)
    subs = sitekit.chrome(SITE) | {"{{GITHUB_URL}}": GITHUB_URL, "{{PLAY_URL}}": PLAY_URL}
    sitekit.write_page(WEB / "templates/index.html", out / "index.html", subs)
    shutil.copytree(WEB / "assets", out / "assets", dirs_exist_ok=True)
    build_images(out)
    sitekit.finalize(out, SITE, [""])
    print(f"Site built in {out}. Publish with scripts/publish_site.sh.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
