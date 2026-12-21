package com.custom.statushud

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import java.util.concurrent.ConcurrentHashMap

/** A tiny image loader for the preview: OkHttp + BitmapFactory + an in-memory LRU. */
object Images {
    private val cache = LruCache<String, ImageBitmap>(48)
    private val failed = ConcurrentHashMap.newKeySet<String>()
    /** appId → (asset key → asset id) */
    private val assetIds = ConcurrentHashMap<String, Map<String, String>>()

    suspend fun load(url: String, maxPx: Int = 256): ImageBitmap? {
        cache.get(url)?.let { return it }
        if (url in failed) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                Http.client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val bytes = resp.body!!.bytes()
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= maxPx && bounds.outHeight / (sample * 2) >= maxPx) sample *= 2
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                        ?: error("not an image")
                    bmp.asImageBitmap().also { cache.put(url, it) }
                }
            }.onFailure { failed += url }.getOrNull()
        }
    }

    /**
     * Turns what the user typed in an image field into something we can download:
     * https links as is, "mp:" media proxy paths, and asset keys of the application.
     */
    suspend fun previewUrl(raw: String, appId: String): String? {
        val src = raw.trim()
        return when {
            src.isBlank() -> null
            src.startsWith("https://") || src.startsWith("http://") -> src
            src.startsWith("mp:") -> "https://media.discordapp.net/" + src.removePrefix("mp:")
            appId.isBlank() -> null
            else -> assetsOf(appId)[src]?.let { "https://cdn.discordapp.com/app-assets/$appId/$it.png" }
        }
    }

    private suspend fun assetsOf(appId: String): Map<String, String> {
        assetIds[appId]?.let { return it }
        val map = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url("https://discord.com/api/v9/oauth2/applications/$appId/assets").build()
                Http.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val a = JSONArray(resp.body!!.string())
                    (0 until a.length()).associate { a.getJSONObject(it).getString("name") to a.getJSONObject(it).getString("id") }
                }
            }.getOrDefault(emptyMap())
        }
        assetIds[appId] = map
        return map
    }
}

/** Shows [url] once it has loaded; [placeholder] until then (and when it fails). */
@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    placeholder: @Composable () -> Unit = {},
) {
    val image by produceState<ImageBitmap?>(null, url) {
        value = url?.let { Images.load(it) }
    }
    val img = image
    if (img != null) {
        Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    } else {
        placeholder()
    }
}
