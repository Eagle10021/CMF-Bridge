/*  Watch faces screen for CMF Bridge.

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

import android.content.SharedPreferences
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.format.DateUtils
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.FaceStudio
import nodomain.freeyourgadget.gadgetbridge.util.GB

/** Lists the faces on the watch and installs face files from the phone, into a free slot or over a face. */
class CmfWatchFacesActivity : AbstractGBActivity() {
    private lateinit var list: LinearLayout
    private lateinit var summary: TextView
    private var replaceId = 0

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) confirmInstall(uri, replaceId)
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> runOnUiThread { render() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Watch faces"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        val pad = dp(16)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        summary = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
            setPadding(dp(4), 0, dp(4), dp(12))
        }
        root.addView(summary)

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(MaterialButton(this).apply {
            text = "Install a face file"
            setOnClickListener { chooseSlotThenFile() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttons.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Refresh"
            setOnClickListener {
                if (!FaceStudio.requestList()) GB.toast(this@CmfWatchFacesActivity, "Connect the watch first", Toast.LENGTH_SHORT, GB.WARN)
            }
        })
        root.addView(buttons)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, 0) }
        root.addView(list)
        root.addView(studioCard())
        setContentView(ScrollView(this).apply { addView(root) })
        render()
    }

    override fun onResume() {
        super.onResume()
        FaceStudio.prefs().registerOnSharedPreferenceChangeListener(prefsListener)
        render()
    }

    override fun onPause() {
        FaceStudio.prefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onPause()
    }

    private fun render() {
        val faces = FaceStudio.faces()
        val cap = FaceStudio.capacity()
        val at = FaceStudio.readAt()
        summary.text = when {
            at == 0L -> "The watch hasn't sent its face list yet. Connect it, then tap Refresh."
            cap > 0 -> "${faces.size} of $cap slots used · read ${DateUtils.getRelativeTimeSpanString(at)}"
            else -> "Read ${DateUtils.getRelativeTimeSpanString(at)}"
        }
        list.removeAllViews()
        for (f in faces) list.addView(row(f))
    }

    private val active: Int get() = FaceStudio.activeFace()?.id ?: 0

    private fun row(f: FaceStudio.InstalledFace): View {
        val card = MaterialCardView(this).apply {
            radius = dp(24).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSurfaceContainerHigh))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(8) }
            setOnClickListener { replaceId = f.id; pickFile.launch(arrayOf("*/*")) }
            setOnLongClickListener { confirmDelete(f, f.id == active); true }
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(16), dp(12))
        }
        val size = dp(56)
        val image = ShapeableImageView(this).apply {
            shapeAppearanceModel = ShapeAppearanceModel.builder().setAllCornerSizes(size / 2f).build()
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorPrimaryContainer))
        }
        val bitmap = f.preview?.let {
            try { Base64.decode(it, Base64.DEFAULT).let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) } } catch (e: Exception) { null }
        }
        val badge: View = if (bitmap != null) image.apply { setImageBitmap(bitmap) } else TextView(this).apply {
            text = f.name.split(" ").mapNotNull { it.firstOrNull()?.uppercase() }.take(2).joinToString("")
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnPrimaryContainer))
            background = com.google.android.material.shape.MaterialShapeDrawable(
                ShapeAppearanceModel.builder().setAllCornerSizes(size / 2f).build()
            ).apply {
                fillColor = android.content.res.ColorStateList.valueOf(
                    MaterialColors.getColor(this@CmfWatchFacesActivity, com.google.android.material.R.attr.colorPrimaryContainer, 0)
                )
            }
        }
        line.addView(badge, LinearLayout.LayoutParams(size, size))

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, 0, 0) }
        texts.addView(TextView(this).apply {
            text = f.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface))
        })
        texts.addView(TextView(this).apply {
            text = when {
                f.id == active -> "On the watch now · tap to replace"
                f.ours -> "From Face Studio · tap to replace, hold to delete"
                f.group.isNotEmpty() -> "${f.group} · tap to replace, hold to delete"
                else -> "Tap to replace, hold to delete"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurfaceVariant))
        })
        line.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(line)
        return card
    }

    /** Explains Face Studio and copies the token it needs, so the phone accepts faces from the computer. */
    private fun studioCard(): View {
        val card = MaterialCardView(this).apply {
            radius = dp(24).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(MaterialColors.getColor(this, com.google.android.material.R.attr.colorSecondaryContainer))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16) }
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(20), dp(12)) }
        val onColor = MaterialColors.getColor(card, com.google.android.material.R.attr.colorOnSecondaryContainer)
        box.addView(TextView(this).apply {
            text = "Face Studio"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(onColor)
        })
        box.addView(TextView(this).apply {
            text = "Faces made in Face Studio on your computer arrive here and go straight to the watch. " +
                "In the studio, open Send to watch and paste this phone's token."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(onColor)
            setPadding(0, dp(4), 0, dp(8))
        })
        box.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Copy token"
            setOnClickListener {
                val token = FaceStudio.token()
                if (token == null) {
                    GB.toast(this@CmfWatchFacesActivity, "Add the watch first", Toast.LENGTH_SHORT, GB.WARN)
                } else {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Face Studio token", token).apply {
                        description.extras = android.os.PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    })
                    GB.toast(this@CmfWatchFacesActivity, "Token copied", Toast.LENGTH_SHORT, GB.INFO)
                }
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        card.addView(box)
        return card
    }

    /** With a free slot the file goes there; on a full watch the user picks the face to replace first. */
    private fun chooseSlotThenFile() {
        val faces = FaceStudio.faces()
        val cap = FaceStudio.capacity()
        if (cap == 0 || faces.size < cap) {
            replaceId = 0
            pickFile.launch(arrayOf("*/*"))
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("The watch is full")
            .setItems(faces.map { it.name }.toTypedArray()) { _, i -> replaceId = faces[i].id; pickFile.launch(arrayOf("*/*")) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmInstall(uri: Uri, oldId: Int) {
        val data = try { contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (e: Exception) { null }
        val name = data?.let { FaceStudio.faceName(it) }
        if (data == null || name == null) {
            MaterialAlertDialogBuilder(this).setTitle("Not a watch face")
                .setMessage("That file isn't a CMF watch-face file (.bin).").setPositiveButton(android.R.string.ok, null).show()
            return
        }
        val target = FaceStudio.faces().firstOrNull { it.id == oldId }?.name
        MaterialAlertDialogBuilder(this)
            .setTitle("Install “$name”?")
            .setMessage(if (target != null) "It replaces “$target” on the watch." else "It goes into a free slot on the watch.")
            .setPositiveButton("Install") { _, _ ->
                val problem = FaceStudio.install(data, oldId)
                if (problem != null) GB.toast(this, "Can't install: $problem", Toast.LENGTH_LONG, GB.WARN)
                else GB.toast(this, "Installing “$name”…", Toast.LENGTH_SHORT, GB.INFO)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Deletes a face from the watch; the watch refuses to delete the face on its screen. */
    private fun confirmDelete(f: FaceStudio.InstalledFace, onScreen: Boolean) {
        if (onScreen) {
            MaterialAlertDialogBuilder(this).setTitle("“${f.name}” is on the watch")
                .setMessage("Switch the watch to another face first, then delete this one.")
                .setPositiveButton(android.R.string.ok, null).show()
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete “${f.name}”?")
            .setMessage(if (f.ours) "It is removed from the watch. You can send it again from Face Studio."
                        else "It is removed from the watch and its slot becomes free.")
            .setPositiveButton("Delete") { _, _ ->
                val problem = FaceStudio.delete(f.id)
                if (problem != null) GB.toast(this, "Can't delete: $problem", Toast.LENGTH_LONG, GB.WARN)
                else GB.toast(this, "Deleting “${f.name}”…", Toast.LENGTH_SHORT, GB.INFO)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
