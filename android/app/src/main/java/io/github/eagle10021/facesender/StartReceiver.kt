package io.github.eagle10021.facesender

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Restarts the face listener after a reboot or an app update. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            try { context.startForegroundService(Intent(context, ReceiverService::class.java)) } catch (_: Exception) {}
        }
    }
}
