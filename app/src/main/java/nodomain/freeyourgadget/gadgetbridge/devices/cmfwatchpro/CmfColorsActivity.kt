/*  Watch colours settings for CMF Bridge.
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
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.slider.Slider
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.CmfColors
import nodomain.freeyourgadget.gadgetbridge.util.GB

/** Chooses the colours of the watch's menus: the original ones, the phone's, or a hue. */
class CmfColorsActivity : AbstractGBActivity() {
    private lateinit var root: LinearLayout
    private lateinit var preview: MenuPreview
    private var hue = 355f
    private var strength = 48f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Watch colours"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(16), dp(16), dp(16)) }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        CmfColors.custom?.let { read(it) }
        CmfColors.refresh()
        render()
    }

    private fun read(p: CmfColors.Palette) {
        val hct = FloatArray(3)
        ColorUtils.colorToM3HCT(p.accent or (0xFF shl 24), hct)
        hue = hct[0].coerceIn(0f, 360f)
        strength = hct[1].coerceIn(MIN_STRENGTH, MAX_STRENGTH)
    }

    private fun render() {
        root.removeAllViews()
        val mode = CmfColors.mode
        preview = MenuPreview(this, CmfColors.palette(this))
        root.addView(preview, LinearLayout.LayoutParams(dp(240), dp(240)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
            bottomMargin = dp(20)
        })

        card { box ->
            box.addView(heading("Colours"))
            box.addView(chips(listOf("Match my phone", "Choose my own", "Original"), ORDER.indexOf(mode)) { i ->
                apply(ORDER[i])
            })
            box.addView(note(when (mode) {
                CmfColors.Mode.PHONE -> "Follows your wallpaper. A new wallpaper reaches the watch a few seconds later, or when it next connects."
                CmfColors.Mode.CUSTOM -> "Face Studio can set each colour on its own."
                CmfColors.Mode.ORIGINAL -> "The grey and orange the watch came with."
            }))
        }

        if (mode == CmfColors.Mode.CUSTOM) card { box ->
            box.addView(heading("Start from"))
            box.addView(chips(PRESETS.map { it.first }, PRESETS.indexOfFirst { it.second == CmfColors.custom }) { i ->
                read(PRESETS[i].second)
                apply(mode, PRESETS[i].second)
            })
            box.addView(heading("Colour"))
            box.addView(slider(0f, 360f, hue) { hue = it })
            box.addView(heading("Strength"))
            box.addView(slider(MIN_STRENGTH, MAX_STRENGTH, strength) { strength = it })
        }

        card { box ->
            box.addView(note("Changes the menus, buttons and icons. Watch faces, widget pictures, other apps' logos and red warnings keep " +
                "their colours. A screen that is already open changes the next time you open it. The watch needs the firmware with colours."))
        }
    }

    private fun apply(mode: CmfColors.Mode, palette: CmfColors.Palette? = null) {
        val own = palette ?: CmfColors.Palette.from(hue, strength).takeIf { mode == CmfColors.Mode.CUSTOM && CmfColors.custom == null }
        if (!CmfColors.choose(mode, own)) GB.toast(this, "Saved. The watch gets it when it connects.", Toast.LENGTH_SHORT, GB.INFO)
        root.post { render() }
    }

    private fun slider(from: Float, to: Float, value: Float, set: (Float) -> Unit) = Slider(this).apply {
        valueFrom = from
        valueTo = to
        this.value = value
        isTickVisible = false
        labelBehavior = com.google.android.material.slider.LabelFormatter.LABEL_GONE
        addOnChangeListener { _, v, user ->
            if (user) {
                set(v)
                preview.palette = CmfColors.Palette.from(hue, strength)
                preview.invalidate()
            }
        }
        // Sent once, when the finger is lifted.
        addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) = apply(CmfColors.Mode.CUSTOM, CmfColors.Palette.from(hue, strength))
        })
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
        isSelectionRequired = selected >= 0
        titles.forEachIndexed { i, title ->
            addView(Chip(this@CmfColorsActivity, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId()
                text = title
                isCheckable = true
                isChecked = i == selected
                setOnClickListener { if (i != selected) pick(i) }
            })
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** Something like the watch's menu: icon circles, a button in the accent and a line of secondary text. */
    private class MenuPreview(context: Context, var palette: CmfColors.Palette) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private val icons = listOf(R.drawable.ic_activity_exercise, R.drawable.ic_heartrate, R.drawable.ic_cmf_sounds, R.drawable.ic_cmf_maps,
            R.drawable.ic_cmf_widgets).map { AppCompatResources.getDrawable(context, it)!!.mutate() }

        init {
            contentDescription = "Preview of the watch's menu in these colours"
        }

        private fun use(rgb: Int) = paint.apply { color = rgb or (0xFF shl 24) }

        private fun icon(canvas: Canvas, i: Int, x: Int, y: Int, r: Int, rgb: Int) {
            canvas.drawCircle(x.toFloat(), y.toFloat(), r.toFloat(), use(rgb))
            val half = r * 9 / 20
            icons[i].setTint(-1)
            icons[i].setBounds(x - half, y - half, x + half, y + half)
            icons[i].draw(canvas)
        }

        override fun onDraw(canvas: Canvas) {
            canvas.scale(width / 466f, height / 466f)
            canvas.drawCircle(233f, 233f, 233f, use(0))
            icon(canvas, 0, 110, 165, 56, palette.surface)
            icon(canvas, 1, 233, 120, 56, palette.surface)
            icon(canvas, 2, 356, 165, 56, palette.surface)
            paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            paint.textSize = 34f
            canvas.drawText("Good morning", 233f, 270f, use(0xFFFFFF))
            paint.textSize = 28f
            canvas.drawText("No notifications", 233f, 308f, use(palette.secondary))
            icon(canvas, 3, 168, 375, 50, palette.surface)
            icon(canvas, 4, 298, 375, 50, palette.accent)
        }
    }

    private companion object {
        const val MIN_STRENGTH = 8f
        const val MAX_STRENGTH = 90f
        val ORDER = listOf(CmfColors.Mode.PHONE, CmfColors.Mode.CUSTOM, CmfColors.Mode.ORIGINAL)
        val PRESETS = listOf(
            "Pinky Promise" to CmfColors.Palette(0x46302E, 0xD0ADAA, 0xC26A70),
            "Piggy Pink" to CmfColors.Palette(0x432B35, 0xD3A9B7, 0xC75F86),
            "Phrolova" to CmfColors.Palette(0x3F191C, 0xD69C9C, 0xC22A3F),
            "Shorekeeper" to CmfColors.Palette(0x1C2E4F, 0x9FB4DA, 0x4A7FD6),
        )
    }
}
