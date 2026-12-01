#!/usr/bin/env python3
"""One store picture with all the widgets: every language, 1920x1080 (16:9, which Google Play accepts for phones).

It is put together from the pictures of the launcher's list of widgets (store/render_widget_previews.py), so it shows the
same data as the other store screenshots (store/fixtures/scenario.json) and needs no emulator:

  store/screenshots/<lang>/known/phone/07-widgets-all.png

store/make_play_set.py takes it from there (it is the 7th phone picture of the store page). render_widget_previews.py runs
this script at its end; run it alone only to change the layout. WHEN A WIDGET CHANGES, regenerate the pictures
(render_widget_previews.py, then make_play_set.py) and upload the new set with the update.

  python3 store/render_widgets_overview.py            # uk, ru, en
  python3 store/render_widgets_overview.py --lang uk

Needs ImageMagick (montage, convert).
"""
import argparse
import os
import subprocess
import sys

ROOT = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(os.path.dirname(ROOT), 'phone', 'src', 'main', 'res')
W, H = 1920, 1080
MARGIN = 40
PX_PER_DP = 2  # the pictures of the launcher's list are 2 px per dp (render_widget_previews.py: SCALE)

# The layout in dp (a cell is 76 dp, the gap 8 dp): the four big widgets in one row below, the others packed above them.
# name: (x, y). Sizes come from the pictures.
LAYOUT = {
    'medium': (0, 0), 'bars': (336, 0),
    'ribbon_strip': (672, 0), 'small': (672, 84), 'countdown': (840, 84), 'next': (924, 84),
    'radar': (1008, 0), 'period': (1176, 0), 'change': (1176, 84),
    'large': (0, 170), 'today': (336, 170), 'events': (672, 170), 'horizon': (1008, 170),
}


def picture(lang, name):
    d = os.path.join(RES, 'drawable-nodpi' if lang == 'en' else f'drawable-{lang}-nodpi')
    return os.path.join(d, f'widget_preview_{name}.png')


def run(*cmd):
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout.strip()


def size(path):
    w, h = run('identify', '-format', '%w %h', path).split()
    return int(w), int(h)


def compose(lang):
    out = os.path.join(ROOT, 'screenshots', lang, 'known', 'phone', '07-widgets-all.png')
    os.makedirs(os.path.dirname(out), exist_ok=True)
    # everything in px of the pictures (2 px per dp); f then scales the whole sheet to the canvas
    boxes = {n: (x * PX_PER_DP, y * PX_PER_DP, *size(picture(lang, n))) for n, (x, y) in LAYOUT.items()}
    width = max(x + w for x, y, w, h in boxes.values())
    height = max(y + h for x, y, w, h in boxes.values())
    f = min((W - 2 * MARGIN) / width, (H - 2 * MARGIN) / height)
    ox, oy = (W - width * f) / 2, (H - height * f) / 2
    cmd = ['convert', '-size', f'{W}x{H}', 'gradient:#1C2B4A-#0F1722']
    for n, (x, y, w, h) in boxes.items():
        cmd += ['(', picture(lang, n), '-resize', f'{w * f:.0f}x{h * f:.0f}!', ')',
                '-geometry', f'+{ox + x * f:.0f}+{oy + y * f:.0f}', '-composite']
    # 8 bit, no alpha: what Google Play takes for screenshots (24-bit PNG)
    run(*cmd, '-depth', '8', '-alpha', 'off', '-strip', out)
    print('  ', os.path.relpath(out, os.path.dirname(ROOT)))
    return out


def main_for(langs):
    for lang in langs:
        compose(lang)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--lang', default='uk,ru,en')
    main_for(ap.parse_args().lang.split(','))


if __name__ == '__main__':
    sys.exit(main())
