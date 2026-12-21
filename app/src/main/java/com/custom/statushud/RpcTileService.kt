package com.custom.statushud

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log

/** Quick Settings tile: turns the activity on and off from the notification shade. */
class RpcTileService : TileService() {
    override fun onStartListening() = render()

    override fun onClick() {
        val prefs = Prefs(this)
        val running = RpcState.running.value || prefs.wasRunning
        when {
            // Toggle in the background with the saved token; never launch LoginScreen when one exists.
            running -> {
                prefs.wasRunning = false
                runCatching { startService(Intent(this, PresenceService::class.java).setAction(PresenceService.ACTION_STOP)) }
            }
            prefs.token.isNullOrBlank() -> openApp() // only when truly logged out
            else -> runCatching { PresenceService.start(this) }
                .onFailure { Log.w("RpcTileService", "start from tile refused", it) }
        }
        render(pending = true)
    }

    private fun render(pending: Boolean = false) {
        val tile = qsTile ?: return
        val running = RpcState.running.value || Prefs(this).wasRunning
        // Right after a tap the service hasn't switched yet: show where it's heading.
        val on = if (pending) !running else running
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when {
                !on -> getString(R.string.tile_off)
                Prefs(this).config.musicMode -> getString(R.string.tile_music)
                else -> Prefs(this).config.name.ifBlank { getString(R.string.tile_on) }
            }
        }
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
