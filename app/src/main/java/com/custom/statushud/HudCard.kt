package com.custom.statushud

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay

/** The live status readout at the top of the main screen. */
@Composable
fun HudCard(c: PresenceConfig, running: Boolean) {
    val connected by RpcState.connected.collectAsStateWithLifecycle()
    val track by RpcState.track.collectAsStateWithLifecycle()
    val startedAt by RpcState.startedAt.collectAsStateWithLifecycle()
    val live = running && connected
    val accent = if (live) Dc.neon else if (running) Dc.idle else Dc.offline

    val now by produceState(System.currentTimeMillis(), running) {
        while (running) {
            value = System.currentTimeMillis()
            delay(1000 - System.currentTimeMillis() % 1000)
        }
    }

    val musicActive = running && c.musicMode && track != null
    val title = when {
        !running -> c.name.ifBlank { stringResource(R.string.hud_no_activity) }
        musicActive -> track!!.title
        c.musicMode -> stringResource(R.string.hud_waiting_music)
        else -> c.name.ifBlank { stringResource(R.string.hud_no_activity) }
    }
    val details = if (musicActive) track!!.artist else c.details
    val state = if (musicActive) track!!.album else c.state
    val since = if (musicActive) track!!.startedAt else startedAt
    val showTimer = running && since > 0 && (musicActive || c.showTimestamp)

    val glow = Dc.neon.copy(alpha = 0.16f)
    Column(
        Modifier.fillMaxWidth()
            .drawBehind {
                if (live) drawCircle(
                    Brush.radialGradient(listOf(glow, Color.Transparent), center = Offset(size.width * 0.9f, 0f), radius = size.width * 0.8f),
                    radius = size.width * 0.8f, center = Offset(size.width * 0.9f, 0f),
                )
            }
            .clip(RoundedCornerShape(18.dp))
            .background(Dc.card)
            .border(1.dp, if (live) Dc.neon.copy(alpha = 0.55f) else Dc.divider, RoundedCornerShape(18.dp))
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LiveDot(live = live, color = accent)
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(
                    when {
                        live -> R.string.hud_online_live
                        running -> R.string.hud_connecting
                        else -> R.string.hud_standby
                    },
                ),
                color = accent, fontSize = 12.sp, fontWeight = FontWeight.Black, letterSpacing = 1.6.sp,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(headerFor(c, musicActive)).uppercase(),
                color = Dc.faint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            title, color = if (running) Dc.text else Dc.muted, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        if (details.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(details, color = Dc.muted, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (state.isNotBlank()) {
            Text(state, color = Dc.faint, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Dc.bg).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.hud_elapsed), color = Dc.faint, fontSize = 11.sp, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
            Text(
                if (showTimer) clock(now - since) else "--:--",
                color = if (showTimer) accent else Dc.faint,
                fontFamily = FontFamily.Monospace, fontSize = 20.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun headerFor(c: PresenceConfig, music: Boolean) = when {
    music -> R.string.header_listening
    c.type == 2 -> R.string.header_listening
    c.type == 3 -> R.string.header_watching
    c.type == 5 -> R.string.header_competing
    else -> R.string.header_playing
}

/** A dot with a soft pulsing halo while the connection is live. */
@Composable
private fun LiveDot(live: Boolean, color: Color) {
    val t = rememberInfiniteTransition(label = "hud-pulse")
    val pulse by t.animateFloat(
        initialValue = 0.15f, targetValue = 0.55f,
        animationSpec = infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "halo",
    )
    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        if (live) Box(Modifier.size(22.dp).alpha(pulse).clip(CircleShape).background(color))
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
    }
}
