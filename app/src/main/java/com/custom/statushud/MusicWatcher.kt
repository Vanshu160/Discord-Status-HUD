package com.custom.statushud

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.util.Log

/** Exists only so the system grants access to other apps' media sessions. */
class MediaListenerService : NotificationListenerService()

data class Track(
    val packageName: String,
    val appName: String,
    val title: String,
    val artist: String,
    val album: String,
    /** When the track started (unix ms), derived from the current position. */
    val startedAt: Long,
    /** Duration in ms; 0 if unknown. */
    val duration: Long,
    val artUrl: String?,
)

/**
 * Watches all active media sessions and reports the track that is playing
 * (or null if nothing is). Callbacks run on the main thread.
 */
class MusicWatcher(
    private val context: Context,
    private val isIgnored: (String) -> Boolean,
    private val onPlayer: (packageName: String, label: String) -> Unit,
    private val onTrack: (Track?) -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val msm = context.getSystemService(MediaSessionManager::class.java)
    private val component = ComponentName(context, MediaListenerService::class.java)
    private val callbacks = mutableMapOf<MediaController, MediaController.Callback>()
    private var lastSent: Track? = null
    private var sentOnce = false

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        attach(list.orEmpty())
    }
    private val emit = Runnable { emitNow() }

    /** @return false if notification access has not been granted. */
    fun start(): Boolean = try {
        msm.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
        attach(msm.getActiveSessions(component))
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "no notification access", e)
        false
    }

    fun stop() {
        runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        callbacks.forEach { (c, cb) -> c.unregisterCallback(cb) }
        callbacks.clear()
        handler.removeCallbacks(emit)
    }

    private fun attach(controllers: List<MediaController>) {
        callbacks.forEach { (c, cb) -> c.unregisterCallback(cb) }
        callbacks.clear()
        controllers.forEach { c ->
            val cb = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) = schedule()
                override fun onPlaybackStateChanged(state: PlaybackState?) = schedule()
                override fun onSessionDestroyed() = schedule()
            }
            c.registerCallback(cb, handler)
            callbacks[c] = cb
            onPlayer(c.packageName, labelOf(c.packageName))
        }
        schedule()
    }

    /** Re-evaluate the track (e.g. after the ignored players changed). */
    fun refresh() = schedule()

    private fun labelOf(pkg: String): String {
        val pm = context.packageManager
        return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
            .getOrDefault(pkg)
    }

    /** Debounce: switching tracks fires a burst of events. */
    private fun schedule() {
        handler.removeCallbacks(emit)
        handler.postDelayed(emit, 800)
    }

    private fun emitNow() {
        val track = callbacks.keys
            .filterNot { isIgnored(it.packageName) }
            .firstNotNullOfOrNull { toTrack(it) }
        if (sentOnce && same(track, lastSent)) return
        sentOnce = true
        lastSent = track
        onTrack(track)
    }

    private fun same(a: Track?, b: Track?): Boolean {
        if (a == null || b == null) return a == b
        return a.copy(startedAt = 0) == b.copy(startedAt = 0) &&
            kotlin.math.abs(a.startedAt - b.startedAt) < 3000 // a seek: send an update
    }

    private fun toTrack(c: MediaController): Track? {
        val state = c.playbackState ?: return null
        if (state.state != PlaybackState.STATE_PLAYING) return null
        val md = c.metadata ?: return null
        val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: return null
        val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty()
        val duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0)

        var position = state.position
        if (state.lastPositionUpdateTime > 0) {
            position += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) *
                state.playbackSpeed).toLong()
        }
        val art = listOf(
            MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
        ).firstNotNullOfOrNull { k -> md.getString(k)?.takeIf { it.startsWith("http") } }

        val appName = labelOf(c.packageName)

        return Track(
            packageName = c.packageName,
            appName = appName,
            title = title,
            artist = artist,
            album = md.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
            startedAt = System.currentTimeMillis() - position.coerceAtLeast(0),
            duration = duration,
            artUrl = art,
        )
    }

    companion object {
        private const val TAG = "MusicWatcher"
    }
}
