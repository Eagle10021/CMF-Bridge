/*  Replaceable sounds for the CMF Watch Pro 2.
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

import android.content.Context
import android.content.SharedPreferences
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import org.slf4j.LoggerFactory
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * Sends sounds to a watch whose firmware was built with firmware/build_widget_firmware.py --sounds.
 *
 * A sound travels as a watch-face upload with [MAGIC_OLD_ID] as the face to replace. The patched
 * firmware stores it as the sound for the slot named by the new id; stock firmware has no such
 * face and refuses the upload at the end, so nothing on it changes.
 */
object CmfSounds {
    private val LOG = LoggerFactory.getLogger(CmfSounds::class.java)

    const val MAGIC_OLD_ID = 0x534E4431
    private const val ID_BASE = 0x534E4400
    private const val RESET = 8

    /** Answer of firmware that does not know the sound slots. */
    private const val CODE_NO_SUCH_FACE = 0x0a
    private const val SILENCE_MS = 30_000L
    const val MAX_SECONDS = 30

    /** Peak of a converted sound; the rest is headroom for the conversion. */
    private const val LOUDNESS = 0.95f
    private const val AUDIBLE = 0.05f
    private const val MOST_RAISED = 8f

    /** How far the held level falls in 10 ms: about 9 dB a second. */
    private const val RELEASE = 0.99f

    /** Longest part of a source file that is read; keeps memory use bounded. */
    const val MAX_SOURCE_SECONDS = 180

    /** [type] is the watch's own number for the sound. */
    enum class Slot(val type: Int, val title: String, val about: String) {
        ALARM(2, "Alarm", "Repeats until the alarm is stopped or snoozed."),
        MESSAGE(7, "Notifications", "Plays once for every message."),
        CALL(1, "Incoming call", "Repeats while the phone rings. Replaces the ringtone chosen on the watch."),
        REMINDER(4, "Reminders", "To-do reminders and the watch's power-saving notice."),
        FIND(5, "Find my watch", "Repeats until it is stopped on the watch."),
    }

    data class Installed(val name: String, val seconds: Float)

    private val prefs: SharedPreferences by lazy {
        GBApplication.getContext().getSharedPreferences("cmf_sounds", Context.MODE_PRIVATE)
    }
    private val main = Handler(Looper.getMainLooper())
    private val giveUp = Runnable {
        if (sending != null) {
            LOG.warn("No answer from the watch for {} ms", SILENCE_MS)
            FaceStudio.support?.cancelSound()
            abort("The watch stopped answering. Try again.")
        }
    }
    private val listeners = mutableSetOf<() -> Unit>()

    /** The slot being sent right now, or null. */
    @Volatile var sending: Slot? = null
        private set
    @Volatile var progress = 0
        private set

    /** Outcome of the last transfer for the screen to show; null once taken. */
    private var message: String? = null
    private var pending: Installed? = null

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    fun takeMessage(): String? = message.also { message = null }
    private fun notifyListeners() = main.post { listeners.toList().forEach { it() } }

    /** What this phone last put in [slot]; null means the stock sound. */
    fun installed(slot: Slot): Installed? {
        val name = prefs.getString("name_${slot.type}", null) ?: return null
        return Installed(name, prefs.getFloat("seconds_${slot.type}", 0f))
    }

    /** Sends 16 kHz mono [pcm], already encoded as [file], to [slot]. Returns null when the transfer has started, otherwise why not. */
    fun send(slot: Slot, file: ByteArray, pcm: ShortArray, name: String): String? =
        start(slot, file, ID_BASE + slot.type,
            Installed(name, pcm.size / CmfSoundFile.SAMPLE_RATE.toFloat()))

    /** Removes the sound in [slot]; the watch then plays its stock one. */
    fun reset(slot: Slot): String? = start(slot, ByteArray(64), ID_BASE + slot.type + RESET, null)

    fun ready(): Boolean = FaceStudio.support?.device?.isInitialized == true

    @Synchronized
    private fun start(slot: Slot, data: ByteArray, newId: Int, installed: Installed?): String? {
        val support = FaceStudio.support
        if (support == null || !ready()) return "Connect the watch first"
        if (sending != null) return "Another sound is still being sent"
        pending = installed
        progress = 0
        sending = slot
        if (!support.sendSound(data, newId)) {
            sending = null
            return "The watch is busy with another transfer"
        }
        expectAnswer()
        notifyListeners()
        return null
    }

    @JvmStatic
    fun onProgress(percent: Int) {
        progress = percent
        expectAnswer()
        notifyListeners()
    }

    private fun expectAnswer() {
        main.removeCallbacks(giveUp)
        main.postDelayed(giveUp, SILENCE_MS)
    }

    private fun abort(why: String) {
        main.removeCallbacks(giveUp)
        sending = null
        pending = null
        message = why
        notifyListeners()
    }

    /** Called with the watch's answer to the transfer; 1 means accepted. */
    @JvmStatic
    fun onFinished(code: Int) {
        val slot = sending ?: return
        LOG.info("Sound transfer for {} finished with code {}", slot, code)
        if (code != 1) {
            abort(if (code == CODE_NO_SUCH_FACE) "The watch did not take the sound. It needs the firmware with replaceable sounds."
                else "The watch did not take the sound (code $code).")
            return
        }
        main.removeCallbacks(giveUp)
        val sound = pending
        sending = null
        pending = null
        prefs.edit().apply {
            if (sound != null) {
                putString("name_${slot.type}", sound.name)
                putFloat("seconds_${slot.type}", sound.seconds)
            } else {
                remove("name_${slot.type}")
                remove("seconds_${slot.type}")
            }
        }.apply()
        message = if (sound != null) "${slot.title}: now “${sound.name}”" else "${slot.title}: back to the stock sound"
        notifyListeners()
    }

    /** A new connection means any transfer of the previous one is gone. */
    @JvmStatic
    fun onConnectionReset() {
        if (sending != null) abort("The connection dropped while sending. Try again.")
    }

    // ---- audio -----------------------------------------------------------------------------

    /** Decoded audio, mixed down to mono, samples in -1..1. */
    class Source(val samples: FloatArray, val rate: Int, val shortened: Boolean) {
        val seconds get() = samples.size / rate.toFloat()
    }

    /** Decodes any audio file the phone can play. Call off the main thread; throws when it cannot. */
    fun decode(context: Context, uri: Uri): Source {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("no audio in this file")
            extractor.selectTrack(track)
            val input = extractor.getTrackFormat(track)
            codec = MediaCodec.createDecoderByType(input.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(input, null, null, 0)
            codec.start()

            var rate = input.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = input.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var isFloat = false
            var out = FloatArray(rate * 10)
            var size = 0
            var limit = rate * MAX_SOURCE_SECONDS
            var shortened = false
            var inputDone = false
            val info = MediaCodec.BufferInfo()
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    isFloat = f.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        f.getInteger(MediaFormat.KEY_PCM_ENCODING) == android.media.AudioFormat.ENCODING_PCM_FLOAT
                    limit = rate * MAX_SOURCE_SECONDS
                } else if (o >= 0) {
                    val buf = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    val frames = info.size / (channels * if (isFloat) 4 else 2)
                    if (size + frames > out.size) out = out.copyOf(maxOf(out.size * 2, size + frames))
                    for (k in 0 until frames) {
                        var sum = 0f
                        repeat(channels) { sum += if (isFloat) buf.float else buf.short / 32768f }
                        out[size++] = sum / channels
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (size >= limit) {
                        size = limit
                        shortened = true
                    }
                    if (shortened || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            if (size == 0) throw IllegalArgumentException("no audio in this file")
            return Source(out.copyOf(size), rate, shortened)
        } finally {
            try { codec?.stop() } catch (e: IllegalStateException) { LOG.debug("decoder already stopped", e) }
            codec?.release()
            extractor.release()
        }
    }

    /**
     * Cuts [from]..[to] seconds out of [src] as 16 kHz mono, without the silence at its start, evened out
     * in loudness and with soft edges. Phone sounds often begin softly, which the watch's speaker and a
     * short ring would swallow.
     */
    fun clip(src: Source, from: Float, to: Float): ShortArray {
        val start = (from * src.rate).toInt().coerceIn(0, src.samples.size)
        val end = (to * src.rate).toInt().coerceIn(start, src.samples.size)
        val all = resample(src.samples, start, end, src.rate, CmfSoundFile.SAMPLE_RATE)
        val peak = all.maxOfOrNull { abs(it) } ?: 0f
        val audible = if (peak > 0.001f) all.indexOfFirst { abs(it) >= peak * AUDIBLE } else 0
        val pcm = all.copyOfRange(maxOf(0, audible - CmfSoundFile.SAMPLE_RATE / 100), all.size)
        level(pcm, peak)
        val fadeIn = CmfSoundFile.SAMPLE_RATE / 200
        val fadeOut = CmfSoundFile.SAMPLE_RATE / 25
        return ShortArray(pcm.size) { i ->
            val edge = minOf(1f, (i + 1f) / fadeIn, (pcm.size - i).toFloat() / fadeOut)
            (pcm[i] * edge * 32767f).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /** Brings every passage of [pcm] to the same peak level; quiet ones are raised at most [MOST_RAISED] times more than the loudest. */
    internal fun level(pcm: FloatArray, peak: Float) {
        if (peak <= 0.001f) return
        val block = CmfSoundFile.SAMPLE_RATE / 100
        val peaks = FloatArray(pcm.size / block + 2) { b ->
            var top = 0f
            for (i in b * block until minOf(pcm.size, (b + 1) * block)) top = maxOf(top, abs(pcm[i]))
            top
        }
        // A note keeps its own decay: the level falls slowly, and rises just before a louder note.
        var held = 0f
        val gains = FloatArray(peaks.size) { b ->
            val ahead = maxOf(peaks[b], peaks[maxOf(0, b - 1)], peaks[minOf(peaks.size - 1, b + 1)])
            held = maxOf(ahead, held * RELEASE)
            LOUDNESS / maxOf(held, peak / MOST_RAISED)
        }
        for (i in pcm.indices) {
            val b = i / block
            val part = (i % block) / block.toFloat()
            pcm[i] = (pcm[i] * (gains[b] * (1 - part) + gains[b + 1] * part)).coerceIn(-LOUDNESS, LOUDNESS)
        }
    }

    /** Windowed-sinc resampling of input[start, end); filters out what the lower rate cannot hold. */
    internal fun resample(input: FloatArray, start: Int, end: Int, fromRate: Int, toRate: Int): FloatArray {
        val step = fromRate.toDouble() / toRate
        val cutoff = minOf(1.0, 1 / step) * 0.94
        val half = ceil(16 / cutoff).toInt()
        // Output samples fall on only a few positions between input samples, so each filter is made once.
        val filters = arrayOfNulls<FloatArray>(toRate / gcd(fromRate, toRate))
        return FloatArray(((end - start).toLong() * toRate / fromRate).toInt()) { i ->
            val whole = (i.toLong() * fromRate / toRate).toInt()
            val phase = i % filters.size
            val filter = filters[phase] ?: FloatArray(2 * half) { n ->
                val offset = (i.toLong() * fromRate % toRate).toDouble() / toRate
                val d = n - half + 1 - offset
                val x = PI * cutoff * d
                val sinc = if (abs(x) < 1e-9) 1.0 else sin(x) / x
                (cutoff * sinc * (0.5 + 0.5 * cos(PI * (d / half).coerceIn(-1.0, 1.0)))).toFloat()
            }.also { filters[phase] = it }
            val first = start + whole - half + 1
            var sum = 0f
            for (n in maxOf(0, -first)..minOf(filter.size - 1, input.size - 1 - first)) sum += input[first + n] * filter[n]
            sum
        }
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}
