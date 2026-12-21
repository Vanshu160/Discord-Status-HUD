package com.custom.statushud

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** What a lookup found for a track: a cover and pages for the track, artist and album. */
data class TrackLinks(
    val cover: String? = null,
    val track: String? = null,
    val artist: String? = null,
    val album: String? = null,
)

/**
 * Looks up a cover art URL and links by artist and title (Deezer, then iTunes).
 * Needed because players usually expose artwork as a bitmap, while Discord only accepts URLs.
 */
class CoverArt(private val client: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, TrackLinks>()

    suspend fun find(artist: String, title: String): TrackLinks? {
        if (title.isBlank()) return null
        val key = "${artist.lowercase()}|${title.lowercase()}"
        cache[key]?.let { return it.takeIf { m -> m != NOT_FOUND } }
        val cleanTitle = cleanup(title)
        val found = withContext(Dispatchers.IO) {
            runCatching { deezer(artist, cleanTitle) }.onFailure { Log.w(TAG, "deezer", it) }.getOrNull()
                ?: runCatching { itunes(artist, cleanTitle) }.onFailure { Log.w(TAG, "itunes", it) }.getOrNull()
        }
        cache[key] = found ?: NOT_FOUND
        return found
    }

    private fun deezer(artist: String, title: String): TrackLinks? {
        val url = "https://api.deezer.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", "$artist $title".trim())
            .addQueryParameter("limit", "5")
            .build()
        val data = getJson(url.toString()).optJSONArray("data") ?: return null
        val (best, sure) = pick(data, artist) { it.optJSONObject("artist")?.optString("name").orEmpty() } ?: return null
        val album = best.optJSONObject("album")
        val cover = album?.let { it.optString("cover_xl").ifBlank { it.optString("cover_big") } }?.ifBlank { null }
        // Links only for a confident match: a wrong cover is harmless, a wrong link is not.
        return TrackLinks(
            cover = cover,
            track = best.optString("link").ifBlank { null }?.takeIf { sure },
            artist = best.optJSONObject("artist")?.optString("link")?.ifBlank { null }?.takeIf { sure },
            album = album?.optLong("id")?.takeIf { it > 0 && sure }?.let { "https://www.deezer.com/album/$it" },
        ).takeIf { it.cover != null || it.track != null }
    }

    private fun itunes(artist: String, title: String): TrackLinks? {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("term", "$artist $title".replace("'", "").trim())
            .addQueryParameter("entity", "song")
            .addQueryParameter("limit", "5")
            .build()
        val results = getJson(url.toString()).optJSONArray("results") ?: return null
        val (best, sure) = pick(results, artist) { it.optString("artistName") } ?: return null
        return TrackLinks(
            cover = best.optString("artworkUrl100").ifBlank { null }?.replace("100x100bb", "600x600bb"),
            track = best.optString("trackViewUrl").ifBlank { null }?.takeIf { sure },
            artist = best.optString("artistViewUrl").ifBlank { null }?.takeIf { sure },
            album = best.optString("collectionViewUrl").ifBlank { null }?.takeIf { sure },
        ).takeIf { it.cover != null || it.track != null }
    }

    /** Prefers a result whose artist matches (sure = true), otherwise takes the first one. */
    private fun pick(arr: JSONArray, artist: String, artistOf: (JSONObject) -> String): Pair<JSONObject, Boolean>? {
        if (arr.length() == 0) return null
        val a = artist.lowercase().trim()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val name = artistOf(o).lowercase().trim()
            if (a.isNotBlank() && name.isNotBlank() && (name.contains(a) || a.contains(name))) return o to true
        }
        return arr.getJSONObject(0) to false
    }

    private fun getJson(url: String): JSONObject {
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            return JSONObject(resp.body?.string().orEmpty())
        }
    }

    /** "Song (feat. X) - Remastered 2011" -> "Song": gives better search hits. */
    private fun cleanup(title: String): String = title
        .replace(Regex("""\s*[(\[](feat|ft|with|prod)\.?\s[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+.*(remaster|version|edit|mix).*$""", RegexOption.IGNORE_CASE), "")
        .trim()

    companion object {
        private const val TAG = "CoverArt"
        private val NOT_FOUND = TrackLinks()
    }
}
