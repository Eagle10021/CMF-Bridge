package nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro

import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

class CmfSoundsTest : TestBase() {
    private fun tone(hz: Double, rate: Int, seconds: Double) =
        FloatArray((rate * seconds).toInt()) { (0.5 * sin(2 * PI * hz * it / rate)).toFloat() }

    /** What sound_player.c does with a file, written out the slow way. */
    private fun played(file: ByteArray): ShortArray {
        val steps = intArrayOf(7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66,
            73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598,
            658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660,
            4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500,
            20350, 22385, 24623, 27086, 29794, 32767)
        val head = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x31444E53, head.getInt())
        var value = 0
        var index = 0
        return ShortArray(head.getInt()) { i ->
            val code = file[8 + i / 2].toInt() shr (if (i % 2 == 0) 0 else 4) and 15
            val step = steps[index]
            var change = step shr 3
            if (code and 4 != 0) change += step
            if (code and 2 != 0) change += step shr 1
            if (code and 1 != 0) change += step shr 2
            value = (if (code and 8 != 0) value - change else value + change).coerceIn(-32768, 32767)
            index = (index + intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)[code and 7]).coerceIn(0, 88)
            value.toShort()
        }
    }

    @Test
    fun soundFilePlaysBackLikeTheOriginal() {
        val pcm = ShortArray(16001) { (14000 * sin(it * 0.15) + 9000 * sin(it * 0.41)).toInt().toShort() }
        val file = CmfSoundFile.of(pcm)
        assertEquals(8 + 8001, file.size)
        val out = played(file)
        assertEquals(pcm.size, out.size)
        val noise = pcm.indices.sumOf { (pcm[it] - out[it]).toDouble().pow(2) }
        val signal = pcm.sumOf { it.toDouble().pow(2) }
        assertTrue("signal is only ${signal / noise} times the noise", signal / noise > 300)
    }

    @Test
    fun resamplingKeepsTonesAndDropsWhatDoesNotFit() {
        for (rate in intArrayOf(8000, 22050, 44100, 48000)) {
            val out = CmfSounds.resample(tone(1000.0, rate, 0.5), 0, rate / 2, rate, 16000)
            assertEquals(8000, out.size)
            for (i in 400 until 7600) assertEquals("$rate Hz, sample $i", 0.5 * sin(2 * PI * 1000 * i / 16000), out[i].toDouble(), 0.005)
        }
        val tooHigh = CmfSounds.resample(tone(11000.0, 48000, 0.5), 0, 24000, 48000, 16000)
        assertTrue((400 until 7600).all { abs(tooHigh[it]) < 0.005 })
    }

    @Test
    fun clipIsCutToLengthAndMadeLoud() {
        val clip = CmfSounds.clip(CmfSounds.Source(FloatArray(48000 * 3) { 0.1f * sin(it * 0.1f) }, 48000, false), 0.5f, 2f)
        assertEquals(24000, clip.size)
        assertEquals(0.95 * 32767, clip.maxOf { abs(it.toInt()) }.toDouble(), 100.0)
        assertTrue(abs(clip.last().toInt()) < 200)
    }

    @Test
    fun quietStartIsRaisedAndSilenceBeforeItSkipped() {
        val rate = 16000
        val source = FloatArray(rate * 4) { i ->
            val loud = when { i < rate -> 0f; i < 3 * rate -> 0.12f; else -> 0.6f }
            loud * sin(i * 0.3f)
        }
        val clip = CmfSounds.clip(CmfSounds.Source(source, rate, false), 0f, 4f)
        assertEquals(3.0, clip.size / rate.toDouble(), 0.02)
        for (second in 0..2) {
            val part = clip.slice(second * rate + 2000 until second * rate + 12000)
            assertEquals("second $second", 0.95 * 32767, part.maxOf { abs(it.toInt()) }.toDouble(), 600.0)
        }
    }
}
