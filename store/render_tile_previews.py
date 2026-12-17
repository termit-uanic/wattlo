#!/usr/bin/env python3
"""Pictures of the watch tiles for the "add a tile" list on the watch (androidx.wear.tiles.PREVIEW).

Without their own picture every tile showed one generic image. The pictures are the real tiles: they are cut from the tile
screenshots of store/screenshots.py (store/fixtures/scenario.json: the same fixed moment and queues as every other store
picture, power is on) and written to

  wear/src/main/res/drawable-nodpi/tile_preview_<name>.png        (English, the default)
  wear/src/main/res/drawable-uk-nodpi/tile_preview_<name>.png
  wear/src/main/res/drawable-ru-nodpi/tile_preview_<name>.png

with name = ring, radar, arc, line (the services of wear/src/main/AndroidManifest.xml).

WHEN A TILE CHANGES (its look, its texts, a new or a removed tile), RUN THIS SCRIPT WITH --shoot AND COMMIT THE PICTURES: they
are static and do not follow the code. A new tile also needs a line in TILES below and its own
<meta-data android:name="androidx.wear.tiles.PREVIEW" android:resource="@drawable/tile_preview_<name>"/> in the manifest.

  python3 store/render_tile_previews.py --shoot     # first take new tile screenshots (the watch emulator emulator-5556, debug build installed)
  python3 store/render_tile_previews.py             # only convert the screenshots that are there
  python3 store/render_tile_previews.py --lang uk   # one language

Needs ImageMagick (convert, identify). The watch screenshots are made by store/screenshots.py --only wear (see store/fixtures/README.md).
"""
import argparse
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(os.path.dirname(ROOT), 'wear', 'src', 'main', 'res')
# px, square. Android lint (TilePreviewImageFormat) wants tile previews of aspect ratio 1:1 and at least 384 x 384 px;
# the tile screenshots are 480 px, so they are scaled down to exactly the minimum (the list of tiles shows them small)
MIN_PREVIEW = 384
SIZE = MIN_PREVIEW
# the picture name -> the screenshot of that tile (store/screenshots.py: the order of the carousel on the emulator)
TILES = {'ring': '02-tile-ring', 'radar': '01-tile-radar', 'arc': '03-tile-arc', 'line': '04-tile-line'}


def res_dir(lang):
    return os.path.join(RES, 'drawable-nodpi' if lang == 'en' else f'drawable-{lang}-nodpi')


def check(path):
    """A picture that lint would refuse (not square, or smaller than MIN_PREVIEW) is an error here, not later in the build."""
    w, h = map(int, subprocess.run(['identify', '-format', '%w %h', path], check=True, capture_output=True, text=True).stdout.split())
    if w != h or w < MIN_PREVIEW:
        raise SystemExit(f'{os.path.relpath(path, ROOT)} is {w}x{h}: a tile preview must be square and at least {MIN_PREVIEW} px')


def convert(lang):
    d = res_dir(lang)
    os.makedirs(d, exist_ok=True)
    for name, shot in TILES.items():
        src = os.path.join(ROOT, 'screenshots', lang, 'known', 'wear', shot + '.png')
        if not os.path.isfile(src):
            raise SystemExit(f'no screenshot {os.path.relpath(src, ROOT)}: run with --shoot')
        target = os.path.join(d, f'tile_preview_{name}.png')
        # opaque 256 colours with dithering (the soft glow of the tile): about four times smaller than 24 bit
        subprocess.run(['convert', src, '-resize', f'{SIZE}x{SIZE}!', '-strip', '-alpha', 'off', '-dither', 'FloydSteinberg',
                        '-colors', '256', '-define', 'png:compression-level=9', 'PNG8:' + target], check=True)
        check(target)
        print('  ', os.path.relpath(target, os.path.dirname(ROOT)), f'{os.path.getsize(target) // 1024} KB')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--lang', default='en,uk,ru')
    ap.add_argument('--shoot', action='store_true', help='take new tile screenshots first (store/screenshots.py --only wear)')
    a = ap.parse_args()
    langs = a.lang.split(',')
    if a.shoot:
        subprocess.run([sys.executable, os.path.join(ROOT, 'screenshots.py'), '--only', 'wear', '--scenario', 'known',
                        '--lang', ','.join(langs)], check=True)
    for lang in langs:
        print(f'== {lang}')
        convert(lang)


if __name__ == '__main__':
    sys.exit(main())
