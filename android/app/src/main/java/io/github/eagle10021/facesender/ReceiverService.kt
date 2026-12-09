package io.github.eagle10021.facesender

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Listens on [Store.PORT] for faces sent by Face Studio: POST /face with a bearer token. */
class ReceiverService : Service() {
    private var server: ServerSocket? = null

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("listen", "Listening for faces", NotificationManager.IMPORTANCE_MIN))
        nm.createNotificationChannel(NotificationChannel("faces", "New faces", NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(1, note("listen", "Ready for faces from Face Studio", "Port ${Store.PORT}"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        thread(name = "face-server", isDaemon = true) { serve() }
    }

    private fun note(channel: String, title: String, text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channel).setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title).setContentText(text).setContentIntent(open).setAutoCancel(channel == "faces").build()
    }

    private fun serve() {
        try {
            server = ServerSocket(Store.PORT)
            while (true) {
                val s = server!!.accept()
                thread(isDaemon = true) { s.use { handle(it) } }
            }
        } catch (e: Exception) {
            Store.log("Listener stopped: ${e.message}")
        }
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
        val headers = lines.drop(1).mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).lowercase() to l.substring(it + 1).trim() } }.toMap()
        fun reply(code: Int, text: String) {
            val body = text.toByteArray()
            s.getOutputStream().write(("HTTP/1.1 $code OK\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray() + body)
        }
        if (method == "GET" && path == "/ping") return reply(200, "Face Sender ready")
        if (method == "POST" && path == "/secret") {
            if (headers["authorization"] != "Bearer ${Store.token}") return reply(401, "wrong token")
            val len = (headers["content-length"]?.toIntOrNull() ?: 0).coerceIn(0, 256)
            val buf = ByteArray(len); var got = 0
            while (got < len) { val n = input.read(buf, got, len - got); if (n < 0) break; got += n }
            val v = String(buf, 0, got).trim()
            if (!Regex("[0-9a-fA-F]{32,64}").matches(v)) return reply(400, "not a hex secret")
            Store.secret = v
            return reply(200, "secret saved")
        }
        if (method == "POST" && path == "/refresh") {
            if (headers["authorization"] != "Bearer ${Store.token}") return reply(401, "wrong token")
            WatchFaces.refresh()
            return reply(200, "reading the watch")
        }
        if (method == "GET" && path == "/watch-faces") {
            if (headers["authorization"] != "Bearer ${Store.token}") return reply(401, "wrong token")
            return reply(200, WatchFaces.json())
        }
        if (method != "POST" || path != "/face") return reply(404, "not found")
        if (headers["authorization"] != "Bearer ${Store.token}") return reply(401, "wrong token")
        val len = headers["content-length"]?.toIntOrNull() ?: return reply(411, "length required")
        if (len > 8 * 1024 * 1024) return reply(413, "too large")
        val data = ByteArray(len); var got = 0
        while (got < len) { val n = input.read(data, got, len - got); if (n < 0) break; got += n }
        if (got != len) return reply(400, "short body")
        val face = try { Store.receive(data, headers["x-old-id"]?.toIntOrNull() ?: 0) } catch (e: Exception) { return reply(400, e.message ?: "bad face") }
        getSystemService(NotificationManager::class.java).notify(2,
            note("faces", "New face: ${face.name}", if (Store.autoInstall) "Installing on the watch…" else "Tap to review and install"))
        reply(200, if (Store.autoInstall) "received ${face.name}, installing" else "received ${face.name}, waiting for you to install it")
    }

    override fun onDestroy() { server?.close(); super.onDestroy() }
}
