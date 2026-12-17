package app.wattlo.phone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.wattlo.AddressQueue
import app.wattlo.Extra
import app.wattlo.Region
import app.wattlo.core.R as CoreR
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * "Queue by GPS": one position fix when the user taps the button (nothing runs in the background, nothing is stored),
 * turned into an address by the system geocoder, then into a queue by the address search of the operator
 * ([AddressQueue]). The user confirms the queue before anything is saved.
 */
class GpsQueue(private val a: Activity, private val onPick: (Region, String, Boolean) -> Unit) {
    private var dialog: AlertDialog? = null

    /** Entry point: asks for the permission first if needed (the result comes to [onPermissionResult]). */
    fun start() {
        if (a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) run()
        else a.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), REQUEST)
    }

    /** An approximate position is not enough to find a house: only the precise permission goes on. */
    fun onPermissionResult(code: Int) {
        if (code != REQUEST) return
        if (a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) run()
        else message(R.string.gps_denied)
    }

    private fun run() {
        val progress = AlertDialog.Builder(a).setMessage(R.string.gps_locating).setCancelable(false).show()
        dialog = progress
        thread {
            val result = runCatching { find() }
            a.runOnUiThread {
                progress.dismiss()
                if (a.isDestroyed) return@runOnUiThread
                result.fold({ show(it) }, { message(if (it is NoLocation) R.string.gps_no_fix else R.string.gps_failed) })
            }
        }
    }

    /** Result of the work: the address found and the queues of it (may be empty). */
    private class Found(val where: String, val supported: Boolean, val hits: List<AddressQueue.Hit>)

    private class NoLocation : Exception()

    private fun find(): Found {
        val loc = locate() ?: throw NoLocation()
        val addr = geocode(loc) ?: throw NoLocation()
        val street = addr.thoroughfare.orEmpty()
        val house = addr.subThoroughfare.orEmpty()
        val place = listOfNotNull(addr.locality ?: addr.subAdminArea, addr.adminArea).distinct().joinToString(", ")
        val where = listOf(listOf(street, house).filter { it.isNotEmpty() }.joinToString(", "), place).filter { it.isNotEmpty() }.joinToString(" · ")
        val address = AddressQueue.Address(addr.adminArea, addr.locality, street, house, addr.subLocality)
        if (AddressQueue.regionsFor(address).isEmpty()) return Found(where, false, emptyList())
        if (street.isEmpty() || house.isEmpty()) return Found(where, true, emptyList())
        return Found(where, true, AddressQueue.lookup(address))
    }

    // ---------------------------------------------------------------- position

    /** One fix from every enabled provider at once (the GPS is slow indoors, the network one is not): the first one wins. */
    @Suppress("MissingPermission")
    private fun locate(): Location? {
        val lm = a.getSystemService(LocationManager::class.java)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            runCatching { lm.isProviderEnabled(it) }.getOrDefault(false)
        }
        if (providers.isEmpty()) return null
        val result = AtomicReference<Location?>()
        val done = CountDownLatch(1)
        val main = Handler(Looper.getMainLooper())
        val listeners = mutableListOf<LocationListener>()
        main.post {
            for (p in providers) {
                val l = LocationListener { loc -> if (result.compareAndSet(null, loc)) done.countDown() }
                listeners += l
                @Suppress("DEPRECATION")
                runCatching { lm.requestSingleUpdate(p, l, Looper.getMainLooper()) }
            }
        }
        done.await(TIMEOUT_S, TimeUnit.SECONDS)
        main.post { listeners.forEach { lm.removeUpdates(it) } }
        // no fresh fix in time: a recent known one is good enough (the user is standing in front of the house)
        return result.get() ?: providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 10 * 60_000L }
            .maxByOrNull { it.time }
    }

    @Suppress("DEPRECATION")
    private fun geocode(loc: Location): android.location.Address? {
        if (!Geocoder.isPresent()) return null
        val list = Geocoder(a, Locale.forLanguageTag("uk")).getFromLocation(loc.latitude, loc.longitude, 5).orEmpty()
        // the first one that has a street and a house number; else the first one at all
        return list.firstOrNull { !it.thoroughfare.isNullOrEmpty() && !it.subThoroughfare.isNullOrEmpty() } ?: list.firstOrNull()
    }

    // ---------------------------------------------------------------- answers

    private fun show(f: Found) {
        when {
            !f.supported -> message(a.getString(R.string.gps_unsupported, f.where))
            f.hits.isEmpty() -> message(a.getString(R.string.gps_not_found, f.where))
            f.hits.size == 1 -> confirm(f.hits.first())
            else -> SearchDialog.single(a, a.getString(R.string.gps_pick), f.hits.map { describe(it) }, -1) { confirm(f.hits[it]) }
        }
    }

    private fun describe(h: AddressQueue.Hit) =
        a.getString(CoreR.string.queue_name, h.queue) + " · " + Extra.shortRegion(a, h.region) + "\n" + h.address

    private fun confirm(h: AddressQueue.Hit) {
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.gps_found, a.getString(CoreR.string.queue_name, h.queue)))
            .setMessage(h.address + "\n" + a.getString(h.region.nameRes))
            .setPositiveButton(R.string.gps_use_main) { _, _ -> onPick(h.region, h.queue, true) }
            .setNeutralButton(R.string.gps_use_extra) { _, _ -> onPick(h.region, h.queue, false) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun message(res: Int) = message(a.getString(res))

    private fun message(text: String) {
        AlertDialog.Builder(a).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    companion object {
        const val REQUEST = 4711
        private const val TIMEOUT_S = 20L
    }
}
