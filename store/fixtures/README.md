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

## Widget pictures for the launcher

`store/render_widget_previews.py` draws every widget from the same data set (the fixed moment and the queues above) and
writes the pictures of the launcher's list of widgets (`android:previewImage`) to `phone/src/main/res/drawable[-uk|-ru]-nodpi/`.
The pictures are static: **when a widget changes, run the script and commit the result.** Details are in the docstring of the script.

The same run makes the store picture with all the widgets (`store/render_widgets_overview.py`, 1920x1080, one per language:
`store/screenshots/<lang>/known/phone/07-widgets-all.png`); `store/make_play_set.py` puts it into `store/play/<lang>/phone/7.png`, the 7th
phone picture of the Google Play page. **After a change of the widgets the store picture must be replaced on Google Play with the next update**
(run `render_widget_previews.py`, then `make_play_set.py`, and upload `store/play/<lang>/phone/7.png`).

## Tile pictures for the watch

`store/render_tile_previews.py` cuts the pictures of the "add a tile" list on the watch (`androidx.wear.tiles.PREVIEW`) from the tile screenshots of
`store/screenshots.py` (`wear/src/main/res/drawable[-uk|-ru]-nodpi/tile_preview_<ring|radar|arc|line>.png`). They are static: **when a tile changes,
run `python3 store/render_tile_previews.py --shoot` (it takes new watch screenshots first) and commit the result.** The tile screenshots of
different tiles are taken a minute or so apart, so the time left may differ by a minute from picture to picture.
