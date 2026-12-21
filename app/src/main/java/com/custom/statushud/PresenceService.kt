package com.custom.statushud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Foreground service that keeps the Discord connection open while the activity is on. */
class PresenceService : Service() {
    private val crashGuard = CoroutineExceptionHandler { _, e ->
        Log.e(TAG, "unexpected error", e)
        RpcState.log("⚠ ${e.javaClass.simpleName}: ${e.message?.take(120)}")
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + crashGuard)
    private var gateway: DiscordGateway? = null
    private var builder: PresenceBuilder? = null
    private var token: String? = null
    private var startedAt = 0L
    private var activityKey: String? = null
    private var config = PresenceConfig()
    private var watcher: MusicWatcher? = null
    private var track: Track? = null
    private var pushJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).wasRunning = false
            shutdown()
            return START_NOT_STICKY
        }
        RpcState.tokenInvalid.value = false
        startInForeground(getString(R.string.status_connecting))

        val prefs = Prefs(this)
        val newToken = prefs.token
        if (newToken.isNullOrBlank()) {
            prefs.wasRunning = false
            shutdown(getString(R.string.status_no_token))
            return START_NOT_STICKY
        }
        // Another account was logged in while we were running: start over with the new token.
        if (token != null && token != newToken) closeGateway()
        token = newToken
        prefs.wasRunning = true
        config = prefs.config

        // The timer restarts when the activity itself changes, not on every "Update".
        val key = "${config.type}|${config.name.trim()}"
        if (startedAt == 0L || key != activityKey) startedAt = System.currentTimeMillis()
        activityKey = key
        RpcState.startedAt.value = startedAt

        if (builder == null) builder = PresenceBuilder(newToken)
        if (!RpcState.running.value) {
            RpcState.reconnects.value = 0
            RpcState.log(getString(R.string.log_started))
        }
        RpcState.running.value = true
        updateTile()
        updateWakeLock(prefs.keepAwake)
        watchNetwork()

        if (gateway == null) {
            gateway = DiscordGateway(
                context = this,
                token = newToken,
                scope = scope,
                onStatus = ::setStatus,
                onUser = { user ->
                    RpcState.user.value = user
                    Prefs(this@PresenceService).user = user
                },
                onFatal = { msg, invalidToken ->
                    val p = Prefs(this@PresenceService)
                    p.wasRunning = false
                    // Never drop the saved token here: only the Logout button clears it.
                    if (invalidToken) RpcState.tokenInvalid.value = true
                    RpcState.log(msg)
                    scope.launch(Dispatchers.Main) { shutdown(msg) }
                },
            ).also { it.connect() }
        }
        updateMusicWatcher()
        pushPresence()
        return START_STICKY
    }

    private fun closeGateway() {
        gateway?.stop()
        gateway = null
        builder = null
    }

    private fun updateMusicWatcher() {
        if (config.musicMode && watcher == null) {
            val prefs = Prefs(this)
            RpcState.players.value = prefs.players
            val w = MusicWatcher(
                this,
                isIgnored = { pkg -> pkg in config.ignoredPlayers },
                onPlayer = { pkg, label ->
                    if (RpcState.players.value[pkg] != label) {
                        RpcState.players.value = RpcState.players.value + (pkg to label)
                        prefs.players = RpcState.players.value
                    }
                },
            ) { t ->
                track = t
                RpcState.track.value = t
                showTrackInNotification(t)
                pushPresence()
            }
            if (w.start()) watcher = w
            else RpcState.status.value = getString(R.string.status_no_notification_access)
        } else if (config.musicMode) {
            watcher?.refresh() // the ignored players may have changed
        } else if (watcher != null) {
            watcher?.stop()
            watcher = null
            track = null
            RpcState.track.value = null
        }
    }

    /** Rebuilds and sends the presence; a newer update cancels an unfinished one. */
    private fun pushPresence() {
        val cfg = config
        val t = track
        val started = startedAt
        pushJob?.cancel()
        pushJob = scope.launch {
            val p = builder?.build(cfg, started, t) ?: return@launch
            gateway?.updatePresence(p)
        }
    }

    /** A partial wake lock keeps the CPU (and so the heartbeat) running while the screen is off. */
    private fun updateWakeLock(keepAwake: Boolean) {
        if (keepAwake && wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StatusHUD:gateway")
                .apply { setReferenceCounted(false); acquire() }
        } else if (!keepAwake) {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    /** Reconnects right away when the phone moves to another network (Wi-Fi ⇄ mobile data, VPN). */
    private fun watchNetwork() {
        if (networkCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            override fun onAvailable(network: Network) {
                val previous = current
                current = network
                // The first callback just reports the network we started on.
                if (previous != null && previous != network) gateway?.networkChanged()
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(cb) }
            .onSuccess { networkCallback = cb }
            .onFailure { Log.w(TAG, "no network callback", it) }
    }

    private fun unwatchNetwork() {
        networkCallback?.let { cb ->
            runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) }
        }
        networkCallback = null
    }

    private fun setStatus(text: String) {
        RpcState.status.value = text
        if (RpcState.running.value) notifyStatus(track?.let(::trackLine) ?: text)
    }

    private fun showTrackInNotification(t: Track?) {
        if (RpcState.running.value) {
            notifyStatus(t?.let(::trackLine) ?: RpcState.status.value.ifEmpty { getString(R.string.status_connecting) })
        }
    }

    private fun trackLine(t: Track) = if (t.artist.isBlank()) "♪ ${t.title}" else "♪ ${t.artist} — ${t.title}"

    private fun notifyStatus(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    private fun startInForeground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
        )
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(text),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
    }

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, PresenceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setColor(0xFF5865F2.toInt())
            .setContentIntent(open)
            .addAction(0, getString(R.string.notif_stop), stop)
            .build()
    }

    /** Stops everything; [status] is left visible in the UI (empty = "Stopped"). */
    private fun shutdown(status: String = "") {
        if (RpcState.running.value) RpcState.log(getString(R.string.log_stopped))
        watcher?.stop()
        watcher = null
        track = null
        RpcState.track.value = null
        RpcState.trackLinks.value = null
        closeGateway()
        token = null
        startedAt = 0L
        activityKey = null
        RpcState.startedAt.value = 0L
        releaseWakeLock()
        unwatchNetwork()
        RpcState.running.value = false
        RpcState.connected.value = false
        RpcState.connectedSince.value = 0
        RpcState.status.value = status
        updateTile()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateTile() {
        runCatching { TileService.requestListeningState(this, ComponentName(this, RpcTileService::class.java)) }
    }

    override fun onDestroy() {
        watcher?.stop()
        gateway?.stop()
        releaseWakeLock()
        unwatchNetwork()
        RpcState.running.value = false
        RpcState.connected.value = false
        updateTile()
        // Give stop() a moment to send the close frame, then cancel the scope.
        scope.launch { delay(500); scope.cancel() }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PresenceService"
        private const val CHANNEL_ID = "rpc"
        private const val NOTIF_ID = 1
        const val ACTION_STOP = "stop"

        /** Starts the service, or applies new settings to the running one. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, PresenceService::class.java))
        }

        fun stop(context: Context) {
            Prefs(context).wasRunning = false
            if (!RpcState.running.value) return
            context.startService(Intent(context, PresenceService::class.java).setAction(ACTION_STOP))
        }
    }
}
