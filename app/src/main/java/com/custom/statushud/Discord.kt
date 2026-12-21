package com.custom.statushud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** One HTTP client for the whole app (REST, covers, images); the gateway derives its own from it. */
object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
}

data class DiscordUser(
    val id: String,
    val username: String,
    val globalName: String?,
    val avatar: String?,
) {
    val displayName: String get() = globalName?.takeIf { it.isNotBlank() } ?: username

    val avatarUrl: String
        get() = if (!avatar.isNullOrBlank()) {
            "https://cdn.discordapp.com/avatars/$id/$avatar.png?size=128"
        } else {
            // Default avatars for the new username system: (id >> 22) % 6.
            val index = ((id.toLongOrNull() ?: 0L) shr 22) % 6
            "https://cdn.discordapp.com/embed/avatars/$index.png"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("username", username)
        .put("global_name", globalName ?: JSONObject.NULL)
        .put("avatar", avatar ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): DiscordUser = DiscordUser(
            id = o.getString("id"),
            username = o.optString("username"),
            globalName = o.optString("global_name").takeIf { !o.isNull("global_name") && it.isNotBlank() },
            avatar = o.optString("avatar").takeIf { !o.isNull("avatar") && it.isNotBlank() },
        )
    }
}

/** Why /users/@me failed. */
sealed class MeError : Exception() {
    /** Discord rejected the token (401). */
    object BadToken : MeError()
    data class Other(val reason: String) : MeError()
}

object DiscordApi {
    /** Checks a token and returns its account. */
    suspend fun me(token: String): Result<DiscordUser> = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://discord.com/api/v9/users/@me")
                .header("Authorization", token)
                .build()
            Http.client.newCall(req).execute().use { resp ->
                when {
                    resp.code == 401 -> Result.failure(MeError.BadToken)
                    !resp.isSuccessful -> Result.failure(MeError.Other("HTTP ${resp.code}"))
                    else -> Result.success(DiscordUser.fromJson(JSONObject(resp.body?.string().orEmpty())))
                }
            }
        } catch (e: IOException) {
            Result.failure(MeError.Other(e.message ?: e.javaClass.simpleName))
        } catch (e: org.json.JSONException) {
            Result.failure(MeError.Other("bad response"))
        }
    }
}
