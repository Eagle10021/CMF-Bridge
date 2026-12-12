/*  Interface colours for CMF Bridge.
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

import android.app.WallpaperManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.graphics.ColorUtils
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import org.json.JSONObject

/**
 * Colours of the menus on a watch whose firmware was built with firmware/build_widget_firmware.py
 * --theme. The message is described in firmware/theme.c; stock firmware ignores it. The watch keeps
 * the colours, so they are sent on connecting and when they change.
 */
object CmfColors {
    private const val VERSION = 1
    private const val STOCK = 0
    private const val SET = 1

    /** The phone changes its own colours shortly after the wallpaper. */
    private const val SETTLE_MS = 4_000L

    enum class Mode { ORIGINAL, PHONE, CUSTOM }

    /** Colours as 0xRRGGBB: buttons and icon circles, secondary text, accent. */
    data class Palette(val surface: Int, val secondary: Int, val accent: Int) {
        val colors get() = intArrayOf(surface, secondary, accent)

        fun json(): JSONObject = JSONObject().also {
            NAMES.zip(colors.toList()).forEach { (name, c) -> it.put(name, "#%06x".format(c)) }
        }

        companion object {
            private val NAMES = listOf("surface", "secondary", "accent")

            /** Throws when a part is missing or is not a colour. */
            fun of(o: JSONObject): Palette {
                val c = NAMES.map { name ->
                    val text = o.getString(name)
                    require(Regex("#[0-9a-fA-F]{6}").matches(text)) { "$name is not a colour" }
                    text.substring(1).toInt(16)
                }
                return Palette(c[0], c[1], c[2])
            }

            /** A palette in one hue (0...360); strength is the accent's M3 chroma. */
            fun from(hue: Float, strength: Float): Palette {
                fun tone(chroma: Float, tone: Float) = ColorUtils.M3HCTToColor(hue, chroma, tone) and 0xFFFFFF
                return Palette(tone(strength * 0.3f, 20f), tone(strength * 0.3f, 70f), tone(strength, 52f))
            }
        }
    }

    val ORIGINAL = Palette(0x292C31, 0xACAAAC, 0xFF4418)

    private val prefs: SharedPreferences by lazy {
        GBApplication.getContext().getSharedPreferences("cmf_colors", Context.MODE_PRIVATE)
    }

    var mode: Mode
        get() = runCatching { Mode.valueOf(prefs.getString("mode", "")!!) }.getOrDefault(Mode.ORIGINAL)
        private set(m) = prefs.edit().putString("mode", m.name).apply()

    var custom: Palette?
        get() = prefs.getString("custom", null)?.let { runCatching { Palette.of(JSONObject(it)) }.getOrNull() }
        private set(p) = prefs.edit().putString("custom", p?.json()?.toString()).apply()

    /** Saves the choice and sends it. False when no watch is connected; it is then sent on connecting. */
    fun choose(mode: Mode, palette: Palette? = null): Boolean {
        if (palette != null) custom = palette
        this.mode = if (mode == Mode.CUSTOM && custom == null) Mode.PHONE else mode
        // From now on the watch is told on every connection, also to go back to the original colours.
        prefs.edit().putBoolean("used", true).apply()
        sent = null
        return send()
    }

    /** The colours the watch should have. */
    fun palette(context: Context): Palette = when (mode) {
        Mode.ORIGINAL -> ORIGINAL
        Mode.PHONE -> phone(context)
        Mode.CUSTOM -> custom ?: phone(context)
    }

    /** The phone's Material You colours. White stays readable on the accent and the surface. */
    fun phone(context: Context): Palette {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return Palette.from(295f, 48f)
        fun c(id: Int) = context.getColor(id) and 0xFFFFFF
        return Palette(c(android.R.color.system_accent2_800), c(android.R.color.system_accent2_300), c(android.R.color.system_accent1_500))
    }

    // ---- sending ---------------------------------------------------------------------------

    private var sent: Palette? = null
    private var watching = false
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val settled = Runnable { refresh() }

    /** A watch has logged in: the message that brings it up to date, or null when the colours were never set. */
    @JvmStatic
    @Synchronized
    fun onConnected(context: Context): ByteArray? {
        follow(context.applicationContext)
        if (!prefs.getBoolean("used", false)) return null
        sent = palette(context)
        return current()
    }

    /** Sends the colours again if the phone's have changed. */
    fun refresh() {
        if (mode == Mode.PHONE) send()
    }

    @Synchronized
    private fun send(): Boolean {
        if (!prefs.getBoolean("used", false)) return true
        val support = FaceStudio.support ?: return false
        if (support.device?.isInitialized != true) return false
        val wanted = palette(GBApplication.getContext())
        if (wanted == sent) return true
        support.sendCommand("interface colours", CmfCommand.INTERFACE_COLORS, *current())
        sent = wanted
        return true
    }

    private fun current() = message(palette(GBApplication.getContext()).takeIf { mode != Mode.ORIGINAL })

    @Synchronized
    private fun follow(app: Context) {
        if (watching) return
        watching = true
        fun later() {
            main.removeCallbacks(settled)
            main.postDelayed(settled, SETTLE_MS)
        }
        app.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) = later()

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            WallpaperManager.getInstance(app).addOnColorsChangedListener({ _, _ -> later() }, main)
        }
    }

    internal fun message(palette: Palette?): ByteArray {
        val out = byteArrayOf(VERSION.toByte(), (if (palette == null) STOCK else SET).toByte(), 0, 0, 0, 0, 0, 0)
        palette?.colors?.forEachIndexed { i, c ->
            val rgb565 = (c shr 19 and 31 shl 11) or (c shr 10 and 63 shl 5) or (c shr 3 and 31)
            out[2 + 2 * i] = rgb565.toByte()
            out[3 + 2 * i] = (rgb565 shr 8).toByte()
        }
        return out
    }
}
