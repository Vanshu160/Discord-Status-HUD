package com.custom.statushud

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Shared service state observed by the UI. */
object RpcState {
    val running = MutableStateFlow(false)
    /** Status line; empty means "stopped". */
    val status = MutableStateFlow("")
    /** True while the gateway session is ready (identified or resumed). */
    val connected = MutableStateFlow(false)
    /** Set when Discord rejected the token, so the UI returns to the login screen. */
    val tokenInvalid = MutableStateFlow(false)
    val track = MutableStateFlow<Track?>(null)
    /** The cover/links found for the current track (what Discord will show). */
    val trackLinks = MutableStateFlow<TrackLinks?>(null)
    /** Players seen so far: package → label. */
    val players = MutableStateFlow<Map<String, String>>(emptyMap())
    /** The logged-in account, from READY or /users/@me. */
    val user = MutableStateFlow<DiscordUser?>(null)
    /** When the custom activity's timer started (unix ms), 0 when not running. */
    val startedAt = MutableStateFlow(0L)
    /** When the current connection became ready (unix ms), 0 when not connected. */
    val connectedSince = MutableStateFlow(0L)
    /** Reconnects since Start. */
    val reconnects = MutableStateFlow(0)
    /** Connection journal, newest last. */
    val log = MutableStateFlow<List<LogEntry>>(emptyList())

    fun log(text: String) {
        val e = LogEntry(System.currentTimeMillis(), text)
        log.update { (it + e).takeLast(60) }
    }
}

data class LogEntry(val time: Long, val text: String)
