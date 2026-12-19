package app.wattlo.phone

import androidx.core.net.toUri
import androidx.core.content.edit
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.wattlo.AppView
import app.wattlo.Extra
import app.wattlo.Fetcher
import app.wattlo.Notify
import app.wattlo.Palette
import app.wattlo.QuietHours
import app.wattlo.Refresh
import app.wattlo.Settings
import app.wattlo.SettingsSync
import app.wattlo.WatchInfo
import app.wattlo.WatchState
import app.wattlo.Region
import app.wattlo.Source
import app.wattlo.core.R as CoreR
import kotlin.concurrent.thread

/** The phone's settings. They belong to this phone; the watch has its own (they will be synchronised later). */
class SettingsActivity : Activity() {
    private val ui by lazy { Ui(this) }
    private lateinit var regionRow: TextView
    private lateinit var sourceRow: TextView
    private lateinit var queueRow: TextView
    private lateinit var gpsRow: TextView
    private val gps by lazy { GpsQueue(this, ::useFoundQueue) }
    private lateinit var extraQueuesRow: TextView
    private lateinit var queueLabelsRow: TextView
    private lateinit var yellow: SwitchRow
    private lateinit var ringsRow: TextView
    private lateinit var labelsRow: TextView
    private lateinit var tileRingsRow: TextView
    private lateinit var tileLabelsRow: TextView
    private lateinit var tileNext: SwitchRow
    private lateinit var wearRingsRow: TextView
    private lateinit var wearLabelsRow: TextView
    private lateinit var watchHint: TextView
    private lateinit var watchGroup: LinearLayout

    /** What the Data Layer says about the watch; the last answer is remembered so the screen does not flicker. */
    private var watchInfo: WatchInfo? = null
    private val uiPrefs by lazy { getSharedPreferences("phone_ui", MODE_PRIVATE) }
    private var watchReady: Boolean
        get() = uiPrefs.getBoolean("watchReady", false)
        set(v) { uiPrefs.edit { putBoolean("watchReady", v) } }
    private lateinit var notifyOffRow: TextView
    private lateinit var notifyOnRow: TextView
    private lateinit var notifyToday: SwitchRow
    private lateinit var notifyTomorrow: SwitchRow
    private lateinit var pushRow: SwitchRow
    private lateinit var viewRow: TextView
    private lateinit var wearViewRow: TextView
    private lateinit var quietRow: TextView
    private lateinit var exactRow: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBack { openTab(Tab.NOW) }

        regionRow = ui.groupRow(R.drawable.ic_tab_queues) { pickRegion() }
        sourceRow = ui.groupRow(R.drawable.ic_cloud) { pickSource() }
        queueRow = ui.groupRow(R.drawable.ic_tab_queues) { pickQueue() }
        gpsRow = ui.groupRow(R.drawable.ic_tab_queues) { gps.start() }
        extraQueuesRow = ui.groupRow(R.drawable.ic_add_circle) { pickExtraQueues() }
        queueLabelsRow = ui.groupRow(R.drawable.ic_text_size) { pickQueueLabels() }
        yellow = ui.switchRow(R.drawable.ic_warning) {
            Settings.setMaybeIsOff(this, !Settings.maybeIsOff(this))
            Fetcher.notifyAll(this)
            render()
        }
        viewRow = ui.groupRow(R.drawable.ic_ring) {
            val all = AppView.PHONE.toList()
            pickOf(CoreR.string.app_view_title, all.map { viewName(it) }.toTypedArray(), all.indexOf(Settings.appView(this))) {
                Settings.setAppView(this, all[it])
            }
        }
        ringsRow = ui.groupRow(R.drawable.ic_ring) { pickRings() }
        labelsRow = ui.groupRow(R.drawable.ic_text_size) { pickLabels() }
        tileRingsRow = ui.groupRow(R.drawable.ic_ring, watchOnly {
            pickOf(CoreR.string.tile_rings_title, rings(), Settings.tileRings(this) - 1) { Settings.setTileRings(this, it + 1) }
        })
        tileLabelsRow = ui.groupRow(R.drawable.ic_text_size, watchOnly {
            pickOf(CoreR.string.tile_labels_title, labels(), if (Settings.tileInnerLabels(this)) 1 else 0) {
                Settings.setTileInnerLabels(this, it == 1)
            }
        })
        tileNext = ui.switchRow(CoreR.drawable.ic_bulb_mono, watchOnly {
            Settings.setTileShowNext(this, !Settings.tileShowNext(this))
            render()
        })
        wearViewRow = ui.groupRow(R.drawable.ic_ring, watchOnly {
            val all = AppView.WATCH.toList()
            pickOf(R.string.watch_app_view_title, all.map { viewName(it) }.toTypedArray(), all.indexOf(Settings.wearAppView(this))) {
                Settings.setWearAppView(this, all[it])
            }
        })
        wearRingsRow = ui.groupRow(R.drawable.ic_ring, watchOnly {
            pickOf(R.string.watch_app_rings_title, rings(), Settings.wearAppRings(this) - 1) { Settings.setWearAppRings(this, it + 1) }
        })
        wearLabelsRow = ui.groupRow(R.drawable.ic_text_size, watchOnly {
            pickOf(R.string.watch_app_labels_title, labels(), if (Settings.wearAppInnerLabels(this)) 1 else 0) {
                Settings.setWearAppInnerLabels(this, it == 1)
            }
        })
        watchHint = ui.label(13f, Palette.AMBER).apply { setPadding(ui.dp(6f).toInt(), 0, ui.dp(6f).toInt(), ui.dp(8f).toInt()) }
        notifyOffRow = ui.groupRow(R.drawable.ic_bell) { onLeadRow(off = true) }
        notifyOnRow = ui.groupRow(R.drawable.ic_bell) { onLeadRow(off = false) }
        notifyToday = ui.switchRow(R.drawable.ic_bell) {
            val on = !Settings.notifyTodayChanged(this)
            Settings.setNotifyTodayChanged(this, on)
            if (on) askNotificationPermission()
            render()
        }
        notifyTomorrow = ui.switchRow(R.drawable.ic_bell) {
            val on = !Settings.notifyTomorrowNew(this)
            Settings.setNotifyTomorrowNew(this, on)
            if (on) askNotificationPermission()
            render()
        }
        pushRow = ui.switchRow(R.drawable.ic_bell) {
            Settings.setPushEnabled(this, !Settings.pushEnabled(this))
            render()
        }
        quietRow = ui.groupRow(R.drawable.ic_clock) { pickQuiet() }
        exactRow = ui.groupRow(R.drawable.ic_bell) { openExactAlarms() }

        val pad = ui.dp(16f).toInt()
        val gap = 8f
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, ui.dp(100f).toInt())
            addView(ui.label(26f, Palette.WHITE, bold = true).apply { text = getString(CoreR.string.settings) })

            addView(ui.section(getString(R.string.data_title)))
            addView(ui.group(regionRow, sourceRow, queueRow, gpsRow, extraQueuesRow, queueLabelsRow, yellow.card), ui.lp())

            addView(ui.section(getString(R.string.display_title)))
            addView(ui.group(viewRow, ringsRow, labelsRow), ui.lp())

            addView(ui.section(getString(R.string.watch_display_title)))
            addView(watchHint)
            watchGroup = ui.group(tileRingsRow, tileLabelsRow, tileNext.card, wearViewRow, wearRingsRow, wearLabelsRow)
            addView(watchGroup, ui.lp())

            addView(ui.section(getString(CoreR.string.notifications)))
            addView(ui.group(notifyOffRow, notifyOnRow, notifyToday.card, notifyTomorrow.card, pushRow.card, quietRow, exactRow), ui.lp())

            addView(ui.section(getString(R.string.background_title)))
            addView(ui.label(13f, Palette.LABEL).apply {
                text = getString(R.string.background_hint)
                setPadding(ui.dp(6f).toInt(), 0, ui.dp(6f).toInt(), 0)
            })
            addView(
                ui.group(
                    ui.groupRow(R.drawable.ic_play) { openAutostart() }.apply { text = getString(R.string.autostart_button) },
                    ui.groupRow(R.drawable.ic_battery) { openBattery() }.apply { text = getString(R.string.battery_button) },
                ),
                ui.lp(10f)
            )

            addView(ui.section(getString(R.string.about_title)))
            addView(
                ui.group(
                    ui.infoRow(R.drawable.ic_info).apply {
                        text = getString(CoreR.string.two_lines, getString(CoreR.string.app_name), getString(R.string.about_version, versionName()))
                    },
                    ui.groupRow(R.drawable.ic_share) { shareApp() }.apply {
                        text = getString(CoreR.string.two_lines, getString(R.string.share_title), getString(R.string.share_hint))
                    },
                    ui.groupRow(R.drawable.ic_star) { openStorePage() }.apply {
                        text = getString(CoreR.string.two_lines, getString(R.string.rate_title), getString(R.string.rate_hint))
                    },
                    ui.groupRow(R.drawable.ic_cloud) { showSources() }.apply {
                        text = getString(CoreR.string.two_lines, getString(R.string.sources_title), getString(R.string.sources_hint))
                    },
                    ui.groupRow(R.drawable.ic_description) { startActivity(Intent(this@SettingsActivity, LicensesActivity::class.java)) }.apply {
                        text = getString(CoreR.string.two_lines, getString(R.string.licenses_title), getString(R.string.licenses_hint))
                    },
                    ui.groupRow(CoreR.drawable.ic_bulb_mono) { startActivity(Intent(this@SettingsActivity, SetupActivity::class.java)) }.apply {
                        text = getString(CoreR.string.two_lines, getString(R.string.setup_rerun_title), getString(R.string.setup_rerun_hint))
                    },
                ),
                ui.lp()
            )
        }
        val width = minOf(resources.displayMetrics.widthPixels, ui.dp(560f).toInt())
        setContentView(withTabs(ScrollView(this).apply {
            addView(column, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        }, Tab.SETTINGS))
    }

    override fun onPause() {
        super.onPause()
        Widgets.updateAll(this) // a ring setting may have changed
    }

    // Android 13+ delivers the back gesture to the callback of onBack(); this override is for Android 12 and older (minSdk 26)
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = openTab(Tab.NOW)

    override fun onResume() {
        super.onResume()
        SettingsSync.watchInfo(this) { info ->
            if (info != null) {
                watchInfo = info
                watchReady = info.state == WatchState.READY
                render()
            }
        }
        render() // the permission or the battery mode may have changed in the system settings
    }

    // ---------------------------------------------------------------- pickers

    /** Another region has its own queues and sites: the source and the main queue start again from the defaults. */
    private fun pickRegion() {
        val all = Region.sorted(this)
        SearchDialog.single(this, getString(CoreR.string.region), all.map { getString(it.nameRes) }, all.indexOf(Settings.region(this))) { i ->
            applyDataSetting { Settings.setRegion(this, all[i]) }
        }
    }

    private fun pickSource() {
        val all = Settings.region(this).sources
        AlertDialog.Builder(this)
            .setTitle(getString(CoreR.string.source))
            .setSingleChoiceItems(all.map { it.host }.toTypedArray(), all.indexOf(Settings.source(this))) { d, i ->
                d.dismiss()
                applyDataSetting { Settings.set(this, source = all[i]) }
            }
            .show()
    }

    private fun pickQueue() {
        val all = Settings.queues(this)
        SearchDialog.single(
            this, getString(R.string.queue_main_title), all.map { getString(CoreR.string.queue_name, it) }, all.indexOf(Settings.queue(this))
        ) { i -> applyDataSetting { Settings.set(this, queue = all[i]) } }
    }

    /** The queue found by the position: the main one (the region follows it) or one more of the extra queues. */
    private fun useFoundQueue(region: Region, queue: String, asMain: Boolean) {
        if (asMain) {
            applyDataSetting { Settings.setRegion(this, region); Settings.set(this, queue = queue) }
            return
        }
        val id = Extra.id(region, queue)
        val extras = Settings.extraQueues(this)
        when {
            id == Extra.id(Settings.region(this), Settings.queue(this)) || id in extras -> Unit // already there
            extras.size >= Extra.MAX -> android.widget.Toast.makeText(this, resources.getQuantityString(R.plurals.queues_extra_max, Extra.MAX, Extra.MAX), android.widget.Toast.LENGTH_LONG).show()
            else -> {
                Settings.setExtraQueues(this, extras + id)
                render()
                Refresh.now(this)
            }
        }
    }

    /** "Parents · Lviv region · Queue 1.1" (the name is only there if the user gave one). */
    private fun describe(id: String): String {
        val label = Settings.queueLabel(this, id)
        val region = Extra.region(id)?.let { getString(it.nameRes) }
        return listOfNotNull(label.takeIf { it.isNotEmpty() }, region, getString(CoreR.string.queue_name, Extra.queue(id))).joinToString(" · ")
    }

    /**
     * The extra queues the main screen can switch to (any region, up to [Extra.MAX]; only the main one goes to the
     * watch): what is there, a tap on a queue offers to remove it, "add" asks for a region and then for a queue.
     */
    private fun pickExtraQueues() {
        val extras = Settings.extraQueues(this)
        val items = extras.map { describe(it) } + getString(R.string.queues_extra_add)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.queues_extra_title))
            .setItems(items.toTypedArray()) { _, i -> if (i == extras.size) addExtraQueue() else removeExtraQueue(extras[i]) }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun removeExtraQueue(id: String) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.queues_extra_remove, describe(id)))
            .setPositiveButton(R.string.queues_extra_remove_button) { _, _ ->
                Settings.setExtraQueues(this, Settings.extraQueues(this) - id)
                render()
                pickExtraQueues()
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> pickExtraQueues() }
            .show()
    }

    private fun addExtraQueue() {
        val extras = Settings.extraQueues(this)
        if (extras.size >= Extra.MAX) {
            android.widget.Toast.makeText(this, resources.getQuantityString(R.plurals.queues_extra_max, Extra.MAX, Extra.MAX), android.widget.Toast.LENGTH_LONG).show()
            return pickExtraQueues()
        }
        val regions = Region.sorted(this)
        SearchDialog.single(this, getString(CoreR.string.region), regions.map { getString(it.nameRes) }, regions.indexOf(Settings.region(this))) { r ->
            val region = regions[r]
            val main = Extra.id(Settings.region(this), Settings.queue(this))
            val queues = region.queues.filter { Extra.id(region, it) != main && Extra.id(region, it) !in extras }
            SearchDialog.single(this, getString(CoreR.string.queue), queues.map { getString(CoreR.string.queue_name, it) }, -1) { q ->
                Settings.setExtraQueues(this, extras + Extra.id(region, queues[q]))
                render()
                Refresh.now(this) // fetch the schedule of the new queue
                pickExtraQueues()
            }
        }
    }

    /** Short names of the queues, the main one included ("home", "parents"): shown next to the queue on the screens and widgets. */
    @android.annotation.SuppressLint("SetTextI18n") // the parts are localized strings, numbers and separators
    private fun pickQueueLabels() {
        val mainId = Extra.id(Settings.region(this), Settings.queue(this))
        val extras = listOf(mainId) + Settings.extraQueues(this)
        val pad = ui.dp(20f).toInt()
        val fields = extras.associateWith { q ->
            android.widget.EditText(this).apply {
                setText(Settings.queueLabel(this@SettingsActivity, q))
                hint = getString(R.string.queue_labels_hint)
                setHintTextColor(Palette.LABEL) // clearly dimmer than the typed text
                setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(Settings.MAX_LABEL))
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, ui.dp(8f).toInt(), pad, 0)
            for ((q, field) in fields) addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = Extra.text(this@SettingsActivity, q) + if (q == mainId) "\n" + getString(R.string.queue_main_tag) else ""
                    textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                },
                    LinearLayout.LayoutParams(ui.dp(104f).toInt(), WRAP_CONTENT))
                addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            })
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.queue_labels_title)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                for ((q, field) in fields) Settings.setQueueLabel(this, q, field.text.toString())
                render()
                Widgets.updateAll(this)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Where the schedules come from, with a link to each site (bezsvitla.com.ua asks for an active link). */
    private fun showSources() {
        val sites = Source.entries
        AlertDialog.Builder(this)
            .setTitle(R.string.sources_title)
            .setItems(sites.map { it.host }.toTypedArray()) { _, i -> tryStart(Intent(Intent.ACTION_VIEW, sites[i].url.toUri())) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** A new source or queue: the cached schedule is not valid any more, fetch again. */
    private fun applyDataSetting(change: () -> Unit) {
        val before = Triple(Settings.region(this), Settings.source(this), Settings.queue(this))
        change()
        render()
        if (before == Triple(Settings.region(this), Settings.source(this), Settings.queue(this))) return
        Fetcher.notifyAll(this)
        thread { Fetcher.refreshAndNotify(applicationContext) }
    }

    /** The settings of the watch need a watch with the app; otherwise a tap explains what to do. */
    private fun watchOnly(action: () -> Unit): () -> Unit = { if (watchReady) action() else showWatchDialog() }

    private fun showWatchDialog() {
        val info = watchInfo
        val b = AlertDialog.Builder(this)
        if (info?.state == WatchState.NO_APP) {
            b.setTitle(R.string.watch_noapp_title).setMessage(R.string.watch_noapp_message)
                .setPositiveButton(R.string.watch_install) { _, _ -> installOnWatch(info.nodeIds) }
                .setNegativeButton(android.R.string.cancel, null)
        } else {
            b.setTitle(R.string.watch_none_title).setMessage(R.string.watch_none_message)
            companionIntent()?.let { i -> b.setPositiveButton(R.string.watch_open_companion) { _, _ -> tryStart(i) } }
            b.setNegativeButton(android.R.string.cancel, null)
        }
        b.show()
    }

    /** The app that pairs and manages the watch (Wear OS by Google, or Galaxy Wearable on Samsung watches). */
    private fun companionIntent(): Intent? =
        listOf("com.google.android.wearable.app", "com.samsung.android.app.watchmanager")
            .firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }

    /** Opens this app's page in Google Play on the watch (the watch app has the same package name). */
    private fun installOnWatch(nodeIds: List<String>) {
        val node = nodeIds.firstOrNull()
        val ok = node != null && runCatching {
            val page = Intent(Intent.ACTION_VIEW).addCategory(Intent.CATEGORY_BROWSABLE)
                .setData("market://details?id=$packageName".toUri())
            androidx.wear.remote.interactions.RemoteActivityHelper(this).startRemoteActivity(page, node)
        }.isSuccess
        android.widget.Toast.makeText(
            this, if (ok) R.string.watch_install_started else R.string.watch_install_failed, android.widget.Toast.LENGTH_LONG
        ).show()
    }

    private fun rings() = arrayOf(getString(CoreR.string.tile_rings_one), getString(CoreR.string.tile_rings_two))
    private fun labels() = arrayOf(getString(CoreR.string.tile_labels_outer), getString(CoreR.string.tile_labels_both))

    /** A single-choice dialog; [onPick] gets the index, then the screen is redrawn. */
    private fun pickOf(title: Int, items: Array<String>, current: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(getString(title))
            .setSingleChoiceItems(items, current) { d, i ->
                d.dismiss()
                onPick(i)
                render()
            }
            .show()
    }

    private fun viewNameRes(v: AppView) = when (v) {
        AppView.RING -> CoreR.string.view_ring
        AppView.LINE -> CoreR.string.view_line
        AppView.TIMELINE -> CoreR.string.view_timeline
        AppView.STAGES -> CoreR.string.view_stages
        AppView.RIBBON -> CoreR.string.view_ribbon
    }

    private fun viewName(v: AppView) = getString(viewNameRes(v))

    private fun pickRings() {
        val items = arrayOf(getString(CoreR.string.tile_rings_one), getString(CoreR.string.tile_rings_two))
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.phone_rings_title))
            .setSingleChoiceItems(items, Settings.appRings(this) - 1) { d, i ->
                d.dismiss()
                Settings.setAppRings(this, i + 1)
                render()
            }
            .show()
    }

    private fun pickLabels() {
        val items = arrayOf(getString(CoreR.string.tile_labels_outer), getString(CoreR.string.tile_labels_both))
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.phone_labels_title))
            .setSingleChoiceItems(items, if (Settings.appInnerLabels(this)) 1 else 0) { d, i ->
                d.dismiss()
                Settings.setAppInnerLabels(this, i == 1)
                render()
            }
            .show()
    }

    /** Notifications on but blocked by the system: ask for permission first, otherwise pick the time. */
    private fun onLeadRow(off: Boolean) {
        val lead = if (off) Settings.notifyOff(this) else Settings.notifyOn(this)
        if (lead > 0 && !Notify.enabled(this)) askNotificationPermission() else pickLead(off)
    }

    private fun pickLead(off: Boolean) {
        val all = Notify.LEADS
        val cur = if (off) Settings.notifyOff(this) else Settings.notifyOn(this)
        AlertDialog.Builder(this)
            .setTitle(getString(if (off) CoreR.string.before_off else CoreR.string.before_on))
            .setSingleChoiceItems(
                all.map { Notify.leadLabel(this, it) }.toTypedArray(), all.indexOf(cur).coerceAtLeast(0)
            ) { d, i ->
                d.dismiss()
                if (off) Settings.setNotify(this, off = all[i]) else Settings.setNotify(this, on = all[i])
                if (all[i] > 0) askNotificationPermission()
                Notify.schedule(this)
                render()
            }
            .show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == GpsQueue.REQUEST) {
            gps.onPermissionResult(requestCode)
            return
        }
        Notify.schedule(this)
        render()
    }

    /** Quiet notifications: off, a ready-made window, or "Custom…" (the start hour, then the end hour). */
    private fun pickQuiet() {
        val from = Settings.quietFrom(this)
        val to = Settings.quietTo(this)
        val presets = QuietHours.PRESETS
        val items = listOf(getString(CoreR.string.quiet_off)) +
            presets.map { (f, t) -> getString(CoreR.string.time_range, hourLabel(f), hourLabel(t)) } +
            getString(CoreR.string.quiet_custom)
        val current = when {
            !QuietHours.enabled(from, to) -> 0
            else -> presets.indexOf(from to to).let { if (it >= 0) it + 1 else items.lastIndex }
        }
        AlertDialog.Builder(this)
            .setTitle(getString(CoreR.string.quiet_hours))
            .setSingleChoiceItems(items.toTypedArray(), current) { d, i ->
                d.dismiss()
                when (i) {
                    0 -> setQuiet(0, 0)
                    items.lastIndex -> pickHour(CoreR.string.quiet_from, from) { f ->
                        pickHour(CoreR.string.quiet_to, to) { t -> setQuiet(f, t) }
                    }
                    else -> presets[i - 1].let { (f, t) -> setQuiet(f, t) }
                }
            }
            .show()
    }

    private fun setQuiet(from: Int, to: Int) {
        Settings.setQuiet(this, from, to)
        render()
    }

    private fun pickHour(@androidx.annotation.StringRes title: Int, current: Int, onPicked: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(getString(title))
            .setSingleChoiceItems((0..23).map { hourLabel(it) }.toTypedArray(), current) { d, i ->
                d.dismiss()
                onPicked(i)
            }
            .show()
    }

    // ---------------------------------------------------------------- background work


    // ---------------------------------------------------------------- rendering

    private fun Ui.two(title: Int, value: Int) = getString(CoreR.string.two_lines, getString(title), getString(value))

    /** The system share sheet with a link to the store page; nothing is sent by the app itself. */
    private fun shareApp() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, getString(R.string.share_text))
        runCatching { startActivity(Intent.createChooser(send, getString(R.string.share_title))) }
    }

    /** The store page of the app, where the user may leave a rating: the app never asks for one by itself. */
    private fun openStorePage() {
        val id = packageName
        val store = Intent(Intent.ACTION_VIEW, "market://details?id=$id".toUri())
        val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$id".toUri())
        runCatching { startActivity(store) }.recoverCatching { startActivity(web) }
    }

    private fun versionName(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()

    private fun hourLabel(h: Int) = "%02d:00".format(h)

    private fun render() {
        regionRow.text = getString(CoreR.string.two_lines, getString(CoreR.string.region), getString(Settings.region(this).nameRes))
        sourceRow.text = getString(CoreR.string.two_lines, getString(CoreR.string.source), Settings.source(this).host)
        queueRow.text = getString(CoreR.string.two_lines, getString(R.string.queue_main_title), Settings.queue(this))
        gpsRow.text = getString(CoreR.string.two_lines, getString(R.string.gps_title), getString(R.string.gps_hint))
        extraQueuesRow.text = getString(
            CoreR.string.two_lines, getString(R.string.queues_extra_title),
            Settings.extraQueues(this).joinToString(", ") { Extra.text(this, it) }.ifEmpty { getString(R.string.queues_extra_none) }
        )
        queueLabelsRow.text = getString(
            CoreR.string.two_lines, getString(R.string.queue_labels_title),
            (listOf(Extra.id(Settings.region(this), Settings.queue(this))) + Settings.extraQueues(this))
                .filter { Settings.queueLabel(this, it).isNotEmpty() }
                .joinToString(", ") { Extra.text(this, it) + " — " + Settings.queueLabel(this, it) }
                .ifEmpty { getString(R.string.queue_labels_none) }
        )
        val maybeOff = Settings.maybeIsOff(this)
        yellow.label.text = getString(if (maybeOff) CoreR.string.yellow_as_outage else CoreR.string.yellow_as_power)
        yellow.sw.isChecked = maybeOff

        viewRow.text = ui.two(CoreR.string.app_view_title, viewNameRes(Settings.appView(this)))
        wearViewRow.text = ui.two(R.string.watch_app_view_title, viewNameRes(Settings.wearAppView(this)))
        ringsRow.text = getString(
            CoreR.string.two_lines, getString(R.string.phone_rings_title),
            getString(if (Settings.appRings(this) == 2) CoreR.string.tile_rings_two else CoreR.string.tile_rings_one)
        )
        labelsRow.text = getString(
            CoreR.string.two_lines, getString(R.string.phone_labels_title),
            getString(if (Settings.appInnerLabels(this)) CoreR.string.tile_labels_both else CoreR.string.tile_labels_outer)
        )

        tileRingsRow.text = ui.two(CoreR.string.tile_rings_title, if (Settings.tileRings(this) == 2) CoreR.string.tile_rings_two else CoreR.string.tile_rings_one)
        tileLabelsRow.text = ui.two(CoreR.string.tile_labels_title, if (Settings.tileInnerLabels(this)) CoreR.string.tile_labels_both else CoreR.string.tile_labels_outer)
        tileNext.label.text = getString(CoreR.string.tile_next_title)
        tileNext.sw.isChecked = Settings.tileShowNext(this)
        wearRingsRow.text = ui.two(R.string.watch_app_rings_title, if (Settings.wearAppRings(this) == 2) CoreR.string.tile_rings_two else CoreR.string.tile_rings_one)
        wearLabelsRow.text = ui.two(R.string.watch_app_labels_title, if (Settings.wearAppInnerLabels(this)) CoreR.string.tile_labels_both else CoreR.string.tile_labels_outer)
        // the ring and the hour numbers of the watch app only matter for the ring view
        val wearRing = Settings.wearAppView(this) == AppView.RING
        ui.setRowVisible(wearRingsRow, wearRing)
        ui.setRowVisible(wearLabelsRow, wearRing)

        val ready = watchReady
        watchGroup.alpha = if (ready) 1f else 0.45f
        watchHint.visibility = if (ready) View.GONE else View.VISIBLE
        watchHint.text = getString(if (watchInfo?.state == WatchState.NO_APP) R.string.watch_hint_no_app else R.string.watch_hint_none)

        val blocked = !Notify.enabled(this)
        for ((row, title, lead) in listOf(
            Triple(notifyOffRow, getString(CoreR.string.before_off), Settings.notifyOff(this)),
            Triple(notifyOnRow, getString(CoreR.string.before_on), Settings.notifyOn(this)),
        )) {
            val warn = blocked && lead > 0
            val label = Notify.leadLabel(this, lead)
            row.text = if (warn) getString(CoreR.string.three_lines, title, label, getString(CoreR.string.notifications_blocked))
            else getString(CoreR.string.two_lines, title, label)
            row.setTextColor(if (warn) Palette.AMBER else Palette.GREY)
        }
        for ((row, title, on) in listOf(
            Triple(notifyToday, getString(CoreR.string.notify_setting_today), Settings.notifyTodayChanged(this)),
            Triple(notifyTomorrow, getString(CoreR.string.notify_setting_tomorrow), Settings.notifyTomorrowNew(this)),
        )) {
            val warn = blocked && on
            row.label.text = if (warn) getString(CoreR.string.two_lines, title, getString(CoreR.string.notifications_blocked)) else title
            row.label.setTextColor(if (warn) Palette.AMBER else Palette.GREY)
            row.sw.isChecked = on
        }
        pushRow.label.text = getString(CoreR.string.push_setting)
        pushRow.label.setTextColor(Palette.GREY)
        pushRow.sw.isChecked = Settings.pushEnabled(this)
        quietRow.text = getString(
            CoreR.string.two_lines, getString(CoreR.string.quiet_hours),
            if (!QuietHours.enabled(Settings.quietFrom(this), Settings.quietTo(this))) getString(CoreR.string.quiet_off)
            else getString(CoreR.string.time_range, hourLabel(Settings.quietFrom(this)), hourLabel(Settings.quietTo(this)))
        )
        // exact reminders need a permission that the user gives in the system settings (Android 12 and later)
        val exactAvailable = android.os.Build.VERSION.SDK_INT >= 31
        ui.setRowVisible(exactRow, exactAvailable)
        if (exactAvailable) {
            val allowed = getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()
            exactRow.text = getString(
                CoreR.string.two_lines, getString(CoreR.string.exact_alarms_title),
                getString(if (allowed) CoreR.string.exact_alarms_on else CoreR.string.exact_alarms_off)
            )
            exactRow.setTextColor(Palette.GREY)
        }
    }
}
