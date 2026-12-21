package com.custom.statushud

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.min
import kotlin.random.Random

/**
 * Minimal Discord Gateway client: connect, heartbeat, identify/resume,
 * reconnect and send presence updates (op 3).
 */
class DiscordGateway(
    private val context: Context,
    private val token: String,
    private val scope: CoroutineScope,
    private val onStatus: (String) -> Unit,
    private val onUser: (DiscordUser) -> Unit,
    /** Unrecoverable error; [invalidToken] means the user has to log in again. */
    private val onFatal: (message: String, invalidToken: Boolean) -> Unit,
) {
    private val client = Http.client.newBuilder().build()

    // All state changes run strictly one at a time on a single "thread".
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val serial = Dispatchers.IO.limitedParallelism(1)

    private var ws: WebSocket? = null
    private var connectionId = 0
    private var seq: Int? = null
    private var sessionId: String? = null
    private var resumeUrl: String? = null
    private var heartbeatJob: Job? = null
    private var retryJob: Job? = null
    private var ackReceived = true
    private var ready = false
    private var stopped = false
    private var attempts = 0
    private var everConnected = false

    /** The latest presence; whatever is here when a send slot frees up is what Discord gets. */
    private var presence: JSONObject? = null
    private var presenceDirty = false
    private val sentAt = ArrayDeque<Long>()
    private var flushJob: Job? = null

    fun connect() {
        scope.launch(serial) { open() }
    }

    fun updatePresence(p: JSONObject) {
        scope.launch(serial) {
            presence = p
            presenceDirty = true
            flush()
        }
    }

    /** The network changed: drop the socket now and resume on the new one instead of waiting for a timeout. */
    fun networkChanged() {
        scope.launch(serial) {
            if (stopped) return@launch
            RpcState.log(context.getString(R.string.log_network_changed))
            attempts = 0
            reconnect(0)
        }
    }

    fun stop() {
        scope.launch(serial) {
            stopped = true
            heartbeatJob?.cancel()
            retryJob?.cancel()
            flushJob?.cancel()
            connectionId++
            ready = false
            RpcState.connected.value = false
            RpcState.connectedSince.value = 0
            ws?.close(1000, null)
            ws = null
        }
    }

    private fun open() {
        if (stopped) return
        retryJob?.cancel()
        val id = ++connectionId
        ready = false
        RpcState.connected.value = false
        val base = if (sessionId != null && resumeUrl != null) resumeUrl!! else GATEWAY
        onStatus(context.getString(if (sessionId != null) R.string.status_reconnecting else R.string.status_connecting))
        val request = Request.Builder().url("$base/?v=10&encoding=json").build()
        ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch(serial) { if (id == connectionId) handle(text) }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                scope.launch(serial) { if (id == connectionId) handleClose(code, reason) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.w(TAG, "socket failure", t)
                scope.launch(serial) {
                    if (id == connectionId) handleClose(-1, t.message ?: context.getString(R.string.status_network_error))
                }
            }
        })
    }

    private suspend fun handle(text: String) {
        val msg = try {
            JSONObject(text)
        } catch (e: JSONException) {
            Log.w(TAG, "bad gateway message", e)
            return
        }
        val op = msg.optInt("op", -1)
        if (!msg.isNull("s")) seq = msg.optInt("s")
        when (op) {
            OP_HELLO -> {
                val interval = msg.optJSONObject("d")?.optLong("heartbeat_interval") ?: 41_250L
                startHeartbeat(interval)
                if (sessionId != null) sendResume() else sendIdentify()
            }
            OP_HEARTBEAT_ACK -> ackReceived = true
            OP_HEARTBEAT -> sendHeartbeat()
            OP_RECONNECT -> {
                RpcState.log(context.getString(R.string.log_discord_reconnect))
                reconnect(0)
            }
            OP_INVALID_SESSION -> {
                if (!msg.optBoolean("d", false)) {
                    sessionId = null; seq = null; resumeUrl = null
                }
                RpcState.log(context.getString(R.string.log_invalid_session))
                reconnect(Random.nextLong(1000, 5000))
            }
            OP_DISPATCH -> when (msg.optString("t")) {
                "READY" -> {
                    val d = msg.optJSONObject("d") ?: return
                    sessionId = d.optString("session_id").ifBlank { null }
                    resumeUrl = d.optString("resume_gateway_url").ifBlank { null }
                    val user = d.optJSONObject("user")?.let { runCatching { DiscordUser.fromJson(it) }.getOrNull() }
                    user?.let(onUser)
                    onConnected(context.getString(R.string.status_connected_as, user?.displayName ?: "?"), resumed = false)
                }
                "RESUMED" -> onConnected(context.getString(R.string.status_resumed), resumed = true)
            }
        }
    }

    private fun onConnected(status: String, resumed: Boolean) {
        ready = true
        attempts = 0
        RpcState.connected.value = true
        RpcState.connectedSince.value = System.currentTimeMillis()
        if (everConnected) RpcState.reconnects.value++
        everConnected = true
        RpcState.log(context.getString(if (resumed) R.string.log_resumed else R.string.log_connected))
        onStatus(status)
        // Send it once more after Identify/Resume (an update may have come in while we were offline).
        if (presence != null) presenceDirty = true
        flush()
    }

    /**
     * Sends the latest presence, at most [RATE_COUNT] times per [RATE_WINDOW_MS]
     * (Discord allows 5 per 20 s). Extra updates wait and are merged: the last one wins.
     */
    private fun flush() {
        if (!ready || !presenceDirty) return
        val p = presence ?: return
        val now = SystemClock.elapsedRealtime()
        while (sentAt.isNotEmpty() && now - sentAt.first() >= RATE_WINDOW_MS) sentAt.removeFirst()
        if (sentAt.size < RATE_COUNT) {
            send(JSONObject().put("op", OP_PRESENCE_UPDATE).put("d", p))
            sentAt.addLast(now)
            presenceDirty = false
        } else if (flushJob?.isActive != true) {
            val wait = RATE_WINDOW_MS - (now - sentAt.first()) + 50
            flushJob = scope.launch(serial) {
                delay(wait)
                flush()
            }
        }
    }

    private suspend fun handleClose(code: Int, reason: String) {
        if (stopped) return
        heartbeatJob?.cancel()
        ready = false
        RpcState.connected.value = false
        RpcState.connectedSince.value = 0
        Log.i(TAG, "closed $code $reason")
        RpcState.log(context.getString(R.string.log_closed, code, reason.ifBlank { "—" }.take(80)))
        when (code) {
            4004 -> { onFatal(context.getString(R.string.status_token_invalid), true); return }
            4010, 4011, 4012, 4013, 4014 -> { onFatal(context.getString(R.string.status_closed_by_discord, code, reason), false); return }
            4007, 4009 -> { sessionId = null; seq = null; resumeUrl = null }
        }
        attempts++
        val backoff = min(60_000L, 1000L shl min(attempts, 6))
        onStatus(context.getString(R.string.status_retry, code, (backoff / 1000).toInt()))
        // Cancellable, so a network change can reconnect right away.
        retryJob = scope.launch(serial) {
            delay(backoff)
            open()
        }
    }

    private suspend fun reconnect(delayMs: Long) {
        heartbeatJob?.cancel()
        retryJob?.cancel()
        connectionId++ // ignore any further events from the old socket
        ready = false
        RpcState.connected.value = false
        ws?.close(4000, "reconnect") // not 1000, so the session stays resumable
        ws = null
        if (delayMs > 0) delay(delayMs)
        open()
    }

    private fun startHeartbeat(interval: Long) {
        heartbeatJob?.cancel()
        ackReceived = true
        heartbeatJob = scope.launch(serial) {
            delay((interval * Random.nextDouble()).toLong())
            while (isActive) {
                if (!ackReceived) {
                    // Zombie connection: no ACK arrived, so reconnect.
                    RpcState.log(context.getString(R.string.log_zombie))
                    scope.launch(serial) { reconnect(0) }
                    return@launch
                }
                ackReceived = false
                sendHeartbeat()
                delay(interval)
            }
        }
    }

    private fun sendHeartbeat() {
        send(JSONObject().put("op", OP_HEARTBEAT).put("d", seq ?: JSONObject.NULL))
    }

    private fun sendIdentify() {
        val d = JSONObject()
            .put("token", token)
            .put("capabilities", 65)
            .put("properties", JSONObject()
                .put("os", "Android")
                .put("browser", "Discord Android")
                .put("device", android.os.Build.MODEL ?: "Android"))
            .put("compress", false)
        presence?.let { d.put("presence", it) }
        send(JSONObject().put("op", OP_IDENTIFY).put("d", d))
    }

    private fun sendResume() {
        send(JSONObject().put("op", OP_RESUME).put("d", JSONObject()
            .put("token", token)
            .put("session_id", sessionId)
            .put("seq", seq ?: JSONObject.NULL)))
    }

    private fun send(o: JSONObject) {
        ws?.send(o.toString())
    }

    companion object {
        private const val TAG = "DiscordGateway"
        private const val GATEWAY = "wss://gateway.discord.gg"
        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_PRESENCE_UPDATE = 3
        private const val OP_RESUME = 6
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11
        private const val RATE_COUNT = 5
        private const val RATE_WINDOW_MS = 20_000L
    }
}
