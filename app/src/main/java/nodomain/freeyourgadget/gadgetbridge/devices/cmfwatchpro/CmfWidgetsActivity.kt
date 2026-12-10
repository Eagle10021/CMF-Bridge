/*  Widget screens editor for CMF Bridge.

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

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfWidgets
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.FaceStudio
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfWidgets.Row
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfWidgets.Size
import nodomain.freeyourgadget.gadgetbridge.util.GB
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/** Shows the watch's widget screens and lets each one be reordered and refilled, then sends the result. */
class CmfWidgetsActivity : AbstractGBActivity() {
    private lateinit var list: LinearLayout
    private lateinit var summary: TextView
    private lateinit var save: MaterialButton

    /** The layout being edited; null until the watch has answered. */
    private var draft: MutableList<CmfWidgets.Page>? = null
    private var dirty = false
    private var sending = false

    private val listener: () -> Unit = {
        if (sending && CmfWidgets.lastWriteOk != null) {
            sending = false
            if (CmfWidgets.lastWriteOk == true) {
                dirty = false
                GB.toast(this, "Widgets sent to the watch", Toast.LENGTH_SHORT, GB.INFO)
            } else {
                GB.toast(this, "The watch refused this layout", Toast.LENGTH_LONG, GB.WARN)
            }
        }
        if (!dirty && !sending) draft = CmfWidgets.layout?.pages?.map { it.copy() }?.toMutableList()
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Widgets"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        Previews.open(this)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        summary = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        root.addView(summary)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        save = MaterialButton(this).apply {
            text = "Send to watch"
            setOnClickListener { confirmSend() }
        }
        buttons.addView(save, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttons.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Undo changes"
            setOnClickListener {
                dirty = false
                if (!CmfWidgets.request()) GB.toast(this@CmfWidgetsActivity, "Connect the watch first", Toast.LENGTH_SHORT, GB.WARN)
                listener()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        CmfWidgets.addListener(listener)
        if (!dirty) {
            draft = CmfWidgets.layout?.pages?.map { it.copy() }?.toMutableList()
            CmfWidgets.request()
        }
        render()
    }

    override fun onPause() {
        CmfWidgets.removeListener(listener)
        super.onPause()
    }

    private fun render() {
        list.removeAllViews()
        val pages = draft
        if (pages == null) {
            summary.text = if (FaceStudio.support != null) "Reading the widget screens from the watch…" else "Connect the watch to see its widget screens."
            save.isEnabled = false
            return
        }
        val incomplete = pages.count { it.type == 1 && !it.complete }
        summary.text = buildString {
            append("${pages.size} screens, swiped to from the watch face. Tap a widget to change it.")
            if (!Previews.available) append(" Pictures appear when the Nothing X app is on this phone.")
            if (incomplete > 0) append("\n\nFill the empty spaces before sending.")
        }
        save.isEnabled = dirty && incomplete == 0 && !sending
        save.text = if (sending) "Sending…" else "Send to watch"
        pages.forEachIndexed { i, p -> list.addView(pageCard(pages, i, p)) }
    }

    private fun pageCard(pages: MutableList<CmfWidgets.Page>, index: Int, page: CmfWidgets.Page): View {
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) }
            radius = dp(28).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer))
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(8), dp(16)) }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = "Screen ${index + 1}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(arrow("↑", index > 0) { move(pages, index, index - 1) })
        head.addView(arrow("↓", index < pages.size - 1) { move(pages, index, index + 1) })
        head.addView(arrow("✕", pages.size > 1) { confirmRemove(pages, index) })
        box.addView(head)

        if (page.type != 1) {
            box.addView(TextView(this).apply { text = "Full-screen widget (can be moved, not changed here)"; setPadding(0, dp(8), 0, 0) })
        } else {
            while (page.rows.size < 2) page.rows += Row.Pair(null, null)
            box.addView(watchScreen(page), LinearLayout.LayoutParams(dp(SCREEN), dp(SCREEN)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(4)
            })
        }
        card.addView(box)
        return card
    }

    private fun arrow(label: String, enabled: Boolean, action: () -> Unit) =
        MaterialButton(this, null, com.google.android.material.R.attr.materialIconButtonStyle).apply {
            text = label
            isEnabled = enabled
            minWidth = dp(48)
            setOnClickListener { action() }
        }

    /** Takes a whole screen off the watch (on sending); the last screen stays. */
    private fun confirmRemove(pages: MutableList<CmfWidgets.Page>, index: Int) {
        val what = pages[index].ids().mapNotNull { CmfWidgets.style(it)?.kind?.name }.distinct().joinToString(", ")
        MaterialAlertDialogBuilder(this)
            .setTitle("Remove screen ${index + 1}?")
            .setMessage((if (what.isNotEmpty()) "Its widgets ($what) leave the watch when you send. " else "") +
                "Undo changes puts it back before sending.")
            .setPositiveButton("Remove") { _, _ ->
                pages.removeAt(index)
                dirty = true
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun move(pages: MutableList<CmfWidgets.Page>, from: Int, to: Int) {
        pages.add(to, pages.removeAt(from))
        dirty = true
        render()
    }

    /**
     * One widget screen drawn like the watch: a round display with the widgets in a centred column.
     * A wide widget is as wide as the two small ones below it plus the gap between them.
     */
    private fun watchScreen(page: CmfWidgets.Page): View {
        val screen = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.BLACK)
            }
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.rows.forEachIndexed { r, row ->
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            when (row) {
                is Row.Wide -> line.addView(tile(row.id, Size.WIDE, dp(COLUMN), dp(WIDE_H)) { pick(page, r, 0) },
                    LinearLayout.LayoutParams(dp(COLUMN), dp(WIDE_H)))
                is Row.Pair -> {
                    line.addView(tile(row.left, Size.SMALL, dp(SMALL), dp(SMALL)) { pick(page, r, 1) },
                        LinearLayout.LayoutParams(dp(SMALL), dp(SMALL)).apply { marginEnd = dp(GAP) })
                    line.addView(tile(row.right, Size.SMALL, dp(SMALL), dp(SMALL)) { pick(page, r, 2) },
                        LinearLayout.LayoutParams(dp(SMALL), dp(SMALL)))
                }
            }
            column.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { if (r > 0) topMargin = dp(GAP) })
        }
        screen.addView(column, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        return screen
    }

    /** Corner radius the watch uses: wide widgets are pills, small ones circles or rounded squares. */
    private fun cornerFor(style: CmfWidgets.Style?, size: Size, w: Int, h: Int): Float = when {
        size == Size.WIDE -> h / 2f
        style?.round == true -> minOf(w, h) / 2f
        else -> minOf(w, h) * 0.24f
    }

    /** A widget picture, or its name when there is no picture, or a "+" for an empty space. */
    private fun tile(id: Int?, size: Size, w: Int, h: Int, onClick: () -> Unit): View {
        val style = id?.let { CmfWidgets.style(it) }
        val card = MaterialCardView(this).apply {
            radius = cornerFor(style, size, w, h)
            strokeWidth = if (style == null) dp(2) else 0
            strokeColor = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOutlineVariant)
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHighest))
            cardElevation = 0f
            setOnClickListener { onClick() }
        }
        val frame = FrameLayout(this)
        val label = TextView(this).apply {
            text = when {
                style != null -> style.label
                id != null -> "Widget $id"
                else -> "+"
            }
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (id == null) 28f else 12f)
            setPadding(dp(6), 0, dp(6), 0)
        }
        frame.addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (style != null) {
            val img = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            frame.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            Previews.load(style) { bmp ->
                if (bmp != null) {
                    img.setImageBitmap(bmp)
                    label.visibility = View.INVISIBLE
                    card.setCardBackgroundColor(android.graphics.Color.TRANSPARENT)
                }
            }
        }
        card.addView(frame)
        return card
    }

    /** [slot]: 0 the wide space, 1 the left half, 2 the right half. */
    private fun pick(page: CmfWidgets.Page, r: Int, slot: Int) {
        val kinds = CmfWidgets.kinds
        val names = kinds.map { if (it.confirmed) it.name else "${it.name} (untested)" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Choose a widget")
            .setItems(names) { _, k -> pickStyle(page, r, slot, kinds[k]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickStyle(page: CmfWidgets.Page, r: Int, slot: Int, kind: CmfWidgets.Kind) {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), dp(8)) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(kind.name)
            .setView(ScrollView(this).apply { addView(grid) })
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        var line: LinearLayout? = null
        for (s in kind.styles) {
            val wide = s.size == Size.WIDE
            if (wide || line == null || line.childCount == 2) {
                line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
                grid.addView(line)
            }
            val w = if (wide) dp(COLUMN) else dp(SMALL)
            val h = if (wide) dp(WIDE_H) else dp(SMALL)
            line.addView(tile(s.id, s.size, w, h) { dialog.dismiss(); place(page, r, slot, s) },
                LinearLayout.LayoutParams(w, h).apply { marginEnd = if (wide) 0 else dp(GAP) })
            if (wide) line = null
        }
        dialog.show()
    }

    /** Puts [s] in a row: a wide style takes the whole row, a small one takes a half (splitting a wide row). */
    private fun place(page: CmfWidgets.Page, r: Int, slot: Int, s: CmfWidgets.Style) {
        val old = page.rows[r]
        page.rows[r] = when {
            s.size == Size.WIDE -> Row.Wide(s.id)
            old is Row.Pair && slot == 2 -> Row.Pair(old.left, s.id)
            old is Row.Pair -> Row.Pair(s.id, old.right)
            else -> Row.Pair(s.id, null)
        }
        dirty = true
        render()
    }

    private fun confirmSend() {
        val pages = draft ?: return
        val l = CmfWidgets.layout ?: return
        MaterialAlertDialogBuilder(this)
            .setTitle("Send widgets to the watch?")
            .setMessage("The watch's widget screens are replaced with these ${pages.size}. Undo changes before sending to keep the current ones.")
            .setPositiveButton("Send") { _, _ ->
                sending = CmfWidgets.write(CmfWidgets.Layout(l.header, l.version, pages.map { it.copy() }))
                if (!sending) GB.toast(this, "Connect the watch first", Toast.LENGTH_SHORT, GB.WARN)
                render()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object Geometry {
        /** Watch display, widget column and widget sizes in dp, in the watch's proportions (466 px display). */
        const val SCREEN = 264
        const val COLUMN = 192
        const val GAP = 8
        const val SMALL = (COLUMN - GAP) / 2
        const val WIDE_H = 93
    }

    /** Widget pictures read from the installed Nothing X app, which keeps them out of this app and its repository. */
    private object Previews {
        private const val PACKAGE = "com.nothing.smartcenter"
        private const val DIR = "assets/flutter_assets/assets/images/watch/widget/"
        private var zip: ZipFile? = null
        private val cache = HashMap<String, Bitmap?>()
        private val worker = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())

        val available get() = zip != null

        fun open(context: android.content.Context) {
            if (zip != null) return
            zip = try {
                val info = context.packageManager.getApplicationInfo(PACKAGE, PackageManager.MATCH_DISABLED_COMPONENTS)
                ZipFile(info.sourceDir).takeIf { it.getEntry(DIR + "steps1.png") != null }
            } catch (e: Exception) {
                null
            }
        }

        fun load(s: CmfWidgets.Style, done: (Bitmap?) -> Unit) {
            val name = CmfWidgets.assetName(s)
            if (cache.containsKey(name)) { done(cache[name]); return }
            val z = zip ?: return done(null)
            worker.execute {
                val bmp = try {
                    z.getEntry("$DIR$name.png")?.let { e -> z.getInputStream(e).use { BitmapFactory.decodeStream(it) } }
                } catch (e: Exception) {
                    null
                }
                main.post { cache[name] = bmp; done(bmp) }
            }
        }
    }
}
