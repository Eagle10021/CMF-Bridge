/*  Directions screen settings for CMF Bridge.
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
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.content.res.AppCompatResources
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfMaps
import nodomain.freeyourgadget.gadgetbridge.util.GB
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** Turns the watch's directions screen on and sets its colours and shape. */
class CmfMapsActivity : AbstractGBActivity() {
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Directions"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        root.removeAllViews()
        val style = CmfMaps.style(this)

        card { box ->
            box.addView(MaterialSwitch(this).apply {
                text = "Show directions on the watch"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                setTypeface(typeface, Typeface.BOLD)
                isChecked = CmfMaps.enabled
                setOnCheckedChangeListener { _, on -> CmfMaps.enabled = on }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            box.addView(note("Opens by itself when Google Maps is navigating, and buzzes for each new turn and just before it. " +
                "The crown hides it until the next turn. The watch needs the firmware with the directions screen."))
        }

        root.addView(WatchPreview(this, style), LinearLayout.LayoutParams(dp(240), dp(240)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
            bottomMargin = dp(20)
        })

        card { box ->
            box.addView(heading("Colours"))
            val custom = CmfMaps.custom
            box.addView(chips(listOf("Material You", "Face Studio"), if (CmfMaps.materialYou || custom == null) 0 else 1) { i ->
                if (i == 1 && custom == null) {
                    GB.toast(this, "Send colours from Face Studio first", Toast.LENGTH_LONG, GB.INFO)
                } else {
                    CmfMaps.materialYou = i == 0
                }
                root.post { render() }
            })
            if (CmfMaps.materialYou || custom == null) {
                box.addView(heading("Shape"))
                box.addView(chips(CmfMaps.Shape.entries.map { it.title }, CmfMaps.shape.ordinal) { i ->
                    CmfMaps.shape = CmfMaps.Shape.entries[i]
                    root.post { render() }
                })
            } else {
                box.addView(note("The colours and the shape come from Face Studio, under Directions screen."))
            }
        }

        root.addView(MaterialButton(this).apply {
            text = "Show an example on the watch"
            setOnClickListener {
                if (!CmfMaps.test(this@CmfMapsActivity)) GB.toast(this@CmfMapsActivity, "Connect the watch first", Toast.LENGTH_LONG, GB.WARN)
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun card(fill: (LinearLayout) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(16), dp(16)) }
        fill(box)
        root.addView(MaterialCardView(this).apply {
            radius = dp(28).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainer))
            addView(box)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
    }

    private fun heading(value: String) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(4))
    }

    private fun note(value: String) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
        setPadding(0, dp(4), 0, 0)
    }

    private fun chips(titles: List<String>, selected: Int, pick: (Int) -> Unit) = ChipGroup(this).apply {
        isSingleSelection = true
        isSelectionRequired = true
        titles.forEachIndexed { i, title ->
            addView(Chip(this@CmfMapsActivity, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                text = title
                isCheckable = true
                isChecked = i == selected
                setOnClickListener { if (i != selected) pick(i) }
            })
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** The watch's screen, with the positions used in firmware/maps_screen.c. */
    private class WatchPreview(context: Context, private val style: CmfMaps.Style) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val arrow = AppCompatResources.getDrawable(context, R.drawable.ic_turn_right)!!.mutate()

        init {
            contentDescription = "Preview of the directions screen"
        }

        private fun use(rgb: Int) = paint.apply { color = rgb or (0xFF shl 24) }

        override fun onDraw(canvas: Canvas) {
            canvas.scale(width / 466f, height / 466f)
            canvas.drawCircle(233f, 233f, 233f, use(0))
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            paint.textSize = 28f
            val half = paint.measureText(ARRIVAL) / 2 + 18
            canvas.drawRoundRect(233 - half, 24f, 233 + half, 68f, 22f, 22f, use(style.pill))
            canvas.drawText(ARRIVAL, 233f, 57f, use(style.arrival))
            canvas.drawPath(outline(style.shape), use(style.shapeColor))
            arrow.setTint(style.arrow or (0xFF shl 24))
            arrow.setBounds(168, 105, 298, 235)
            arrow.draw(canvas)
            paint.textSize = 36f
            canvas.drawText("Rideau Street", 233f, 385f, use(style.street))
            paint.typeface = Typeface.create("sans-serif", Typeface.BOLD)
            paint.textSize = 84f
            canvas.drawText("200 m", 233f, 330f, use(style.distance))
        }

        private fun outline(shape: CmfMaps.Shape) = Path().apply {
            for (k in 0 until 360) {
                val a = Math.toRadians(k.toDouble())
                val r = 92 * when (shape) {
                    CmfMaps.Shape.COOKIE -> wavy(a, 9, 0.055)
                    CmfMaps.Shape.CIRCLE -> 1.0
                    CmfMaps.Shape.SQUARE -> (abs(sin(a)).pow(4.5) + abs(cos(a)).pow(4.5)).pow(-1 / 4.5)
                    CmfMaps.Shape.CLOVER -> wavy(a, 4, 0.14)
                    CmfMaps.Shape.SUN -> wavy(a, 12, 0.04)
                    CmfMaps.Shape.FLOWER -> wavy(a, 6, 0.07)
                }
                val x = (233 + r * sin(a)).toFloat()
                val y = (170 - r * cos(a)).toFloat()
                if (k == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }

        private fun wavy(a: Double, sides: Int, depth: Double) = (1 + depth * cos(sides * a)) / (1 + depth)
    }

    private companion object {
        const val ARRIVAL = "14:52 · 3.4 km"
    }
}
