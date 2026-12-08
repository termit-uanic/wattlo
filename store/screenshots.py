#!/usr/bin/env python3
"""Store screenshots from one fixed data set: store/fixtures/scenario.json.

The script puts the fixture into the app on the emulators (the schedules of the queues, their names, the settings),
fixes the clock, the language and the status bar, drives the screens and writes the pictures:

  store/screenshots/<lang>/<scenario>/phone/NN-name.png   (1080x2160, 9:18)
  store/screenshots/<lang>/<scenario>/wear/NN-name.png    (454x454, round watch)

  python3 store/screenshots.py                      # all languages, both scenarios, phone and watch
  python3 store/screenshots.py --lang uk --scenario known --only wear

Scenarios: 'known' (tomorrow's schedule is published) and 'unknown' (it is not yet). Needs the debug builds of the
phone (emulator-5554) and of the watch (emulator-5556) installed; the emulators stay offline for the run (Wi-Fi and
mobile data are switched off, so that no refresh replaces the fixture). The real time is put back at the end.
"""
import argparse
import datetime as dt
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import xml.sax.saxutils as sax
from zoneinfo import ZoneInfo

ROOT = os.path.dirname(os.path.abspath(__file__))
ADB = os.path.expanduser('~/Android/Sdk/platform-tools/adb')
PKG = 'app.wattlo'
PHONE, WATCH = 'emulator-5554', 'emulator-5556'   # --phone / --watch set other ones (see store/screenshots_all.py)
SCENES = None   # --scenes: only these pictures (None: all)

PHONE_SCENES = ['01-now-ribbon', '02-now-rings', '03-queues', '04-widgets', '05-widgets-large', '06-settings', '07-settings-more']
WATCH_SCENES = ['01-tile-radar', '02-tile-ring', '03-tile-arc', '04-tile-line', '05-tile-two-rings', '06-app-top', '07-app-ribbon', '08-app-ring']


RIBBON_TOP, RING_TOP = 44, 185


def scroll_chart_to(dev, target, tries=5):
    """Scroll the watch app so that the top of its chart view (the first plain android.view.View) is at y = target.

    A fixed swipe length gave different pictures in different languages (the texts above the chart wrap differently,
    and a slow swipe does not move the content by exactly its length), so the position is read from the UI and corrected."""
    for _ in range(tries):
        sh(dev, 'uiautomator dump /sdcard/u.xml')
        xml = sh(dev, 'cat /sdcard/u.xml')
        m = re.search(r'class="android.view.View"[^>]*bounds="\[\d+,(-?\d+)\]', xml)
        if not m:
            return
        delta = int(m.group(1)) - target
        if abs(delta) <= 6:
            return
        delta = max(-300, min(300, delta))
        sh(dev, f'input swipe 240 {240 + delta // 2} 240 {240 - delta // 2} 400')
        pause(2)


def want(*names):
    """Is one of these pictures asked for (--scenes)?"""
    return SCENES is None or any(n in SCENES for n in names)

# The phone emulator is also the "tablet": the screen size and density are overridden. Google Play wants 16:9 or 9:16 (each side
# 320-3840 px for phones and 7" tablets, 1080-7680 px for 10" tablets).
PROFILES = {
    'phone':    (1080, 1920, 420),   # 411 x 731 dp
    'tablet7':  (1080, 1920, 320),   # 540 x 960 dp
    'tablet10': (1440, 2560, 320),   # 720 x 1280 dp
}
FIX = json.load(open(os.path.join(ROOT, 'fixtures', 'scenario.json'), encoding='utf-8'))


# ------------------------------------------------------------------ adb

def adb(dev, *args, binary=False, check=True):
    r = subprocess.run([ADB, '-s', dev, *args], capture_output=True, check=False)
    if check and r.returncode != 0:
        raise RuntimeError(f'adb {args}: {r.stderr.decode(errors="replace")}')
    return r.stdout if binary else r.stdout.decode(errors='replace')


def sh(dev, cmd):
    return adb(dev, 'shell', cmd)


def pause(s):
    time.sleep(s)


# ------------------------------------------------------------------ the fixture

def slots(spec):
    """'04:00-07:00' intervals to the 48 characters of a day: 0 on, 1 off, 2 yellow."""
    day = ['0'] * 48

    def put(items, ch):
        for it in items:
            a, b = it.split('-')
            s = int(a[:2]) * 2 + int(a[3:]) // 30
            e = int(b[:2]) * 2 + int(b[3:]) // 30
            for i in range(s, e):
                day[i] = ch

    put(spec.get('off', []), '1')
    put(spec.get('maybe', []), '2')
    return ''.join(day)


def clock_ms():
    c = FIX['clock']
    t = dt.datetime.fromisoformat(f"{c['date']}T{c['time']}").replace(tzinfo=ZoneInfo(c['timezone']))
    return int(t.timestamp() * 1000)


def prefs(entries):
    """A SharedPreferences file: entries are (type, name, value)."""
    out = ["<?xml version='1.0' encoding='utf-8' standalone='yes' ?>", '<map>']
    for typ, name, val in entries:
        n = sax.quoteattr(name)
        if typ == 'string':
            out.append(f'    <string name={n}>{sax.escape(str(val))}</string>')
        else:
            v = str(val).lower() if typ == 'boolean' else val
            out.append(f'    <{typ} name={n} value="{v}" />')
    out.append('</map>')
    return '\n'.join(out) + '\n'


def settings_xml(kind, lang, overrides):
    base = FIX['phoneSettings' if kind == 'phone' else 'watchSettings']
    entries = {}
    for typ, items in base.items():
        for k, v in items.items():
            entries[k] = (typ, k, v)
    for k, v in (overrides or {}).items():
        typ = 'boolean' if isinstance(v, bool) else 'int' if isinstance(v, int) else 'string'
        entries[k] = (typ, k, v)
    # a stamp from the future: whatever the other emulator still has in the data layer is older and is ignored
    entries['syncTs'] = ('long', 'syncTs', clock_ms() + 10 * 365 * 86_400_000)
    # the watch knows the name of the main queue only; the phone and the watch synchronise it, so both must agree
    main = f"{FIX['mainQueue']['region']}:{FIX['mainQueue']['queue']}"
    for q, label in FIX['labels'][lang].items():
        if kind == 'phone' or q == main:
            entries['label_' + q] = ('string', 'label_' + q, label)
    return prefs(list(entries.values()))


def schedule_xml(queue, scenario):
    now = clock_ms()
    c = FIX['clock']
    today = dt.date.fromisoformat(c['date'])
    q = FIX['queues'][queue]
    days = [f'{today}={slots(q["today"])}']
    if scenario == 'known':
        days.append(f'{today + dt.timedelta(days=1)}={slots(q["tomorrow"])}')
    fetched = now - c['fetchedMinutesAgo'] * 60_000
    return prefs([('long', 'tomorrowChecked', fetched), ('string', 'days', ';'.join(days)),
                  ('long', 'fetched', fetched), ('long', 'updatedAtSrc', 0)])


def put_prefs(dev, name, content):
    with tempfile.NamedTemporaryFile('w', suffix='.xml', delete=False, encoding='utf-8') as f:
        f.write(content)
    adb(dev, 'push', f.name, '/data/local/tmp/fx.xml')
    os.unlink(f.name)
    sh(dev, f"run-as {PKG} cp /data/local/tmp/fx.xml 'shared_prefs/{name}.xml'")


def set_clock(dev, ms=None):
    sh(dev, 'settings put global auto_time 0; settings put global auto_time_zone 0')
    sh(dev, f"cmd alarm set-timezone {FIX['clock']['timezone']}")
    sh(dev, f'cmd alarm set-time {ms if ms is not None else clock_ms()}')


def real_clock(dev):
    sh(dev, 'cmd alarm set-timezone Europe/Kyiv')
    sh(dev, f'cmd alarm set-time {int(time.time() * 1000)}')
    sh(dev, 'settings put global auto_time 1; settings put global auto_time_zone 1')


def load(dev, kind, scenario, lang, overrides=None):
    """The fixture into the app on [dev]; the app is stopped, the clock is the fixed one."""
    sh(dev, f'am force-stop {PKG}')
    # the fixed clock first: a tile that is drawn before it is set sees fixture data that is a day old and caches the amber
    # "data from 07.12 18:22" warning
    set_clock(dev, clock_ms())
    sh(dev, f"cmd locale set-app-locales {PKG} --locales {lang}")
    # the folder is not there on an emulator where the app has not been started yet (a clean read-only one)
    sh(dev, f"run-as {PKG} sh -c 'mkdir -p shared_prefs; rm -f shared_prefs/sched*.xml shared_prefs/schedule_sync.xml'")
    put_prefs(dev, 'sched', schedule_xml(f"{FIX['mainQueue']['region']}:{FIX['mainQueue']['queue']}", scenario))
    if kind == 'phone':
        for q in FIX['extraQueues']:
            put_prefs(dev, f'sched_{q}', schedule_xml(q, scenario))
    put_prefs(dev, 'settings', settings_xml(kind, lang, overrides))
    now = clock_ms()
    put_prefs(dev, 'refresh', prefs([('long', 'attempt', now)]))
    set_clock(dev, now)


def shoot(dev, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    # wait until the picture stops changing: a swipe or a tile update may still be animating
    data = adb(dev, 'exec-out', 'screencap', '-p', binary=True)
    for _ in range(10):
        pause(1.2)
        again = adb(dev, 'exec-out', 'screencap', '-p', binary=True)
        if again == data:
            break
        data = again
    with open(path, 'wb') as f:
        f.write(data)
    print('  ', os.path.relpath(path, ROOT), flush=True)


# ------------------------------------------------------------------ the phone

def phone_prepare(profile='phone'):
    sh(PHONE, 'svc wifi disable; svc data disable')
    sh(PHONE, f'pm grant {PKG} android.permission.POST_NOTIFICATIONS')  # no "notifications are blocked" warning
    w, h, dpi = PROFILES[profile]
    sh(PHONE, f'wm size {w}x{h}; wm density {dpi}')
    sh(PHONE, 'settings put global sysui_demo_allowed 1')
    for cmd in ('enter', ):
        sh(PHONE, f'am broadcast -a com.android.systemui.demo -e command {cmd}')
    sh(PHONE, 'am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1825')
    sh(PHONE, 'am broadcast -a com.android.systemui.demo -e command battery -e level 100 -e plugged false')
    sh(PHONE, 'am broadcast -a com.android.systemui.demo -e command network -e wifi show -e level 4 -e mobile show -e datatype none -e level 4')
    sh(PHONE, 'am broadcast -a com.android.systemui.demo -e command notifications -e visible false')


def phone_restore():
    sh(PHONE, 'am broadcast -a com.android.systemui.demo -e command exit')
    sh(PHONE, 'wm size reset; wm density reset')
    sh(PHONE, 'svc wifi enable; svc data enable')
    real_clock(PHONE)


def ui_tap_text(dev, text, retries=3):
    """Taps the element whose text or description is [text] (found by uiautomator)."""
    import re
    for _ in range(retries):
        sh(dev, 'uiautomator dump /sdcard/ui.xml')
        xml = sh(dev, 'cat /sdcard/ui.xml')
        for m in re.finditer(r'<node [^>]*?(?:text|content-desc)="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
            if m.group(1) == text:
                x = (int(m.group(2)) + int(m.group(4))) // 2
                y = (int(m.group(3)) + int(m.group(5))) // 2
                sh(dev, f'input tap {x} {y}')
                return True
        pause(1)
    raise RuntimeError(f'no "{text}" on the screen of {dev}')


def phone_scenes(scenario, lang, out, profile='phone', with_watch=False):
    d = os.path.join(out, profile)
    w, h, dpi = PROFILES[profile]
    dens = dpi / 160
    # the pill with the three tabs is centred at the bottom; the offsets are measured in dp
    nav_y = int(h - 64 * dens)
    NAV = {'now': (int(w / 2 - 53 * dens), nav_y), 'queues': (int(w / 2 + 20 * dens), nav_y), 'settings': (int(w / 2 + 74 * dens), nav_y)}

    def scene(name, overrides=None, activity='.phone.MainActivity', extra='', tab=None, scroll=False):
        if not want(name):
            return
        # with a paired watch: it first, the two apps synchronise settings and the watch must hold the same names
        if with_watch:
            load(WATCH, 'wear', scenario, lang)
        load(PHONE, 'phone', scenario, lang, overrides)
        sh(PHONE, f'am start -n {PKG}/app.wattlo{activity} {extra}')
        pause(4)
        if tab:
            sh(PHONE, 'input tap %d %d' % NAV[tab]); pause(2)
        if scroll:
            sh(PHONE, f'input swipe {w // 2} {int(h * 0.79)} {w // 2} {int(h * 0.23)} 400'); pause(1)
        shoot(PHONE, os.path.join(d, name + '.png'))

    scene('01-now-ribbon', {'appView': 'RIBBON'})                       # the day and a tail for tomorrow as a ribbon
    scene('02-now-rings', {'appView': 'RING', 'appRings': 2})           # the same with the day rings
    scene('03-queues', {'appView': 'RIBBON'}, tab='queues')
    scene('04-widgets', None, '.phone.WidgetPreviewActivity', '--es page store1')   # the widgets, as on a home screen
    scene('05-widgets-large', None, '.phone.WidgetPreviewActivity', '--es page store2')
    scene('06-settings', {'appView': 'RIBBON'}, tab='settings')
    scene('07-settings-more', {'appView': 'RIBBON'}, tab='settings', scroll=True)   # the settings further down


# ------------------------------------------------------------------ the watch

def watch_home():
    sh(WATCH, 'input keyevent KEYCODE_WAKEUP; input keyevent KEYCODE_HOME')
    pause(1.5)


def add_tiles():
    """The four tiles into the carousel of a clean watch, in the order that watch_scenes swipes through: radar, ring, arc, line.
    (A debug broadcast of the Wear OS system UI; on an emulator that has them already they would be there twice.)"""
    for name in ('WattloRadarTileService', 'WattloTileService', 'WattloArcTileService', 'WattloLineTileService'):
        sh(WATCH, f'am broadcast -a com.google.android.wearable.app.DEBUG_SURFACE --es operation add-tile --ecn component {PKG}/{PKG}.{name}')
        pause(2)


def watch_scenes(scenario, lang, out):
    d = os.path.join(out, 'wear')
    tiles = ['01-tile-radar', '02-tile-ring', '03-tile-arc', '04-tile-line']
    if want(*tiles):
        # the tile host keeps what it has drawn (the word "tomorrow" on the arc tile stays in the language of the first
        # render), so it is restarted for every language
        for host in ('com.google.android.clockwork.sysui', 'com.google.android.wearable.protolayout.renderer'):
            sh(WATCH, f'am force-stop {host}')
        pause(8)
        # the tiles, in the order of the carousel on the emulator: radar, ring, arc, line
        load(WATCH, 'wear', scenario, lang)
        pause(4)
        set_clock(WATCH)   # a second time: the tiles that were asked for an update too early rebuild themselves now
        pause(4)
        watch_home()
        for name in tiles:
            sh(WATCH, 'input swipe 430 240 50 240 150')
            pause(4)  # the swipe has to settle, or the neighbour tile shows through
            if want(name):
                shoot(WATCH, os.path.join(d, name + '.png'))
    if want('05-tile-two-rings'):
        # the ring tile with two rings of 12 hours
        load(WATCH, 'wear', scenario, lang, {'tileRings': 2})
        pause(2)
        watch_home()
        for _ in range(2):
            sh(WATCH, 'input swipe 430 240 50 240 150')
            pause(3)
        shoot(WATCH, os.path.join(d, '05-tile-two-rings.png'))
    # the app: the top of the screen, then scrolled to the ribbon (the straight line view) or to the ring
    # (name, view, where the top of the chart view should be on the screen, px; None: not scrolled)
    for name, view, top in (('06-app-top', 'LINE', None), ('07-app-ribbon', 'LINE', RIBBON_TOP), ('08-app-ring', 'RING', RING_TOP)):
        if not want(name):
            continue
        load(WATCH, 'wear', scenario, lang, {'appView': view})
        sh(WATCH, f'am start -n {PKG}/.MainActivity')
        pause(4)
        if top is not None:
            scroll_chart_to(WATCH, top)
        shoot(WATCH, os.path.join(d, name + '.png'))


# ------------------------------------------------------------------ main

def reset_data_layer(devices):
    """Forget the schedules that the emulators have given each other (Wear Data Layer, kept by Google Play services).

    The watch takes the phone's item when it is not older than its own data. After the emulators have run on the real time
    they hold a real schedule that is newer than the fixture (the clock of the fixture is in the past), so on the next
    start the watch drops the fixture for it: today's chart disappears and only the real day is left. Clearing the
    storage of the services on the emulators of this run removes those items (and the pairing of the emulators, which the
    pictures do not need). Emulators that were just started read-only are clean and are not touched."""
    for dev in devices:
        sh(dev, 'pm clear com.google.android.gms')
    if devices:
        pause(25)


def main():
    global PHONE, WATCH, SCENES
    ap = argparse.ArgumentParser(description='Store pictures from the fixture; for all languages at once see screenshots_all.py')
    ap.add_argument('--lang', default='uk,ru,en')
    ap.add_argument('--scenario', default='known,unknown')
    ap.add_argument('--only', choices=['phone', 'wear'])
    ap.add_argument('--device', default='phone,tablet7,tablet10', help='phone-emulator profiles; tablets only in the known scenario')
    ap.add_argument('--phone', default=PHONE, help='adb serial of the phone emulator')
    ap.add_argument('--watch', default=WATCH, help='adb serial of the watch emulator')
    ap.add_argument('--scenes', help='only these pictures, e.g. 01-now-ribbon,07-app-ribbon (names without .png)')
    ap.add_argument('--no-reset', action='store_true', help='do not clear the Data Layer (emulators that are known to be clean)')
    ap.add_argument('--add-tiles', action='store_true', help='put the four tiles into the carousel of a clean watch emulator')
    ap.add_argument('--with-watch', action='store_true', help='load the watch before every phone picture (emulators that are paired)')
    a = ap.parse_args()
    PHONE, WATCH = a.phone, a.watch
    if a.scenes:
        SCENES = set(a.scenes.split(','))
        unknown = SCENES - set(PHONE_SCENES) - set(WATCH_SCENES)
        if unknown:
            ap.error('unknown scenes: ' + ', '.join(sorted(unknown)))
    do_phone = a.only != 'wear' and want(*PHONE_SCENES)
    do_watch = a.only != 'phone' and want(*WATCH_SCENES)
    try:
        if not a.no_reset:
            reset_data_layer(([PHONE] if do_phone else []) + ([WATCH] if do_watch else []))
        if a.add_tiles and do_watch and want('01-tile-radar', '02-tile-ring', '03-tile-arc', '04-tile-line', '05-tile-two-rings'):
            add_tiles()
        for lang in a.lang.split(','):
            for scenario in a.scenario.split(','):
                print(f'== {lang} / {scenario}', flush=True)
                out = os.path.join(ROOT, 'screenshots', lang, scenario)
                if do_phone:
                    for profile in a.device.split(','):
                        if profile != 'phone' and scenario != 'known':
                            continue
                        phone_prepare(profile)
                        phone_scenes(scenario, lang, out, profile, a.with_watch)
                if do_watch:
                    watch_scenes(scenario, lang, out)
    finally:
        if do_phone:
            phone_restore()
        if do_watch:
            sh(WATCH, 'svc wifi enable; svc data enable')
            real_clock(WATCH)
            sh(WATCH, f'cmd locale set-app-locales {PKG} --locales ""')


if __name__ == '__main__':
    sys.exit(main())
