package app.wattlo

import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.core.net.toUri
import androidx.core.content.edit
import app.wattlo.core.R
import app.wattlo.Ribbon
import app.wattlo.RibbonData
import app.wattlo.RibbonStyle
import app.wattlo.RibbonView
import app.wattlo.RibbonText
import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

/**
 * App screen (scrollable, including with the bezel):
 *  1) status and countdown,
 *  2) outages for today / tomorrow,
 *  3) last update time, "Refresh" button,
 *  4) settings: source, queue, yellow slots, notifications.
 */
class MainActivity : Activity() {
    private lateinit var head: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var lists: LinearLayout
    private lateinit var footer: TextView
    private lateinit var btn: TextView
    private lateinit var regionRow: TextView
    private lateinit var sourceRow: TextView
    private lateinit var queueRow: TextView
    private lateinit var yellow: SwitchRow
    private lateinit var notifyToday: SwitchRow
    private lateinit var tileNext: SwitchRow
    private lateinit var notifyTomorrow: SwitchRow
    private lateinit var pushRow: SwitchRow
    private lateinit var quietRow: TextView
    private lateinit var exactRow: TextView
    private lateinit var tileRow: TextView
    private lateinit var tileLabelsRow: TextView
    private lateinit var appViewRow: TextView
    private lateinit var appRingsRow: TextView
    private lateinit var appLabelsRow: TextView
    private lateinit var settingsBox: LinearLayout
    private lateinit var settingsBtn: TextView
    private lateinit var notifyOffRow: TextView
    private lateinit var notifyOnRow: TextView
    private val ui = Handler(Looper.getMainLooper())
    private var busy = false
    private var sidePx = 0
    private var todayDial: DialView? = null
    /** Moves the "now" mark of the line view between the half-hour rebuilds. */
    private var liveUpdate: (() -> Unit)? = null

    /** What the lists and the footer were built for: the day, the half-hour slot, the data and its error. */
    private var shownSlot = ""

    private fun slotKey(now: ZonedDateTime) =
        "${now.toLocalDate()}#${Schedule.slotOf(now)}#${Store.fetchedAt(this)}#${Store.error(this)}#${Settings.appView(this)}#" +
            "${Settings.appRings(this)}#${Settings.appInnerLabels(this)}#${Settings.maybeIsOff(this)}#${Settings.mainLabel(this)}"

    private val tick = object : Runnable {
        override fun run() {
            // Between slot changes only the countdown in the header moves: don't rebuild the whole screen
            if (slotKey(ZonedDateTime.now(Schedule.ZONE)) != shownSlot) render() else updateHead()
            // The countdown is in whole minutes: wake up on the minute boundary instead of every 30 s
            ui.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L + 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The launcher icon on a black background while the app starts (Wear OS quality WO-V15); before super.onCreate
        installSplashScreen()
        super.onCreate(savedInstanceState)
        Refresh.ensure(this)
        window.decorView.setBackgroundColor(Palette.BG)

        val w = resources.displayMetrics.widthPixels
        val side = (w * 0.15f).toInt()
        sidePx = side

        head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumHeight = (w * 0.62f).toInt()
        }
        lists = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false // the rings reach over the side padding of the column
        }
        footer = label(11f, Palette.LABEL).apply { gravity = Gravity.CENTER }
        btn = pill(getString(R.string.refresh), Palette.GREEN, Palette.BG).apply { setOnClickListener { refreshNow() } }
        regionRow = settingRow { pickRegion() }
        sourceRow = settingRow { pickSource() }
        queueRow = settingRow { pickQueue() }
        notifyOffRow = settingRow { onLeadRow(off = true) }
        notifyOnRow = settingRow { onLeadRow(off = false) }
        yellow = switchRow {
            Settings.setMaybeIsOff(this, !Settings.maybeIsOff(this))
            Fetcher.notifyAll(this)
            render()
        }
        tileNext = switchRow {
            Settings.setTileShowNext(this, !Settings.tileShowNext(this))
            Fetcher.notifyAll(this) // redraw the tile right away
            render()
        }
        notifyToday = switchRow {
            val on = !Settings.notifyTodayChanged(this)
            Settings.setNotifyTodayChanged(this, on)
            if (on) askNotificationPermission()
            render()
        }
        notifyTomorrow = switchRow {
            val on = !Settings.notifyTomorrowNew(this)
            Settings.setNotifyTomorrowNew(this, on)
            if (on) askNotificationPermission()
            render()
        }
        pushRow = switchRow {
            Settings.setPushEnabled(this, !Settings.pushEnabled(this))
            render()
        }

        quietRow = settingRow { pickQuiet() }
        exactRow = settingRow { openExactAlarms() }
        tileRow = settingRow { pickTileRings() }
        tileLabelsRow = settingRow { pickTileLabels() }
        appViewRow = settingRow { pickAppView() }
        appRingsRow = settingRow { pickAppRings() }
        appLabelsRow = settingRow { pickAppLabels() }

        settingsBtn = settingRow { toggleSettings() }.apply { gravity = Gravity.CENTER }
        settingsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8f).toInt(), 0, 0)
            val gap = dp(6f).toInt()
            fun add(v: View, last: Boolean = false) =
                addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { if (!last) bottomMargin = gap })
            add(regionRow)
            add(sourceRow)
            add(queueRow)
            add(yellow.card)
            add(tileRow)
            add(tileLabelsRow)
            add(tileNext.card)
            add(appViewRow)
            add(appRingsRow)
            add(appLabelsRow)
            addView(label(13f, Palette.WHITE, bold = true).apply {
                text = getString(R.string.notifications)
                setPadding(0, dp(12f).toInt(), 0, dp(4f).toInt())
            })
            add(notifyOffRow)
            add(notifyOnRow)
            add(notifyToday.card)
            add(notifyTomorrow.card)
            add(pushRow.card)
            add(quietRow)
            add(exactRow, last = true)
            addView(label(11f, Palette.LABEL).apply {
                gravity = Gravity.CENTER
                text = getString(R.string.two_words, getString(R.string.app_name), AppVersion.text(this@MainActivity))
                setPadding(0, dp(12f).toInt(), 0, 0)
            })
        }

        val col = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false // the rings reach over the side padding
            orientation = LinearLayout.VERTICAL
            setPadding(side, (w * 0.12f).toInt(), side, (w * 0.22f).toInt())
            addView(head, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(lists)
            addView(footer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(14f).toInt()
            })
            addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(8f).toInt()
            })
            // The settings are hidden behind a button: most of the time the screen is for reading the schedule.
            addView(settingsBtn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(14f).toInt()
            })
            addView(settingsBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        scroll = ScrollView(this).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            addView(col)
        }
        setContentView(scroll)
        scroll.requestFocus() // rotating the bezel scrolls the screen

        if (Refresh.shouldFetchOnOpen(this)) refreshNow()
    }

    override fun onResume() {
        super.onResume()
        Bridging.update(this) // notifications may have just been allowed or turned off
        shownSlot = "" // the data may have changed while the screen was off: rebuild everything once
        visible = java.lang.ref.WeakReference(this)
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        if (visible?.get() === this) visible = null
        ui.removeCallbacks(tick)
    }

    // ---------------------------------------------------------------- actions

    private fun refreshNow() {
        if (busy) return
        busy = true
        btn.text = getString(R.string.refreshing)
        btn.alpha = 0.6f
        thread {
            Fetcher.refreshAndNotify(applicationContext)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread // the screen was closed while the request ran
                busy = false
                btn.text = getString(R.string.refresh)
                btn.alpha = 1f
                render()
            }
        }
    }

    /** Another region has its own queues and sites: the source and the queue start again from the defaults. */
    private fun pickRegion() {
        val all = Region.sorted(this)
        showRoundList(getString(R.string.region), all.map { getString(it.nameRes) }, all.indexOf(Settings.region(this))) { i ->
            applySettings { Settings.setRegion(this, all[i]) }
        }
    }

    private fun pickSource() {
        val all = Settings.region(this).sources
        showRoundList(getString(R.string.source), all.map { it.host }, all.indexOf(Settings.source(this))) { i ->
            applySettings { Settings.set(this, source = all[i]) }
        }
    }

    /** Notifications on but blocked by the system: ask for permission first, otherwise pick the time. */
    private fun onLeadRow(off: Boolean) {
        val lead = if (off) Settings.notifyOff(this) else Settings.notifyOn(this)
        if (lead > 0 && !Notify.enabled(this)) askNotificationPermission() else pickLead(off)
    }

    /** Pick the notification lead time; the list scrolls with the bezel. */
    private fun pickLead(off: Boolean) {
        val all = Notify.LEADS
        val cur = if (off) Settings.notifyOff(this) else Settings.notifyOn(this)
        showRoundList(getString(if (off) R.string.before_off else R.string.before_on), all.map { Notify.leadLabel(this, it) }, all.indexOf(cur).coerceAtLeast(0)) { i ->
            if (off) Settings.setNotify(this, off = all[i]) else Settings.setNotify(this, on = all[i])
            if (all[i] > 0) askNotificationPermission()
            Notify.schedule(this)
            render()
        }
    }

    /**
     * Permission not asked yet, or may be asked again: show the system dialog.
     * If denied permanently or turned off in settings: open the app's notification settings.
     */
    private fun askNotificationPermission() {
        if (Notify.enabled(this)) return
        @android.annotation.SuppressLint("InlinedApi") // a String constant: inlined at compile time, so reading it is safe below API 33
        val perm = android.Manifest.permission.POST_NOTIFICATIONS
        val granted = android.os.Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val prefs = getSharedPreferences("notify", MODE_PRIVATE)
        val askedBefore = prefs.getBoolean("asked", false)
        if (!granted && (!askedBefore || shouldShowRequestPermissionRationale(perm))) {
            prefs.edit { putBoolean("asked", true) }
            requestPermissions(arrayOf(perm), 1)
        } else {
            runCatching {
                startActivity(
                    android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                )
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        Notify.schedule(this)
        Bridging.update(this)
        render()
    }

    private fun pickQueue() {
        val all = Settings.queues(this)
        showRoundList(getString(R.string.queue), all.map { getString(R.string.queue_name, it) }, all.indexOf(Settings.queue(this))) { i ->
            applySettings { Settings.set(this, queue = all[i]) }
        }
    }

    private fun toggleSettings() {
        val open = settingsBox.visibility != View.VISIBLE
        settingsBox.visibility = if (open) View.VISIBLE else View.GONE
        settingsBtn.text = getString(
            if (open) R.string.settings_expanded else R.string.settings_collapsed, getString(R.string.settings)
        )
        // bring the opened settings under the thumb
        if (open) scroll.post { scroll.smoothScrollTo(0, settingsBtn.top - dp(10f).toInt()) }
    }

    /** How the day is drawn on the tile: one ring of 24 hours or two rings of 12 hours. */
    private fun pickTileRings() {
        val items = listOf(getString(R.string.tile_rings_one), getString(R.string.tile_rings_two))
        showRoundList(getString(R.string.tile_rings_title), items, Settings.tileRings(this) - 1) { i ->
            Settings.setTileRings(this, i + 1)
            Fetcher.notifyAll(this) // redraw the tile (and the complication) right away
            render()
        }
    }

    /** With two rings: label the hours only outside (0-12) or inside the inner ring as well (12-24). */
    private fun pickTileLabels() {
        val items = listOf(getString(R.string.tile_labels_outer), getString(R.string.tile_labels_both))
        showRoundList(getString(R.string.tile_labels_title), items, if (Settings.tileInnerLabels(this)) 1 else 0) { i ->
            Settings.setTileInnerLabels(this, i == 1)
            Fetcher.notifyAll(this)
            render()
        }
    }

    private fun viewNameRes(v: AppView) = when (v) {
        AppView.RING -> R.string.view_ring
        AppView.LINE -> R.string.view_line
        AppView.TIMELINE -> R.string.view_timeline
        AppView.STAGES -> R.string.view_stages
        AppView.RIBBON -> R.string.view_ribbon
    }

    /** How the app screens draw the schedule; the phone's settings screen sets it for the watch too. */
    private fun pickAppView() {
        val all = AppView.WATCH.toList()
        showRoundList(getString(R.string.app_view_title), all.map { getString(viewNameRes(it)) }, all.indexOf(Settings.appView(this))) { i ->
            Settings.setAppView(this, all[i])
            render()
        }
    }

    /** The same choice for the day dials in the app; it does not touch the tile. */
    private fun pickAppRings() {
        val items = listOf(getString(R.string.tile_rings_one), getString(R.string.tile_rings_two))
        showRoundList(getString(R.string.app_rings_title), items, Settings.appRings(this) - 1) { i ->
            Settings.setAppRings(this, i + 1)
            render()
        }
    }

    private fun pickAppLabels() {
        val items = listOf(getString(R.string.tile_labels_outer), getString(R.string.tile_labels_both))
        showRoundList(getString(R.string.app_labels_title), items, if (Settings.appInnerLabels(this)) 1 else 0) { i ->
            Settings.setAppInnerLabels(this, i == 1)
            render()
        }
    }

    /** Quiet hours: off, a ready-made window, or "Custom…" (the start hour, then the end hour). */
    private fun pickQuiet() {
        val from = Settings.quietFrom(this)
        val to = Settings.quietTo(this)
        val presets = QuietHours.PRESETS
        val items = listOf(getString(R.string.quiet_off)) +
            presets.map { (f, t) -> getString(R.string.time_range, hourLabel(f), hourLabel(t)) } +
            getString(R.string.quiet_custom)
        val current = when {
            !QuietHours.enabled(from, to) -> 0
            else -> presets.indexOf(from to to).let { if (it >= 0) it + 1 else items.lastIndex }
        }
        showRoundList(getString(R.string.quiet_hours), items, current) { i ->
            when (i) {
                0 -> setQuiet(0, 0)
                items.lastIndex -> pickHour(R.string.quiet_from, from) { f ->
                    pickHour(R.string.quiet_to, to) { t -> setQuiet(f, t) }
                }
                else -> presets[i - 1].let { (f, t) -> setQuiet(f, t) }
            }
        }
    }

    private fun setQuiet(from: Int, to: Int) {
        Settings.setQuiet(this, from, to)
        render()
    }

    private fun pickHour(@androidx.annotation.StringRes title: Int, current: Int, onPicked: (Int) -> Unit) {
        showRoundList(getString(title), (0..23).map { hourLabel(it) }, current) { i ->
            onPicked(i)
        }
    }

    private fun applySettings(change: () -> Unit) {
        val before = Triple(Settings.region(this), Settings.source(this), Settings.queue(this))
        change()
        if (before == Triple(Settings.region(this), Settings.source(this), Settings.queue(this))) return
        Fetcher.notifyAll(this)
        render()
        busy = false
        refreshNow()
    }

    // ---------------------------------------------------------------- rendering

    /** Rebuilding the content must keep the scroll position, otherwise a tap lands on the wrong row. */
    private fun render() {
        if (!::scroll.isInitialized) return renderContent()
        val y = scroll.scrollY
        val content = scroll.getChildAt(0)
        // While the settings are on screen, what is above them (the schedule: a ring, a line, the phases, a list of a
        // different length after a change of the queue or the view) may change height. A plain restore of the scroll
        // position would then land on other rows, so the first settings row in view is kept where it is instead.
        val anchor = firstVisibleSettingsRow(content, y)
        val before = anchor?.let { topInContent(it, content) }
        renderContent()
        if (anchor == null || before == null) {
            scroll.post { scroll.scrollTo(0, y) }
            return
        }
        val onLayout = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View?, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                content.removeOnLayoutChangeListener(this)
                // an anchor that is no longer shown (a row that was hidden) cannot hold the position
                if (anchor.isVisible) scroll.scrollTo(0, y + topInContent(anchor, content) - before)
            }
        }
        content.addOnLayoutChangeListener(onLayout)
        // no layout at all (nothing changed in size): do not leave the listener behind for an unrelated one
        scroll.postDelayed({ content.removeOnLayoutChangeListener(onLayout) }, 500)
    }

    /** The settings row that is at the top of the screen (or the first one below it); null when no settings are in view. */
    private fun firstVisibleSettingsRow(content: View, scrollY: Int): View? {
        if (settingsBox.visibility != View.VISIBLE) return null
        for (i in 0 until settingsBox.childCount) {
            val row = settingsBox.getChildAt(i)
            if (row.visibility != View.VISIBLE) continue
            if (topInContent(row, content) + row.height > scrollY) return row.takeIf { topInContent(it, content) < scrollY + scroll.height }
        }
        return null
    }

    /** The top of [v] within the scrolled [content]. */
    private fun topInContent(v: View, content: View): Int {
        var top = 0
        var cur: View = v
        while (cur !== content) {
            top += cur.top
            cur = cur.parent as? View ?: break
        }
        return top
    }

    /** Only the header (state and countdown): cheap, runs every minute. */
    private fun updateHead() {
        val days = Store.load(this, Settings.maybeIsOff(this))
        val maybe = Store.loadMaybe(this)
        val now = ZonedDateTime.now(Schedule.ZONE)
        renderHead(Schedule.status(days, now), now, Schedule.at(maybe, now) == true)
        todayDial?.setNow(now.hour * 60 + now.minute) // the "now" mark of today's ring
        liveUpdate?.invoke()
        updateFooter()
    }

    /** The "Updated 7m ago (18:22)" footer; redrawn every minute so the age keeps moving. */
    private fun updateFooter() {
        val today = ZonedDateTime.now(Schedule.ZONE).toLocalDate()
        val sb = StringBuilder()
        val fetched = Store.fetchedAt(this)
        if (fetched > 0) {
            val t = Instant.ofEpochMilli(fetched).atZone(Schedule.ZONE)
            val whenText = t.format(if (t.toLocalDate() == today) HHMM else DDHHMM)
            val ago = Fmt.ago(this, java.time.Duration.ofMillis(System.currentTimeMillis() - fetched))
            sb.append(if (ago.isEmpty()) getString(R.string.updated_at, whenText) else getString(R.string.updated_age, ago, whenText))
        } else if (!busy) sb.append(getString(R.string.never_updated))
        val err = Store.error(this)
        err?.let { sb.append("\n").append(getString(R.string.warning_prefix, it)) }
        val stale = Store.isStale(this)
        if (stale && err == null) sb.insert(0, "⚠ ")
        footer.text = sb
        footer.setTextColor(if (err != null || stale) Palette.AMBER else Palette.LABEL)
    }

    private fun renderContent() {
        val days = Store.load(this, Settings.maybeIsOff(this))
        val maybe = Store.loadMaybe(this)
        val now = ZonedDateTime.now(Schedule.ZONE)
        shownSlot = slotKey(now)
        renderHead(Schedule.status(days, now), now, Schedule.at(maybe, now) == true)

        lists.removeAllViews()
        todayDial = null
        liveUpdate = null
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        when (Settings.appView(this)) {
            AppView.LINE -> lineBlocks(days, maybe, now)
            AppView.STAGES -> stageBlocks(days, now)
            else -> {
                dayBlock(R.string.today, today, days[today], maybe[today], Schedule.slotOf(now), now.hour * 60 + now.minute)
                dayBlock(R.string.tomorrow, tomorrow, days[tomorrow], maybe[tomorrow], -1, -1)
            }
        }
        if (maybe.values.any { m -> m.any { it } }) {
            lists.addView(label(11f, Palette.LABEL).apply {
                text = getString(R.string.yellow_hint)
                setPadding(0, dp(8f).toInt(), 0, 0)
            })
        }

        updateFooter()

        val src = Settings.source(this)
        regionRow.text = getString(R.string.two_lines, getString(R.string.region), getString(Settings.region(this).nameRes))
        sourceRow.text = getString(R.string.two_lines, getString(R.string.source), src.host)
        queueRow.text = getString(R.string.two_lines, getString(R.string.queue), Settings.mainQueueText(this))
        val blocked = !Notify.enabled(this)
        for ((row, title, lead) in listOf(
            Triple(notifyOffRow, getString(R.string.before_off), Settings.notifyOff(this)),
            Triple(notifyOnRow, getString(R.string.before_on), Settings.notifyOn(this)),
        )) {
            val warn = blocked && lead > 0
            val label = Notify.leadLabel(this, lead)
            row.text = if (warn) getString(R.string.three_lines, title, label, getString(R.string.notifications_blocked))
            else getString(R.string.two_lines, title, label)
            row.setTextColor(if (warn) Palette.AMBER else Palette.GREY)
        }
        val maybeOff = Settings.maybeIsOff(this)
        yellow.label.text = getString(if (maybeOff) R.string.yellow_as_outage else R.string.yellow_as_power)
        yellow.sw.isChecked = maybeOff

        tileNext.label.text = getString(R.string.tile_next_title)
        tileNext.sw.isChecked = Settings.tileShowNext(this)

        for ((row, title, on) in listOf(
            Triple(notifyToday, getString(R.string.notify_setting_today), Settings.notifyTodayChanged(this)),
            Triple(notifyTomorrow, getString(R.string.notify_setting_tomorrow), Settings.notifyTomorrowNew(this)),
        )) {
            val warn = blocked && on
            row.label.text = if (warn) getString(R.string.two_lines, title, getString(R.string.notifications_blocked))
            else title
            row.label.setTextColor(if (warn) Palette.AMBER else Palette.GREY)
            row.sw.isChecked = on
        }

        pushRow.label.text = getString(R.string.push_setting)
        pushRow.label.setTextColor(Palette.GREY)
        pushRow.sw.isChecked = Settings.pushEnabled(this)

        settingsBtn.text = getString(
            if (settingsBox.isVisible) R.string.settings_expanded else R.string.settings_collapsed,
            getString(R.string.settings)
        )
        tileRow.text = getString(
            R.string.two_lines, getString(R.string.tile_rings_title),
            getString(if (Settings.tileRings(this) == 2) R.string.tile_rings_two else R.string.tile_rings_one)
        )
        tileLabelsRow.text = getString(
            R.string.two_lines, getString(R.string.tile_labels_title),
            getString(if (Settings.tileInnerLabels(this)) R.string.tile_labels_both else R.string.tile_labels_outer)
        )
        appViewRow.text = getString(R.string.two_lines, getString(R.string.app_view_title), getString(viewNameRes(Settings.appView(this))))
        // the ring and the hour numbers of the app only matter for the ring view
        val ringView = Settings.appView(this) == AppView.RING
        appRingsRow.visibility = if (ringView) View.VISIBLE else View.GONE
        appLabelsRow.visibility = if (ringView) View.VISIBLE else View.GONE
        appRingsRow.text = getString(
            R.string.two_lines, getString(R.string.app_rings_title),
            getString(if (Settings.appRings(this) == 2) R.string.tile_rings_two else R.string.tile_rings_one)
        )
        appLabelsRow.text = getString(
            R.string.two_lines, getString(R.string.app_labels_title),
            getString(if (Settings.appInnerLabels(this)) R.string.tile_labels_both else R.string.tile_labels_outer)
        )
        quietRow.text = getString(R.string.two_lines, getString(R.string.quiet_hours), quietLabel(Settings.quietFrom(this), Settings.quietTo(this)))
        // exact reminders need a permission that the user gives in the system settings (Android 12 and later)
        val exactAvailable = android.os.Build.VERSION.SDK_INT >= 31
        exactRow.visibility = if (exactAvailable) View.VISIBLE else View.GONE
        if (exactAvailable) {
            val allowed = getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
            exactRow.text = getString(
                R.string.two_lines, getString(R.string.exact_alarms_title),
                getString(if (allowed) R.string.exact_alarms_on else R.string.exact_alarms_off)
            )
        }
    }

    /** The page where the user allows exact alarms for the app, or else the app's own page in the system settings. */
    private fun openExactAlarms() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val uri = "package:$packageName".toUri()
        val ok = runCatching {
            startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, uri))
        }.isSuccess
        if (!ok) runCatching {
            startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
        }
    }

    private fun hourLabel(h: Int) = "%02d:00".format(h)

    private fun quietLabel(from: Int, to: Int) =
        if (!QuietHours.enabled(from, to)) getString(R.string.quiet_off)
        else getString(R.string.time_range, hourLabel(from), hourLabel(to))

    @android.annotation.SuppressLint("SetTextI18n") // the parts are localized strings, numbers and separators
    private fun renderHead(st: Schedule.Status?, now: ZonedDateTime, switching: Boolean) {
        head.removeAllViews()
        head.background = null
        fun add(v: View, top: Float = 0f) = head.addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dp(top).toInt()
        })
        add(label(11f, Palette.LABEL, bold = true).apply {
            text = getString(R.string.queue_upper, Settings.queue(this@MainActivity)) +
                Settings.mainLabel(this@MainActivity).let { if (it.isEmpty()) "" else " · " + it.uppercase() }
            letterSpacing = 0.1f
        })
        if (st == null) {
            add(label(16f, Palette.GREY, bold = true).apply { text = getString(R.string.no_data) }, 18f)
            add(label(12f, Palette.LABEL).apply {
                text = getString(if (busy) R.string.loading else R.string.press_refresh)
                gravity = Gravity.CENTER
            }, 4f)
            return
        }
        val color = when { switching -> Palette.AMBER; st.off -> Palette.RED; else -> Palette.GREEN }
        // a soft glow of the state's colour behind the words, as on the phone; weaker, because the screen is AMOLED
        head.background = Halo(color, HALO_STRENGTH)
        val title = getString(
            when { switching -> R.string.state_switching_upper; st.off -> R.string.state_off_upper; else -> R.string.state_on_upper }
        )
        add(pill(title, color, Palette.BG, 12f).apply {
            setPadding(dp(10f).toInt(), dp(4f).toInt(), dp(10f).toInt(), dp(4f).toInt())
        }, 10f)
        add(label(34f, Palette.WHITE, bold = true).apply {
            val left = Fmt.duration(this@MainActivity, st.remaining(now).plusSeconds(59)) // round up, like the tile
            text = if (st.changeIsMinimum) getString(R.string.at_least, left) else left
        }, 4f)
        val at = hhmm(st.changeAt, now)
        add(label(14f, Palette.GREY).apply {
            text = getString(
                when {
                    st.changeIsMinimum -> R.string.until_no_change
                    st.off -> R.string.power_on_at
                    else -> R.string.power_off_at
                },
                at
            )
        })
        st.nextLen?.let {
            val len = (if (st.nextEndIsMinimum) "≥ " else "") + Fmt.duration(this, it)
            add(label(12f, Palette.LABEL).apply {
                text = getString(if (st.off) R.string.next_with_power else R.string.next_without_power, len)
            }, 2f)
        }
    }

    /**
     * One day: a screen-wide 24-hour ring with the day, its date and the total in the middle, then the list
     * of outages. The days are told apart by the title in the ring and by a divider and a gap between them.
     * [curSlot] and [nowMinute] are -1 for a day other than today (nothing is over, no "now" mark).
     */
    private fun dayBlock(
        @androidx.annotation.StringRes titleRes: Int, date: java.time.LocalDate,
        flags: BooleanArray?, maybe: BooleanArray?, curSlot: Int, nowMinute: Int,
    ) {
        val summary: String
        val summaryColor: Int
        when {
            flags == null -> { summary = getString(R.string.no_schedule_yet); summaryColor = Palette.LABEL }
            flags.none { it } -> { summary = getString(R.string.power_all_day); summaryColor = Palette.GREEN }
            else -> {
                summary = getString(R.string.minus, Fmt.duration(this, Schedule.offDuration(flags)))
                summaryColor = Palette.RED
            }
        }
        val dial = DialView(
            this,
            DialData(
                flags, maybe, curSlot, nowMinute, Settings.maybeIsOff(this),
                date.format(DateTimeFormatter.ofPattern("d MMMM", java.util.Locale.getDefault())),
                getString(titleRes), summary, summaryColor,
                Settings.appRings(this), Settings.appInnerLabels(this)
            )
        )
        if (curSlot >= 0) todayDial = dial

        if (lists.isNotEmpty()) {
            lists.addView(View(this).apply { setBackgroundColor(Palette.CARD) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(2f).toInt()).apply {
                    topMargin = dp(18f).toInt()
                    bottomMargin = dp(10f).toInt()
                })
        }
        // the ring fills the whole width of the round screen, so it reaches over the side padding of the column
        lists.addView(dial, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            leftMargin = -sidePx
            rightMargin = -sidePx
        })

        if (flags == null) return
        val ranges = Schedule.periods(flags)
        if (ranges.none { it.off }) lists.addView(label(13f, Palette.GREEN).apply { text = getString(R.string.power_all_day) })
        for ((a, b, off) in ranges) {
            if (!off && ranges.size == 1) continue
            val past = curSlot >= 0 && b <= curSlot
            val active = curSlot in a until b
            val hot = if (off) Palette.RED else Palette.GREEN
            val dim = if (off) Palette.RED_DIM else Palette.GREEN_DIM
            val time = label(14f, if (past) Palette.LABEL else Palette.GREY, bold = active).apply {
                text = getString(R.string.time_range, Schedule.slotTime(a), Schedule.slotTime(b))
            }
            // the present period is marked right after its time
            val mark = if (active) label(12f, hot, bold = true).apply { text = "\u25B6" } else null
            val length = label(12f, if (past) hot and 0xB0FFFFFF.toInt() else hot).apply {
                text = Fmt.duration(this@MainActivity, java.time.Duration.ofMinutes((b - a) * 30L))
            }
            // with a large font the length does not fit after the time: it goes to a line of its own
            val dot = dp(16f) // the dot and the gap after it
            val needed = dot + textWidth(time) + (mark?.let { dp(6f) + textWidth(it) } ?: 0f) + dp(6f) + textWidth(length)
            val oneLine = needed <= resources.displayMetrics.widthPixels - 2 * sidePx
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (past) dim else hot)
                    }
                }, LinearLayout.LayoutParams(dp(8f).toInt(), dp(8f).toInt()).apply { rightMargin = dp(8f).toInt() })
                addView(time)
                if (oneLine) {
                    if (mark != null) addView(mark,
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6f).toInt() })
                    addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                    addView(length)
                }
            }
            lists.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(3f).toInt(), 0, dp(3f).toInt())
                addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                if (!oneLine) addView(LinearLayout(context).apply {
                    // the second line: the mark of the present period, then the length
                    gravity = Gravity.CENTER_VERTICAL
                    if (mark != null) addView(mark,
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6f).toInt() })
                    addView(length)
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dot.toInt() })
            })
        }
    }

    // ---------------------------------------------------------------- the line and the stages

    /**
     * The straight ribbon (3 h behind, 12 h ahead; tomorrow outlined in a capsule),
     * the coming changes, and tomorrow as a thin bar of its own (or a note that it is not published yet).
     */
    @android.annotation.SuppressLint("SetTextI18n") // the parts are localized strings, numbers and separators
    private fun lineBlocks(days: Map<LocalDate, BooleanArray>, maybe: Map<LocalDate, BooleanArray>, now: ZonedDateTime) {
        val yellow = Settings.maybeIsOff(this)
        fun data(t: ZonedDateTime) = RibbonData(Ribbon.watch(days, maybe, yellow, t), RibbonText.describe(this, days, maybe, yellow, t))
        val bar = RibbonView(this, data(now), RibbonStyle(barDp = 24f, labelSp = 10f))
        lists.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4f).toInt() })
        liveUpdate = { bar.setData(data(ZonedDateTime.now(Schedule.ZONE))) }

        lists.addView(label(11f, Palette.LABEL, bold = true).apply {
            text = getString(R.string.upcoming_title)
            setPadding(0, dp(10f).toInt(), 0, dp(2f).toInt())
        })
        val changes = Schedule.changes(days, now, 4)
        if (changes.isEmpty()) lists.addView(label(13f, Palette.GREY).apply {
            text = getString(R.string.no_schedule_yet)
        })
        for (t in changes) {
            val off = Schedule.at(days, t) == true
            lists.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3f).toInt(), 0, dp(3f).toInt())
                addView(View(context).apply {
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (off) Palette.RED else Palette.GREEN) }
                }, LinearLayout.LayoutParams(dp(8f).toInt(), dp(8f).toInt()).apply { rightMargin = dp(8f).toInt() })
                addView(label(14f, Palette.WHITE, bold = true).apply {
                    text = "%02d:%02d".format(t.hour, t.minute) +
                        if (t.toLocalDate() == now.toLocalDate()) "" else " " + getString(R.string.event_tomorrow_short)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(label(12f, Palette.LABEL).apply {
                    text = getString(R.string.event_in, Fmt.duration(this@MainActivity, Duration.between(now, t).plusSeconds(59)))
                })
            })
        }

        val tomorrow = now.toLocalDate().plusDays(1)
        lists.addView(label(11f, Palette.LABEL, bold = true).apply {
            text = getString(R.string.tomorrow)
            setPadding(0, dp(12f).toInt(), 0, 0)
        })
        val tomorrowBar = LineBarView(
            this,
            LineBarData(
                DayLine.dayRoles(days[tomorrow], maybe[tomorrow], yellow),
                ticks = if (days[tomorrow] != null) listOf(0f to "00", .5f to "12", 1f to "24") else emptyList(),
                placeholder = if (days[tomorrow] == null) getString(R.string.not_published) else null,
            ),
            16f, 11f,
        )
        lists.addView(tomorrowBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    /** The coming phases of the state one under another, each as tall as it is long: a quick "what next". */
    @android.annotation.SuppressLint("SetTextI18n") // the parts are localized strings, numbers and separators
    private fun stageBlocks(days: Map<LocalDate, BooleanArray>, now: ZonedDateTime) {
        val phases = DayLine.phases(days, now, 4)
        if (phases.isEmpty()) {
            lists.addView(label(14f, Palette.GREY).apply { text = getString(R.string.no_schedule_yet) })
            return
        }
        val dark = 0xFF1A1A1A.toInt()
        // how far the current phase has got: from its start (or from where the data begins) to its end
        val since = Schedule.status(days, now)?.since?.takeIf { it.isBefore(now) } ?: now
        for ((i, p) in phases.withIndex()) {
            val len = Duration.between(p.from, p.to)
            val hours = len.toMinutes() / 60f
            val progress = i == 0 && Duration.between(since, p.to).toMinutes() > 0
            val h = (dp(46f) + dp(8f) * hours).coerceAtMost(dp(96f)).toInt() + if (progress) dp(12f).toInt() else 0
            val line1 = when {
                i == 0 -> getString(R.string.until_time, hhmm(p.to, now))
                p.open -> getString(R.string.time_range, hhmm(p.from, now), "…")
                else -> getString(R.string.time_range, hhmm(p.from, now), hhmm(p.to, now))
            }
            lists.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dp(14f); setColor(if (p.off) Palette.RED else Palette.GREEN) }
                addView(label(12f, dark).apply { text = line1; gravity = Gravity.CENTER })
                addView(label(18f, dark, bold = true).apply {
                    text = (if (p.open) "≥ " else "") + Fmt.duration(this@MainActivity, len)
                    gravity = Gravity.CENTER
                })
                if (progress) {
                    // a thin bar: the dark part is the share of the whole phase that is over
                    val total = Duration.between(since, p.to).toMinutes().toFloat()
                    val done = Duration.between(since, now).toMinutes().toFloat().coerceIn(0f, total)
                    addView(LinearLayout(context).apply {
                        background = GradientDrawable().apply { cornerRadius = dp(3f); setColor(0x33000000) }
                        addView(View(context).apply {
                            background = GradientDrawable().apply { cornerRadius = dp(3f); setColor(0xCC000000.toInt()) }
                        }, LinearLayout.LayoutParams(0, MATCH_PARENT, done))
                        addView(View(context), LinearLayout.LayoutParams(0, MATCH_PARENT, total - done))
                    }, LinearLayout.LayoutParams(MATCH_PARENT, dp(6f).toInt()).apply {
                        topMargin = dp(6f).toInt()
                        leftMargin = dp(22f).toInt()
                        rightMargin = dp(22f).toInt()
                    })
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, h).apply { topMargin = dp(if (i == 0) 6f else 4f).toInt() })
        }
        // the data ends before the next day starts: say so instead of leaving the list hanging
        if (phases.last().open && days[now.toLocalDate().plusDays(1)] == null) {
            lists.addView(label(12f, Palette.LABEL).apply {
                text = getString(R.string.not_published)
                gravity = Gravity.CENTER
                setPadding(0, dp(8f).toInt(), 0, 0)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    // ---------------------------------------------------------------- widgets

    private fun settingRow(onClick: () -> Unit) = label(13f, Palette.GREY).apply {
        setPadding(dp(14f).toInt(), dp(8f).toInt(), dp(14f).toInt(), dp(8f).toInt())
        background = GradientDrawable().apply {
            cornerRadius = dp(18f)
            setColor(Palette.CARD)
        }
        setOnClickListener { onClick() }
    }

    /** A card with a text and a switch; the whole card is the click target, the switch only shows the state. */
    private fun switchRow(onClick: () -> Unit): SwitchRow {
        val text = label(13f, Palette.GREY)
        val sw = Switch(this).apply {
            isClickable = false
            isFocusable = false
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = android.content.res.ColorStateList(states, intArrayOf(Palette.AMBER, Palette.GREY))
            trackTintList = android.content.res.ColorStateList(states, intArrayOf(Palette.AMBER_DIM, Palette.LABEL))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f).toInt(), dp(8f).toInt(), dp(8f).toInt(), dp(8f).toInt())
            background = GradientDrawable().apply {
                cornerRadius = dp(18f)
                setColor(Palette.CARD)
            }
            addView(text, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(sw)
            setOnClickListener { onClick() }
        }
        return SwitchRow(text, sw, card)
    }

    private fun pill(s: String, bg: Int, fg: Int, size: Float = 15f) = label(size, fg, bold = true).apply {
        text = s
        gravity = Gravity.CENTER
        background = GradientDrawable().apply {
            cornerRadius = dp(24f)
            setColor(bg)
        }
        setPadding(0, dp(10f).toInt(), 0, dp(10f).toInt())
    }

    private fun label(sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun textWidth(v: TextView) = v.paint.measureText(v.text.toString())

    private fun hhmm(t: ZonedDateTime, now: ZonedDateTime): String =
        if (t.hour == 0 && t.minute == 0 && t.toLocalDate() != now.toLocalDate()) "24:00" else t.format(HHMM)

    /** The schedule or a setting changed in the background (a refresh, the phone): redraw at once, not at the next minute. */
    private fun dataChanged() {
        ui.post { if (isDestroyed) return@post; if (slotKey(ZonedDateTime.now(Schedule.ZONE)) != shownSlot) render() else updateHead() }
    }

    companion object {
        /** How strong the glow is at its centre (of 255). */
        private const val HALO_STRENGTH = 0x52

        @Volatile private var visible: java.lang.ref.WeakReference<MainActivity>? = null

        /** Called from any thread when the cached schedule, the fetch time or the error changed. */
        fun onDataChanged() { visible?.get()?.dataChanged() }

        val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val DDHHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")
    }
}

private class SwitchRow(val label: TextView, val sw: Switch, val card: LinearLayout)
