package app.wattlo.phone

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every widget has a picture for the launcher's list, in every language of the app. The pictures are made by
 * store/render_widget_previews.py and do not follow the code: when a widget changes, run the script and commit the result.
 * This test only catches a widget without a picture (a new widget, a language that was left out).
 */
class WidgetPreviewPicturesTest {
    private val res = File("src/main/res")

    @Test fun everyWidgetHasAPictureInEveryLanguage() {
        val infos = res.resolve("xml").listFiles { f -> f.name.startsWith("widget_") && f.name.endsWith(".xml") }!!.sortedBy { it.name }
        assertTrue("no widgets found: the test runs in the wrong directory", infos.isNotEmpty())
        for (info in infos) {
            val name = Regex("""android:previewImage="@drawable/(\w+)"""").find(info.readText())?.groupValues?.get(1)
            assertTrue("${info.name} has no android:previewImage (run store/render_widget_previews.py)", name != null)
            for (dir in listOf("drawable-nodpi", "drawable-uk-nodpi", "drawable-ru-nodpi")) {
                assertTrue("$dir/$name.png is missing (run store/render_widget_previews.py)", res.resolve(dir).resolve("$name.png").isFile)
            }
        }
    }
}
