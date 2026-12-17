package app.wattlo

import app.wattlo.core.R
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Reminders before the power goes off / comes back.
 * At most one alarm is scheduled at a time, the nearest one. After it fires,
 * after a schedule refresh or a settings change, it is rescheduled ([schedule]).
 */
object Notify {
    /** Lead time options in minutes; 0 = off. */
    val LEADS = listOf(0, 5, 10, 15, 20, 30, 45, 60)

    private const val CHANNEL = "light_changes"
    private const val EXTRA_OFF = "off"
    private const val EXTRA_AT = "at"

    fun leadLabel(c: Context, m: Int) =
        if (m == 0) c.getString(R.string.lead_none) else c.getString(R.string.lead_minutes, m)

    /**
     * Next event under the current settings: (notification time, power going off?, change time).
     * If the change is already closer than [offLead]/[onLead], notify right away (time = [now]),
     * but not twice: the event at [shownAt] (epoch ms) has already been shown.
     */
    fun next(
        days: Map<java.time.LocalDate, BooleanArray>, now: ZonedDateTime, offLead: Int, onLead: Int,
        shownAt: Long = 0L,
    ): Triple<ZonedDateTime, Boolean, ZonedDateTime>? {
        if (offLead == 0 && onLead == 0) return null
        for (t in Schedule.changes(days, now, max = 16)) {
            val off = Schedule.at(days, t) ?: continue
            val lead = if (off) offLead else onLead
            if (lead == 0) continue
            if (t.toInstant().toEpochMilli() == shownAt) continue
            val fire = t.minusMinutes(lead.toLong())
            return Triple(if (fire.isAfter(now)) fire else now, off, t)
        }
        return null
    }

    /** Whether the app can post notifications now (permission granted and not turned off in the system). */
    fun enabled(c: Context): Boolean =
        c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    private fun prefs(c: Context) = c.getSharedPreferences("notify", Context.MODE_PRIVATE)
    private fun shownAt(c: Context) = prefs(c).getLong("shownAt", 0L)
    private fun markShown(c: Context, at: ZonedDateTime) {
        prefs(c).edit().putLong("shownAt", at.toInstant().toEpochMilli()).apply()
    }

    /**
     * Whether the event still holds in the current schedule: state [off] at [at], and the opposite before it.
     * The previous day may be missing from the cache (null): then trust the scheduling.
     */
    fun stillValid(days: Map<java.time.LocalDate, BooleanArray>, at: ZonedDateTime, off: Boolean): Boolean =
        Schedule.at(days, at) == off && Schedule.at(days, at.minusMinutes(30)) != off

    /** How much earlier an alarm that cannot be exact is set: it may come late, and the text is worked out when it fires. */
    internal const val INEXACT_MARGIN_MS = 5 * 60_000L

    /** When to set the alarm for a reminder due at [fireMs]: on time if exact, a little early otherwise (never in the past). */
    internal fun alarmTime(fireMs: Long, nowMs: Long, exact: Boolean): Long =
        if (exact) fireMs else maxOf(fireMs - INEXACT_MARGIN_MS, nowMs)

    /** Parameters of the alarm that is currently set, to skip a pointless cancel + set with the same values. */
    private const val KEY_SCHEDULED = "scheduled"

    private fun alarmIntent(c: Context) = Intent(c, AlarmReceiver::class.java)

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val ev = next(
            Store.load(c, Settings.maybeIsOff(c)), ZonedDateTime.now(Schedule.ZONE),
            Settings.notifyOff(c), Settings.notifyOn(c), shownAt(c)
        )
        if (ev == null) {
            cancel(c, am)
            return
        }
        val (fire, off, at) = ev
        val atMs = at.toInstant().toEpochMilli()
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        val fireMs = fire.toInstant().toEpochMilli()
        val ms = alarmTime(fireMs, System.currentTimeMillis(), exact)
        // keyed by the event, not by the moment the alarm is set: inside the early window of an inexact alarm that
        // moment is "now" and changes with every call, which would set the alarm again each time
        val key = "$fireMs|$off|$atMs|$exact"
        // This runs after every refresh, settings change and alarm. If the very same alarm is still pending in
        // the future, there is nothing to do. (After a reboot or an app update the PendingIntent is gone too.)
        val pending = PendingIntent.getBroadcast(
            c, 0, alarmIntent(c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
        ) != null
        // (an early alarm that was due at once has fired by now: until the event itself it is not set again)
        if (pending && System.currentTimeMillis() < fireMs && prefs(c).getString(KEY_SCHEDULED, null) == key) return

        val p = PendingIntent.getBroadcast(
            c, 0, alarmIntent(c).putExtra(EXTRA_OFF, off).putExtra(EXTRA_AT, atMs),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.cancel(p)
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, p)
        prefs(c).edit().putString(KEY_SCHEDULED, key).apply()
    }

    private fun cancel(c: Context, am: AlarmManager) {
        am.cancel(
            PendingIntent.getBroadcast(
                c, 0, alarmIntent(c), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        prefs(c).edit().remove(KEY_SCHEDULED).apply()
    }

    fun channel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, c.getString(R.string.channel_name), NotificationManager.IMPORTANCE_HIGH).apply {
                description = c.getString(R.string.channel_description)
                enableVibration(true)
            }
        )
    }

    // ---------------------------------------------------------------- quiet hours

    private const val CHANNEL_QUIET = "quiet"

    /**
     * Quiet hours apply to every notification of the app: during them a notification is posted to this low
     * importance channel, so it still lands in the shelf but makes no sound, no vibration and does not
     * pop up or wake the screen. (Dropping the notification would lose information, for example a schedule
     * that is usually published in the evening.)
     */
    private fun quietChannel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_QUIET) != null) return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_QUIET, c.getString(R.string.channel_quiet_name), NotificationManager.IMPORTANCE_LOW
            ).apply { description = c.getString(R.string.channel_quiet_description) }
        )
    }

    /** The channel to post to: [normal], or the silent one during quiet hours. */
    private fun channelFor(c: Context, normal: String, now: ZonedDateTime): String {
        if (!QuietHours.active(Settings.quietFrom(c), Settings.quietTo(c), now.hour)) return normal
        quietChannel(c)
        return CHANNEL_QUIET
    }

    // ---------------------------------------------------------------- schedule changes

    private const val CHANNEL_CHANGES = "schedule_changes"
    private const val ID_TODAY = 2
    private const val ID_TOMORROW = 3
    private const val MAX_RANGES = 4

    private fun changesChannel(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_CHANGES) != null) return
        // a calmer channel than the reminders: this is information, not "the power goes off in 10 minutes"
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_CHANGES, c.getString(R.string.channel_schedule_name), NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = c.getString(R.string.channel_schedule_description) }
        )
    }

    /**
     * Called with the cache before and after a successful fetch. Tells about a changed schedule for today
     * and a new schedule for tomorrow, if the user turned that on (both are off by default).
     */
    fun onScheduleSaved(c: Context, old: Map<java.time.LocalDate, IntArray>, fresh: Map<java.time.LocalDate, IntArray>) {
        val wantToday = Settings.notifyTodayChanged(c)
        val wantTomorrow = Settings.notifyTomorrowNew(c)
        if (!wantToday && !wantTomorrow) return
        val now = ZonedDateTime.now(Schedule.ZONE)
        val r = ScheduleChanges.detect(old, fresh, now.toLocalDate(), Schedule.slotOf(now), Settings.maybeIsOff(c))
        if (wantToday) r.today?.let {
            showChange(c, ID_TODAY, todayTitle(c, it), todayText(c, it))
        }
        if (wantTomorrow) r.tomorrow?.let {
            showChange(c, ID_TOMORROW, tomorrowTitle(c, it), tomorrowText(c, it))
        }
    }

    private fun range(r: Pair<Int, Int>): String = "${Schedule.slotTime(r.first)}–${Schedule.slotTime(r.second)}"

    private fun ranges(list: List<Pair<Int, Int>>): String =
        list.take(MAX_RANGES).joinToString(", ") { range(it) } + if (list.size > MAX_RANGES) "…" else ""

    private fun minutes(slots: Int) = java.time.Duration.ofMinutes(slots * 30L)

    /** "More outages today (+2h)", "Fewer outages today (−2h)" or "Outages moved today": the direction first. */
    private fun todayTitle(c: Context, d: ScheduleChanges.Diff): String {
        val total = Fmt.duration(c, minutes(kotlin.math.abs(ScheduleChanges.netSlots(d))))
        return when (ScheduleChanges.kindOf(d)) {
            ScheduleChanges.Kind.MORE -> c.getString(R.string.notify_today_more, total)
            ScheduleChanges.Kind.LESS -> c.getString(R.string.notify_today_less, total)
            ScheduleChanges.Kind.MOVED -> c.getString(R.string.notify_today_moved)
        }
    }

    /**
     * One line per change, in words and with the colour of the result: "🔴 New outage: 14:00–16:00 (2h)",
     * "🟢 Outage cancelled: 20:00–22:00". An outage that only moved is one line, "from → to".
     */
    private fun todayText(c: Context, d: ScheduleChanges.Diff): String {
        if (d.added.size == 1 && d.removed.size == 1 && ScheduleChanges.kindOf(d) == ScheduleChanges.Kind.MOVED) {
            return c.getString(R.string.notify_outage_moved, range(d.removed[0]), range(d.added[0]))
        }
        val lines = d.added.take(MAX_RANGES).map {
            c.getString(R.string.notify_outage_added, range(it), Fmt.duration(c, minutes(it.second - it.first)))
        } + d.removed.take(MAX_RANGES).map { c.getString(R.string.notify_outage_removed, range(it)) }
        return lines.joinToString("\n") + if (d.added.size > MAX_RANGES || d.removed.size > MAX_RANGES) "\n…" else ""
    }

    /** "Tomorrow: first outage at 06:30" or "Tomorrow: no outages". */
    private fun tomorrowTitle(c: Context, flags: BooleanArray): String {
        val first = Schedule.offRanges(flags).firstOrNull() ?: return c.getString(R.string.notify_tomorrow_title_none)
        return c.getString(R.string.notify_tomorrow_title_first, Schedule.slotTime(first.first))
    }

    /** "Outages: 06:30–10:30, 12:30–16:30 · 8h total" or "No outages tomorrow". */
    private fun tomorrowText(c: Context, flags: BooleanArray): String {
        val list = Schedule.offRanges(flags)
        if (list.isEmpty()) return c.getString(R.string.notify_tomorrow_none)
        return c.getString(R.string.notify_tomorrow_outages, ranges(list), Fmt.duration(c, Schedule.offDuration(flags)))
    }

    private fun showChange(c: Context, id: Int, title: String, text: String) {
        changesChannel(c)
        val open = PendingIntent.getActivity(
            c, 0, Surfaces.openIntent(c), PendingIntent.FLAG_IMMUTABLE
        )
        val n = android.app.Notification.Builder(c, channelFor(c, CHANNEL_CHANGES, ZonedDateTime.now(Schedule.ZONE)))
            .setSmallIcon(R.drawable.ic_bulb_mono)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            // an explicit button as well: on a watch a tap on the card body is easy to miss
            .addAction(
                android.app.Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(c, R.drawable.ic_bulb_mono),
                    c.getString(R.string.notify_action_open), open
                ).build()
            )
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(android.app.Notification.CATEGORY_STATUS)
            .setLocalOnly(SettingsSync.watchHasApp(c))
            .build()
        // one notification per kind: a newer change replaces the older one instead of stacking up
        runCatching { c.getSystemService(NotificationManager::class.java).notify(id, n) }
    }

    internal fun show(c: Context, off: Boolean, at: ZonedDateTime) {
        channel(c)
        val now = ZonedDateTime.now(Schedule.ZONE)
        val min = ((java.time.Duration.between(now, at).seconds + 59) / 60).coerceAtLeast(0)
        val hm = "%02d:%02d".format(at.hour, at.minute)
        val title = c.getString(if (off) R.string.notify_off_title else R.string.notify_on_title, hm)
        val queue = Settings.mainQueueText(c)
        val text = if (min > 0) c.getString(R.string.notify_text_in, min, queue)
        else c.getString(R.string.notify_text_now, queue)
        val open = PendingIntent.getActivity(
            c, 0, Surfaces.openIntent(c), PendingIntent.FLAG_IMMUTABLE
        )
        val n = android.app.Notification.Builder(c, channelFor(c, CHANNEL, now))
            .setSmallIcon(if (off) R.drawable.ic_bulb_off_mono else R.drawable.ic_bulb_mono)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .setLocalOnly(SettingsSync.watchHasApp(c))
            .setTimeoutAfter(java.time.Duration.between(now, at).toMillis().coerceAtLeast(60_000L))
            .build()
        runCatching { c.getSystemService(NotificationManager::class.java).notify(1, n) }
        markShown(c, at)
    }
}

/**
 * Notification alarm; also reschedules on reboot, app update and clock/time zone changes.
 * The boot and update broadcasts start the process, so they are also the moment to make sure the periodic
 * data refresh is registered again (nothing else would start the app after a reboot until the tile is shown).
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        // our own alarms have no action; of the system broadcasts only the ones of the manifest filter are meant
        if (intent.action != null && intent.action !in SYSTEM_ACTIONS) return
        Refresh.ensure(c)
        // After an app update, a reboot or a clock/time zone change nobody asks for a new tile: the system keeps
        // showing the one it cached (the old layout, or a timeline built for the wrong time) until its freshness
        // runs out or the data changes, so ask for it, and for the complication, right away.
        if (!intent.hasExtra("at")) Fetcher.notifyAll(c)
        if (intent.hasExtra("at")) {
            val at = Instant.ofEpochMilli(intent.getLongExtra("at", 0)).atZone(Schedule.ZONE)
            // the schedule may have changed since scheduling: notify only if the event still holds
            val days = Store.load(c, Settings.maybeIsOff(c))
            val off = intent.getBooleanExtra("off", false)
            // the alarm may arrive late (doze, reboot, clock change): don't notify about the past
            val late = !ZonedDateTime.now(Schedule.ZONE).isBefore(at)
            if (!late && Notify.stillValid(days, at, off)) Notify.show(c, off, at)
        }
        Notify.schedule(c)
    }

    private companion object {
        val SYSTEM_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
