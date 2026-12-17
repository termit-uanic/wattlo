package app.wattlo

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Finds the queue of a house by its address: street + house number -> the operator's own address search.
 * Used once, when the user asks for "queue by GPS" (the phone turns the position into an address first).
 * Supported: YASNO (Kyiv), POE (Poltava region) and Zhytomyroblenergo (Zhytomyr region). Nothing is stored and nothing goes
 * to the project's servers: the phone asks the operators' public services directly.
 */
object AddressQueue {
    /** The address of the user as the system geocoder returned it ([district]: its part of the city, if it names one). */
    class Address(
        val adminArea: String?, val locality: String?, val street: String, val house: String, val district: String? = null,
    )

    /**
     * One result: the [queue] of [region] for the house found at [address] (as the operator names it).
     * [nearby]: the operator's name of the street names the district where the user stands.
     */
    data class Hit(val region: Region, val queue: String, val address: String, val nearby: Boolean = false)

    private const val YASNO = "https://app.yasno.ua/api/blackout-service/public/shutdowns/addresses/v2"
    private const val POE = "https://www.poe.pl.ua/customs/"

    /** The POE offices (id of the filial in its search form); the main one of the city of Poltava goes first. */
    private val POE_FILIALS = listOf(
        123, 131, 102, 103, 104, 112, 105, 106, 108, 109, 110, 111, 113, 114, 115, 116, 117, 118, 119, 120, 121, 122, 124, 125, 126, 127, 128, 129,
    )

    /** Regions of the app whose operators have an address search and that cover [a]; empty: the place is not supported. */
    fun regionsFor(a: Address): List<Region> {
        val admin = a.adminArea.orEmpty().lowercase()
        val city = a.locality.orEmpty().lowercase()
        return when {
            city == "київ" || (admin.contains("київ") && !admin.contains("област")) -> listOf(Region.KYIV)
            // Dnipro: the house is in one of two operators (DnEM, CEK) of YASNO, both are asked; the place (cityId) is required
            admin.contains("дніпропетровськ") -> if (norm(city) == "дніпро") listOf(Region.DNIPRO, Region.DNIPRO_CEK) else listOf(Region.DNIPRO)
            admin.contains("полтавськ") -> listOf(Region.POLTAVA)
            admin.contains("житомирськ") -> listOf(Region.ZHYTOMYR)
            else -> emptyList()
        }
    }

    /** Blocking (network): all the queues found for [a], without duplicates. Throws on a network failure. */
    fun lookup(a: Address): List<Hit> {
        val hits = LinkedHashMap<Pair<Region, String>, Hit>()
        for (region in regionsFor(a)) {
            val found = when (region) {
                Region.POLTAVA -> poe(a)
                Region.ZHYTOMYR -> zhytomyr(a)
                else -> yasno(region, a)
            }
            for (h in found) hits.putIfAbsent(h.region to h.queue, h)
        }
        // the operator tells same-named streets of the city apart by the district ("вул. Садова (Осокорки)"): when one of
        // them is the district of the user, the others are not the answer
        val all = hits.values.toList()
        return all.filter { it.nearby }.ifEmpty { all }
    }

    // ---------------------------------------------------------------- YASNO

    private fun yasno(region: Region, a: Address): List<Hit> {
        val (regionId, dsoId) = region.yasno ?: return emptyList()
        val core = streetCore(a.street)
        if (core.length < 2) return emptyList()
        val base = YASNO
        var q = "regionId=$regionId&dsoId=$dsoId"
        // where the operator has places (Dnipro region): without the place the street ids of the answers are other ones and the queue is 404
        if (region == Region.DNIPRO || region == Region.DNIPRO_CEK) {
            val city = a.locality?.trim().orEmpty()
            val place = array(Http.request("$base/cities?$q")).objects()
                .firstOrNull { norm(it.getString("value").removePrefix("м.").trim()) == norm(city) } ?: return emptyList()
            q += "&cityId=${place.getLong("id")}"
        }
        // The search finds a text inside the whole name and answers at most 20 names, and a street has many names there
        // ("вул. Садова", "вул. Садова (Осокорки)", "вул. Садова 4, Осокорки"): several searches, to get past the limit
        val queries = mutableListOf(core, "$core (", "$core ${a.house}")
        val first = array(Http.request("$base/streets?$q&query=${enc(core)}")).objects()
        if (first.size >= YASNO_LIMIT) core.split(' ').maxByOrNull { it.length }?.takeIf { it != core }?.let { queries += it }
        val found = LinkedHashMap<Long, String>()
        for (s in first) found[s.getLong("id")] = s.getString("value")
        for (extra in queries.drop(1)) {
            runCatching { array(Http.request("$base/streets?$q&query=${enc(extra)}")).objects() }.getOrNull()
                ?.forEach { found.putIfAbsent(it.getLong("id"), it.getString("value")) }
        }
        val candidates = pickStreets(found.map { it.key to it.value }, a.street, a.house).take(MAX_CANDIDATES)
        return inParallel(candidates) { s -> orNotFound {
            val houses = array(Http.request("$base/houses?$q&streetId=${s.first}&query=${enc(a.house)}")).objects()
                .map { it.getLong("id") to it.getString("value") }
            val house = houses.firstOrNull { sameHouse(it.second, a.house) } ?: return@inParallel null
            val g = JSONObject(Http.request("$base/group?$q&streetId=${s.first}&houseId=${house.first}"))
            val queue = "${g.optInt("group", -1)}.${g.optInt("subgroup", -1)}"
            if (Extra.isValid(Extra.id(region, queue))) Hit(region, queue, "${s.second}, ${house.second}", inDistrict(s.second, a.district)) else null
        } }
    }

    private const val MAX_CANDIDATES = 40

    /** How many street names the YASNO search answers at most. */
    private const val YASNO_LIMIT = 20

    /** The operator answers 404 for a house that is in no queue: that candidate has no result, it is not a failure. */
    private inline fun <R : Any> orNotFound(block: () -> R?): R? =
        try { block() } catch (e: IllegalStateException) { if (e.message == "HTTP 404") null else throw e }

    /** [block] for every item on a few threads; the results that are not null, in the order of [items]. */
    private fun <T, R : Any> inParallel(items: List<T>, block: (T) -> R?): List<R> {
        val pool = Executors.newFixedThreadPool(6)
        try {
            return pool.invokeAll(items.map { Callable { block(it) } }).mapNotNull { it.get() }
        } finally {
            pool.shutdownNow()
        }
    }

    // ---------------------------------------------------------------- POE

    private fun poe(a: Address): List<Hit> {
        val city = a.locality?.trim().orEmpty()
        if (city.isEmpty()) return emptyList()
        // the city of Poltava is in its own filial; for another place every filial is asked (in parallel) which has it
        val order = if (city == "Полтава") POE_FILIALS.take(1) else POE_FILIALS
        val pool = Executors.newFixedThreadPool(6)
        try {
            val found = pool.invokeAll(order.map { f ->
                Callable { runCatching { poeCity(f, city)?.let { f to it } }.getOrNull() }
            }).mapNotNull { it.get() }.firstOrNull() ?: return emptyList()
            val (filial, cityRow) = found
            val streets = poePost("street", filial, cityRow.first, "").objects()
                .map { it.getLong("instance_id") to it.getString("instance_name").trim() }
            return inParallel(pickStreets(streets, a.street).take(MAX_CANDIDATES)) { s -> orNotFound {
                val houses = poePost("building", filial, cityRow.first, s.first.toString()).objects()
                    .map { it.getString("instance_name").trim() }
                val house = houses.firstOrNull { sameHouse(it, a.house) } ?: return@inParallel null
                val body = "disconn=" + enc(
                    JSONObject().put("cityid", cityRow.first).put("streerid", s.first).put("house", house).toString()
                )
                val r = JSONArray(Http.request(POE + "disconnectinforesult-cabinet.php", body)).optJSONObject(0) ?: return@inParallel null
                val queue = "${r.optString("gp_qnum_1")}.${r.optString("gp_qnum_2")}"
                if (Extra.isValid(Extra.id(Region.POLTAVA, queue))) Hit(Region.POLTAVA, queue, "${s.second}, $house") else null
            } }
        } finally {
            pool.shutdownNow()
        }
    }

    /** The row of the place called [city] in the filial (id, name), or null. */
    private fun poeCity(filial: Int, city: String): Pair<Long, String>? =
        poePost("city", filial, null, "").objects()
            .map { it.getLong("instance_id") to it.getString("instance_name").trim() }
            .firstOrNull { norm(it.second.substringAfter(' ')) == norm(city) }

    private fun poePost(type: String, filial: Int, city: Long?, street: String): JSONArray {
        val json = JSONObject().put("operation_type", type).put("filial_id", filial.toString())
            .put("city_id", city?.toString() ?: "").put("street_id", street)
        return array(Http.request(POE + "search-disconnection-cabinet.php", "disconn=" + enc(json.toString())))
    }

    // ---------------------------------------------------------------- Zhytomyroblenergo

    private const val ZTOE = "https://www.ztoe.com.ua/unhooking-search.php"

    /** The district offices (REM) of the site's form; the one of the city of Zhytomyr goes first. */
    private val ZTOE_REMS = listOf(7, 1, 2, 3, 4, 16, 9, 11, 13, 14, 17, 18, 19, 23, 20, 21, 5, 24, 25)

    private fun zhytomyr(a: Address): List<Hit> {
        val city = a.locality?.trim().orEmpty()
        if (city.isEmpty()) return emptyList()
        // the form is three dependent lists (office -> place -> street); the page answers with the table of the street,
        // ten rows of it unless "all" is sent (the button "show more")
        val order = if (norm(city) == "житомир") ZTOE_REMS.take(1) else ZTOE_REMS
        val found = inParallel(order) { rem -> runCatching {
            val place = ztoeOptions(Http.request(ZTOE, "rem_id=$rem"), "naspunkt_id")
                .firstOrNull { norm(it.second.substringAfter(' ')) == norm(city) } ?: return@runCatching null
            Triple(rem, place.first, place.second)
        }.getOrNull() }.firstOrNull() ?: return emptyList()
        val (rem, placeId) = found
        val streets = ztoeOptions(Http.request(ZTOE, "rem_id=$rem&naspunkt_id=$placeId"), "vulica_id")
            .map { it.first.toLong() to it.second }
        return inParallel(pickStreets(streets, a.street, a.house).take(MAX_CANDIDATES)) { s ->
            val rows = ztoeRows(Http.request(ZTOE, "rem_id=$rem&naspunkt_id=$placeId&vulica_id=${s.first}&all=1"))
            ztoeQueue(rows, a.house)?.let { q ->
                if (Extra.isValid(Extra.id(Region.ZHYTOMYR, q))) Hit(Region.ZHYTOMYR, q, "${s.second}, ${a.house}") else null
            }
        }
    }

    /** The (value, text) pairs of the list [name] of the search form. */
    internal fun ztoeOptions(html: String, name: String): List<Pair<String, String>> {
        val select = Regex("<select name=\"$name\".*?</select>", RegexOption.DOT_MATCHES_ALL).find(html)?.value ?: return emptyList()
        return Regex("<option value=\"(\\d+)\"[^>]*>([^<]*)").findAll(select)
            .map { it.groupValues[1] to unescape(it.groupValues[2]).trim() }.filter { it.first != "0" }.toList()
    }

    /** One row of the answer: the houses, the queue, the subqueue and who the row is for. */
    internal class ZtoeRow(val houses: List<String>, val queue: String, val subqueue: String, val note: String)

    internal fun ztoeRows(html: String): List<ZtoeRow> {
        val start = html.indexOf("За Вашим запитом")
        if (start < 0) return emptyList()
        val end = html.indexOf("Графіки погодинних", start).takeIf { it > 0 } ?: html.length
        return Regex("<tr[^>]*>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL).findAll(html.substring(start, end)).mapNotNull { m ->
            val cells = Regex("<td[^>]*>(.*?)</td>", RegexOption.DOT_MATCHES_ALL).findAll(m.groupValues[1])
                .map { unescape(it.groupValues[1].replace(Regex("<[^>]+>"), "")).replace(Regex("\\s+"), " ").trim() }.toList()
            // REM, place, street, houses, queue, subqueue, note
            if (cells.size < 7 || cells[0] == "РЕМ") null
            else ZtoeRow(cells[3].split(',').map { it.trim() }.filter { it.isNotEmpty() }, cells[4], cells[5], cells[6])
        }.toList()
    }

    /**
     * The queue "G.S" of [house] in the rows of its street, or null. A house can be in a row of the households and in
     * a row of the businesses; the households are the ones that count. A row without numbers (the "not switched off at this
     * time" one) says nothing about the queue.
     */
    internal fun ztoeQueue(rows: List<ZtoeRow>, house: String): String? {
        val mine = rows.filter { r -> r.houses.any { sameHouse(it, house) } && r.queue.all { it.isDigit() } && r.subqueue.all { it.isDigit() } }
            .filter { it.queue.isNotEmpty() && it.subqueue.isNotEmpty() }
        val row = mine.firstOrNull { !norm(it.note).startsWith("непобутов") } ?: mine.firstOrNull() ?: return null
        return "${row.queue}.${row.subqueue}"
    }

    private fun unescape(s: String) = s.replace("&nbsp;", " ").replace("&#039;", "'").replace("&quot;", "\"").replace("&amp;", "&")

    // ---------------------------------------------------------------- matching

    private val STREET_WORDS = setOf(
        "вулиця", "вул", "проспект", "просп", "пр-т", "пр", "бульвар", "бул", "провулок", "пров", "площа", "пл", "майдан",
        "набережна", "наб", "узвіз", "шосе", "алея", "тупик", "проїзд", "лінія", "дорога",
    )

    /** Lower case, one kind of apostrophe, no yo/ge letters variants, Latin look-alikes in Cyrillic: for comparing names. */
    fun norm(s: String): String {
        val sb = StringBuilder()
        for (c in s.lowercase()) sb.append(
            when (c) {
                '’', 'ʼ', '`', '\'' -> '\''
                'ё' -> 'е'
                'ґ' -> 'г'
                'a' -> 'а'
                'b' -> 'в'
                'c' -> 'с'
                'e' -> 'е'
                'h' -> 'н'
                'i' -> 'і'
                'k' -> 'к'
                'm' -> 'м'
                'o' -> 'о'
                'p' -> 'р'
                't' -> 'т'
                'x' -> 'х'
                else -> c
            }
        )
        return sb.toString().trim()
    }

    /** The name of a street without its kind ("вулиця Хрещатик" and "вул. Хрещатик" -> "хрещатик"). */
    fun streetCore(street: String): String =
        norm(street).split(Regex("[\\s.,]+")).filter { it.isNotEmpty() && it !in STREET_WORDS }.joinToString(" ")

    /**
     * A street name of an operator: the street itself and what stands next to it, the district ("вул. Садова (Осокорки)",
     * "вул. Садова 4, Осокорки", "Дніпровський,вул. Центральна").
     */
    class StreetName(val street: String, val hints: List<String>)

    fun parseStreet(value: String): StreetName {
        val hints = Regex("\\(([^)]*)\\)").findAll(value).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toMutableList()
        val parts = value.replace(Regex("\\([^)]*\\)"), " ").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        // the part with the kind of the street is the street, the rest are places
        val main = parts.firstOrNull { p -> norm(p).split(Regex("[\\s.]+")).any { it in STREET_WORDS } } ?: parts.firstOrNull().orEmpty()
        parts.filter { it != main }.forEach { hints += it }
        return StreetName(main, hints)
    }

    /** Whether the operator's name of a street names [district] (a part of the city as the geocoder says it). */
    fun inDistrict(value: String, district: String?): Boolean {
        val d = norm(district.orEmpty()).removeSuffix(" район").trim()
        if (d.length < 4) return false
        return parseStreet(value).hints.any { h -> norm(h).removeSuffix(" район").trim().let { it.length >= 4 && (it.contains(d) || d.contains(it)) } }
    }

    /**
     * The candidates (id, name) whose name is the street (exact core first, then the ones that contain it).
     * The district next to the name does not matter here, and a name with the [house] after it ("вул. Садова 4") is the
     * street too: the operators keep such names for the houses of a street that is split up.
     */
    fun pickStreets(all: List<Pair<Long, String>>, street: String, house: String? = null): List<Pair<Long, String>> {
        val core = streetCore(street)
        // "Дмитра Яворницького" and "Яворницького Дмитра" are one street: the words are compared without their order
        val words = core.split(' ').sorted()
        val withHouse = house?.let { (core.split(' ') + norm(it).replace(Regex("[\\s-]+"), "")).sorted() }
        fun key(name: String) = streetCore(parseStreet(name).street).split(' ').sorted()
        val (exact, rest) = all.partition { key(it.second) == words || (withHouse != null && key(it.second) == withHouse) }
        return exact.ifEmpty { rest.filter { streetCore(parseStreet(it.second).street).contains(core) } }
    }

    /** "15А", "15 а" and "15а" are one house; the Latin and the Cyrillic letters of the sites are mixed. */
    fun sameHouse(a: String, b: String): Boolean = house(a) == house(b)

    private fun house(s: String) = norm(s).replace(Regex("[\\s-]+"), "")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun array(s: String) = JSONArray(s)
    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
}
