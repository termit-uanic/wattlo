# Data for the store screenshots

`scenario.json` is the one data set every store screenshot is made from: the fixed moment (2026-12-07, 18:25 Kyiv),
the schedules of three queues for today and tomorrow, the names of the queues in each language and the settings of the
phone and the watch. `store/screenshots.py` puts it into the apps on the emulators, so screenshots of every language and
every scenario show the same data, and a new screenshot after a change of the apps matches the old ones.

| Queue | Name (en / uk / ru) | At 18:25 |
|---|---|---|
| Poltava 5.2 (main) | Home / Дім / Дом | power is on, goes off at 21:30 |
| Lviv 1.2 | Parents / Батьки / Родители | no power, comes back at 19:30 |
| Poltava 2.1 | Cottage / Дача / Дача | power is on, goes off at 20:00 |

Scenarios: `known` (tomorrow's schedule is published) and `unknown` (it is not yet: the ribbon shows the grey
capsule of tomorrow). Schedules are written as half-hour intervals (`"off": ["04:00-07:00"]`, `"maybe"` for the yellow
"switching" slots); change them here, not in the pictures.

## Run

Both debug builds must be installed (`./gradlew :phone:installDebug :wear:installDebug` on the emulators
`emulator-5554` and `emulator-5556`).

```bash
python3 store/screenshots.py                              # uk, ru, en; known and unknown
python3 store/screenshots.py --lang uk --scenario known   # one set
python3 store/screenshots.py --only wear                  # the watch only
```

Result: `store/screenshots/<lang>/<scenario>/phone/*.png` (1080x2160) and `.../wear/*.png` (454x454).
The script switches Wi-Fi and mobile data off for the run (a refresh would replace the fixture), sets the clock, time
zone, app language and a clean status bar, and puts the real time and the network back at the end.

The widget pictures are made by the debug-only `WidgetPreviewActivity` (`--es page store1|store2`); the watch tiles are
taken from the carousel in the order radar, ring, arc, line.
