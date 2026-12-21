package com.custom.statushud

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** Builds the presence JSON from a [PresenceConfig], uploading external images through Discord. */
class PresenceBuilder(private val token: String) {
    private val client = Http.client
    private val imageCache = ConcurrentHashMap<String, String>()
    private val coverArt = CoverArt(client)

    suspend fun build(c: PresenceConfig, startedAt: Long, track: Track? = null): JSONObject {
        val activities = JSONArray()
        when {
            c.musicMode && track != null -> activities.put(musicActivity(c, track))
            !c.musicMode || c.musicFallback -> {
                RpcState.trackLinks.value = null
                activities.put(customActivity(c, startedAt))
            }
            else -> RpcState.trackLinks.value = null
        }
        return JSONObject()
            .put("since", 0)
            .put("activities", activities)
            .put("status", c.status)
            // afk=true so push notifications keep going to the official app.
            .put("afk", true)
    }

    /** "Listening to <app>": track, artist, progress bar, cover art and links. */
    private suspend fun musicActivity(c: PresenceConfig, t: Track): JSONObject {
        val appId = c.applicationId.trim()
        val a = JSONObject()
            .put("name", fit(t.appName, "Music"))
            .put("type", TYPE_LISTENING)
            .put("details", fit(t.title, "…"))
            .put("status_display_type", c.musicDisplay)
        if (t.artist.isNotBlank()) a.put("state", fit(t.artist, ""))
        val ts = JSONObject().put("start", t.startedAt)
        if (t.duration > 0) ts.put("end", t.startedAt + t.duration)
        a.put("timestamps", ts)
        if (appId.isNotBlank()) a.put("application_id", appId)

        // Deezer/iTunes are asked only when something needs them: a cover for Discord or clickable links.
        val needCover = t.artUrl == null && appId.isNotBlank()
        val found = if (needCover || c.musicLinks) coverArt.find(t.artist, t.title) else null
        val cover = t.artUrl ?: found?.cover?.takeIf { appId.isNotBlank() }
        val links = found.takeIf { c.musicLinks }
        links?.track?.let { a.put("details_url", it) }
        links?.artist?.let { a.put("state_url", it) }

        val assets = JSONObject()
        val image = resolveImage(cover.orEmpty(), appId)
        (image ?: resolveImage(c.largeImage, appId))?.let { assets.put("large_image", it) }
        if (t.album.isNotBlank()) assets.put("large_text", fit(t.album, ""))
        if (image != null) links?.album?.let { assets.put("large_url", it) }
        if (assets.length() > 0) a.put("assets", assets)

        RpcState.trackLinks.value = TrackLinks(
            cover = if (image != null) cover else c.largeImage.takeIf { it.startsWith("http") && appId.isNotBlank() },
            track = links?.track,
            artist = links?.artist,
            album = links?.album?.takeIf { image != null },
        )
        return a
    }

    private suspend fun customActivity(c: PresenceConfig, startedAt: Long): JSONObject {
        val activity = JSONObject()
            .put("name", fit(c.name, "Android"))
            .put("type", c.type)
        if (c.details.isNotBlank()) activity.put("details", fit(c.details, ""))
        if (c.state.isNotBlank()) activity.put("state", fit(c.state, ""))
        if (c.displayType != 0) activity.put("status_display_type", c.displayType)
        if (c.showTimestamp) activity.put("timestamps", JSONObject().put("start", startedAt))
        val appId = c.applicationId.trim()
        if (appId.isNotBlank()) activity.put("application_id", appId)

        val assets = JSONObject()
        resolveImage(c.largeImage, appId)?.let { assets.put("large_image", it) }
        resolveImage(c.smallImage, appId)?.let { assets.put("small_image", it) }
        if (c.largeText.isNotBlank()) assets.put("large_text", fit(c.largeText, ""))
        if (c.smallText.isNotBlank()) assets.put("small_text", fit(c.smallText, ""))
        if (assets.length() > 0) activity.put("assets", assets)

        val buttons = c.buttons()
        if (buttons.isNotEmpty()) {
            activity.put("buttons", JSONArray(buttons.map { it.first }))
            activity.put("metadata", JSONObject().put("button_urls", JSONArray(buttons.map { it.second })))
        }
        return activity
    }

    /**
     * Images: an app asset key or "mp:..." is passed through as is,
     * http(s) links are proxied via external-assets (needs an Application ID).
     */
    private suspend fun resolveImage(raw: String, appId: String): String? {
        val src = raw.trim()
        if (src.isBlank()) return null
        if (!src.startsWith("http://") && !src.startsWith("https://")) return src
        if (appId.isBlank()) return null
        imageCache["$appId|$src"]?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().put("urls", JSONArray().put(src)).toString()
                    .toRequestBody("application/json".toMediaType())
                val req = Request.Builder()
                    .url("https://discord.com/api/v9/applications/$appId/external-assets")
                    .header("Authorization", token)
                    .post(body)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) error("HTTP ${resp.code}: ${text.take(200)}")
                    val path = JSONArray(text).getJSONObject(0).getString("external_asset_path")
                    "mp:$path".also { imageCache["$appId|$src"] = it }
                }
            }.onFailure {
                Log.w("PresenceBuilder", "image upload failed", it)
                RpcState.log("🖼 ${it.message?.take(120)}")
            }.getOrNull()
        }
    }

    companion object {
        private const val TYPE_LISTENING = 2

        /**
         * Discord takes 2..128 characters per text field: cut long ones, pad a single
         * character with a zero-width space, use [fallback] for an empty one.
         */
        fun fit(s: String, fallback: String): String {
            val t = s.trim().ifEmpty { fallback }.take(128)
            return if (t.length == 1) t + "​" else t
        }
    }
}

/** Buttons Discord will accept: both label and an http(s) URL filled in. */
fun PresenceConfig.buttons(): List<Pair<String, String>> =
    listOf(button1Label to button1Url, button2Label to button2Url)
        .map { (l, u) -> l.trim().take(32) to u.trim() }
        .filter { (l, u) -> l.isNotEmpty() && isWebUrl(u) }

fun isWebUrl(u: String): Boolean =
    (u.startsWith("https://") || u.startsWith("http://")) && u.length in 10..512 && ' ' !in u
