package nodomain.freeyourgadget.gadgetbridge.devices.cmfwatchpro

import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Test

class CmfWatchWidgetTest {
    @Test
    fun durations() {
        assertEquals("–", CmfWatchWidget.duration(0))
        assertEquals("45 min", CmfWatchWidget.duration(45))
        assertEquals("7h 05", CmfWatchWidget.duration(425))
    }

    @Test
    fun stressLevels() {
        val ranges = intArrayOf(1, 30, 60, 80)
        assertEquals(R.string.stress_relaxed, CmfWatchWidget.stressLevel(29, ranges))
        assertEquals(R.string.stress_mild, CmfWatchWidget.stressLevel(30, ranges))
        assertEquals(R.string.stress_moderate, CmfWatchWidget.stressLevel(60, ranges))
        assertEquals(R.string.stress_high, CmfWatchWidget.stressLevel(100, ranges))
    }
}
