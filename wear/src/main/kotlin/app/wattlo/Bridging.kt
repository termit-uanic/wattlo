package app.wattlo

import android.content.Context
import android.util.Log
import androidx.wear.phone.interactions.notifications.BridgingConfig
import androidx.wear.phone.interactions.notifications.BridgingManager

/**
 * The watch makes its own reminders and schedule notifications, so the ones of the phone app must not be copied to
 * the wrist: that showed everything twice. The phone also marks them local once it has seen the watch app
 * (SettingsSync.watchHasApp), but that depends on the phone noticing the watch; this does not.
 *
 * While the watch cannot post notifications, the copies from the phone stay: they are all the user would get.
 */
object Bridging {
    fun update(c: Context) {
        runCatching {
            BridgingManager.fromContext(c).setConfig(BridgingConfig.Builder(c, !Notify.enabled(c)).build())
        }.onFailure { Log.w("Wattlo", "bridging config", it) }
    }
}
