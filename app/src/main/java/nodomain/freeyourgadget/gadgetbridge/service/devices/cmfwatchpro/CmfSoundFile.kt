/*  Sound files for the CMF Watch Pro 2 with replaceable sounds.
    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Writes the sound files that firmware/sound_player.c plays: "SND1", the number of samples as a
 * little-endian int, then 4-bit IMA ADPCM, low nibble first. 16 kHz mono, about 8 kB per second.
 */
object CmfSoundFile {
    const val SAMPLE_RATE = 16000

    private val STEPS = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107,
        118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
        1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894,
        6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794,
        32767,
    )
    private val MOVES = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    fun of(pcm: ShortArray): ByteArray {
        val file = ByteBuffer.allocate(8 + (pcm.size + 1) / 2).order(ByteOrder.LITTLE_ENDIAN)
        file.put("SND1".toByteArray(Charsets.US_ASCII)).putInt(pcm.size)
        var value = 0
        var index = 0
        var low = 0
        for ((i, sample) in pcm.withIndex()) {
            val step = STEPS[index]
            var left = sample - value
            var code = 0
            if (left < 0) {
                code = 8
                left = -left
            }
            // The watch rounds each part down by itself, so the same parts are added up here.
            var change = step shr 3
            for (bit in 2 downTo 0) {
                val part = step shr (2 - bit)
                if (left >= part) {
                    code = code or (1 shl bit)
                    left -= part
                    change += part
                }
            }
            value = (if (code and 8 != 0) value - change else value + change).coerceIn(-32768, 32767)
            index = (index + MOVES[code and 7]).coerceIn(0, STEPS.lastIndex)
            if (i % 2 == 0) low = code else file.put((low or (code shl 4)).toByte())
        }
        if (pcm.size % 2 != 0) file.put(low.toByte())
        return file.array()
    }
}
