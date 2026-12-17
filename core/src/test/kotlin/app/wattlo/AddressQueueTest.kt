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
        assertTrue(AddressQueue.regionsFor(a("Дніпропетровська область", "Дніпро")).isEmpty())
        assertEquals(listOf(Region.POLTAVA), AddressQueue.regionsFor(a("Полтавська область", "Миргород")))
        assertTrue(AddressQueue.regionsFor(a("Львівська область", "Львів")).isEmpty())
    }
}
