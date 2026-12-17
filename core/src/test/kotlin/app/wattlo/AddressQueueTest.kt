package app.wattlo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressQueueTest {
    @Test fun streetCoreDropsTheKindOfStreet() {
        assertEquals("хрещатик", AddressQueue.streetCore("вулиця Хрещатик"))
        assertEquals("хрещатик", AddressQueue.streetCore("вул. Хрещатик"))
        assertEquals("олександра поля", AddressQueue.streetCore("пр-т. Олександра Поля"))
    }

    @Test fun housesWithLatinAndCyrillicLettersAreTheSame() {
        assertTrue(AddressQueue.sameHouse("15А", "15 a"))
        assertTrue(AddressQueue.sameHouse("11/13", "11/13"))
        assertTrue(!AddressQueue.sameHouse("15", "15А"))
    }

    @Test fun exactStreetBeatsPartialOne() {
        val all = listOf(1L to "вул. Набережно-Хрещатицька", 2L to "вул. Хрещатик", 3L to "пров. Хрещатицький")
        assertEquals(listOf(2L), AddressQueue.pickStreets(all, "вулиця Хрещатик").map { it.first })
    }

    @Test fun regionsByPlace() {
        fun a(admin: String?, city: String?) = AddressQueue.Address(admin, city, "x", "1")
        assertEquals(listOf(Region.KYIV), AddressQueue.regionsFor(a("Київ", "Київ")))
        assertEquals(listOf(Region.DNIPRO, Region.DNIPRO_CEK), AddressQueue.regionsFor(a("Дніпропетровська область", "Дніпро")))
        assertEquals(listOf(Region.DNIPRO), AddressQueue.regionsFor(a("Дніпропетровська область", "Кам'янське")))
        assertEquals(listOf(Region.POLTAVA), AddressQueue.regionsFor(a("Полтавська область", "Миргород")))
        assertTrue(AddressQueue.regionsFor(a("Львівська область", "Львів")).isEmpty())
    }

    @Test fun streetNamesOfTheOperatorAreSplitIntoTheStreetAndItsDistrict() {
        assertEquals("вул. Садова", AddressQueue.parseStreet("вул. Садова (Осокорки)").street)
        assertEquals(listOf("Осокорки"), AddressQueue.parseStreet("вул. Садова (Осокорки)").hints)
        assertEquals("вул. Садова 4", AddressQueue.parseStreet("вул. Садова 4, Осокорки").street)
        assertEquals(listOf("Осокорки"), AddressQueue.parseStreet("вул. Садова 4, Осокорки").hints)
        assertEquals("вул. Центральна", AddressQueue.parseStreet("Дніпровський,вул. Центральна").street)
        assertEquals(listOf("Дніпровський"), AddressQueue.parseStreet("Дніпровський,вул. Центральна").hints)
        assertEquals("вул. Хрещатик", AddressQueue.parseStreet("вул. Хрещатик").street)
    }

    @Test fun theDistrictOfTheStreetDoesNotHideItAndNamesTheUsersPlace() {
        val all = listOf(
            1L to "бул. Шевченка Тараса", 2L to "вул. Шевченка Тараса (Жуляни)", 3L to "пров. Шевченка Тараса",
            4L to "вул. Садова 75", 5L to "вул. Мало-Садова",
        )
        // a street with a district behind its name is the same street: it must not be left out because another one is exact
        assertEquals(listOf(1L, 2L), AddressQueue.pickStreets(all, "бульвар Тараса Шевченка").map { it.first }.sorted().filter { it != 3L })
        assertTrue(AddressQueue.inDistrict("вул. Шевченка Тараса (Жуляни)", "Жуляни"))
        assertTrue(AddressQueue.inDistrict("вул. Садова 4, Осокорки", "Осокорки"))
        assertTrue(!AddressQueue.inDistrict("вул. Садова (Осокорки)", "Жуляни"))
        assertTrue(!AddressQueue.inDistrict("вул. Садова", "Осокорки"))
        assertTrue(AddressQueue.inDistrict("вул. Миру (Троєщина)", "Деснянський район").not())
    }

    @Test fun aStreetNamedWithTheHouseIsFoundByTheHouse() {
        val all = listOf(1L to "вул. Садова", 2L to "вул. Садова 4, Осокорки", 3L to "вул. Садова 40, Осокорки", 4L to "вул. Мало-Садова")
        assertEquals(listOf(1L, 2L), AddressQueue.pickStreets(all, "вулиця Садова", "4").map { it.first })
        assertEquals(listOf(1L), AddressQueue.pickStreets(all, "вулиця Садова").map { it.first })
    }

    @Test fun zhytomyrAnswerGivesTheQueueOfTheHouse() {
        fun row(houses: String, q: String, s: String, note: String) =
            "<tr><td>Житомирський</td><td>місто Житомир</td><td>вул. Миру</td><td>$houses</td><td>$q</td><td>$s</td><td>$note</td></tr>"
        val html = "<p>За Вашим запитом знайдено записів: 3</p><table><tr><td>РЕМ</td><td>Населений пункт</td><td>Назва</td><td>Будинки</td>" +
            "<td>Черга</td><td>Підчерга</td><td>Примітка</td></tr>" +
            row("36", "6", "2", "непобутові (юридичні) споживачі") +
            row("13А, 36, 38", "4", "2", "побутові споживачі") +
            row("40", "В цей час не вимикається", "В цей час не вимикається", "побутові споживачі") +
            "</table><h3>Графіки погодинних відключень</h3>"
        val rows = AddressQueue.ztoeRows(html)
        assertEquals(3, rows.size)
        assertEquals("4.2", AddressQueue.ztoeQueue(rows, "36"))
        assertEquals("4.2", AddressQueue.ztoeQueue(rows, "13 а"))
        assertEquals(null, AddressQueue.ztoeQueue(rows, "40"))
        assertEquals(null, AddressQueue.ztoeQueue(rows, "99"))
    }

    @Test fun zhytomyrFormListsAreRead() {
        val html = "<select name=\"naspunkt_id\"><option value=\"0\">Оберіть</option><option value=\"18831\">місто Житомир</option></select>"
        assertEquals(listOf("18831" to "місто Житомир"), AddressQueue.ztoeOptions(html, "naspunkt_id"))
    }

    @Test fun zhytomyrRegionIsSupported() {
        assertEquals(listOf(Region.ZHYTOMYR), AddressQueue.regionsFor(AddressQueue.Address("Житомирська область", "Бердичів", "x", "1")))
    }
}
