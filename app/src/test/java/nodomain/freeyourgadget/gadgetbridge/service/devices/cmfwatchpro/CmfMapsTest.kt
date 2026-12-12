package nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro

import nodomain.freeyourgadget.gadgetbridge.model.NavigationInfoSpec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CmfMapsTest {
    private val style = CmfMaps.Style(CmfMaps.Shape.SQUARE, 0xFF0000, 0x00FF00, 0x0000FF, 0xFFFFFF, 0x000000, 0x4F378B)

    private fun nav(words: String, action: Int = 0) = NavigationInfoSpec().apply { instruction = words; nextAction = action }

    @Test
    fun messageLayout() {
        val m = CmfMaps.message(2, 5, style, "200 m", "Élgin", "")
        val expected = byteArrayOf(1, 2, 5, 3, 0x00, 0xF8.toByte(), 0xE0.toByte(), 0x07, 0x1F, 0x00, -1, -1, 0, 0, 0xB1.toByte(), 0x49) +
            byteArrayOf(5) + "200 m".toByteArray() + byteArrayOf(6) + "Élgin".toByteArray() + byteArrayOf(0)
        assertArrayEquals(expected, m)
    }

    @Test
    fun longAndForeignText() {
        val m = CmfMaps.message(1, 1, style, "1 km", "é".repeat(90), "Łódź 東京")
        assertEquals("1 km", String(m, 17, m[16].toInt()))
        val street = 17 + m[16] + 1
        assertEquals("é".repeat(48), String(m, street, m[street - 1].toInt()))
        val arrival = street + m[street - 1] + 1
        assertEquals("odz ", String(m, arrival, m[arrival - 1].toInt()).replace("ó", "o"))
        assertEquals(m.size, arrival + m[arrival - 1])
    }

    @Test
    fun arrowFromWords() {
        assertEquals(NavigationInfoSpec.ACTION_TURN_LEFT, CmfMaps.actionOf(nav("Turn left onto Bank St")))
        assertEquals(NavigationInfoSpec.ACTION_TURN_RIGHT_SLIGHTLY, CmfMaps.actionOf(nav("Slight right toward ON-417")))
        assertEquals(NavigationInfoSpec.ACTION_KEEP_RIGHT, CmfMaps.actionOf(nav("Keep right at the fork")))
        assertEquals(NavigationInfoSpec.ACTION_CONTINUE, CmfMaps.actionOf(nav("toward Wright Ave")))
        assertEquals(NavigationInfoSpec.ACTION_TURN_LEFT, CmfMaps.actionOf(nav("Use the 2nd from the right lane to turn left onto Right St")))
        assertEquals(NavigationInfoSpec.ACTION_TURN_RIGHT_SLIGHTLY, CmfMaps.actionOf(nav("Slight right onto the ON-417 W ramp")))
        assertEquals(NavigationInfoSpec.ACTION_MERGE, CmfMaps.actionOf(nav("Turn left", NavigationInfoSpec.ACTION_MERGE)))
    }

    @Test
    fun streetFromWords() {
        assertEquals("Nicholas St", CmfMaps.street("Use the right lane to turn right onto Nicholas St/Ottawa Regional Rd 95"))
        assertEquals("Elgin St", CmfMaps.street("Head toward Elgin St"))
        assertEquals("rue Laurier", CmfMaps.street("Tournez à gauche sur rue Laurier"))
        assertEquals("Make a U-turn", CmfMaps.street("Make a U-turn"))
    }

    @Test
    fun arrivalLine() {
        val n = nav("x").apply { ETA = "14:52"; distanceToTarget = "3.4 km" }
        assertEquals("14:52 · 3.4 km", CmfMaps.arrival(n))
        assertTrue(CmfMaps.arrival(nav("x")).isEmpty())
    }
}
