/*  Face Studio bridge for CMF watches.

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
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.cmfwatchpro.CmfWatchProCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Receives faces from Face Studio over the network and installs them on a connected CMF watch,
 * and keeps the list of installed faces the watch reports.
 *
 * HTTP on [PORT], every request needs "Authorization: Bearer <token>" (device setting
 * "Face Studio token"):
 *  - POST /face           body = face .bin, header X-Old-Id = face id to replace (0 = free slot)
 *  - GET  /watch-faces    installed faces as JSON
 *  - POST /refresh        asks the watch for its face list again
 *  - GET  /widgets        last widget layout reply as hex (and asks the watch for a new one)
 *  - GET  /maps           colours and shape of the directions screen as JSON
 *  - POST /maps           sets them, or returns to Material You with {"materialYou": true}
 *  - POST /maps-test      shows an example on the watch, with the colours in the body if there is one
 *  - GET  /colors         colours of the watch's menus as JSON
 *  - POST /colors         {"mode": "original" | "phone" | "custom"}, the last with surface, secondary and accent
 *  - POST /delete         header X-Old-Id = face id to delete; optional body = any face .bin used as
 *                         transfer filler (otherwise a face file saved on this phone)
 */
object FaceStudio {
    private val LOG = LoggerFactory.getLogger(FaceStudio::class.java)
    const val PORT = 47191
    const val PREF_TOKEN = "face_studio_token"

    private lateinit var app: Context
    private var server: ServerSocket? = null
    private val prefs: SharedPreferences by lazy { app.getSharedPreferences("face_studio", Context.MODE_PRIVATE) }
    private val catalog: JSONObject by lazy {
        try { JSONObject(app.assets.open("stock-faces.json").bufferedReader().readText()) } catch (e: Exception) { JSONObject() }
    }

    /** Old id for the next watch-face upload, set by the receiver just before it starts an install. */
    @Volatile private var pendingOldId = 0

    /** The next watch-face upload deletes [pendingOldId] (new id 0) instead of installing. */
    @Volatile private var pendingDelete = false

    @Volatile var support: CmfWatchProSupport? = null
        private set

    @JvmStatic
    fun attach(context: Context, support: CmfWatchProSupport) {
        this.support = support
        android.util.Log.i("CMFBridge", "Watch support attached")
        start(context)
    }

    @JvmStatic
    @Synchronized
    fun start(context: Context) {
        if (server != null || BuildConfig.FLAVOR != "cmf") return
        app = context.applicationContext
        try {
            val s = ServerSocket(PORT)
            server = s
            thread(name = "face-studio", isDaemon = true) {
                try {
                    while (true) {
                        val c = s.accept()
                        thread(isDaemon = true) { c.use { handle(it) } }
                    }
                } catch (e: Exception) {
                    LOG.warn("Face Studio listener stopped", e)
                    android.util.Log.w("CMFBridge", "Face Studio listener stopped", e)
                }
            }
            LOG.info("Face Studio listener on port {}", PORT)
            android.util.Log.i("CMFBridge", "Face Studio listener on port $PORT")
        } catch (e: Exception) {
            LOG.error("Face Studio listener could not start", e)
            android.util.Log.e("CMFBridge", "Face Studio listener could not start", e)
        }
    }

    // ---- face ids --------------------------------------------------------------------------

    /** Face id from a name (FNV-1a over UTF-16 units, as the official app does). */
    @JvmStatic
    fun dialId(seed: String): Int {
        var h = 0x811C9DC5L
        for (ch in seed) {
            h = h xor ch.code.toLong()
            h = (h * 0x01000193L) and 0xFFFFFFFFL
        }
        return (10000 + h % (0x7FFFFFFFL - 10000)).toInt()
    }

    /** Both ids a face can use: updates alternate, since the watch refuses to replace a face with the same id. */
    @JvmStatic
    fun dialIds(name: String): List<Int> = listOf(dialId(name), dialId(name + "\u0001"))

    /** Face name stored in the header and footer of a face file, or null. */
    @JvmStatic
    fun faceName(data: ByteArray): String? {
        if (data.size < 64 || data[4].toInt() != 1 || data[5].toInt() != 0 || data[6].toInt() != 0) return null
        val name = String(data.copyOfRange(8, 0x17)).substringBefore('\u0000')
        val tail = String(data.copyOfRange(data.size - 28, data.size - 13)).substringBefore('\u0000')
        return if (name.isNotEmpty() && name == tail) name else null
    }

    @JvmStatic
    fun takeOldId(): Int = pendingOldId.also { pendingOldId = 0 }

    /** True once when the upload that is starting is a delete; the watch takes it as new id 0. */
    @JvmStatic
    fun takeDelete(): Boolean = pendingDelete.also { pendingDelete = false }

    @JvmStatic
    fun newIdFor(name: String?, oldId: Int): Int =
        if (name == null) SecureRandom().nextInt(0x7FFF0000) + 10000 else dialIds(name).first { it != oldId }

    // ---- watch events ----------------------------------------------------------------------

    /**
     * Installed-face list (0xa055), sent by the watch once after login: byte 1 = position of the face
     * on screen (1-based slot),
     * byte 3 = capacity, then u32 LE ids per slot from offset 4 (0xffffffff = empty).
     */
    @JvmStatic
    fun onFaceList(payload: ByteArray) {
        if (!::app.isInitialized) return
        val ids = mutableListOf<Int>()
        var activeId = 0
        val activeSlot = payload.getOrNull(1)?.toInt()?.and(0xff) ?: 0
        var off = 4
        var slot = 1
        while (off + 4 <= payload.size) {
            val v = (payload[off].toLong() and 0xff) or ((payload[off + 1].toLong() and 0xff) shl 8) or
                ((payload[off + 2].toLong() and 0xff) shl 16) or ((payload[off + 3].toLong() and 0xff) shl 24)
            if (v != 0xFFFFFFFFL) {
                ids += v.toInt()
                if (slot == activeSlot) activeId = v.toInt()
            }
            off += 4
            slot++
        }
        val capacity = payload.getOrNull(3)?.toInt()?.and(0xff) ?: 0
        prefs.edit().putString("ids", ids.joinToString(",")).putLong("at", System.currentTimeMillis())
            .putInt("capacity", capacity).putInt("active", activeId).apply()
        LOG.info("Watch lists {} faces (capacity {}), slot {} on screen = {}", ids.size, capacity, activeSlot, activeId)
        refreshDeviceCard()
    }

    /** The face on the watch's screen, as of the last face list; null when unknown. */
    @JvmStatic
    fun activeFace(): InstalledFace? {
        if (!::app.isInitialized) return null
        val id = prefs.getInt("active", 0)
        return if (id == 0) null else faces().firstOrNull { it.id == id }
    }

    /** Redraws the watch's card in the device list (its icon shows the face on screen). */
    private fun refreshDeviceCard() {
        GBApplication.app().deviceManager.devices.firstOrNull { it.deviceCoordinator is CmfWatchProCoordinator }
            ?.sendDeviceUpdateIntent(app)
    }

    @JvmStatic
    fun onInstalled(newId: Int, name: String?, oldId: Int) {
        if (!::app.isInitialized) return
        val added = added().filterKeys { it != oldId && it != newId }.map { "${it.key}|${it.value}" }.toMutableSet()
        added += "$newId|${name ?: "Face $newId"}"
        val stock = stockIds().filter { it != oldId }
        // The watch shows a face as soon as it is installed; its face list only arrives after the next login.
        prefs.edit().putStringSet("added", added).putString("ids", stock.joinToString(",")).putInt("active", newId).apply()
        GB.toast(app, "Installed “${name ?: newId}” on the watch", Toast.LENGTH_LONG, GB.INFO)
        refreshDeviceCard()
    }

    @JvmStatic
    fun onDeleted(oldId: Int) {
        if (!::app.isInitialized) return
        val gone = faces().firstOrNull { it.id == oldId }?.name ?: "Face $oldId"
        val added = added().filterKeys { it != oldId }.map { "${it.key}|${it.value}" }.toSet()
        prefs.edit().putStringSet("added", added).putString("ids", stockIds().filter { it != oldId }.joinToString(",")).apply()
        GB.toast(app, "Deleted “$gone” from the watch", Toast.LENGTH_LONG, GB.INFO)
    }

    @JvmStatic
    fun onFailed(message: String) {
        LOG.warn("Face install failed: {}", message)
        if (::app.isInitialized) GB.toast(app, "Face not installed: $message", Toast.LENGTH_LONG, GB.WARN)
    }

    private fun added(): Map<Int, String> =
        prefs.getStringSet("added", emptySet()).orEmpty().mapNotNull { e ->
            e.split("|", limit = 2).takeIf { it.size == 2 }?.let { (id, name) -> id.toIntOrNull()?.let { it to name } }
        }.toMap()

    private fun stockIds(): List<Int> =
        prefs.getString("ids", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }

    /** A face on the watch; [preview] is a base64 PNG for stock faces, when the catalogue has one. */
    data class InstalledFace(val id: Int, val name: String, val group: String, val ours: Boolean, val preview: String?)

    /** Installed faces as last reported by the watch, plus the ones added from this phone. */
    @JvmStatic
    fun faces(): List<InstalledFace> {
        if (!::app.isInitialized) return emptyList()
        val stock = stockIds()
        val added = added()
        val list = stock.map { id ->
            val entry = catalog.optJSONObject(id.toString())
            val ownName = added[id]
            InstalledFace(id, entry?.optString("name") ?: ownName ?: "Face $id", entry?.optString("group") ?: "",
                ownName != null, entry?.optString("preview")?.takeIf { it.isNotEmpty() } ?: ownName?.let { ownPreview(it) })
        }
        return list + added.filterKeys { it !in stock }.map { (id, name) -> InstalledFace(id, name, "Added by you", true, ownPreview(name)) }
    }

    /** Picture of a face added from this phone, sent by Face Studio. */
    private fun previewFile(name: String) = File(app.filesDir, "previews/" + name.replace(Regex("[^A-Za-z0-9 _.-]"), "_") + ".png")

    private fun ownPreview(name: String): String? = previewFile(name).takeIf { it.exists() }?.let {
        android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP)
    }

    @JvmStatic
    fun capacity(): Int = if (::app.isInitialized) prefs.getInt("capacity", 0) else 0

    @JvmStatic
    fun readAt(): Long = if (::app.isInitialized) prefs.getLong("at", 0) else 0

    @JvmStatic
    fun prefs(): SharedPreferences = prefs

    /** Asks the connected watch for its face list again; false if no watch is connected. */
    @JvmStatic
    fun requestList(): Boolean {
        val sup = support ?: return false
        if (connectedWatch() == null) return false
        sup.sendCommand("face list", CmfCommand.FIRMWARE_VERSION_GET)
        return true
    }

    /**
     * Installs a face file on the connected watch, replacing [oldId] (0 = a free slot).
     * Returns null when the upload has started, otherwise why it could not.
     */
    @JvmStatic
    fun install(data: ByteArray, oldId: Int): String? {
        val name = faceName(data) ?: return "not a watch-face file"
        val device = connectedWatch() ?: return "the watch is not connected"
        val dir = File(app.filesDir, "faces").apply { mkdirs() }
        val file = File(dir, name.replace(Regex("[^A-Za-z0-9 _.-]"), "_") + ".bin")
        file.writeBytes(data)
        pendingOldId = oldId
        GBApplication.deviceService(device).onInstallApp(Uri.fromFile(file), Bundle())
        return null
    }

    /**
     * Deletes face [id] from the connected watch. The watch takes a delete as an upload with new id 0,
     * so a valid face file rides along as filler: [filler], or else a face saved on this phone.
     * Returns null when the delete has started, otherwise why it could not.
     */
    @JvmStatic
    fun delete(id: Int, filler: ByteArray? = null): String? {
        val device = connectedWatch() ?: return "the watch is not connected"
        val dir = File(app.filesDir, "faces").apply { mkdirs() }
        val file = if (filler != null) {
            if (faceName(filler) == null) return "the filler is not a watch-face file"
            File(app.cacheDir, "delete-filler.bin").apply { writeBytes(filler) }
        } else {
            dir.listFiles { f -> f.name.endsWith(".bin") }?.minByOrNull { it.length() }
                ?: return "no face file saved on this phone to carry the delete; send one from Face Studio first"
        }
        pendingOldId = id
        pendingDelete = true
        GBApplication.deviceService(device).onInstallApp(Uri.fromFile(file), Bundle())
        return null
    }

    private fun json(): String {
        val arr = JSONArray()
        for (f in faces()) {
            arr.put(JSONObject().put("id", f.id).put("name", f.name).put("group", f.group).put("ours", f.ours).apply {
                f.preview?.let { put("preview", it) }
            })
        }
        return JSONObject().put("faces", arr).put("readAt", readAt()).put("capacity", capacity())
            .put("active", prefs.getInt("active", 0)).toString()
    }

    private fun mapsJson(): JSONObject = JSONObject().put("enabled", CmfMaps.enabled).put("materialYou", CmfMaps.materialYou)
        .put("phone", CmfMaps.dynamic(app).json()).put("custom", CmfMaps.custom?.json() ?: JSONObject.NULL)

    private fun colorsJson(): JSONObject = JSONObject().put("mode", CmfColors.mode.name.lowercase())
        .put("phone", CmfColors.phone(app).json()).put("original", CmfColors.ORIGINAL.json())
        .put("custom", CmfColors.custom?.json() ?: JSONObject.NULL)
        .put("connected", support?.device?.isInitialized == true)

    // ---- network ---------------------------------------------------------------------------

    private fun connectedWatch(): GBDevice? =
        GBApplication.app().deviceManager.devices.firstOrNull {
            it.isInitialized && it.deviceCoordinator is CmfWatchProCoordinator
        }

    /** Token from the watch's device settings; created on first use. */
    @JvmStatic
    fun token(): String? {
        val device = GBApplication.app().deviceManager.devices.firstOrNull { it.deviceCoordinator is CmfWatchProCoordinator }
            ?: return null
        val dp = GBApplication.getDeviceSpecificSharedPrefs(device.address)
        dp.getString(PREF_TOKEN, null)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val t = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        dp.edit().putString(PREF_TOKEN, t).apply()
        return t
    }

    private fun handle(s: Socket) {
        s.soTimeout = 30_000
        val input = BufferedInputStream(s.getInputStream())
        val headerBytes = ByteArrayOutputStream()
        var last = 0
        while (true) {
            val b = input.read(); if (b < 0) return
            headerBytes.write(b)
            last = (last shl 8) or b
            if (last == 0x0D0A0D0A) break
            if (headerBytes.size() > 16_384) return
        }
        val lines = headerBytes.toString(Charsets.ISO_8859_1.name()).split("\r\n")
        val (method, path) = lines[0].split(" ").let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "") }
        val headers = lines.drop(1).mapNotNull { l ->
            l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).lowercase() to l.substring(it + 1).trim() }
        }.toMap()
        fun reply(code: Int, text: String, type: String = "text/plain") {
            val body = text.toByteArray()
            s.getOutputStream().write(("HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray() + body)
        }
        if (method == "GET" && path == "/ping") return reply(200, "CMF Bridge ready")
        val token = token() ?: return reply(503, "no CMF watch added yet")
        if (headers["authorization"] != "Bearer $token") return reply(401, "wrong token")

        when {
            method == "GET" && path == "/watch-faces" -> reply(200, json(), "application/json")
            method == "POST" && path == "/refresh" ->
                if (requestList()) reply(200, "reading the watch") else reply(503, "watch not connected")
            method == "POST" && path == "/preview" -> {
                val name = headers["x-face-name"]?.let { java.net.URLDecoder.decode(it, "UTF-8") }
                    ?: return reply(400, "X-Face-Name required")
                val len = headers["content-length"]?.toIntOrNull() ?: return reply(411, "length required")
                if (len > 512 * 1024) return reply(413, "too large")
                val data = ByteArray(len); var got = 0
                while (got < len) { val n = input.read(data, got, len - got); if (n < 0) break; got += n }
                if (got != len || android.graphics.BitmapFactory.decodeByteArray(data, 0, len) == null) return reply(400, "not an image")
                previewFile(name).apply { parentFile?.mkdirs() }.writeBytes(data)
                prefs.edit().putLong("previews", System.currentTimeMillis()).apply()
                reply(200, "preview saved for $name")
            }
            method == "POST" && path == "/face" -> {
                val len = headers["content-length"]?.toIntOrNull() ?: return reply(411, "length required")
                if (len > 8 * 1024 * 1024) return reply(413, "too large")
                val data = ByteArray(len); var got = 0
                while (got < len) { val n = input.read(data, got, len - got); if (n < 0) break; got += n }
                if (got != len) return reply(400, "short body")
                val problem = install(data, headers["x-old-id"]?.toIntOrNull() ?: 0)
                if (problem != null) reply(if (problem.startsWith("not a")) 400 else 503, problem)
                else reply(200, "received ${faceName(data)}, installing")
            }
            method == "GET" && path == "/widgets" -> {
                // Last widget layout as hex; also asks the watch for a fresh one.
                CmfWidgets.request()
                reply(200, CmfWidgets.lastRaw?.joinToString("") { "%02x".format(it) } ?: "none yet")
            }
            method == "GET" && path == "/maps" -> reply(200, mapsJson().toString(), "application/json")
            method == "POST" && (path == "/maps" || path == "/maps-test") -> {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len > 4096) return reply(413, "too large")
                val data = ByteArray(len); var got = 0
                while (got < len) { val n = input.read(data, got, len - got); if (n < 0) break; got += n }
                val wanted = try {
                    JSONObject(String(data).ifBlank { "{}" })
                } catch (e: org.json.JSONException) { return reply(400, "not JSON") }
                val style = try {
                    if (wanted.has("shape")) CmfMaps.Style.of(wanted) else null
                } catch (e: Exception) { return reply(400, "colours not understood: ${e.message}") }
                if (path == "/maps-test") {
                    return if (CmfMaps.test(app, style ?: CmfMaps.style(app))) reply(200, "shown on the watch") else reply(503, "watch not connected")
                }
                if (style != null) CmfMaps.custom = style
                CmfMaps.materialYou = wanted.optBoolean("materialYou", style == null)
                reply(200, mapsJson().toString(), "application/json")
            }
            method == "GET" && path == "/colors" -> reply(200, colorsJson().toString(), "application/json")
            method == "POST" && path == "/colors" -> {
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len > 4096) return reply(413, "too large")
                val data = ByteArray(len); var got = 0
                while (got < len) { val n = input.read(data, got, len - got); if (n < 0) break; got += n }
                try {
                    val wanted = JSONObject(String(data))
                    val mode = CmfColors.Mode.valueOf(wanted.getString("mode").uppercase())
                    CmfColors.choose(mode, if (mode == CmfColors.Mode.CUSTOM) CmfColors.Palette.of(wanted) else null)
                } catch (e: Exception) { return reply(400, "colours not understood: ${e.message}") }
                reply(200, colorsJson().toString(), "application/json")
            }
            method == "POST" && path == "/delete" -> {
                val id = headers["x-old-id"]?.toIntOrNull()?.takeIf { it != 0 } ?: return reply(400, "X-Old-Id required")
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len > 8 * 1024 * 1024) return reply(413, "too large")
                val filler = if (len > 0) ByteArray(len).also { data ->
                    var got = 0
                    while (got < len) { val n = input.read(data, got, len - got); if (n < 0) break; got += n }
                    if (got != len) return reply(400, "short body")
                } else null
                val problem = delete(id, filler)
                if (problem != null) reply(if (problem.startsWith("the filler")) 400 else 503, problem)
                else reply(200, "deleting $id")
            }
            else -> reply(404, "not found")
        }
    }
}
