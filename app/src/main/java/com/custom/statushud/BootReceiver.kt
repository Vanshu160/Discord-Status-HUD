package com.custom.statushud

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/** Brings the activity back after a reboot or an app update, if it was on before. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = Prefs(context)
        if (!prefs.restoreOnBoot || !prefs.wasRunning || prefs.token.isNullOrBlank()) return
        runCatching { PresenceService.start(context) }
            .onFailure { Log.w("BootReceiver", "could not start", it) }
    }
}
