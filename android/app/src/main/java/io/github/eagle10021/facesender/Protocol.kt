package io.github.eagle10021.facesender

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** CMF Watch Pro 2 framing, crypto and watch-face file helpers (port of cmf_watch.py / fwkit). */
object Protocol {
    val CMD_W: UUID = UUID.fromString("0000fff2-0000-1000-8000-00805f9b34fb")
    val CMD_N: UUID = UUID.fromString("0000fff1-0000-1000-8000-00805f9b34fb")
    val DAT_W: UUID = UUID.fromString("02f00000-0000-0000-0000-00000000ffe1")
    val DAT_N: UUID = UUID.fromString("02f00000-0000-0000-0000-00000000ffe2")
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val IV = hex("5051525354555657606162636465665A")
    const val MAGIC = 0xF5
    const val WF_MTU = 180

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

    fun crc(data: ByteArray): ByteArray {
        val c = CRC32().apply { update(data) }.value
        return ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(c.toInt()).array()
    }

    private fun cipher(mode: Int, key: ByteArray) =
        Cipher.getInstance("AES/CBC/PKCS5Padding").apply { init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(IV)) }

    fun encrypt(key: ByteArray, data: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, key).doFinal(data)

    fun decrypt(key: ByteArray, data: ByteArray): ByteArray? = try {
        val out = Cipher.getInstance("AES/CBC/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(IV))
        }.doFinal(data)
        val pad = out.lastOrNull()?.toInt()?.and(0xff) ?: 0
        if (pad in 1..16) out.copyOf(out.size - pad) else out
    } catch (e: Exception) { null }

    fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").apply { parts.forEach { update(it) } }.digest()

    fun session(nonce: ByteArray, authkey: ByteArray): ByteArray = sha256(nonce.copyOf(minOf(16, nonce.size)), authkey).copyOf(16)

    fun header(len: Int, cmd1: Int, count: Int, index: Int, cmd2: Int): ByteArray =
        ByteBuffer.allocate(11).order(ByteOrder.BIG_ENDIAN).put(MAGIC.toByte()).putShort(len.toShort())
            .putShort(cmd1.toShort()).putShort(count.toShort()).putShort(index.toShort()).putShort(cmd2.toShort()).array()

    /** One frame on the command channel; encrypted with [key] when given. */
    fun frame(cmd1: Int, cmd2: Int, payload: ByteArray, key: ByteArray?): ByteArray {
        var body = payload + crc(payload)
        if (key != null) body = encrypt(key, body)
        return header(body.size, cmd1, 1, 1, cmd2) + body
    }

    /** Frames for a command on the data channel, split to fit [WF_MTU]. */
    fun dataFrames(cmd1: Int, cmd2: Int, payload: ByteArray, key: ByteArray?, plaintext: Boolean): List<ByteArray> {
        val bodies = mutableListOf<ByteArray>()
        if (plaintext) {
            val step = WF_MTU - 20
            var i = 0
            do {
                val c = payload.copyOfRange(i, minOf(payload.size, i + step)); bodies += c + crc(c); i += step
            } while (i < payload.size)
        } else if (payload.isEmpty()) {
            bodies += ByteArray(0)
        } else {
            val step = (WF_MTU - 11) / 16 * 16 - 5
            var i = 0
            while (i < payload.size) {
                val c = payload.copyOfRange(i, minOf(payload.size, i + step)); bodies += encrypt(key!!, c + crc(c)); i += step
            }
        }
        return bodies.mapIndexed { i, b -> header(b.size, cmd1, bodies.size, i + 1, cmd2) + b }
    }

    data class Frame(val cmd1: Int, val cmd2: Int, val body: ByteArray, val encrypted: Boolean)

    class Parser {
        private val buf = ByteArrayOutputStream()
        fun feed(data: ByteArray): List<Frame> {
            buf.write(data)
            var b = buf.toByteArray()
            val out = mutableListOf<Frame>()
            while (b.size >= 11 && (b[0].toInt() and 0xff) == MAGIC) {
                val bb = ByteBuffer.wrap(b, 1, 10).order(ByteOrder.BIG_ENDIAN)
                val len = bb.short.toInt() and 0xffff
                val cmd1 = bb.short.toInt() and 0xffff
                bb.short; bb.short
                val cmd2 = bb.short.toInt() and 0xffff
                val enc = len > 0 && len % 16 == 0
                var bodyLen = len
                if (b.size < 11 + bodyLen) {
                    if (!enc && len >= 4 && b.size >= 11 + len - 4) bodyLen = len - 4 else break
                }
                out += Frame(cmd1, cmd2, b.copyOfRange(11, 11 + bodyLen), enc)
                b = b.copyOfRange(11 + bodyLen, b.size)
            }
            if (b.isNotEmpty() && (b[0].toInt() and 0xff) != MAGIC) b = ByteArray(0)
            buf.reset(); buf.write(b)
            return out
        }
    }

    /** Both ids a face can use: updates alternate between them, since the watch refuses to replace a face with the same id. */
    fun dialIds(seed: String): List<Int> = listOf(dialId(seed), dialId(seed + "\u0001"))

    /** Dial id from the face name (FNV-1a over UTF-16 units, as the official app does). */
    fun dialId(seed: String): Int {
        var h = 0x811C9DC5L
        for (ch in seed) {
            h = h xor ch.code.toLong()
            h = (h * 0x01000193L) and 0xFFFFFFFFL
        }
        return (10000 + h % (0x7FFFFFFFL - 10000)).toInt()
    }

    /** Name stored in the face header, or null when the file is not a watch face. */
    fun faceName(data: ByteArray): String? {
        if (data.size < 64 || data[4].toInt() != 1 || data[5].toInt() != 0 || data[6].toInt() != 0) return null
        val name = String(data.copyOfRange(8, 0x17)).substringBefore('\u0000')
        val tail = String(data.copyOfRange(data.size - 28, data.size - 13)).substringBefore('\u0000')
        return if (name.isNotEmpty() && name == tail) name else null
    }
}
