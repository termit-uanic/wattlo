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
import subprocess
import sys
import tempfile
import time
import xml.sax.saxutils as sax
from zoneinfo import ZoneInfo

ROOT = os.path.dirname(os.path.abspath(__file__))
ADB = os.path.expanduser('~/Android/Sdk/platform-tools/adb')
PKG = 'app.wattlo'
PHONE, WATCH = 'emulator-5554', 'emulator-5556'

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
    sh(dev, f"cmd locale set-app-locales {PKG} --locales {lang}")
    sh(dev, f"run-as {PKG} sh -c 'rm -f shared_prefs/sched*.xml shared_prefs/schedule_sync.xml'")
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
    print('  ', os.path.relpath(path, ROOT))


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


def watch_online():
    return WATCH in adb(PHONE, 'devices').split() or WATCH in subprocess.run([ADB, 'devices'], capture_output=True, text=True).stdout


def phone_scenes(scenario, lang, out, profile='phone'):
    d = os.path.join(out, profile)
    w, h, dpi = PROFILES[profile]
    dens = dpi / 160
    # the pill with the three tabs is centred at the bottom; the offsets are measured in dp
    nav_y = int(h - 64 * dens)
    NAV = {'now': (int(w / 2 - 53 * dens), nav_y), 'queues': (int(w / 2 + 20 * dens), nav_y), 'settings': (int(w / 2 + 74 * dens), nav_y)}
    with_watch = watch_online()

    def start(overrides=None, activity='.phone.MainActivity', extra=''):
        # the watch first: the two apps synchronise settings, and the watch must hold the same names
        if with_watch:
            load(WATCH, 'wear', scenario, lang)
        load(PHONE, 'phone', scenario, lang, overrides)
        sh(PHONE, f'am start -n {PKG}/app.wattlo{activity} {extra}')
        pause(4)

    # 01: the main screen with the ribbon (the day and a tail for tomorrow)
    start({'appView': 'RIBBON'})
    shoot(PHONE, os.path.join(d, '01-now-ribbon.png'))
    # 02: the same with the day rings
    start({'appView': 'RING', 'appRings': 2})
    shoot(PHONE, os.path.join(d, '02-now-rings.png'))
    # 03: the queues
    start({'appView': 'RIBBON'})
    sh(PHONE, 'input tap %d %d' % NAV['queues']); pause(2)
    shoot(PHONE, os.path.join(d, '03-queues.png'))
    # 04, 05: the widgets, as on a home screen
    start(None, '.phone.WidgetPreviewActivity', '--es page store1')
    shoot(PHONE, os.path.join(d, '04-widgets.png'))
    start(None, '.phone.WidgetPreviewActivity', '--es page store2')
    shoot(PHONE, os.path.join(d, '05-widgets-large.png'))
    # 06, 07: the settings (the top and further down)
    start({'appView': 'RIBBON'})
    sh(PHONE, 'input tap %d %d' % NAV['settings']); pause(2)
    shoot(PHONE, os.path.join(d, '06-settings.png'))
    sh(PHONE, f'input swipe {w // 2} {int(h * 0.79)} {w // 2} {int(h * 0.23)} 400'); pause(1)
    shoot(PHONE, os.path.join(d, '07-settings-more.png'))


# ------------------------------------------------------------------ the watch

def watch_home():
    sh(WATCH, 'input keyevent KEYCODE_WAKEUP; input keyevent KEYCODE_HOME')
    pause(1.5)


def watch_scenes(scenario, lang, out):
    d = os.path.join(out, 'wear')
    # the tiles, in the order of the carousel on the emulator: radar, ring, arc, line
    load(WATCH, 'wear', scenario, lang)
    pause(4)
    set_clock(WATCH)   # a second time: the tiles that were asked for an update too early rebuild themselves now
    pause(4)
    watch_home()
    for n, name in enumerate(['01-tile-radar', '02-tile-ring', '03-tile-arc', '04-tile-line'], 1):
        sh(WATCH, 'input swipe 430 240 50 240 150')
        pause(4)  # the swipe has to settle, or the neighbour tile shows through
        shoot(WATCH, os.path.join(d, name + '.png'))
    # the ring tile with two rings of 12 hours
    load(WATCH, 'wear', scenario, lang, {'tileRings': 2})
    pause(2)
    watch_home()
    for _ in range(2):
        sh(WATCH, 'input swipe 430 240 50 240 150')
        pause(3)
    shoot(WATCH, os.path.join(d, '05-tile-two-rings.png'))
    # the app: the top of the screen, then scrolled to the ribbon (the straight line view) or to the ring
    for name, view, scroll in (('06-app-top', 'LINE', None), ('07-app-ribbon', 'LINE', 180), ('08-app-ring', 'RING', 300)):
        load(WATCH, 'wear', scenario, lang, {'appView': view})
        sh(WATCH, f'am start -n {PKG}/.MainActivity')
        pause(4)
        if scroll:
            sh(WATCH, f'input swipe 240 400 240 {400 - scroll} 300')
            pause(2)
        shoot(WATCH, os.path.join(d, name + '.png'))


# ------------------------------------------------------------------ main

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--lang', default='uk,ru,en')
    ap.add_argument('--scenario', default='known,unknown')
    ap.add_argument('--only', choices=['phone', 'wear'])
    ap.add_argument('--device', default='phone,tablet7,tablet10', help='phone-emulator profiles; tablets only in the known scenario')
    a = ap.parse_args()
    try:
        for lang in a.lang.split(','):
            for scenario in a.scenario.split(','):
                print(f'== {lang} / {scenario}')
                out = os.path.join(ROOT, 'screenshots', lang, scenario)
                if a.only != 'wear':
                    for profile in a.device.split(','):
                        if profile != 'phone' and scenario != 'known':
                            continue
                        phone_prepare(profile)
                        phone_scenes(scenario, lang, out, profile)
                if a.only != 'phone':
                    watch_scenes(scenario, lang, out)
    finally:
        if a.only != 'wear':
            phone_restore()
        if a.only != 'phone':
            sh(WATCH, 'svc wifi enable; svc data enable')
            real_clock(WATCH)
            sh(WATCH, f'cmd locale set-app-locales {PKG} --locales ""')


if __name__ == '__main__':
    sys.exit(main())
