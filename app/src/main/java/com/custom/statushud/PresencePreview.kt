package com.custom.statushud

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

/** Activity type → (header, member list format). */
private fun headerRes(type: Int) = when (type) {
    2 -> R.string.header_listening
    3 -> R.string.header_watching
    5 -> R.string.header_competing
    else -> R.string.header_playing
}

fun listFormatRes(type: Int) = when (type) {
    2 -> R.string.preview_listening
    3 -> R.string.preview_watching
    5 -> R.string.preview_competing
    else -> R.string.preview_playing
}

/** A ticking clock for timers and progress bars. */
@Composable
private fun rememberNow(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1000 - System.currentTimeMillis() % 1000)
            value = System.currentTimeMillis()
        }
    }
    return now
}

/**
 * Roughly what friends see in your profile: the account, the activity card with images,
 * timer or progress bar and buttons, and the one-line status from the member list.
 */
@Composable
fun PresencePreview(c: PresenceConfig, user: DiscordUser?, running: Boolean) {
    val track by RpcState.track.collectAsStateWithLifecycle()
    val links by RpcState.trackLinks.collectAsStateWithLifecycle()
    val startedAt by RpcState.startedAt.collectAsStateWithLifecycle()
    val now = rememberNow()
    val appId = c.applicationId.trim()

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Dc.popout)
            .border(1.dp, Dc.divider, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The account, with the status it will have.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(user, status = if (running) c.status else "offline", size = 44.dp, ring = Dc.popout)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    user?.displayName ?: stringResource(R.string.app_name),
                    fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Dc.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listLine(c, track) ?: stringResource(R.string.preview_no_activity),
                    fontSize = 12.sp, color = Dc.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Text(stringResource(R.string.preview), fontSize = 10.sp, color = Dc.faint, fontWeight = FontWeight.Bold)
        }
        HorizontalDivider(color = Dc.divider)

        val t = track
        when {
            c.musicMode && t != null -> MusicCard(t, links, now)
            c.musicMode && !c.musicFallback -> Text(
                stringResource(if (running) R.string.music_nothing_playing else R.string.music_press_start),
                fontSize = 13.sp, color = Dc.faint,
            )
            else -> CustomCard(c, appId, if (running && startedAt > 0) startedAt else null, now)
        }
    }
}

/** The member list line ("Listening to Sematary"), per status_display_type. */
@Composable
private fun listLine(c: PresenceConfig, track: Track?): String? {
    if (c.musicMode && track != null) {
        val shown = when (c.musicDisplay) {
            1 -> track.artist.ifBlank { track.appName }
            2 -> track.title
            else -> track.appName
        }
        return stringResource(R.string.preview_listening, shown)
    }
    if (c.musicMode && !c.musicFallback) return null
    val name = c.name.ifBlank { "Android" }
    val shown = when (c.displayType) {
        1 -> c.state.ifBlank { name }
        2 -> c.details.ifBlank { name }
        else -> name
    }
    return stringResource(listFormatRes(c.type), shown)
}

@Composable
private fun CustomCard(c: PresenceConfig, appId: String, startedAt: Long?, now: Long) {
    val large by produceState<String?>(null, c.largeImage, appId) { value = Images.previewUrl(c.largeImage, appId) }
    val small by produceState<String?>(null, c.smallImage, appId) { value = Images.previewUrl(c.smallImage, appId) }
    // A link needs an Application ID to reach Discord: don't show an image that won't be there.
    val needsAppId = appId.isBlank() &&
        (c.largeImage.trim().startsWith("http") || c.smallImage.trim().startsWith("http"))
    val shownLarge = large.takeUnless { appId.isBlank() && c.largeImage.trim().startsWith("http") }
    val shownSmall = small.takeUnless { appId.isBlank() && c.smallImage.trim().startsWith("http") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(headerRes(c.type)), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dc.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ActivityImage(shownLarge, shownSmall, placeholder = typeGlyph(c.type))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.name.ifBlank { "Android" }, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Dc.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.details.isNotBlank()) Text(c.details, fontSize = 13.sp, color = Dc.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.state.isNotBlank()) Text(c.state, fontSize = 13.sp, color = Dc.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.showTimestamp) {
                    Text(
                        stringResource(R.string.preview_elapsed, clock(now - (startedAt ?: now))),
                        fontSize = 13.sp, color = Dc.online, fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        c.buttons().forEach { (label, _) -> PreviewButton(label) }
        if (needsAppId) Text(stringResource(R.string.preview_needs_app_id), fontSize = 12.sp, color = Dc.idle)
    }
}

@Composable
private fun MusicCard(t: Track, links: TrackLinks?, now: Long) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.preview_listening, t.appName), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dc.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ActivityImage(links?.cover, null, placeholder = "♪")
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    t.title, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    color = if (links?.track != null) Dc.link else Dc.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (t.artist.isNotBlank()) Text(
                    t.artist, fontSize = 13.sp,
                    color = if (links?.artist != null) Dc.link else Dc.muted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (t.album.isNotBlank()) Text(t.album, fontSize = 12.sp, color = Dc.faint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (t.duration > 0) {
            val pos = (now - t.startedAt).coerceIn(0, t.duration)
            Column {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(Dc.button)) {
                    Box(Modifier.fillMaxWidth(pos.toFloat() / t.duration).height(4.dp).clip(CircleShape).background(Dc.text))
                }
                Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                    Text(clock(pos), fontSize = 11.sp, color = Dc.muted, modifier = Modifier.weight(1f))
                    Text(clock(t.duration), fontSize = 11.sp, color = Dc.muted)
                }
            }
        }
    }
}

/** Large image with the small one in its corner, like Discord draws them. */
@Composable
private fun ActivityImage(large: String?, small: String?, placeholder: String) {
    Box(Modifier.size(78.dp)) {
        val shape = RoundedCornerShape(10.dp)
        Box(Modifier.size(72.dp).clip(shape).background(Dc.cardHigh), contentAlignment = Alignment.Center) {
            RemoteImage(large, Modifier.size(72.dp)) {
                Text(placeholder, fontSize = 30.sp, color = Dc.faint)
            }
        }
        if (small != null) {
            Box(
                Modifier.size(28.dp).align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp)
                    .clip(CircleShape).background(Dc.popout).padding(3.dp).clip(CircleShape),
            ) {
                RemoteImage(small, Modifier.size(22.dp)) {
                    Box(Modifier.size(22.dp).background(Dc.cardHigh))
                }
            }
        }
    }
}

@Composable
private fun PreviewButton(label: String) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Dc.button).padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Dc.text, maxLines = 1)
    }
}

/** Round avatar with a status dot cut into its corner. */
@Composable
fun Avatar(user: DiscordUser?, status: String, size: Dp, ring: Color) {
    Box(Modifier.size(size)) {
        Box(Modifier.size(size).clip(CircleShape).background(Dc.blurple), contentAlignment = Alignment.Center) {
            RemoteImage(user?.avatarUrl, Modifier.size(size)) {
                Text(
                    (user?.displayName ?: "D").take(1).uppercase(),
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp,
                )
            }
        }
        val dot = size * 0.34f
        Box(
            Modifier.size(dot).align(Alignment.BottomEnd).offset(x = 1.dp, y = 1.dp)
                .clip(CircleShape).background(ring).padding(dot * 0.16f).clip(CircleShape)
                .background(Dc.statusColor(status)),
        )
    }
}

private fun typeGlyph(type: Int) = when (type) {
    2 -> "♪"
    3 -> "▶"
    5 -> "🏆"
    else -> "🎮"
}

/** 83 s → "1:23", 3 h → "3:00:00". */
fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
