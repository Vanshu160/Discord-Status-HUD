package com.custom.statushud

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon as AndroidIcon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    private val notifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        val prefs = Prefs(this)
        if (RpcState.players.value.isEmpty()) RpcState.players.value = prefs.players
        if (RpcState.user.value == null) RpcState.user.value = prefs.user
        setContent {
            RpcTheme {
                Surface(Modifier.fillMaxSize(), color = Dc.bg) {
                    Box(Modifier.safeDrawingPadding().imePadding()) { App(prefs) }
                }
            }
        }
    }
}

@Composable
private fun App(prefs: Prefs) {
    val ctx = LocalContext.current
    var token by remember { mutableStateOf(prefs.token) }
    val tokenInvalid by RpcState.tokenInvalid.collectAsStateWithLifecycle()
    // A gateway error never sends the user back to the login screen: only Logout does.

    // "Sign in again" from the rejection card: fetch a fresh token without logging out first.
    var relogin by remember { mutableStateOf(false) }

    val t = token
    if (relogin && !t.isNullOrBlank()) {
        BackHandler { relogin = false }
        LoginScreen { newToken, user ->
            prefs.token = newToken
            prefs.user = user
            RpcState.user.value = user
            RpcState.tokenInvalid.value = false
            RpcState.status.value = ""
            token = newToken
            relogin = false
            // Pick up where the user left off: start the HUD with the fresh token.
            runCatching { PresenceService.start(ctx) }
        }
    } else if (t.isNullOrBlank()) {
        LoginScreen { newToken, user ->
            prefs.token = newToken
            prefs.user = user
            RpcState.user.value = user
            RpcState.tokenInvalid.value = false
            RpcState.status.value = ""
            token = newToken
        }
    } else {
        // Refresh the name and avatar once per launch (they may have changed since login).
        LaunchedEffect(t) {
            DiscordApi.me(t).onSuccess {
                prefs.user = it
                RpcState.user.value = it
                RpcState.log("Token check on open: accepted by Discord (REST)")
            }.onFailure { e ->
                if (e is MeError.BadToken) RpcState.tokenInvalid.value = true
                RpcState.log(
                    if (e is MeError.BadToken) "Token check on open: REJECTED by Discord (REST 401), token is dead"
                    else "Token check on open: inconclusive (" + ((e as? MeError.Other)?.reason ?: e.message) + ")",
                )
            }
        }
        EditorScreen(prefs, onRelogin = { relogin = true }, onLogout = {
            PresenceService.stop(ctx)
            prefs.logout()
            RpcState.user.value = null
            RpcState.tokenInvalid.value = false
            token = null
        })
    }
}

private val activityTypes = listOf(
    0 to R.string.type_playing,
    2 to R.string.type_listening,
    3 to R.string.type_watching,
    5 to R.string.type_competing,
)
private val statuses = listOf(
    "online" to R.string.status_online,
    "idle" to R.string.status_idle,
    "dnd" to R.string.status_dnd,
    "invisible" to R.string.status_invisible,
)

@Composable
private fun EditorScreen(prefs: Prefs, onRelogin: () -> Unit, onLogout: () -> Unit) {
    val ctx = LocalContext.current
    var c by remember { mutableStateOf(prefs.config) }
    /** What the running service last got, to tell whether "Update" has anything to send. */
    var applied by remember { mutableStateOf(prefs.config) }
    var presets by remember { mutableStateOf(prefs.presets) }
    val running by RpcState.running.collectAsStateWithLifecycle()
    val user by RpcState.user.collectAsStateWithLifecycle()

    fun apply(cfg: PresenceConfig) {
        prefs.config = cfg
        applied = cfg
        PresenceService.start(ctx)
    }

    Column(Modifier.fillMaxSize()) {
        TopBar(user, onLogout)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HudCard(c, running)
            ConnectionLine(onRelogin)
            var showDiscord by remember { mutableStateOf(false) }
            SectionCard(
                stringResource(R.string.discord_preview), expanded = showDiscord,
                onToggle = { showDiscord = !showDiscord }, icon = Icons.Filled.Person,
            ) { PresencePreview(c, user, running) }

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = !c.musicMode, onClick = { c = c.copy(musicMode = false) },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text(stringResource(R.string.mode_custom)) }
                SegmentedButton(
                    selected = c.musicMode, onClick = { c = c.copy(musicMode = true) },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text(stringResource(R.string.mode_music)) }
            }

            if (c.musicMode) MusicSection(c) { c = it }
            if (!c.musicMode || c.musicFallback) {
                PresetsRow(
                    presets = presets,
                    current = c,
                    onPick = { p ->
                        c = c.withActivity(p.config)
                        // Presets are for switching fast: a running activity changes right away.
                        if (running) apply(c)
                    },
                    onSave = { title ->
                        presets = presets.filterNot { it.title == title } + Preset(title, c.activityOnly())
                        prefs.presets = presets
                    },
                    onDelete = { p ->
                        presets = presets - p
                        prefs.presets = presets
                    },
                )
                ActivityCard(c) { c = it }
            }
            ImagesCard(c) { c = it }
            StatusCard(c) { c = it }
            SettingsCard(prefs, running)
            Spacer(Modifier.height(8.dp))
        }
        HorizontalDivider(color = Dc.divider)
        val dirty = running && c != applied
        val canStart = c.musicMode || c.name.isNotBlank()
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().background(Dc.card).padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (!running) {
                Button(
                    onClick = { apply(c) }, enabled = canStart,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Dc.neon, contentColor = Dc.bg),
                    modifier = Modifier.weight(1f).height(54.dp),
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_start), fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                }
            } else {
                if (dirty) {
                    Button(
                        onClick = { apply(c) }, enabled = canStart,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Dc.blurple, contentColor = Color.White),
                        modifier = Modifier.weight(1f).height(54.dp),
                    ) { Text(stringResource(R.string.action_update_dirty), fontWeight = FontWeight.Bold, letterSpacing = 1.sp) }
                }
                Button(
                    onClick = { PresenceService.stop(ctx) },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Dc.dnd.copy(alpha = 0.16f), contentColor = Dc.dnd),
                    modifier = Modifier.weight(1f).height(54.dp),
                ) {
                    Icon(Icons.Filled.Clear, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_stop), fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
                }
            }
        }
    }
}

@Composable
private fun TopBar(user: DiscordUser?, onLogout: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("STATUS", fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
        Text("HUD", fontSize = 20.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp, color = Dc.blurple, modifier = Modifier.weight(1f).padding(start = 6.dp))
        Box {
            TextButton(onClick = { menu = true }) {
                user?.let { Text("@" + it.username + "  ", color = Dc.muted, maxLines = 1) }
                Text("⋮", color = Dc.muted, fontSize = 18.sp)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.logout), color = Dc.dnd) },
                    onClick = { menu = false; confirm = true },
                )
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.logout_confirm_title)) },
            text = { Text(stringResource(R.string.logout_confirm_body)) },
            confirmButton = {
                TextButton(onClick = { confirm = false; onLogout() }) { Text(stringResource(R.string.logout), color = Dc.dnd) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** "● Connected · 1:12:03 · 0 reconnects", tap for the connection journal. */
@Composable
private fun ConnectionLine(onRelogin: () -> Unit) {
    val tokenRejected by RpcState.tokenInvalid.collectAsStateWithLifecycle()
    val running by RpcState.running.collectAsStateWithLifecycle()
    val connected by RpcState.connected.collectAsStateWithLifecycle()
    val status by RpcState.status.collectAsStateWithLifecycle()
    val since by RpcState.connectedSince.collectAsStateWithLifecycle()
    val reconnects by RpcState.reconnects.collectAsStateWithLifecycle()
    val log by RpcState.log.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis(), connected) {
        while (connected) {
            value = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    val color = when {
        connected -> Dc.online
        running -> Dc.idle
        else -> Dc.offline
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Dc.card).clickable { open = !open }.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    status.ifEmpty { stringResource(if (running) R.string.status_connecting else R.string.status_stopped) },
                    fontSize = 14.sp, color = Dc.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (connected && since > 0) {
                    Text(
                        stringResource(R.string.connection_stats, clock(now - since), reconnects),
                        fontSize = 12.sp, color = Dc.muted,
                    )
                }
            }
            Text(if (open) "▴" else "▾", color = Dc.faint, fontSize = 16.sp)
        }
        if (tokenRejected) {
            Button(
                onClick = onRelogin,
                colors = ButtonDefaults.buttonColors(containerColor = Dc.blurple, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) { Text(stringResource(R.string.relogin), fontWeight = FontWeight.Bold) }
        }
        AnimatedVisibility(open) {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.journal), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dc.muted)
                if (log.isEmpty()) Text(stringResource(R.string.journal_empty), fontSize = 12.sp, color = Dc.faint)
                val fmt = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
                log.asReversed().forEach { e ->
                    Text(
                        "${fmt.format(Date(e.time))}  ${e.text}",
                        fontSize = 11.sp, color = Dc.muted, fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun PresetsRow(
    presets: List<Preset>,
    current: PresenceConfig,
    onPick: (Preset) -> Unit,
    onSave: (String) -> Unit,
    onDelete: (Preset) -> Unit,
) {
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Preset?>(null) }
    val active = current.activityOnly()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.presets), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dc.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { p ->
                val on = p.config == active
                Box(
                    Modifier.clip(RoundedCornerShape(16.dp))
                        .background(if (on) Dc.blurple else Dc.card)
                        .combinedClickable(onClick = { onPick(p) }, onLongClick = { deleting = p })
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) { Text(p.title, fontSize = 14.sp, color = Dc.text, maxLines = 1) }
            }
            Box(
                Modifier.clip(RoundedCornerShape(16.dp)).background(Dc.bg)
                    .clickable { saving = true }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.preset_save), fontSize = 14.sp, color = Dc.link) }
        }
        if (presets.isNotEmpty()) Text(stringResource(R.string.presets_hint), fontSize = 11.sp, color = Dc.faint)
    }
    if (saving) {
        var title by remember { mutableStateOf(current.name.trim().take(24)) }
        AlertDialog(
            onDismissRequest = { saving = false },
            title = { Text(stringResource(R.string.preset_save_title)) },
            text = {
                OutlinedTextField(
                    value = title, onValueChange = { title = it.take(24) }, singleLine = true,
                    label = { Text(stringResource(R.string.preset_name)) },
                )
            },
            confirmButton = {
                TextButton(enabled = title.isNotBlank(), onClick = { saving = false; onSave(title.trim()) }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton(onClick = { saving = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.preset_delete_title, p.title)) },
            confirmButton = {
                TextButton(onClick = { deleting = null; onDelete(p) }) { Text(stringResource(R.string.delete), color = Dc.dnd) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityCard(c: PresenceConfig, set: (PresenceConfig) -> Unit) {
    SectionCard(stringResource(R.string.section_activity), icon = Icons.Filled.Edit) {
        ChipRow(activityTypes, selected = c.type) { set(c.copy(type = it)) }
        Field(stringResource(R.string.field_name), c.name, isError = c.name.isBlank()) { set(c.copy(name = it.take(128))) }
        Field(stringResource(R.string.field_details), c.details) { set(c.copy(details = it.take(128))) }
        Field(stringResource(R.string.field_state), c.state) { set(c.copy(state = it.take(128))) }
        Label(stringResource(R.string.display_title))
        ChipRow(
            listOf(0 to R.string.display_name, 2 to R.string.display_details, 1 to R.string.display_state),
            selected = c.displayType,
        ) { set(c.copy(displayType = it)) }
        SwitchRow(stringResource(R.string.show_timer), null, c.showTimestamp) { set(c.copy(showTimestamp = it)) }
    }
}

@Composable
private fun ImagesCard(c: PresenceConfig, set: (PresenceConfig) -> Unit) {
    val ctx = LocalContext.current
    val custom = !c.musicMode || c.musicFallback
    var open by remember { mutableStateOf(c.applicationId.isBlank() && c.musicMode) }
    SectionCard(
        stringResource(if (custom) R.string.section_images else R.string.section_covers),
        expanded = open, onToggle = { open = !open },
        badge = if (c.applicationId.isBlank()) stringResource(R.string.no_app_id) else null,
        icon = Icons.Filled.Info,
    ) {
        Text(stringResource(R.string.images_hint), fontSize = 12.sp, color = Dc.muted)
        Field(stringResource(R.string.field_app_id), c.applicationId, keyboard = KeyboardType.Number) {
            set(c.copy(applicationId = it.filter(Char::isDigit).take(20)))
        }
        TextButton(onClick = {
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.com/developers/applications"))) }
        }) { Text(stringResource(R.string.get_app_id)) }
        Field(stringResource(if (custom) R.string.field_large_image else R.string.field_fallback_image), c.largeImage) { set(c.copy(largeImage = it.trim())) }
        if (custom) {
            Field(stringResource(R.string.field_large_text), c.largeText) { set(c.copy(largeText = it.take(128))) }
            Field(stringResource(R.string.field_small_image), c.smallImage) { set(c.copy(smallImage = it.trim())) }
            Field(stringResource(R.string.field_small_text), c.smallText) { set(c.copy(smallText = it.take(128))) }
            Label(stringResource(R.string.buttons_title))
            Field(stringResource(R.string.field_button1_label), c.button1Label) { set(c.copy(button1Label = it.take(32))) }
            Field(stringResource(R.string.field_button1_url), c.button1Url, isError = c.button1Url.isNotBlank() && !isWebUrl(c.button1Url.trim()), keyboard = KeyboardType.Uri) { set(c.copy(button1Url = it.trim())) }
            Field(stringResource(R.string.field_button2_label), c.button2Label) { set(c.copy(button2Label = it.take(32))) }
            Field(stringResource(R.string.field_button2_url), c.button2Url, isError = c.button2Url.isNotBlank() && !isWebUrl(c.button2Url.trim()), keyboard = KeyboardType.Uri) { set(c.copy(button2Url = it.trim())) }
            Text(stringResource(R.string.buttons_hint), fontSize = 11.sp, color = Dc.faint)
        }
    }
}

@Composable
private fun StatusCard(c: PresenceConfig, set: (PresenceConfig) -> Unit) {
    SectionCard(stringResource(R.string.section_status), icon = Icons.Filled.Person) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            statuses.forEach { (s, label) ->
                val on = c.status == s
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                        .background(if (on) Dc.cardHigh else Dc.bg)
                        .clickable { set(c.copy(status = s)) }
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(14.dp).clip(CircleShape).background(Dc.statusColor(s)))
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(label), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (on) Dc.text else Dc.muted, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(prefs: Prefs, running: Boolean) {
    val ctx = LocalContext.current
    var keepAwake by remember { mutableStateOf(prefs.keepAwake) }
    var restore by remember { mutableStateOf(prefs.restoreOnBoot) }
    SectionCard(stringResource(R.string.section_settings), icon = Icons.Filled.Settings) {
        SwitchRow(stringResource(R.string.keep_awake), stringResource(R.string.keep_awake_hint), keepAwake) {
            keepAwake = it
            prefs.keepAwake = it
            if (running) PresenceService.start(ctx) // applies the wake lock right away
        }
        SwitchRow(stringResource(R.string.restore_on_boot), stringResource(R.string.restore_on_boot_hint), restore) {
            restore = it
            prefs.restoreOnBoot = it
        }
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        var unrestricted by remember { mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName)) }
        androidx.compose.runtime.DisposableEffect(Unit) {
            // Re-check when coming back from the system dialog / settings screen.
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) unrestricted = pm.isIgnoringBatteryOptimizations(ctx.packageName)
            }
            val lo = (ctx as? androidx.lifecycle.LifecycleOwner)?.lifecycle
            lo?.addObserver(obs)
            onDispose { lo?.removeObserver(obs) }
        }
        if (!unrestricted) {
            Text(stringResource(R.string.bg_hint), fontSize = 12.sp, color = Dc.muted)
            Button(
                onClick = {
                    runCatching {
                        ctx.startActivity(
                            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)),
                        )
                    }.onFailure {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.bg_allow)) }
        } else {
            Text(stringResource(R.string.bg_ok), fontSize = 12.sp, color = Dc.neon)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            TextButton(onClick = { requestTile(ctx) }) { Text(stringResource(R.string.add_tile)) }
        } else {
            Text(stringResource(R.string.add_tile_manual), fontSize = 12.sp, color = Dc.muted)
        }
    }
}

private fun requestTile(ctx: Context) {
    if (Build.VERSION.SDK_INT < 33) return
    val sbm = ctx.getSystemService(StatusBarManager::class.java)
    sbm.requestAddTileService(
        ComponentName(ctx, RpcTileService::class.java),
        ctx.getString(R.string.app_name),
        AndroidIcon.createWithResource(ctx, R.drawable.ic_stat),
        ctx.mainExecutor,
    ) { result ->
        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
            Toast.makeText(ctx, R.string.tile_already_added, Toast.LENGTH_SHORT).show()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MusicSection(c: PresenceConfig, onChange: (PresenceConfig) -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasNotificationAccess(ctx)) }
    LifecycleResumeEffect(Unit) {
        granted = hasNotificationAccess(ctx)
        onPauseOrDispose { }
    }
    val players by RpcState.players.collectAsStateWithLifecycle()

    if (!granted) {
        SectionCard(stringResource(R.string.music_need_access_title)) {
            Text(stringResource(R.string.music_need_access_body), fontSize = 13.sp, color = Dc.muted)
            Button(onClick = { openNotificationAccess(ctx) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.music_grant))
            }
            OutlinedButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.music_app_info)) }
        }
        return
    }
    SectionCard(stringResource(R.string.section_music), icon = Icons.Filled.Notifications) {
        Label(stringResource(R.string.display_title))
        ChipRow(
            listOf(0 to R.string.display_player, 1 to R.string.display_artist, 2 to R.string.display_track),
            selected = c.musicDisplay,
        ) { onChange(c.copy(musicDisplay = it)) }
        SwitchRow(stringResource(R.string.music_links), stringResource(R.string.music_links_hint), c.musicLinks) {
            onChange(c.copy(musicLinks = it))
        }
        SwitchRow(stringResource(R.string.music_fallback), null, c.musicFallback) { onChange(c.copy(musicFallback = it)) }
        if (players.isNotEmpty()) {
            Label(stringResource(R.string.music_players_title))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                players.entries.sortedBy { it.value.lowercase() }.forEach { (pkg, label) ->
                    val on = pkg !in c.ignoredPlayers
                    FilterChip(
                        selected = on,
                        onClick = { onChange(c.copy(ignoredPlayers = if (on) c.ignoredPlayers + pkg else c.ignoredPlayers - pkg)) },
                        label = { Text(label) },
                    )
                }
            }
            Text(stringResource(R.string.music_players_hint), fontSize = 11.sp, color = Dc.faint)
        }
    }
}

private fun hasNotificationAccess(ctx: Context): Boolean =
    NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)

private fun openNotificationAccess(ctx: Context) {
    val detail = if (Build.VERSION.SDK_INT >= 30) {
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
            ComponentName(ctx, MediaListenerService::class.java).flattenToString(),
        )
    } else null
    val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
    runCatching { ctx.startActivity(detail ?: fallback) }
        .onFailure { ctx.startActivity(fallback) }
}

// ── Small building blocks ───────────────────────────────────────────────────────────

@Composable
private fun SectionCard(
    title: String,
    expanded: Boolean = true,
    onToggle: (() -> Unit)? = null,
    badge: String? = null,
    icon: ImageVector? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Dc.card)
            .border(1.dp, Dc.divider, RoundedCornerShape(16.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (onToggle != null) Modifier.clickable(onClick = onToggle) else Modifier)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(8.dp)).background(Dc.blurple.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, contentDescription = null, tint = Dc.blurple, modifier = Modifier.size(16.dp)) }
                Spacer(Modifier.width(10.dp))
            }
            Text(title.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Dc.muted, letterSpacing = 1.2.sp, modifier = Modifier.weight(1f))
            if (badge != null) {
                Text(
                    badge, fontSize = 11.sp, color = Dc.idle,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Dc.idle.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (onToggle != null) Text(if (expanded) "  ▴" else "  ▾", color = Dc.faint)
        }
        AnimatedVisibility(expanded) {
            Column(
                Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = content,
            )
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, fontSize = 12.sp, color = Dc.muted, modifier = Modifier.padding(top = 2.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(options: List<Pair<Int, Int>>, selected: Int, onSelect: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (value, label) ->
            FilterChip(selected = selected == value, onClick = { onSelect(value) }, label = { Text(stringResource(label)) })
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChange(!checked) }.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, color = Dc.text)
            if (hint != null) Text(hint, fontSize = 12.sp, color = Dc.faint)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    isError: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Dc.field,
            unfocusedContainerColor = Dc.field,
            unfocusedBorderColor = Dc.divider,
            focusedBorderColor = Dc.blurple,
            cursorColor = Dc.neon,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}
