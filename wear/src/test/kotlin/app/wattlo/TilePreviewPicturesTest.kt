package app.wattlo

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every tile has a picture of its own for the list of tiles on the watch, in every language of the app. The pictures are made
 * by store/render_tile_previews.py and do not follow the code: when a tile changes, run it (with --shoot) and commit the result.
 * This test only catches a tile that has no picture, shares one with another tile, or lacks a language.
 */
class TilePreviewPicturesTest {
    private val res = File("src/main/res")
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    /** The picture of every tile service (a service that answers androidx.wear.tiles.action.BIND_TILE_PROVIDER). */
    private fun previews(): Map<String, String?> =
        Regex("""<service\b.*?</service>""", RegexOption.DOT_MATCHES_ALL).findAll(manifest)
            .map { it.value }
            .filter { "androidx.wear.tiles.action.BIND_TILE_PROVIDER" in it }
            .associate { svc ->
                Regex("""android:name="\.(\w+)"""").find(svc)!!.groupValues[1] to
                    Regex("""androidx\.wear\.tiles\.PREVIEW"\s+android:resource="@drawable/(\w+)"""").find(svc)?.groupValues?.get(1)
            }

    @Test fun everyTileHasAPictureOfItsOwnInEveryLanguage() {
        val tiles = previews()
        assertTrue("no tiles found in the manifest", tiles.isNotEmpty())
        for ((service, name) in tiles) {
            assertTrue("$service has no androidx.wear.tiles.PREVIEW (run store/render_tile_previews.py)", name != null)
            for (dir in listOf("drawable-nodpi", "drawable-uk-nodpi", "drawable-ru-nodpi")) {
                assertTrue("$dir/$name.png is missing (run store/render_tile_previews.py)", res.resolve(dir).resolve("$name.png").isFile)
            }
        }
        assertEquals("two tiles share one picture", tiles.values.size, tiles.values.toSet().size)
    }
}
