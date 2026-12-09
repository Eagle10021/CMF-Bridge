package io.github.eagle10021.facesender

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import io.github.eagle10021.facesender.Protocol.toHex
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One GATT session with the watch: connect, authenticate with the stored key, upload a face. */
@SuppressLint("MissingPermission")
class Watch(private val context: Context, private val address: String, private val log: (String) -> Unit) {
    private var gatt: BluetoothGatt? = null
    private val connected = CompletableDeferred<Boolean>()
    private val servicesFound = CompletableDeferred<Boolean>()
    private var mtuDone = CompletableDeferred<Int>()
    private var writeDone = CompletableDeferred<Int>()
    private var descDone = CompletableDeferred<Int>()
    private val writeLock = Mutex()
    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private var key: ByteArray? = null
    private var rxCount = 0

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) connected.complete(true)
            else { connected.complete(false); servicesFound.complete(false); incoming.close() }
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { servicesFound.complete(status == BluetoothGatt.GATT_SUCCESS) }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { mtuDone.complete(mtu) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { writeDone.complete(status) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: android.bluetooth.BluetoothGattDescriptor, status: Int) { descDone.complete(status) }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            incoming.trySend(value.copyOf())
        }
    }

    suspend fun connect() {
        val manager = context.getSystemService(BluetoothManager::class.java)
        val device: BluetoothDevice = manager.adapter.getRemoteDevice(address.uppercase())
        log("Connecting to $address…")
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        if (!withTimeout(30_000) { connected.await() }) error("watch refused the connection")
        val g = gatt!!
        g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        mtuDone = CompletableDeferred(); g.requestMtu(247)
        val mtu = withTimeoutOrNull(5_000) { mtuDone.await() } ?: 23
        log("MTU $mtu")
        g.discoverServices()
        if (!withTimeout(15_000) { servicesFound.await() }) error("service discovery failed")
        log("Services: ${g.services.size}")
        for (uuid in listOf(Protocol.CMD_N, Protocol.DAT_N)) enableNotify(uuid)
    }

    private fun characteristic(uuid: java.util.UUID): BluetoothGattCharacteristic =
        gatt!!.services.firstNotNullOfOrNull { s -> s.getCharacteristic(uuid) } ?: error("characteristic $uuid missing")

    private suspend fun enableNotify(uuid: java.util.UUID) {
        val c = characteristic(uuid)
        gatt!!.setCharacteristicNotification(c, true)
        val d = c.getDescriptor(Protocol.CCCD) ?: return
        descDone = CompletableDeferred()
        val r = gatt!!.writeDescriptor(d, android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
        val st = withTimeoutOrNull(5_000) { descDone.await() }
        log("Notify ${uuid.toString().take(8)}: write=$r status=$st")
    }

    private suspend fun write(uuid: java.util.UUID, data: ByteArray, withResponse: Boolean) = writeLock.withLock {
        val c = characteristic(uuid)
        val type = if (withResponse) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        repeat(50) {
            writeDone = CompletableDeferred()
            val r = gatt!!.writeCharacteristic(c, data, type)
            if (r == BluetoothGatt.GATT_SUCCESS || r == 0) {
                withTimeout(10_000) { writeDone.await() }
                return@withLock
            }
            delay(10)
        }
        error("write kept failing")
    }

    /* ---------- receiving ---------- */
    private val parser = Protocol.Parser()
    private val pending = ArrayDeque<Pair<Int, ByteArray>>()
    private var lastFrame: Pair<Int, String>? = null
    private var lastAt = 0L

    private fun decode(f: Protocol.Frame): ByteArray {
        val k = key
        if (!f.encrypted) {
            lastCrcOk = f.body.size >= 4 && Protocol.crc(f.body.copyOf(f.body.size - 4)).contentEquals(f.body.copyOfRange(f.body.size - 4, f.body.size))
            if (lastCrcOk) return f.body.copyOf(f.body.size - 4)
        }
        if (f.encrypted && k != null && f.body.isNotEmpty()) {
            lastCrcOk = false
            val dec = Protocol.decrypt(k, f.body) ?: return f.body
            if (dec.size >= 4 && Protocol.crc(dec.copyOf(dec.size - 4)).contentEquals(dec.copyOfRange(dec.size - 4, dec.size))) {
                lastCrcOk = true
                return dec.copyOf(dec.size - 4)
            }
            return dec
        }
        return f.body
    }

    private suspend fun waitFor(wanted: Set<Int>, timeoutMs: Long): Pair<Int, ByteArray> = withTimeout(timeoutMs) {
        while (true) {
            val i = pending.indexOfFirst { it.first in wanted }
            if (i >= 0) return@withTimeout pending.removeAt(i)
            val chunk = incoming.receive()
            val now = System.currentTimeMillis()
            for (f in parser.feed(chunk)) {
                val body = decode(f)
                crcOk[f.cmd2] = lastCrcOk
                val sig = f.cmd2 to body.toHex()
                if (sig == lastFrame && now - lastAt < 200) continue
                lastFrame = sig; lastAt = now
                pending.addLast(f.cmd2 to body)
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private suspend fun send(cmd2: Int, payload: ByteArray, expect: Int?, timeoutMs: Long = 6_000): ByteArray? {
        write(Protocol.CMD_W, Protocol.frame(0xFFFF, cmd2, payload, key), true)
        if (expect == null) { delay(300); return null }
        return try { waitFor(setOf(expect), timeoutMs).second } catch (e: kotlinx.coroutines.TimeoutCancellationException) { null }
    }

    private var lastCrcOk = false
    private val crcOk = mutableMapOf<Int, Boolean>()

    /** Logs in with the saved key; re-pairs with the saved secret when the watch no longer accepts it. */
    suspend fun login() {
        if (Store.authkey.length == 32 && authenticate(Protocol.hex(Store.authkey))) return
        val secret = Store.secret
        if (secret.isBlank()) error("the watch rejected the saved key (another app re-paired it); send the pairing secret from the laptop")
        log("Saved key rejected; re-pairing with the secret")
        pair(Protocol.hex(secret))
        if (!authenticate(Protocol.hex(Store.authkey))) error("login failed even after re-pairing")
    }

    /** Full pairing: proves knowledge of the secret and derives a fresh key, as the official app does. */
    private suspend fun pair(secret: ByteArray) {
        key = null
        val rnd1 = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        var rep: ByteArray? = null
        repeat(3) { if (rep == null) rep = send(0x8047, rnd1 + Protocol.sha256(rnd1, secret), 0x0048, 5_000) }
        val r = rep ?: error("the watch did not answer the pairing request")
        if (r.size < 48) error("short pairing reply")
        val rnd2 = r.copyOf(16)
        if (!Protocol.sha256(rnd2, secret).contentEquals(r.copyOfRange(16, 48))) error("the watch's pairing signature didn't match")
        Store.authkey = Protocol.sha256(rnd1, rnd2, secret).copyOf(16).toHex()
        log("Re-paired; new key saved")
    }

    /** Re-establishes the session with [authkey]; false when the watch no longer accepts it. */
    private suspend fun authenticate(authkey: ByteArray): Boolean {
        key = authkey
        val mac = send(0x8049, byteArrayOf(0xA5.toByte()) + "CMF Watch Pro 2".toByteArray(), 0x0049)
        log("Login step 1: ${if (mac != null) "watch answered" else "no answer"}")
        var nonce: ByteArray? = null
        repeat(3) { if (nonce == null) nonce = send(0x804B, byteArrayOf(0xA5.toByte()), 0x004C, 4_000) }
        log("Login step 2: nonce ${if (nonce != null) "received" else "missing"}")
        val n = nonce ?: return false
        if (crcOk[0x004C] != true) { log("Nonce didn't decrypt with the saved key"); return false }
        key = Protocol.session(n, authkey)
        send(0x804D, byteArrayOf(0xA5.toByte()), 0x0004, 4_000)
        val now = System.currentTimeMillis()
        val offset = java.util.TimeZone.getDefault().getOffset(now)
        send(0x8004, ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putInt((now / 1000).toInt()).putInt(offset).array(), null)
        val fw = send(0x8006, ByteArray(0), 0x0006, 5_000)
        log("Logged in (firmware ${fw?.joinToString(".") { (it.toInt() and 0xff).toString() } ?: "unknown"})")
        return true
    }

    private suspend fun dataCmd(cmd2: Int, payload: ByteArray, plaintext: Boolean) {
        for (f in Protocol.dataFrames(0xFFFF, cmd2, payload, key, plaintext)) write(Protocol.DAT_W, f, false)
    }

    /** Uploads [data]; replaces face [oldId] (0 = a free slot). Returns the new dial id. */
    suspend fun uploadFace(data: ByteArray, oldId: Int, progress: (Float) -> Unit): Int {
        val name = Protocol.faceName(data) ?: error("not a watch-face file")
        val newId = Protocol.dialIds(name).first { it != oldId }
        pending.clear()
        dataCmd(0x8052, byteArrayOf(0xA5.toByte()), false)
        val r1 = waitFor(setOf(0x0052), 30_000).second
        if (r1.firstOrNull()?.toInt() != 1) error("the watch refused to start (${r1.toHex()})")
        val init2 = ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).put(3).putInt(oldId).putInt(newId).putInt(data.size).array()
        dataCmd(0x9075, init2, false)
        val r2 = waitFor(setOf(0xA075), 30_000).second
        val code = r2.firstOrNull()?.toInt() ?: -1
        if (code != 1) error(if (code == 0x0A) "no free slot, or that face id isn't installed" else "the watch refused the face (code $code)")
        log("Upload accepted: replacing ${if (oldId == 0) "nothing (free slot)" else oldId}, ${data.size / 1024} KB")
        var sent = 0
        while (true) {
            val (cmd, body) = waitFor(setOf(0xA064, 0xA065), 30_000)
            if (cmd == 0xA064) {
                val bb = ByteBuffer.wrap(body).order(ByteOrder.BIG_ENDIAN)
                val off = bb.int; val len = bb.int
                if (len <= 0 || off + len > data.size) error("bad chunk request $off+$len")
                dataCmd(0x9064, data.copyOfRange(off, off + len), true)
                sent += len
                progress((off + len).toFloat() / data.size)
            } else {
                dataCmd(0x9065, byteArrayOf(0xA5.toByte()), false)
                val result = body.firstOrNull()?.toInt() ?: -1
                log("Watch finished after ${sent / 1024} of ${data.size / 1024} KB (code $result)")
                if (result == 0x0A && oldId != 0) error("the watch refused to replace that face (it does this for some faces, often the one on screen). Pick a different face to replace, or switch the watch to another face first")
                if (result == 0x0A) error("the watch has no free slot: pick a face to replace")
                if (result != 1) error("the watch rejected the finished upload (code $result)")
                progress(1f)
                return newId
            }
        }
    }

    /** The installed-face list (0xA055) the watch sends after login. */
    suspend fun installedList(): ByteArray? =
        try { waitFor(setOf(0xA055), 10_000).second } catch (e: kotlinx.coroutines.TimeoutCancellationException) { null }

    fun close() { try { gatt?.disconnect(); gatt?.close() } catch (_: Exception) {} }
}
