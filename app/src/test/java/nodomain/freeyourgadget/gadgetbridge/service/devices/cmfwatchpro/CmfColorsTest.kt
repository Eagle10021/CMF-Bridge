package nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro

import android.app.Application
import androidx.core.graphics.ColorUtils
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class CmfColorsTest {
    @Test
    fun messageLayout() {
        // The stock colours, as the firmware names them: 0x2966, 0xAD55, 0xFA23.
        assertArrayEquals(byteArrayOf(1, 1, 0x66, 0x29, 0x55, 0xAD.toByte(), 0x23, 0xFA.toByte()), CmfColors.message(CmfColors.ORIGINAL))
        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0), CmfColors.message(null))
    }

    @Test
    fun jsonRoundTrip() {
        val p = CmfColors.Palette(0x0A0B0C, 0xFDDDE6, 0xC2557C)
        assertEquals(p, CmfColors.Palette.of(JSONObject(p.json().toString())))
        assertThrows(IllegalArgumentException::class.java) { CmfColors.Palette.of(p.json().put("accent", "red")) }
    }

    @Test
    fun whiteStaysReadable() {
        for (hue in 0 until 360 step 15) for (strength in intArrayOf(8, 48, 90)) {
            val p = CmfColors.Palette.from(hue.toFloat(), strength.toFloat())
            fun contrast(a: Int, b: Int) = ColorUtils.calculateContrast(a or (0xFF shl 24), b or (0xFF shl 24))
            assertTrue("accent $hue $strength", contrast(0xFFFFFF, p.accent) >= 3.0 && contrast(p.accent, 0) >= 3.0)
            assertTrue("surface $hue $strength", contrast(0xFFFFFF, p.surface) >= 9.0)
            assertTrue("secondary $hue $strength", contrast(p.secondary, p.surface) >= 4.5)
        }
    }
}
