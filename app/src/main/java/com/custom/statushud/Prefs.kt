package com.custom.statushud

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Activity settings edited in the UI. */
data class PresenceConfig(
    val name: String = "Android",
    /** 0 = Playing, 2 = Listening, 3 = Watching, 5 = Competing */
    val type: Int = 0,
    val details: String = "",
    val state: String = "",
    val applicationId: String = "",
    val largeImage: String = "",
    val largeText: String = "",
    val smallImage: String = "",
    val smallText: String = "",
    val button1Label: String = "",
    val button1Url: String = "",
    val button2Label: String = "",
    val button2Url: String = "",
    val showTimestamp: Boolean = true,
    /** What the member list shows for the custom activity: 0 name, 1 state, 2 details (status_display_type). */
    val displayType: Int = 0,
    /** online / idle / dnd / invisible */
    val status: String = "online",
    /** Music mode: take the track from the phone's media sessions. */
    val musicMode: Boolean = false,
    /** When no music is playing, show the custom activity (otherwise nothing). */
    val musicFallback: Boolean = false,
    /** What the member list shows while music plays: 0 player, 1 artist, 2 track. */
    val musicDisplay: Int = 1,
    /** Make the track, artist and cover clickable (links found on Deezer/iTunes). */
    val musicLinks: Boolean = true,
    /** Packages whose media sessions are ignored (messengers with voice notes by default). */
    val ignoredPlayers: Set<String> = DEFAULT_IGNORED,
) {
    /** The part of the config a preset stores: one custom activity. */
    fun activityOnly(): PresenceConfig = PresenceConfig(
        name = name, type = type, details = details, state = state,
        largeImage = largeImage, largeText = largeText, smallImage = smallImage, smallText = smallText,
        button1Label = button1Label, button1Url = button1Url, button2Label = button2Label, button2Url = button2Url,
        showTimestamp = showTimestamp, displayType = displayType,
    )

    /** Applies a preset's activity on top of this config, keeping the mode, status and app settings. */
    fun withActivity(p: PresenceConfig): PresenceConfig = copy(
        name = p.name, type = p.type, details = p.details, state = p.state,
        largeImage = p.largeImage, largeText = p.largeText, smallImage = p.smallImage, smallText = p.smallText,
        button1Label = p.button1Label, button1Url = p.button1Url, button2Label = p.button2Label, button2Url = p.button2Url,
        showTimestamp = p.showTimestamp, displayType = p.displayType,
    )

    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("type", type).put("details", details).put("state", state)
        .put("applicationId", applicationId)
        .put("largeImage", largeImage).put("largeText", largeText)
        .put("smallImage", smallImage).put("smallText", smallText)
        .put("button1Label", button1Label).put("button1Url", button1Url)
        .put("button2Label", button2Label).put("button2Url", button2Url)
        .put("showTimestamp", showTimestamp).put("displayType", displayType).put("status", status)
        .put("musicMode", musicMode).put("musicFallback", musicFallback)
        .put("musicDisplay", musicDisplay).put("musicLinks", musicLinks)
        .put("ignoredPlayers", JSONArray(ignoredPlayers.toList()))

    companion object {
        fun fromJson(o: JSONObject): PresenceConfig {
            val d = PresenceConfig()
            return PresenceConfig(
                name = o.optString("name", d.name),
                type = o.optInt("type", d.type),
                details = o.optString("details"),
                state = o.optString("state"),
                applicationId = o.optString("applicationId"),
                largeImage = o.optString("largeImage"),
                largeText = o.optString("largeText"),
                smallImage = o.optString("smallImage"),
                smallText = o.optString("smallText"),
                button1Label = o.optString("button1Label"),
                button1Url = o.optString("button1Url"),
                button2Label = o.optString("button2Label"),
                button2Url = o.optString("button2Url"),
                showTimestamp = o.optBoolean("showTimestamp", d.showTimestamp),
                displayType = o.optInt("displayType", d.displayType),
                status = o.optString("status", d.status),
                musicMode = o.optBoolean("musicMode"),
                musicFallback = o.optBoolean("musicFallback"),
                musicDisplay = o.optInt("musicDisplay", d.musicDisplay),
                musicLinks = o.optBoolean("musicLinks", d.musicLinks),
                ignoredPlayers = o.optJSONArray("ignoredPlayers")
                    ?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    ?: DEFAULT_IGNORED,
            )
        }

        val DEFAULT_IGNORED = setOf(
            "org.telegram.messenger", "org.telegram.messenger.web", "org.telegram.plus",
            "com.exteragram.messenger", "org.thunderdog.challegram", "nekox.messenger",
            "tw.nekomimi.nekogram", "com.whatsapp", "com.whatsapp.w4b", "com.vkontakte.android",
            "com.discord", "org.thoughtcrime.securesms", "com.instagram.android",
        )
    }
}

/** A saved custom activity with its chip label. */
data class Preset(val title: String, val config: PresenceConfig)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("rpc", Context.MODE_PRIVATE)

    /**
     * The saved Discord token. Written synchronously (commit) so it survives a process kill right
     * after login, and a null/blank write is ignored: only [logout] may remove it.
     */
    var token: String?
        get() = sp.getString("token", null)?.takeIf { it.isNotBlank() }
        set(value) {
            if (value.isNullOrBlank()) return
            sp.edit().putString("token", value).commit()
        }

    /** The only place the token is ever cleared: the explicit Logout button. */
    fun logout() {
        sp.edit().remove("token").remove("user").putBoolean("wasRunning", false).commit()
    }

    /** The account the token belongs to (for the avatar and name in the UI). */
    var user: DiscordUser?
        get() = sp.getString("user", null)
            ?.let { runCatching { DiscordUser.fromJson(JSONObject(it)) }.getOrNull() }
        set(value) {
            if (value != null) sp.edit().putString("user", value.toJson().toString()).commit()
        }

    /** Players seen so far: package → label. */
    var players: Map<String, String>
        get() = sp.getString("players", null)
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
            ?: emptyMap()
        set(value) = sp.edit().putString("players", JSONObject(value).toString()).apply()

    var config: PresenceConfig
        get() = sp.getString("config", null)
            ?.let { runCatching { PresenceConfig.fromJson(JSONObject(it)) }.getOrNull() }
            ?: PresenceConfig()
        set(value) = sp.edit().putString("config", value.toJson().toString()).apply()

    var presets: List<Preset>
        get() = sp.getString("presets", null)
            ?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    runCatching {
                        val o = a.getJSONObject(i)
                        Preset(o.getString("title"), PresenceConfig.fromJson(o.getJSONObject("config")))
                    }.getOrNull()
                }
            }
            ?: emptyList()
        set(value) = sp.edit().putString(
            "presets",
            JSONArray(value.map { JSONObject().put("title", it.title).put("config", it.config.toJson()) }).toString(),
        ).apply()

    /** Hold a partial wake lock while running, so the heartbeat keeps going with the screen off. */
    var keepAwake: Boolean
        get() = sp.getBoolean("keepAwake", true)
        set(value) = sp.edit().putBoolean("keepAwake", value).apply()

    /** Start again after a reboot or an app update if it was running before. */
    var restoreOnBoot: Boolean
        get() = sp.getBoolean("restoreOnBoot", true)
        set(value) = sp.edit().putBoolean("restoreOnBoot", value).apply()

    /** The user wants the activity on (true from Start until Stop). */
    var wasRunning: Boolean
        get() = sp.getBoolean("wasRunning", false)
        set(value) = sp.edit().putBoolean("wasRunning", value).commit().let { }
}
