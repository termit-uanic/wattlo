#!/usr/bin/env python3
"""Pictures of the widgets for the list of widgets in the launcher (android:previewImage).

Without them the launcher shows the app icon instead of a widget. The pictures are the real widgets: the debug-only
WidgetPreviewActivity draws every one of them (--es export previews) from the data set of store/fixtures/scenario.json
(the same fixed moment and queues as the store screenshots), this script pulls the files and writes

  phone/src/main/res/drawable-nodpi/widget_preview_<name>.png       (English, the default)
  phone/src/main/res/drawable-uk-nodpi/widget_preview_<name>.png
  phone/src/main/res/drawable-ru-nodpi/widget_preview_<name>.png

WHEN A WIDGET CHANGES (its look, its texts, its size, a new or a removed widget), RUN THIS SCRIPT AND COMMIT THE
PICTURES: they are static and do not follow the code. The run also makes the store picture with all the widgets
(render_widgets_overview.py); then run make_play_set.py and replace 7.png of every language on Google Play with the next update. A new widget also needs a line in WidgetPreviewActivity
(exportPreviews) and android:previewImage="@drawable/widget_preview_<name>" in its res/xml/widget_*.xml.

  ./gradlew :phone:installDebug            # on the emulator emulator-5554 (the phone profile of store/screenshots.py)
  python3 store/render_widget_previews.py              # en, uk, ru
  python3 store/render_widget_previews.py --lang uk    # one language

Needs ImageMagick (convert). The emulator goes offline for the run and gets its real time back at the end.
"""
import argparse
import os
import re
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import screenshots as S  # the emulator helpers and the fixture of the store screenshots

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, 'phone', 'src', 'main', 'res')
SCALE = 2  # px per dp of the pictures: sharp enough for any launcher, small enough for the APK


def res_dir(lang):
    return os.path.join(RES, 'drawable-nodpi' if lang == 'en' else f'drawable-{lang}-nodpi')


def export(lang):
    """The widgets drawn on the emulator in [lang]: {name: (w_dp, h_dp, png bytes)}."""
    S.load(S.PHONE, 'phone', 'known', lang)
    S.sh(S.PHONE, f'run-as {S.PKG} rm -rf files/previews')
    S.sh(S.PHONE, f'am start -n {S.PKG}/app.wattlo.phone.WidgetPreviewActivity --es export previews')
    for _ in range(40):
        S.pause(1)
        if 'done' in S.sh(S.PHONE, f'run-as {S.PKG} ls files/previews').split():
            break
    else:
        raise RuntimeError('the preview activity did not finish: is the debug build installed?')
    out = {}
    for f in S.sh(S.PHONE, f'run-as {S.PKG} ls files/previews').split():
        m = re.fullmatch(r'(\w+)_(\d+)x(\d+)\.png', f)
        if m:
            data = S.adb(S.PHONE, 'exec-out', 'run-as', S.PKG, 'cat', f'files/previews/{f}', binary=True)
            out[m.group(1)] = (int(m.group(2)), int(m.group(3)), data)
    return out


def write(lang, pictures):
    d = res_dir(lang)
    os.makedirs(d, exist_ok=True)
    for name, (w, h, data) in pictures.items():
        with tempfile.NamedTemporaryFile(suffix='.png', delete=False) as t:
            t.write(data)
        target = os.path.join(d, f'widget_preview_{name}.png')
        # 256 colours (the widgets are flat dark cards) make the files about four times smaller; the corners stay transparent
        subprocess.run(['convert', t.name, '-resize', f'{w * SCALE}x{h * SCALE}!', '-strip', '-dither', 'None', '-colors', '256',
                        '-define', 'png:compression-level=9', 'PNG8:' + target], check=True)
        os.unlink(t.name)
        print('  ', os.path.relpath(target, ROOT), f'{os.path.getsize(target) // 1024} KB')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--lang', default='en,uk,ru')
    a = ap.parse_args()
    try:
        S.phone_prepare('phone')
        for lang in a.lang.split(','):
            print(f'== {lang}')
            write(lang, export(lang))
        import render_widgets_overview  # the store picture with all the widgets is made of these files
        print('== overview')
        render_widgets_overview.main_for(a.lang.split(','))
    finally:
        S.phone_restore()
        S.sh(S.PHONE, f'cmd locale set-app-locales {S.PKG} --locales ""')


if __name__ == '__main__':
    sys.exit(main())
