package io.github.eagle10021.facesender

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Reads the 270x270 preview image stored inside a watch-face file. */
object FacePreview {
    private const val HDR = 36

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) = ByteBuffer.wrap(b, o, 4).order(ByteOrder.LITTLE_ENDIAN).int

    fun decode(file: ByteArray, aod: Boolean = false): Bitmap? = try {
        val screenTag = if (aod) 0x22 else 0x21
        val treeLen = u16(file, HDR + 1)
        var p = HDR + 3
        val end = p + treeLen
        var bitmap: Bitmap? = null
        while (p < end && bitmap == null) {
            val tag = file[p].toInt() and 0xff
            val len = u16(file, p + 1)
            if (tag == screenTag) bitmap = previewIn(file, p + 3, p + 3 + len)
            p += 3 + len
        }
        bitmap
    } catch (e: Exception) { null }

    private fun previewIn(file: ByteArray, start: Int, end: Int): Bitmap? {
        var p = start
        while (p < end) {
            val tag = file[p].toInt() and 0xff
            val len = u16(file, p + 1)
            if (tag == 0x28 && (file[p + 3].toInt() and 0xff) == 0x08) {
                val offset = u32(file, p + 6 + 5 + 3)
                return resource(file, offset)
            }
            p += 3 + len
        }
        return null
    }

    private fun resource(file: ByteArray, off: Int): Bitmap? {
        val hdr = u32(file, off)
        val cf = hdr and 0x1f
        val w = (hdr ushr 10) and 0x7ff
        val h = (hdr ushr 21) and 0x7ff
        val size = u32(file, off + 4)
        if (cf != 4 && cf != 5) return null
        val bpp = if (cf == 4) 2 else 3
        val raw = lz4(file, off + 8, size, w * h * bpp)
        val px = IntArray(w * h)
        for (i in 0 until w * h) {
            val v = (raw[i * bpp].toInt() and 0xff) or ((raw[i * bpp + 1].toInt() and 0xff) shl 8)
            val r = (v shr 11) and 0x1f; val g = (v shr 5) and 0x3f; val b = v and 0x1f
            val a = if (cf == 5) raw[i * 3 + 2].toInt() and 0xff else 255
            px[i] = (a shl 24) or ((r * 255 / 31) shl 16) or ((g * 255 / 63) shl 8) or (b * 255 / 31)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** LZ4 block decompression. */
    private fun lz4(src: ByteArray, start: Int, len: Int, outSize: Int): ByteArray {
        val out = ByteArray(outSize)
        var s = start; var d = 0
        val end = start + len
        while (s < end) {
            val token = src[s++].toInt() and 0xff
            var lit = token ushr 4
            if (lit == 15) { var b: Int; do { b = src[s++].toInt() and 0xff; lit += b } while (b == 255) }
            System.arraycopy(src, s, out, d, lit); s += lit; d += lit
            if (s >= end) break
            val offset = (src[s].toInt() and 0xff) or ((src[s + 1].toInt() and 0xff) shl 8); s += 2
            var m = token and 15
            if (m == 15) { var b: Int; do { b = src[s++].toInt() and 0xff; m += b } while (b == 255) }
            m += 4
            var from = d - offset
            repeat(m) { out[d++] = out[from++] }
        }
        return out
    }
}
