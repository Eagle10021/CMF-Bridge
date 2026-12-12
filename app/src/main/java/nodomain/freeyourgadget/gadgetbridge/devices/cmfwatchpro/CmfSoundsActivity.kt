/*  Watch sounds screen for CMF Bridge.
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
package nodomain.freeyourgadget.gadgetbridge.devices.cmfwatchpro

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.RangeSlider
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfSoundFile
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfSounds
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfSounds.Slot
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.slf4j.LoggerFactory
import kotlin.concurrent.thread
import kotlin.math.abs

/** Lets the watch's alarm, notification, call, reminder and find sounds be replaced at any time. */
class CmfSoundsActivity : AbstractGBActivity() {
    private lateinit var list: LinearLayout
    private lateinit var summary: TextView
    private var picking: Slot? = null
    private var loading: Slot? = null
    private var player: AudioTrack? = null

    private val listener: () -> Unit = {
        CmfSounds.takeMessage()?.let { GB.toast(this, it, Toast.LENGTH_LONG, GB.INFO) }
        render()
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(uri)
    }
    private val pickPhoneSound = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        @Suppress("DEPRECATION")
        val uri = result.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (uri != null) load(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Sounds"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        picking = savedInstanceState?.getString("picking")?.let { Slot.valueOf(it) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        summary = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(dp(4), 0, dp(4), dp(12))
            text = "Up to ${CmfSounds.MAX_SECONDS} seconds per sound. The watch needs the firmware with replaceable sounds; " +
                "without it, it refuses them and keeps its own."
        }
        root.addView(summary)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        picking?.let { outState.putString("picking", it.name) }
    }

    override fun onResume() {
        super.onResume()
        CmfSounds.addListener(listener)
        listener()
    }

    override fun onPause() {
        CmfSounds.removeListener(listener)
        stopPreview()
        super.onPause()
    }

    private fun render() {
        list.removeAllViews()
        val busy = CmfSounds.sending != null || loading != null
        for (slot in Slot.entries) list.addView(card(slot, busy))
    }

    private fun card(slot: Slot, busy: Boolean): View {
        val installed = CmfSounds.installed(slot)
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
            radius = dp(28).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer))
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(16), dp(12)) }
        box.addView(TextView(this).apply {
            text = slot.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
        })
        box.addView(TextView(this).apply {
            text = when {
                CmfSounds.sending == slot -> "Sending… ${CmfSounds.progress}%"
                loading == slot -> "Reading the file…"
                installed != null -> "%s · %.1f s".format(installed.name, installed.seconds)
                else -> "Stock sound"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary))
            setPadding(0, dp(2), 0, dp(4))
        })
        box.addView(TextView(this).apply {
            text = slot.about
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
        })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        buttons.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonTonalStyle).apply {
            text = "Change"
            isEnabled = !busy
            setOnClickListener { choose(slot) }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        if (installed != null) {
            buttons.addView(MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                text = "Use stock sound"
                isEnabled = !busy
                setOnClickListener { report(CmfSounds.reset(slot)) }
            })
        }
        box.addView(buttons)
        card.addView(box)
        return card
    }

    private fun choose(slot: Slot) {
        MaterialAlertDialogBuilder(this)
            .setTitle(slot.title)
            .setItems(arrayOf("Phone sounds", "Audio file")) { _, which ->
                picking = slot
                if (which == 0) {
                    pickPhoneSound.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALL)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, slot.title))
                } else {
                    pickFile.launch(arrayOf("audio/*", "application/ogg"))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun load(uri: Uri) {
        val slot = picking ?: return
        picking = null
        loading = slot
        render()
        thread(name = "cmf-sound-decode") {
            val result = runCatching { CmfSounds.decode(applicationContext, uri) to nameOf(uri) }
            runOnUiThread {
                loading = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                render()
                result.onSuccess { (source, name) -> trim(slot, source, name) }.onFailure {
                    LOG.warn("Could not read {}", uri, it)
                    GB.toast(this, "This file could not be read as audio", Toast.LENGTH_LONG, GB.WARN)
                }
            }
        }
    }

    private fun nameOf(uri: Uri): String {
        val fromFile = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        // Google's sound picker stores its sounds under made-up file names.
        val name = fromFile?.takeUnless { it.startsWith("sound_picker_") } ?: runCatching { RingtoneManager.getRingtone(this, uri)?.getTitle(this) }.getOrNull() ?: "Sound"
        return name.substringBeforeLast('.').ifEmpty { name }.take(60)
    }

    private fun trim(slot: Slot, source: CmfSounds.Source, name: String) {
        val total = source.seconds
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0) }
        val wave = WaveView(this, source.samples)
        box.addView(wave, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)))
        val label = TextView(this).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f) }
        var from = 0f
        var to = minOf(total, CmfSounds.MAX_SECONDS.toFloat())
        var send: View? = null
        fun update() {
            val length = to - from
            val fits = length <= CmfSounds.MAX_SECONDS + 0.05f
            label.text = buildString {
                append("%.1f s selected, from %.1f to %.1f".format(length, from, to))
                if (!fits) append("\nThe longest is ${CmfSounds.MAX_SECONDS} s")
                if (source.shortened) append("\nOnly the first ${CmfSounds.MAX_SOURCE_SECONDS / 60} minutes of the file are shown")
            }
            wave.select(from / total, to / total)
            send?.isEnabled = fits
        }
        if (total > MIN_SECONDS * 2) {
            box.addView(RangeSlider(this).apply {
                valueFrom = 0f
                valueTo = total
                setValues(from, to)
                setMinSeparationValue(MIN_SECONDS)
                setLabelFormatter { "%.1f s".format(it) }
                (wave.layoutParams as LinearLayout.LayoutParams).setMargins(trackSidePadding, 0, trackSidePadding, 0)
                addOnChangeListener { s, _, _ ->
                    from = s.values[0]
                    to = s.values[1]
                    stopPreview()
                    update()
                }
            })
        }
        box.addView(label)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(name)
            .setView(box)
            .setPositiveButton("Send to watch") { _, _ -> send(slot, CmfSounds.clip(source, from, to), name) }
            .setNeutralButton("Listen", null)
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { stopPreview() }
            .show()
        send = dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
        dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val end = minOf(to, from + CmfSounds.MAX_SECONDS)
            play(CmfSounds.clip(source, from, end))
        }
        update()
    }

    /** Converts the clip to the watch's format and sends it. */
    private fun send(slot: Slot, pcm: ShortArray, name: String) {
        if (!CmfSounds.ready()) {
            report("Connect the watch first")
            return
        }
        report(CmfSounds.send(slot, CmfSoundFile.of(pcm), pcm, name))
        render()
    }

    private fun report(problem: String?) {
        if (problem != null) GB.toast(this, problem, Toast.LENGTH_LONG, GB.WARN)
    }

    /** Plays the clip on the phone as the watch will get it: mono, 16 kHz. */
    private fun play(pcm: ShortArray) {
        stopPreview()
        if (pcm.isEmpty()) return
        player = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(CmfSoundFile.SAMPLE_RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build().apply { write(pcm, 0, pcm.size); play() }
    }

    private fun stopPreview() {
        player?.release()
        player = null
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Loudness over time; the selected part is drawn in the theme's main colour. */
    private class WaveView(context: Context, private val samples: FloatArray) : View(context) {
        private val on = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val off = Paint(on)
        private var bars = FloatArray(0)
        private var from = 0f
        private var to = 1f

        init {
            on.color = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary)
            off.color = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
        }

        fun select(a: Float, b: Float) {
            from = a
            to = b
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val step = resources.displayMetrics.density * 5
            val n = (w / step).toInt().coerceAtLeast(1)
            val size = (samples.size / n).coerceAtLeast(1)
            bars = FloatArray(n) { i ->
                var peak = 0f
                for (k in i * size until minOf((i + 1) * size, samples.size)) peak = maxOf(peak, abs(samples[k]))
                peak
            }
            val top = bars.max().coerceAtLeast(0.001f)
            for (i in bars.indices) bars[i] /= top
            on.strokeWidth = step * 0.6f
            off.strokeWidth = on.strokeWidth
        }

        override fun onDraw(canvas: Canvas) {
            val step = width / bars.size.toFloat()
            val mid = height / 2f
            for (i in bars.indices) {
                val x = (i + 0.5f) * step
                val half = (mid - step) * bars[i]
                val at = (i + 0.5f) / bars.size
                canvas.drawLine(x, mid - half, x, mid + half, if (at in from..to) on else off)
            }
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(CmfSoundsActivity::class.java)
        private const val MIN_SECONDS = 0.3f
    }
}
