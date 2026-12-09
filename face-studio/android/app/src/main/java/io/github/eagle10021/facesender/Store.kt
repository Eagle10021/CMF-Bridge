package io.github.eagle10021.facesender

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.security.SecureRandom

data class Face(val file: File, val name: String, val oldId: Int, val received: Long, val installedId: Int = 0) {
    val preview: Bitmap? by lazy { FacePreview.decode(file.readBytes()) }
    val aodPreview: Bitmap? by lazy { FacePreview.decode(file.readBytes(), aod = true) }
}

sealed interface Job {
    data object Idle : Job
    data class Running(val face: String, val step: String, val progress: Float) : Job
    data class Done(val face: String, val dialId: Int) : Job
    data class Failed(val face: String, val message: String) : Job
}

/** App-wide state: settings, the inbox of received faces and the current upload. */
object Store {
    const val PORT = 47191
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context
    private val _inbox = MutableStateFlow<List<Face>>(emptyList())
    val inbox: StateFlow<List<Face>> = _inbox
    private val _job = MutableStateFlow<Job>(Job.Idle)
    val job: StateFlow<Job> = _job
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log

    private val prefs by lazy { app.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var address: String
        get() = prefs.getString("address", "") ?: ""
        set(v) = prefs.edit().putString("address", v.trim().uppercase()).apply()
    /** The watch's long-term pairing secret; lets the app re-pair when another app replaced the key. */
    var secret: String
        get() = prefs.getString("secret", "") ?: ""
        set(v) = prefs.edit().putString("secret", v.trim().lowercase()).apply()

    var authkey: String
        get() = prefs.getString("authkey", "") ?: ""
        set(v) = prefs.edit().putString("authkey", v.trim().lowercase()).apply()
    var autoInstall: Boolean
        get() = prefs.getBoolean("auto", false)
        set(v) = prefs.edit().putBoolean("auto", v).apply()
    val token: String
        get() = prefs.getString("token", null) ?: ByteArray(12).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }.also { prefs.edit().putString("token", it).apply() }

    private val dir get() = File(app.filesDir, "inbox").apply { mkdirs() }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        reload()
        WatchFaces.init(app)
    }

    fun log(line: String) {
        android.util.Log.i("FaceSender", line)
        _log.value = (_log.value + line).takeLast(60)
    }

    private fun reload() {
        _inbox.value = dir.listFiles { f -> f.extension == "bin" }.orEmpty().mapNotNull { f ->
            val meta = File(f.path.removeSuffix(".bin") + ".meta").takeIf { it.exists() }?.readLines().orEmpty()
            val name = Protocol.faceName(f.readBytes()) ?: return@mapNotNull null
            Face(f, name, meta.getOrNull(0)?.toIntOrNull() ?: 0, f.lastModified(), meta.getOrNull(1)?.toIntOrNull() ?: 0)
        }.sortedByDescending { it.received }
    }

    /** Saves a face that arrived over the network. */
    fun receive(data: ByteArray, oldId: Int): Face {
        val name = Protocol.faceName(data) ?: error("not a watch-face file")
        val base = File(dir, "${System.currentTimeMillis()}-${name.replace(Regex("[^A-Za-z0-9_-]"), "_")}")
        File(base.path + ".bin").writeBytes(data)
        File(base.path + ".meta").writeText("$oldId\n")
        reload()
        log("Received “$name”")
        val face = _inbox.value.first()
        if (autoInstall) install(face, oldId)
        return face
    }

    fun delete(face: Face) {
        face.file.delete(); File(face.file.path.removeSuffix(".bin") + ".meta").delete(); reload()
    }

    fun install(face: Face, oldId: Int) {
        if (_job.value is Job.Running) return
        scope.launch {
            _job.value = Job.Running(face.name, "Connecting", 0f)
            val watch = Watch(app, address) { log(it) }
            try {
                require(address.isNotBlank() && authkey.length == 32) { "Set the watch address and key in Settings first" }
                watch.connect()
                _job.value = Job.Running(face.name, "Logging in", 0f)
                watch.login()
                val id = watch.uploadFace(face.file.readBytes(), oldId) { p ->
                    _job.value = Job.Running(face.name, "Uploading", p)
                }
                log("Installed “${face.name}” (id $id)")
                WatchFaces.rememberInstalled(id, face.name, oldId)
                File(face.file.path.removeSuffix(".bin") + ".meta").writeText("$oldId\n$id\n")
                reload()
                _job.value = Job.Done(face.name, id)
            } catch (e: Throwable) {
                log("Failed: ${e.message}")
                _job.value = Job.Failed(face.name, e.message ?: e.javaClass.simpleName)
            } finally {
                watch.close()
            }
        }
    }

    fun clearJob() { if (_job.value !is Job.Running) _job.value = Job.Idle }
}
