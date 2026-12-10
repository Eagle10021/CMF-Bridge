/*  Widget screens of the CMF Watch Pro 2, for CMF Bridge.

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

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The watch's widget screens: pages of two rows, each row one wide widget or two small ones.
 *
 * Protocol (0xffff/0x906d, reply 0xffff/0xa06d): a request of `00` reads the layout; a request carrying a layout
 * writes it, and the watch answers `00`. Layout: `01 01 <pages>`, then per page `<type> <count> <u16 LE id>...`.
 * Widget ids are numbered per style, in the order Nothing X lists the styles.
 */
object CmfWidgets {
    enum class Size { WIDE, SMALL }

    /** [round]: a small widget the watch draws as a circle rather than a rounded square. */
    data class Style(val id: Int, val kind: Kind, val number: Int, val size: Size, val round: Boolean) {
        val label get() = if (kind.styles.size > 1) "${kind.name} · style $number" else kind.name
    }

    /** A widget with its styles. [confirmed] is false where the kind is inferred rather than seen on the watch. */
    class Kind(val key: String, val name: String, val confirmed: Boolean) {
        val styles = mutableListOf<Style>()
    }

    val kinds = mutableListOf<Kind>()
    private val byId = HashMap<Int, Style>()

    /** [ids]: explicit ids where they do not simply count up from [first]. */
    private class Entry(val key: String, val name: String, val first: Int, val shapes: String, val confirmed: Boolean,
                        val skip: Int = 0, val ids: List<Int>? = null)

    init {
        // Widget table of watch firmware 1.0.0.73 (app image at 0x101eff98..0x101f13ec): each entry has the
        // widget id and its shape (W wide, R round small, Q square small). Kinds follow the table's source
        // order and the drawing code's strings ("target step", "vitality seven_pai", "%.2d:%.2d:%.2d",
        // "Invalid weather type"). Weather is 49-53 plus two wide styles, 97 and 98; id 96 does not exist.
        val table = listOf(
            Entry("steps", "Steps", 1, "WRQQRQ", true),
            Entry("calories", "Calories", 7, "WRQQRQ", true),
            Entry("stands", "Stand", 13, "WRQQRQ", true),
            Entry("exercise", "Exercise", 19, "WRQQRQ", true),
            Entry("heartRate", "Heart rate", 25, "WRQQRQ", true),
            Entry("bloodOxy", "Blood oxygen", 31, "WRQQRQ", true),
            Entry("stress", "Stress", 37, "WRQQRQ", true),
            Entry("sleep", "Sleep", 43, "WRQQRQ", true),
            // Nothing X has six weather pictures; the sixth (wide) is taken to be 97, and 98 has none.
            Entry("weather", "Weather", 49, "WRQRQWW", true, ids = listOf(49, 50, 51, 52, 53, 97, 98)),
            Entry("timer", "Timer", 54, "WRQRQ", true),
            Entry("breathing", "Breathing", 59, "RQRQ", false),
            // Id 64 does not exist; Nothing X's stopwatch pictures skip number 2 the same way.
            Entry("stopWatch", "Stopwatch", 63, "RQRQ", true, skip = 64),
            Entry("battery", "Battery", 68, "RQRQ", false),
            Entry("recent", "Recent calls", 72, "WRQRQ", true),
            Entry("contacts", "Contacts", 77, "WRQRQ", true),
            Entry("dial", "Keypad", 82, "WRQRQ", true),
            Entry("sport", "Workouts", 87, "WRQRQ", true),
            Entry("concierto", "Music", 92, "W", true),
            Entry("goal", "Goals", 93, "W", true),
            Entry("activeScore", "Activity · 7-day progress", 94, "W", true),
            Entry("cycle", "Cycle", 95, "W", false),
        )
        for (e in table) {
            val kind = Kind(e.key, e.name, e.confirmed)
            var id = e.first
            e.shapes.forEachIndexed { i, c ->
                if (id == e.skip) id++
                val sid = e.ids?.get(i) ?: id++
                val s = Style(sid, kind, i + 1, if (c == 'W') Size.WIDE else Size.SMALL, c == 'R')
                kind.styles += s
                byId[s.id] = s
            }
            kinds += kind
        }
    }

    fun style(id: Int): Style? = byId[id]

    /** Nothing X's preview file name for a style; its stopwatch pictures skip number 2. */
    fun assetName(s: Style): String {
        val n = if (s.kind.key == "stopWatch" && s.number >= 2) s.number + 1 else s.number
        return s.kind.key + n
    }

    /** A row is one wide widget, or two small ones; null halves are still empty. */
    sealed class Row {
        data class Wide(val id: Int) : Row()
        data class Pair(val left: Int?, val right: Int?) : Row()
    }

    data class Page(val type: Int, val rows: MutableList<Row>) {
        val complete get() = rows.size == 2 && rows.all { it is Row.Wide || (it is Row.Pair && it.left != null && it.right != null) }

        fun ids(): List<Int> = rows.flatMap {
            when (it) {
                is Row.Wide -> listOf(it.id)
                is Row.Pair -> listOfNotNull(it.left, it.right)
            }
        }

        fun copy(): Page = Page(type, rows.toMutableList())

        companion object {
            /** Splits a page's widget ids into rows by each widget's size. */
            fun fromIds(type: Int, ids: List<Int>): Page {
                val rows = mutableListOf<Row>()
                var pending: Int? = null
                for (id in ids) {
                    if (style(id)?.size == Size.WIDE) {
                        if (pending != null) { rows += Row.Pair(pending, null); pending = null }
                        rows += Row.Wide(id)
                    } else if (pending == null) {
                        pending = id
                    } else {
                        rows += Row.Pair(pending, id); pending = null
                    }
                }
                if (pending != null) rows += Row.Pair(pending, null)
                return Page(type, rows)
            }
        }
    }

    data class Layout(val header: Int, val version: Int, val pages: List<Page>) {
        fun encode(): ByteArray {
            val out = ArrayList<Byte>()
            out += header.toByte(); out += version.toByte(); out += pages.size.toByte()
            for (p in pages) {
                val ids = p.ids()
                out += p.type.toByte(); out += ids.size.toByte()
                for (id in ids) { out += (id and 0xff).toByte(); out += (id shr 8 and 0xff).toByte() }
            }
            return out.toByteArray()
        }

        companion object {
            fun decode(b: ByteArray): Layout? {
                if (b.size < 3) return null
                val pages = mutableListOf<Page>()
                var i = 3
                repeat(b[2].toInt() and 0xff) {
                    if (i + 2 > b.size) return null
                    val type = b[i].toInt() and 0xff
                    val n = b[i + 1].toInt() and 0xff
                    i += 2
                    if (i + 2 * n > b.size) return null
                    val ids = (0 until n).map { k -> (b[i + 2 * k].toInt() and 0xff) or ((b[i + 2 * k + 1].toInt() and 0xff) shl 8) }
                    i += 2 * n
                    pages += Page.fromIds(type, ids)
                }
                return Layout(b[0].toInt() and 0xff, b[1].toInt() and 0xff, pages)
            }
        }
    }

    /** The watch's last layout reply, undecoded (served by Face Studio's GET /widgets). */
    @Volatile var lastRaw: ByteArray? = null
        private set

    /** What the watch last reported. */
    @Volatile var layout: Layout? = null
        private set

    /** Result of the last write: null while none is pending or after a read, true/false once answered. */
    @Volatile var lastWriteOk: Boolean? = null
        private set

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    private fun changed() = main.post { listeners.forEach { it() } }

    /** Asks the watch for its widget screens; false when no watch is connected. */
    @JvmStatic
    fun request(): Boolean {
        val sup = FaceStudio.support ?: return false
        sup.sendCommand("read widgets", CmfCommand.WIDGETS_REQUEST, 0x00)
        return true
    }

    /** Sends [l] to the watch; the reply arrives through [onReply]. */
    fun write(l: Layout): Boolean {
        val sup = FaceStudio.support ?: return false
        lastWriteOk = null
        sup.sendCommand("write widgets", CmfCommand.WIDGETS_REQUEST, *l.encode())
        return true
    }

    @JvmStatic
    fun onReply(payload: ByteArray) {
        if (payload.size == 1) {
            // Answer to a write: 00 means accepted. Read back what the watch now holds.
            lastWriteOk = payload[0].toInt() == 0
            changed()
            if (lastWriteOk == true) request()
            return
        }
        lastRaw = payload.copyOf()
        Layout.decode(payload)?.let { layout = it; changed() }
    }
}
