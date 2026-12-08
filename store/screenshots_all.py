#!/usr/bin/env python3
"""All the store pictures with few clicks: store/screenshots.py on emulators that are started and stopped here.

By default one "lane" works: a phone emulator and a watch emulator (the pictures of the phone and of the watch are made at the
same time, they do not depend on each other), and the languages go one after another on that pair, so the PC stays usable
(the processes also run with a low priority). With --lanes 3 every language gets a pair of its own: all three languages take
about as long as one (~4.5 min instead of ~15), but the load is heavy (6 emulators, ~4 GB each). The emulators run with the software
renderer (the host GPU made them crash) and read-only (that is what lets several of one AVD run at once: what the pictures do to
an emulator is thrown away). The AVD itself may hold a real schedule in the Data Layer from earlier runs, so every job clears it
first (screenshots.py does that at its start).

  python3 store/screenshots_all.py                              # uk, ru, en one after another; both scenarios; phone, tablets, watch
  python3 store/screenshots_all.py --lanes 3                    # the languages at the same time (fast, heavy)
  python3 store/screenshots_all.py --scenes 01-now-ribbon       # only that picture, in all the languages
  python3 store/screenshots_all.py --lang en --only wear --play # one language, the watch only, then make_play_set.py

The debug builds of the phone and of the watch must be built (./gradlew :phone:assembleDebug :wear:assembleDebug, or --build).
No other emulator may be running: a running one that was not started read-only blocks the others. About 4 GB of memory per lane.
"""
import argparse
import os
import subprocess
import sys
import tempfile
import time

ROOT = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(ROOT)
SDK = os.path.expanduser('~/Android/Sdk')
ADB = os.path.join(SDK, 'platform-tools', 'adb')
EMULATOR = os.path.join(SDK, 'emulator', 'emulator')
AVD_PHONE, AVD_WATCH = 'Pixel_10a', 'Wear_OS_XL_Round'
APK_PHONE = os.path.join(REPO, 'phone/build/outputs/apk/debug/phone-debug.apk')
APK_WATCH = os.path.join(REPO, 'wear/build/outputs/apk/debug/wear-debug.apk')
BASE_PORT = 5570   # lane i: the phone on BASE + 4 * i, the watch on BASE + 4 * i + 2
BOOT_SECONDS = 420


def adb(serial, *args, check=False):
    r = subprocess.run([ADB, '-s', serial, *args], capture_output=True, text=True)
    if check and r.returncode != 0:
        raise RuntimeError(f'adb {serial} {args}: {r.stderr}')
    return r.stdout.strip()


def emulators_running():
    out = subprocess.run([ADB, 'devices'], capture_output=True, text=True).stdout
    return [line.split()[0] for line in out.splitlines()[1:] if line.startswith('emulator-')]


def start(avd, port, logdir):
    log = open(os.path.join(logdir, f'emulator-{port}.log'), 'w')
    return subprocess.Popen(
        ['nice', '-n', '10', EMULATOR, '-avd', avd, '-port', str(port), '-read-only', '-no-snapshot', '-no-audio', '-no-boot-anim', '-no-window',
         '-gpu', 'swiftshader_indirect'],   # software rendering: the host GPU crashed the emulators during the pictures
        stdout=log, stderr=subprocess.STDOUT, start_new_session=True)


def wait_booted(serials):
    deadline = time.time() + BOOT_SECONDS
    pending = set(serials)
    while pending and time.time() < deadline:
        for s in list(pending):
            if adb(s, 'shell', 'getprop', 'sys.boot_completed') == '1':
                pending.discard(s)
        time.sleep(3)
    if pending:
        raise RuntimeError('did not boot in time: ' + ', '.join(sorted(pending)))


def settle(phones, watches):
    """Many emulators on software rendering are slow just after the boot: the launcher then shows "isn't responding" over
    everything. Wait, close such dialogs, and turn the animations of the phones off (the pictures need none)."""
    time.sleep(45)
    for s in phones:
        for key in ('window_animation_scale', 'transition_animation_scale', 'animator_duration_scale'):
            adb(s, 'shell', 'settings', 'put', 'global', key, '0')
    for s in phones + watches:
        adb(s, 'shell', 'am', 'broadcast', '-a', 'android.intent.action.CLOSE_SYSTEM_DIALOGS')
        adb(s, 'shell', 'input', 'keyevent', 'KEYCODE_HOME')


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument('--lang', default='uk,ru,en')
    ap.add_argument('--scenario', default='known,unknown', help="'known', 'unknown' or both (comma-separated); the Play set uses only 'known'")
    ap.add_argument('--lanes', type=int, default=1, help='emulator pairs at once (default 1: one language at a time, the PC stays usable; 3 = all languages at once, fast but heavy)')
    ap.add_argument('--only', choices=['phone', 'wear'])
    ap.add_argument('--device', default='phone,tablet7,tablet10')
    ap.add_argument('--scenes', help='only these pictures (names without .png)')
    ap.add_argument('--build', action='store_true', help='build the debug apps first')
    ap.add_argument('--play', action='store_true', help='then pick the set for Google Play (make_play_set.py)')
    ap.add_argument('--keep', action='store_true', help='leave the emulators running')
    a = ap.parse_args()

    langs = a.lang.split(',')
    lanes = max(1, min(a.lanes, len(langs)))
    running = emulators_running()
    if running:
        sys.exit('Emulators are running already: ' + ', '.join(running) + '. Stop them first (adb -s <serial> emu kill): '
                 'only read-only ones can share an AVD.')
    if a.build:
        subprocess.run(['./gradlew', ':phone:assembleDebug', ':wear:assembleDebug', '-q'], cwd=REPO, check=True)
    for apk in ([APK_PHONE] if a.only != 'wear' else []) + ([APK_WATCH] if a.only != 'phone' else []):
        if not os.path.exists(apk):
            sys.exit(f'{apk} is missing: build the debug apps (--build)')

    logdir = tempfile.mkdtemp(prefix='wattlo-emulators-')
    procs, phones, watches = [], [], []
    try:
        for i in range(lanes):
            if a.only != 'wear':
                port = BASE_PORT + 4 * i
                phones.append(f'emulator-{port}')
                procs.append(start(AVD_PHONE, port, logdir))
            if a.only != 'phone':
                port = BASE_PORT + 4 * i + 2
                watches.append(f'emulator-{port}')
                procs.append(start(AVD_WATCH, port, logdir))
        print(f'{len(procs)} emulators starting (logs: {logdir})', flush=True)
        serials = phones + watches
        wait_booted(serials)
        for s in phones:
            adb(s, 'install', '-r', APK_PHONE, check=True)
        for s in watches:
            adb(s, 'install', '-r', APK_WATCH, check=True)
        settle(phones, watches)
        print('booted, installed; taking the pictures', flush=True)

        # the languages go round the lanes; in a lane the phone and the watch work at the same time
        jobs = []
        for i in range(lanes):
            mine = ','.join(langs[i::lanes])
            for kind, serial in (('phone', phones[i] if phones else None), ('wear', watches[i] if watches else None)):
                if serial is None:
                    continue
                cmd = ['nice', '-n', '10', sys.executable, '-u', os.path.join(ROOT, 'screenshots.py'), '--lang', mine, '--scenario', a.scenario,
                       '--only', kind, '--device', a.device, '--add-tiles']
                cmd += ['--phone', serial] if kind == 'phone' else ['--watch', serial]
                if a.scenes:
                    cmd += ['--scenes', a.scenes]
                jobs.append((f'lane {i} {kind} [{mine}]', subprocess.Popen(cmd, cwd=REPO)))
        failed = []
        for name, p in jobs:
            if p.wait() != 0:
                failed.append(name)
        if failed:
            print('FAILED: ' + '; '.join(failed), flush=True)
            return 1
        if a.play:
            subprocess.run([sys.executable, os.path.join(ROOT, 'make_play_set.py')], check=True)
        print('done', flush=True)
        return 0
    finally:
        if not a.keep:
            for s in phones + watches:
                adb(s, 'emu', 'kill')
            for p in procs:
                try:
                    p.wait(timeout=30)
                except subprocess.TimeoutExpired:
                    p.kill()


if __name__ == '__main__':
    sys.exit(main())
