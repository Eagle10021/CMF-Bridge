/*  Device-card icon for CMF Bridge: the watch with its current face on the screen.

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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.Base64
import nodomain.freeyourgadget.gadgetbridge.service.devices.cmfwatchpro.FaceStudio

/**
 * Draws the round watch (same shape as the launcher icon: straps, case, crown at 2 o'clock) with
 * the preview of the face on the watch's screen inside the display. Coordinates follow the
 * launcher icon's 108-unit grid, cropped to the watch.
 */
object CmfWatchIcon {
    private const val CROP_TOP = 18f
    private const val CROP_SIZE = 72f

    private var cachedKey: String? = null
    private var cachedFace: Bitmap? = null

    /** The icon for the watch's card, or null when the face on screen has no known preview. */
    @JvmStatic
    fun render(sizePx: Int, color: Int): Bitmap? {
        val face = FaceStudio.activeFace() ?: return null
        val preview = face.preview ?: return null
        val picture = facePicture("${face.id}:${preview.length}", preview) ?: return null

        val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val k = sizePx / CROP_SIZE
        c.scale(k, k)
        c.translate(-(54f - CROP_SIZE / 2f), -CROP_TOP)

        val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        val strap = Paint(solid).apply { alpha = (0.73f * android.graphics.Color.alpha(color)).toInt() }
        c.drawRoundRect(RectF(41f, 22f, 67f, 40f), 3f, 3f, strap)
        c.drawRoundRect(RectF(41f, 68f, 67f, 86f), 3f, 3f, strap)
        c.save()
        c.rotate(-30f, 54f, 54f)
        c.drawRoundRect(RectF(72f, 49f, 76.5f, 59f), 2f, 2f, solid)
        c.restore()
        c.drawCircle(54f, 54f, 21f, solid)

        // The face, cropped to the round display.
        val screen = Path().apply { addCircle(54f, 54f, 17.5f, Path.Direction.CW) }
        c.save()
        c.clipPath(screen)
        c.drawBitmap(picture, null, RectF(36.5f, 36.5f, 71.5f, 71.5f), Paint(Paint.FILTER_BITMAP_FLAG))
        c.restore()
        return out
    }

    private fun facePicture(key: String, base64: String): Bitmap? {
        if (key == cachedKey) return cachedFace
        val bitmap = try {
            Base64.decode(base64, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } catch (e: Exception) {
            null
        }
        cachedKey = key
        cachedFace = bitmap
        return bitmap
    }
}
