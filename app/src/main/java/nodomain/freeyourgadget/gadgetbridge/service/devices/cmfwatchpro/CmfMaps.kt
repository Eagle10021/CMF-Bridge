/*  Directions screen for CMF Bridge.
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
import android.os.Build
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.model.NavigationInfoSpec
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Shows navigation on a watch whose firmware was built with firmware/build_widget_firmware.py --maps.
 * The message is described in firmware/maps_screen.c; stock firmware ignores it.
 */
object CmfMaps {
    private const val VERSION = 1
    private const val CLOSE = 0
    private const val UPDATE = 1
    private const val ALERT = 2

    /** A turn closer than this, or fewer seconds away at the current speed, buzzes once more. */
    private const val NEAR_METERS = 60
    private const val NEAR_SECONDS = 9

    /** A turn that is near from the start buzzes only once. */
    private const val BETWEEN_ALERTS_MS = 5_000L
    private const val MAX_TEXT = 96

    /** Shapes behind the arrow, in the firmware's order. */
    enum class Shape(val title: String) {
        COOKIE("Cookie"), CIRCLE("Circle"), SQUARE("Squircle"), CLOVER("Clover"), SUN("Sunny"), FLOWER("Flower")
    }

    /** Colours as 0xRRGGBB. */
    data class Style(
        val shape: Shape, val shapeColor: Int, val arrow: Int, val distance: Int, val street: Int, val arrival: Int, val pill: Int,
    ) {
        val colors get() = intArrayOf(shapeColor, arrow, distance, street, arrival, pill)

        fun json(): JSONObject = JSONObject().put("shape", shape.name.lowercase()).also {
            NAMES.zip(colors.toList()).forEach { (name, c) -> it.put(name, "#%06x".format(c)) }
        }

        companion object {
            private val NAMES = listOf("shapeColor", "arrow", "distance", "street", "arrival", "pill")

            /** Throws when a part is missing or is not a colour. */
            fun of(o: JSONObject): Style {
                val c = NAMES.map { name ->
                    val text = o.getString(name)
                    require(Regex("#[0-9a-fA-F]{6}").matches(text)) { "$name is not a colour" }
                    text.substring(1).toInt(16)
                }
                return Style(Shape.valueOf(o.getString("shape").uppercase()), c[0], c[1], c[2], c[3], c[4], c[5])
            }
        }
    }

    private val prefs: SharedPreferences by lazy {
        GBApplication.getContext().getSharedPreferences("cmf_maps", Context.MODE_PRIVATE)
    }

    @JvmStatic
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(on) {
            prefs.edit().putBoolean("enabled", on).apply()
            if (!on) close()
        }

    /** True: the phone's Material You colours. False: [custom]. */
    var materialYou: Boolean
        get() = prefs.getBoolean("material_you", true)
        set(on) = prefs.edit().putBoolean("material_you", on).apply()

    /** The shape used with the Material You colours. */
    var shape: Shape
        get() = runCatching { Shape.valueOf(prefs.getString("shape", "")!!) }.getOrDefault(Shape.COOKIE)
        set(s) = prefs.edit().putString("shape", s.name).apply()

    /** Colours and shape set in Face Studio, or null. */
    var custom: Style?
        get() = prefs.getString("custom", null)?.let { runCatching { Style.of(JSONObject(it)) }.getOrNull() }
        set(s) = prefs.edit().putString("custom", s?.json()?.toString()).apply()

    fun style(context: Context): Style = custom?.takeIf { !materialYou } ?: dynamic(context)

    /** The phone's Material You colours, in their dark-theme roles. */
    fun dynamic(context: Context): Style {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Style(shape, 0xD0BCFF, 0x381E72, 0xFFFFFF, 0xE6E0E9, 0xCAC4D0, 0x36343B)
        }
        fun c(id: Int) = context.getColor(id) and 0xFFFFFF
        return Style(shape, c(android.R.color.system_accent1_200), c(android.R.color.system_accent1_800), c(android.R.color.system_neutral1_10),
            c(android.R.color.system_accent2_100), c(android.R.color.system_neutral2_200), c(android.R.color.system_neutral2_800))
    }

    // ---- directions ------------------------------------------------------------------------

    private var last: ByteArray? = null
    private var lastTurn: String? = null
    private var nearTurn: String? = null

    /** When the current turn was first seen, and how far away it was then. */
    private var since = 0L
    private var from = 0
    private var alertedAt = 0L

    /** Called with every change of the navigation app's directions; an empty one means it has ended. */
    @JvmStatic
    @Synchronized
    fun onNavigation(nav: NavigationInfoSpec) {
        if (nav.instruction.isNullOrBlank() && nav.distanceToTurn.isNullOrBlank()) {
            close()
            return
        }
        val action = actionOf(nav)
        val street = street(nav.instruction.orEmpty())
        val turn = "$action|$street"
        val now = android.os.SystemClock.elapsedRealtime()
        val meters = nav.distanceToTurnMeters
        if (turn != lastTurn || meters == null || meters > from) {
            since = now
            from = meters ?: 0
        }
        val speed = if (now > since && meters != null) (from - meters) * 1000f / (now - since) else 0f
        val near = if (meters == null) action != NavigationInfoSpec.ACTION_CONTINUE else meters <= maxOf(NEAR_METERS.toFloat(), speed * NEAR_SECONDS)
        val again = near && nearTurn != turn && now - alertedAt >= BETWEEN_ALERTS_MS
        val alert = turn != lastTurn || again
        val message = message(if (alert) ALERT else UPDATE, action, style(GBApplication.getContext()),
            nav.distanceToTurn?.takeIf { it.isNotBlank() } ?: nowWord(action), street, arrival(nav))
        // The navigation app repeats itself every second or so.
        if (!alert && last?.contentEquals(message) == true) return
        if (!send(message)) return
        last = message
        lastTurn = turn
        if (alert) alertedAt = now
        if (near) nearTurn = turn
    }

    @JvmStatic
    @Synchronized
    fun close() {
        if (last != null) send(message(CLOSE, 0, null))
        forget()
    }

    /** A new connection: the watch may have lost what it was shown. */
    @JvmStatic
    @Synchronized
    fun forget() {
        last = null
        lastTurn = null
        nearTurn = null
    }

    /** Shows an example for a few seconds. False when no watch is connected. */
    fun test(context: Context, style: Style = style(context)): Boolean =
        send(message(ALERT, NavigationInfoSpec.ACTION_TURN_RIGHT, style, "200 m", "Rideau Street", "14:52 · 3.4 km")).also { sent ->
            if (sent) {
                forget()
                main.removeCallbacks(endTest)
                main.postDelayed(endTest, TEST_MS)
            }
        }

    private const val TEST_MS = 12_000L
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val endTest = Runnable { if (last == null) send(message(CLOSE, 0, null)) }

    private fun send(message: ByteArray): Boolean {
        val support = FaceStudio.support ?: return false
        if (support.device?.isInitialized != true) return false
        support.sendCommand("directions", CmfCommand.DIRECTIONS, *message)
        return true
    }

    /** The big word when the navigation app gives no distance: at the turn, and at the start of a route. */
    private fun nowWord(action: Int) = when (action) {
        NavigationInfoSpec.ACTION_FINISH -> "Arrived"
        NavigationInfoSpec.ACTION_CONTINUE -> "Go"
        else -> "Now"
    }

    /** "Turn left onto Bank St" → "Bank St"; the arrow tells the rest. Other names of the same street, after a "/", are left out. */
    internal fun street(instruction: String): String =
        Regex("(?i)\\b(?:onto|toward|towards|sur|vers|en direction de)\\s+(.+)$").find(instruction)?.groupValues?.get(1)?.trim()?.let { it.substringBefore('/').ifBlank { it } } ?: instruction.trim()

    internal fun arrival(nav: NavigationInfoSpec): String =
        listOfNotNull(nav.ETA, nav.distanceToTarget).filter { it.isNotBlank() }.joinToString(" · ")

    /** The arrow number, read from the words when the navigation app's picture was not recognised. */
    internal fun actionOf(nav: NavigationInfoSpec): Int {
        if (nav.nextAction in 1..18) return nav.nextAction
        // Only the words for the turn: not the lane to take, nor the street's name.
        val text = nav.instruction.orEmpty().lowercase()
            .replace(Regex("^use (?:the )?.*?\\blanes? to "), "")
            .replace(Regex("\\b(?:onto|toward|towards|sur|vers)\\b.*"), "")
        val left = Regex("\\b(left|gauche)\\b").containsMatchIn(text)
        val right = Regex("\\b(right|droite)\\b").containsMatchIn(text)
        fun side(l: Int, r: Int) = if (left) l else r
        return when {
            "destination" in text || "arrive" in text -> NavigationInfoSpec.ACTION_FINISH
            "u-turn" in text || "demi-tour" in text -> side(NavigationInfoSpec.ACTION_UTURN_LEFT, NavigationInfoSpec.ACTION_UTURN_RIGHT)
            "roundabout" in text || "rond-point" in text -> NavigationInfoSpec.ACTION_ROUNDABOUT_RIGHT
            "merge" in text -> NavigationInfoSpec.ACTION_MERGE
            left == right -> NavigationInfoSpec.ACTION_CONTINUE
            "slight" in text || "légèrement" in text -> side(NavigationInfoSpec.ACTION_TURN_LEFT_SLIGHTLY, NavigationInfoSpec.ACTION_TURN_RIGHT_SLIGHTLY)
            "sharp" in text -> side(NavigationInfoSpec.ACTION_TURN_LEFT_SHARPLY, NavigationInfoSpec.ACTION_TURN_RIGHT_SHARPLY)
            "keep" in text || "fork" in text || "exit" in text || "ramp" in text ->
                side(NavigationInfoSpec.ACTION_KEEP_LEFT, NavigationInfoSpec.ACTION_KEEP_RIGHT)
            else -> side(NavigationInfoSpec.ACTION_TURN_LEFT, NavigationInfoSpec.ACTION_TURN_RIGHT)
        }
    }

    internal fun message(kind: Int, action: Int, style: Style?, vararg texts: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(VERSION)
        out.write(kind)
        out.write(action)
        out.write((style?.shape ?: Shape.COOKIE).ordinal + 1)
        for (c in style?.colors ?: IntArray(6)) {
            val rgb565 = (c shr 19 and 31 shl 11) or (c shr 10 and 63 shl 5) or (c shr 3 and 31)
            out.write(rgb565 and 0xff)
            out.write(rgb565 shr 8)
        }
        for (i in 0 until 3) {
            val text = clean(texts.getOrElse(i) { "" })
            out.write(text.size)
            out.write(text)
        }
        return out.toByteArray()
    }

    /** UTF-8 with only characters the watch's letters cover, at most [MAX_TEXT] bytes. */
    private fun clean(text: String): ByteArray {
        val plain = buildString {
            for (ch in text.trim()) when {
                ch in ' '..'~' || ch in '¡'..'ÿ' || ch in "ŒœŸ–—‘’“”•…→" -> append(ch)
                ch.isWhitespace() || ch == ' ' -> append(' ')
                else -> append(java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD).filter { it in ' '..'~' })
            }
        }
        var n = plain.length
        while (plain.substring(0, n).toByteArray().size > MAX_TEXT) n--
        return plain.substring(0, n).toByteArray()
    }
}
