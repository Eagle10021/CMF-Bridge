package io.github.eagle10021.facesender

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** A face that is on the watch. [ours] marks faces installed from Face Studio / Face Sender. */
data class WatchFace(val id: Int, val name: String, val group: String, val preview: Bitmap?, val ours: Boolean)

sealed interface ReadState {
    data object Idle : ReadState
    data object Reading : ReadState
    data class Read(val at: Long, val capacity: Int) : ReadState
    data class Failed(val message: String) : ReadState
}

/** What is installed on the watch: the stock list the watch reports, plus the faces added from here. */
object WatchFaces {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private val _faces = MutableStateFlow<List<WatchFace>>(emptyList())
    val faces: StateFlow<List<WatchFace>> = _faces
    private val _state = MutableStateFlow<ReadState>(ReadState.Idle)
    val state: StateFlow<ReadState> = _state
    private val prefs by lazy { app.getSharedPreferences("watch", Context.MODE_PRIVATE) }

    private val catalog: JSONObject by lazy {
        try { JSONObject(app.assets.open("stock-faces.json").bufferedReader().readText()) } catch (e: Exception) { JSONObject() }
    }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        val saved = prefs.getString("ids", null)
        if (saved != null) {
            rebuild(saved.split(",").mapNotNull { it.toIntOrNull() })
            _state.value = ReadState.Read(prefs.getLong("at", 0), prefs.getInt("capacity", 0))
        }
    }

    /** Ids of faces this app installed, kept even though the watch leaves them out of its list. */
    private fun added(): Map<Int, String> =
        prefs.getStringSet("added", emptySet()).orEmpty().mapNotNull { e ->
            e.split("|", limit = 2).takeIf { it.size == 2 }?.let { (id, name) -> id.toIntOrNull()?.let { it to name } }
        }.toMap()

    fun rememberInstalled(id: Int, name: String, replaced: Int) {
        val set = added().filterKeys { it != replaced && it != id }.map { "${it.key}|${it.value}" }.toMutableSet()
        set += "$id|$name"
        val stock = prefs.getString("ids", "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.filter { it != replaced }
        prefs.edit().putStringSet("added", set).putString("ids", stock.joinToString(",")).apply()
        rebuild(stock)
    }

    private fun rebuild(stockIds: List<Int>) {
        val inbox = Store.inbox.value
        val stock = stockIds.map { id ->
            val entry = catalog.optJSONObject(id.toString())
            val ours = inbox.firstOrNull { it.installedId == id } ?: inbox.firstOrNull { id in Protocol.dialIds(it.name) }
            WatchFace(id, entry?.optString("name") ?: ours?.name ?: "Face $id", entry?.optString("group") ?: "",
                ours?.preview ?: entry?.optString("preview")?.takeIf { it.isNotEmpty() }?.let(::decode), ours != null)
        }
        val mine = added().filterKeys { it !in stockIds }.map { (id, name) ->
            WatchFace(id, name, "Added by you", inbox.firstOrNull { it.installedId == id }?.preview, true)
        }
        _faces.value = stock + mine
    }

    private fun decode(b64: String): Bitmap? = try {
        val bytes = Base64.decode(b64, Base64.DEFAULT); BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (e: Exception) { null }

    /** Connects, logs in and reads the installed list the watch sends after login. */
    fun refresh() {
        if (_state.value == ReadState.Reading || Store.job.value is Job.Running) return
        scope.launch {
            _state.value = ReadState.Reading
            val watch = Watch(app, Store.address) { Store.log(it) }
            try {
                require(Store.address.isNotBlank() && Store.authkey.length == 32) { "Set the watch address and key in Settings first" }
                watch.connect()
                watch.login()
                val payload = watch.installedList() ?: error("the watch didn't send its face list")
                val ids = mutableListOf<Int>()
                var off = 4
                while (off + 4 <= payload.size) {
                    val v = (payload[off].toLong() and 0xff) or ((payload[off + 1].toLong() and 0xff) shl 8) or
                        ((payload[off + 2].toLong() and 0xff) shl 16) or ((payload[off + 3].toLong() and 0xff) shl 24)
                    if (v != 0xFFFFFFFFL) ids += v.toInt()
                    off += 4
                }
                val capacity = payload.getOrNull(3)?.toInt()?.and(0xff) ?: 0
                val now = System.currentTimeMillis()
                prefs.edit().putString("ids", ids.joinToString(",")).putLong("at", now).putInt("capacity", capacity).apply()
                rebuild(ids)
                Store.log("Watch lists ${ids.size} faces (capacity $capacity)")
                _state.value = ReadState.Read(now, capacity)
            } catch (e: Throwable) {
                Store.log("Reading faces failed: ${e.message}")
                _state.value = ReadState.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                watch.close()
            }
        }
    }

    /** JSON for Face Studio's slot picker. */
    fun json(): String {
        val arr = JSONArray()
        for (f in _faces.value) {
            arr.put(JSONObject().put("id", f.id).put("name", f.name).put("group", f.group).put("ours", f.ours).apply {
                f.preview?.let { bmp ->
                    val out = ByteArrayOutputStream()
                    Bitmap.createScaledBitmap(bmp, 120, 120, true).compress(Bitmap.CompressFormat.PNG, 100, out)
                    put("preview", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                }
            })
        }
        val st = _state.value
        return JSONObject().put("faces", arr).put("readAt", if (st is ReadState.Read) st.at else 0)
            .put("capacity", if (st is ReadState.Read) st.capacity else 0).toString()
    }
}
