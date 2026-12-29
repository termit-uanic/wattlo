package app.wattlo

import android.content.Context
import android.os.Build

/** The version shown to the user, with the build number: "1.2.0 (21)". */
object AppVersion {
    /** The build is the last two digits of the version code (gradle/versioning.gradle.kts). */
    internal fun format(name: String, code: Long): String = "$name (${code % 100})"

    fun text(c: Context): String = runCatching {
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        // longVersionCode appeared in API 28; our codes fit into the old int field
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        format(info.versionName.orEmpty(), code)
    }.getOrDefault("")
}
