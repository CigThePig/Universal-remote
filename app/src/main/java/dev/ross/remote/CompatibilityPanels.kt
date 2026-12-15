package dev.ross.remote

import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
private fun Hint(text: String) {
    Text(
        text,
        modifier =
            Modifier.fillMaxWidth()
                .background(colors.primary.copy(.09f), RoundedCornerShape(16.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp),
        color = colors.primary,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    )
}

@Composable
fun Launcher(s: State, remote: RemoteController, close: () -> Unit, choose: (AppLink) -> Unit) {
    val tv = s.tv ?: return
    var tab by rememberSaveable { mutableStateOf(TAB_TV) }
    var custom by rememberSaveable { mutableStateOf("") }
    var alias by rememberSaveable { mutableStateOf("") }
    var managing by rememberSaveable { mutableStateOf(false) }
    fun open(app: AppLink) {
        if (managing) { remote.clearAppMessage(); choose(app) } else remote.launchApp(app)
    }
    var limit by rememberSaveable { mutableIntStateOf(16) }
    LaunchedEffect(s.live) {
        if (s.live && s.apps == null && !s.requesting) remote.send(Command.Apps)
    }
    Item(stringResource(R.string.apps_open_smart_hub), stringResource(R.string.apps_show_home), Glyph.HOME) {
        remote.send(Command.Button(Key.HOME))
        close()
    }
    if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (s.appMessage.isNotEmpty()) Hint(s.appMessage)
    if (tv.favorites.isNotEmpty()) {
        Eyebrow(stringResource(R.string.apps_favorites))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            tv.favorites.forEach { app ->
                OutlinedButton(
                    onClick = { open(app) },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(app.name, maxLines = 1)
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val tabs = listOf(TAB_TV to stringResource(R.string.apps_tab_tv), TAB_CATALOG to stringResource(R.string.apps_tab_catalog))
        Box(Modifier.weight(1f)) {
            Choices(tabs.map { it.second }, tabs.firstOrNull { it.first == tab }?.second.orEmpty()) { name ->
                tab = tabs.first { it.second == name }.first
            }
        }
        TextButton(onClick = { managing = !managing; tab = TAB_TV; remote.clearAppMessage() }) {
            Text(stringResource(if (managing) R.string.apps_done else R.string.apps_manage))
        }
    }
    if (managing) {
        Copy(stringResource(R.string.apps_manage_help))
        TextButton(onClick = { tab = TAB_ADD }) { Text(stringResource(R.string.apps_add_by_id)) }
    }
    if (tab == TAB_ADD) {
        Copy(
            stringResource(R.string.apps_add_help)
        )
        OutlinedTextField(
            custom,
            { custom = it.take(96) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.apps_app_id)) },
        )
        OutlinedTextField(
            alias,
            { alias = it.take(35) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.apps_shortcut_name)) },
        )
        Primary(stringResource(R.string.apps_launch_options), validAppId(custom)) {
            choose(AppLink(custom, alias.ifBlank { custom }))
        }
        return
    }
    val installed = s.apps.orEmpty()
    if (tab == TAB_CATALOG) Copy(stringResource(R.string.apps_catalog_help))
    else {
        if (s.requesting) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            s.listingTimedOut -> Copy(stringResource(R.string.apps_timed_out))
            s.apps?.isEmpty() == true ->
                Copy(stringResource(R.string.apps_empty))
            s.requesting -> Copy(stringResource(R.string.apps_requesting))
            else -> Copy(stringResource(R.string.apps_tap_help))
        }
    }
    val list = if (tab == TAB_CATALOG) catalog else installed
    list.take(limit).forEach { app ->
        val favorite = tv.favorites.any { it.id == app.id }
        Row(
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(19.dp))
                .background(colors.surfaceContainerLow),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).clickable { open(app) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(38.dp).background(colors.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        app.name.take(1).uppercase(),
                        color = colors.onSecondaryContainer,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Column {
                    Text(
                        app.name,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(if (installed.any { it.id == app.id }) R.string.apps_tv_listed else R.string.apps_unverified),
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Action(
                stringResource(if (favorite) R.string.apps_remove_named else R.string.apps_favorite_named, app.name),
                icon = Glyph.STAR,
                background = if (favorite) colors.primary else colors.surfaceContainerLow,
                tint = if (favorite) colors.onPrimary else colors.onSurfaceVariant,
            ) {
                remote.favorite(app)
            }
        }
    }
    if (limit < list.size) TextButton(onClick = { limit += 16 }) { Text(stringResource(R.string.apps_show_more)) }
    if (tab == TAB_TV)
        OutlinedButton(onClick = { remote.send(Command.Apps) }, enabled = s.live && !s.requesting) {
            Text(stringResource(R.string.apps_refresh))
        }
}

@Composable
fun LaunchOptions(app: AppLink, s: State, remote: RemoteController, back: () -> Unit) {
    val tv = s.tv ?: return
    var method by rememberSaveable { mutableStateOf(tv.preferred(app)) }
    val favorite = tv.favorites.any { it.id == app.id }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Action(stringResource(R.string.apps_list), icon = Glyph.LEFT, click = back)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                app.name,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Copy(app.id)
        }
        Action(
            stringResource(if (favorite) R.string.apps_remove_favorite else R.string.apps_save_favorite),
            icon = Glyph.STAR,
            tint = if (favorite) colors.onPrimary else colors.onSurface,
            background = if (favorite) colors.primary else colors.surfaceVariant,
        ) {
            remote.favorite(app)
        }
    }
    if (favorite && tv.favorites.firstOrNull()?.id != app.id)
        TextButton(onClick = { remote.promote(app) }) { Text(stringResource(R.string.apps_move_first)) }
    Eyebrow(stringResource(R.string.apps_launch_method))
    val ws = listOf(Method.DEEP, Method.NATIVE)
    val http = buildList {
        if (!tv.plain && tv.pin.isNotEmpty()) add(Method.SECURE)
        add(Method.LOCAL)
        if (dialName(app.id) != null) add(Method.DIAL)
    }
    listOf(ws, http).forEach { row ->
        val names = row.map { stringResource(it.res) }
        Choices(names, stringResource(method.res)) { title ->
            if (!s.busy) {
                method = row[names.indexOf(title)]
                remote.clearAppMessage()
            }
        }
    }
    Copy(
        stringResource(
            when (method) {
                Method.SECURE -> R.string.method_secure_help
                Method.LOCAL -> R.string.method_local_help
                Method.DIAL -> R.string.method_dial_help
                else -> R.string.method_remote_help
            }
        )
    )
    if (!s.live) Hint(stringResource(R.string.apps_disconnected))
    if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (s.appMessage.isNotEmpty()) Hint(s.appMessage)
    Primary(stringResource(R.string.apps_launch_app), s.live && !s.busy) { remote.application(app, method) }
    if (method in http)
        OutlinedButton(
            onClick = { remote.application(app, method, false) },
            enabled = s.live && !s.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.apps_check_state))
        }
    OutlinedButton(onClick = { remote.rememberRoute(app,method); back() }) {
        Text(stringResource(R.string.apps_use_method))
    }
    if (tv.routes.containsKey(app.id)) TextButton(onClick = { remote.rememberRoute(app,null); back() }) { Text(stringResource(R.string.apps_restore_auto)) }
    Copy(stringResource(R.string.apps_save_method_help))
}

@Composable
fun TextPanel(s: State, remote: RemoteController) {
    // Survives rotation. Leaving the panel or a disconnect still clears the draft.
    var value by rememberSaveable(s.live) { mutableStateOf("") }
    var finish by rememberSaveable { mutableStateOf(true) }
    Hint(
        if (s.ime) stringResource(R.string.text_keyboard_detected)
        else stringResource(R.string.text_no_keyboard)
    )
    Copy(
        stringResource(R.string.text_select_field)
    )
    OutlinedTextField(
        value,
        { if (it.length <= 300) value = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.text_to_send)) },
        maxLines = 4,
        minLines = 2,
        enabled = s.live,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { value = "" }, enabled = value.isNotEmpty()) { Text(stringResource(R.string.text_clear_draft)) }
        TextButton(
            onClick = {
                value = value.dropLast(if (value.lastOrNull()?.isLowSurrogate() == true) 2 else 1)
            },
            enabled = value.isNotEmpty(),
        ) {
            Text(stringResource(R.string.text_backspace_draft))
        }
    }
    Option(stringResource(R.string.text_finish_after), finish) { finish = it }
    Copy(
        if (finish) stringResource(R.string.text_finish_help)
        else stringResource(R.string.text_keep_open_help)
    )
    Primary(stringResource(R.string.text_send), value.isNotEmpty() && s.live) {
        remote.send(Command.Type(value, finish))
        value = ""
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action(stringResource(R.string.text_finish_input), Modifier.weight(1f)) { remote.send(Command.Finish) }
        Action(stringResource(R.string.text_enter_ok), Modifier.weight(1f)) { remote.send(Command.Button(Key.ENTER)) }
    }
    Copy(
        stringResource(R.string.text_paste_help)
    )
}

@Composable
fun PowerPanel(s: State, remote: RemoteController, close: () -> Unit, settings: () -> Unit) {
    val tv = s.tv ?: return
    if (s.live) {
        if (s.displayHint.isNotEmpty()) Hint(s.displayHint)
        Copy(stringResource(R.string.power_connected_help))
        Primary(stringResource(if (s.wakeGuard) R.string.power_waiting_startup else R.string.power_screen_on), !s.wakeGuard) {
            remote.screenOn()
            close()
        }
        Copy(
            stringResource(R.string.power_screen_on_help)
        )
        OutlinedButton(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            onClick = {
                remote.send(Command.Button(Key.POWER))
                close()
            },
            enabled = !s.wakeGuard,
        ) {
            Text(stringResource(R.string.power_send_toggle), color = colors.error)
        }
    } else if (s.status in listOf(Status.WAKE, Status.STARTING, Status.PAIR)) {
        Hint(stringResource(R.string.power_waiting_connection))
    } else if (!s.saved || s.status == Status.CHANGED) {
        Copy(stringResource(R.string.power_connect_first))
    } else {
        Copy(stringResource(R.string.wake_help))
        if (tv.mac.isEmpty()) Copy(stringResource(R.string.power_set_mac))
        else {
            Hint(
                stringResource(
                    R.string.wake_via,
                    tv.networkType.ifBlank { stringResource(R.string.wake_local_network) },
                    stringResource(if (tv.manualMac) R.string.wake_manual_address else R.string.wake_detected_address),
                )
            )
            Copy(
                stringResource(R.string.power_wake_help)
            )
            Primary(stringResource(R.string.power_wake_tv)) {
                remote.retry(wake = true)
                close()
            }
        }
        Item(stringResource(R.string.power_wake_settings), stringResource(R.string.power_wake_settings_detail), Glyph.SETTINGS, settings)
    }
}

@Composable
fun WakeSettings(tv: Tv, remote: RemoteController) {
    Eyebrow(stringResource(R.string.wake_title))
    Copy(stringResource(R.string.wake_help))
    Copy(
        stringResource(R.string.wake_mac_help)
    )
    if (tv.wifiMac.isNotEmpty()) Copy(stringResource(R.string.wake_wifi_mac, tv.wifiMac))
    if (tv.wiredMac.isNotEmpty()) Copy(stringResource(R.string.wake_wired_mac, tv.wiredMac))
    var address by rememberSaveable(tv.mac, tv.manualMac) { mutableStateOf(tv.mac) }
    OutlinedTextField(
        address,
        { if (it.length <= 17) address = it },
        label = { Text(stringResource(if (tv.manualMac) R.string.wake_manual_mac else R.string.diag_wake_mac)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (address != tv.mac)
        Primary(stringResource(R.string.wake_save_override), normalizeMac(address).isNotBlank()) { remote.mac(address) }
    if (tv.manualMac) TextButton(onClick = { remote.mac("") }) { Text(stringResource(R.string.wake_use_detected)) }
}

@Composable
fun Details(s: State, remote: RemoteController) {
    val tv = s.tv ?: return
    Eyebrow(stringResource(R.string.details_title))
    Copy(
        stringResource(R.string.details_observed_help)
    )
    Feature.entries.forEach { feature ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(feature.res), Modifier.weight(1f))
            Text(
                stringResource(if (feature in tv.evidence) R.string.details_observed else R.string.diag_unknown),
                color = if (feature in tv.evidence) colors.primary else colors.onSurfaceVariant,
            )
        }
    }
    Copy(
        stringResource(R.string.details_refresh_help)
    )
    if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
            onClick = remote::refreshInfo,
            enabled = s.live && !s.busy,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.details_refresh_tv))
        }
        OutlinedButton(
            onClick = remote::readAudio,
            enabled = s.live && !s.busy,
            modifier = Modifier.weight(1f),
        ) {
            Text(stringResource(R.string.details_read_audio))
        }
    }
    s.audio?.let { audio ->
        Hint(
            stringResource(
                R.string.details_audio,
                audio.volume?.toString() ?: stringResource(R.string.details_unknown),
                stringResource(
                    when (audio.muted) {
                        true -> R.string.details_on
                        false -> R.string.details_off
                        else -> R.string.details_unknown
                    }
                ),
            )
        )
    }
    TextButton(onClick = remote::resetEvidence, enabled = !s.busy) {
        Text(stringResource(R.string.details_clear))
    }
}

private const val TAB_TV = "tv"
private const val TAB_CATALOG = "catalog"
private const val TAB_ADD = "add"
