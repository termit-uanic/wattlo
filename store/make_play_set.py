#!/usr/bin/env python3
"""Picks the screenshots for Google Play from the full set made by store/screenshots.py and numbers them in the order of
the store page:  store/play/<lang>/phone/1.png ... and store/play/<lang>/wear/1.png ...

  python3 store/make_play_set.py

Phone: 1080x1920 (9:16), and the overview of all the widgets, 1920x1080 (16:9; store/render_widgets_overview.py). 7" tablet: 1080x1920, 10" tablet: 1440x2560 (both 9:16, the phone emulator with another size and
density). Wear OS: 454x454, square.
Everything comes from the scenario where tomorrow's schedule is published ('known'); the 'unknown' pictures are kept in
store/screenshots for the docs and for checking that case, they are not sold on the store page."""
import os
import shutil

ROOT = os.path.dirname(os.path.abspath(__file__))
LANGS = ['uk', 'ru', 'en']
PHONE = ['01-now-ribbon', '02-now-rings', '03-queues', '04-widgets', '05-widgets-large', '06-settings', '07-widgets-all']
TABLET = ['01-now-ribbon', '02-now-rings', '03-queues', '04-widgets', '06-settings']
WEAR = ['01-tile-radar', '02-tile-ring', '03-tile-arc', '04-tile-line', '07-app-ribbon', '08-app-ring']

for lang in LANGS:
    for kind, names in (('phone', PHONE), ('tablet7', TABLET), ('tablet10', TABLET), ('wear', WEAR)):
        out = os.path.join(ROOT, 'play', lang, kind)
        shutil.rmtree(out, ignore_errors=True)
        os.makedirs(out)
        for i, name in enumerate(names, 1):
            shutil.copy(os.path.join(ROOT, 'screenshots', lang, 'known', kind, name + '.png'), os.path.join(out, f'{i}.png'))
        print(os.path.relpath(out, ROOT), len(names))
