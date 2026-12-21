package dev.ross.remote

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Keeps the app whose launch options are open across activity recreation.
private val AppLinkSaver =
    Saver<AppLink?, ArrayList<Any>>(
        save = { app -> app?.let { arrayListOf(it.id, it.name, it.deep) } },
        restore = { AppLink(it[0] as String, it[1] as String, it[2] as Boolean) },
    )

@Composable
fun Sheet(
    panel: Panel,
    s: State,
    remote: RemoteController,
    show: (Panel) -> Unit,
    close: () -> Unit,
) {
    val tv = s.tv
    val p = s.prefs
    val c = colors
    fun hit(key: Key) = remote.send(Command.Button(key))
    var selected by
        rememberSaveable(panel, tv?.id, stateSaver = AppLinkSaver) { mutableStateOf<AppLink?>(null) }
    val title = stringResource(panel.title)
    Column(Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(horizontal = 22.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Title(title) }
            Action(stringResource(R.string.ui_close), icon = Glyph.CLOSE, background = Color.Transparent, click = close)
        }
        key(panel, selected) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (s.feedback.isNotEmpty()) {
                    Copy(s.feedback)
                    LaunchedEffect(s.feedback) {
                        kotlinx.coroutines.delay(3000)
                        remote.clearFeedback()
                    }
                }
                when (panel) {
                    Panel.POWER -> PowerPanel(s, remote, close) { show(Panel.SETTINGS) }
                    Panel.REPAIR -> {
                        Copy(
                            stringResource(R.string.sheet_repair_body)
                        )
                        Primary(stringResource(R.string.sheet_request_approval), s.saved && s.status != Status.CHANGED) {
                            remote.retry(reset = true)
                            close()
                        }
                    }
                    Panel.FORGET -> {
                        Copy(
                            stringResource(R.string.sheet_forget_body, tv?.name.orEmpty())
                        )
                        Primary(stringResource(R.string.sheet_forget_tv)) {
                            remote.forget()
                            close()
                        }
                    }
                    Panel.LEGACY -> {
                        Copy(
                            stringResource(R.string.sheet_legacy_body)
                        )
                        Primary(stringResource(R.string.sheet_use_8001)) {
                            remote.retry(legacy = true)
                            close()
                        }
                    }
                    Panel.KEYPAD -> {
                        Buttons(
                            listOf(
                                Key.D1,
                                Key.D2,
                                Key.D3,
                                Key.D4,
                                Key.D5,
                                Key.D6,
                                Key.D7,
                                Key.D8,
                                Key.D9,
                                Key.CH_LIST,
                                Key.D0,
                                Key.ENTER,
                            ),
                            3,
                            ::hit,
                        )
                    }
                    Panel.MEDIA -> {
                        Buttons(
                            listOf(
                                Key.REWIND,
                                Key.PLAY,
                                Key.FF,
                                Key.PREVIOUS,
                                Key.PAUSE,
                                Key.NEXT,
                                Key.STOP,
                                Key.RETURN,
                                Key.INFO,
                            ),
                            3,
                            ::hit,
                        )
                        Copy(
                            stringResource(R.string.sheet_media_body)
                        )
                    }
                    Panel.MORE -> {
                        Buttons(
                            listOf(Key.SOURCE, Key.GUIDE, Key.INFO, Key.MENU, Key.TOOLS, Key.EXIT),
                            3,
                            ::hit,
                        )
                        Buttons(listOf(Key.RED, Key.GREEN, Key.YELLOW, Key.BLUE), 4, ::hit)
                        Eyebrow(stringResource(R.string.sheet_direct_input))
                        Buttons(
                            listOf(Key.HDMI, Key.HDMI1, Key.HDMI2, Key.HDMI3, Key.HDMI4, Key.TV),
                            3,
                            ::hit,
                        )
                        Copy(
                            stringResource(R.string.sheet_direct_input_body)
                        )
                    }
                    Panel.APPS -> {
                        val app = selected
                        if (app == null)
                            Launcher(s, remote, close) {
                                remote.clearAppMessage()
                                selected = it
                            }
                        else LaunchOptions(app, s, remote) { selected = null }
                    }
                    Panel.TEXT -> TextPanel(s, remote)
                    Panel.SETTINGS -> {
                        if (tv != null && s.saved) {
                            Eyebrow(stringResource(R.string.sheet_television))
                            Item(tv.name, stringResource(R.string.sheet_switch_or_add), Glyph.TV) { remote.devices(); close() }
                        }
                        Eyebrow(stringResource(R.string.sheet_personalize))
                        Item(stringResource(R.string.sheet_quick_access), stringResource(R.string.sheet_quick_access_detail), Glyph.PAD) { show(Panel.QUICK) }
                        Item(stringResource(R.string.sheet_remote_display), stringResource(R.string.sheet_remote_display_detail), Glyph.SETTINGS) { show(Panel.PREFERENCES) }
                        Eyebrow(stringResource(R.string.sheet_support))
                        Item(stringResource(R.string.ui_connection_help), stringResource(R.string.sheet_pairing_and_turning_on), Glyph.HOME) { show(Panel.HELP) }
                        Item(stringResource(R.string.sheet_advanced_item), stringResource(R.string.sheet_advanced_detail), Glyph.MORE) { show(Panel.ADVANCED) }
                    }
                    Panel.QUICK -> QuickPreferences(s, remote)
                    Panel.HELP -> {
                        Eyebrow(stringResource(R.string.sheet_wont_turn_on))
                        Copy(stringResource(R.string.sheet_wont_turn_on_body))
                        Eyebrow(stringResource(R.string.sheet_approve_again))
                        Copy(stringResource(R.string.sheet_approve_again_body))
                        Copy(stringResource(R.string.sheet_lost_remote))
                        Item(stringResource(R.string.sheet_advanced_item), stringResource(R.string.sheet_power_and_pairing), Glyph.SETTINGS) { show(Panel.ADVANCED) }
                    }
                    Panel.PREFERENCES -> {
                        Eyebrow(stringResource(R.string.sheet_appearance))
                        val looks = Appearance.entries.map { stringResource(it.res) }
                        Choices(looks, stringResource(p.appearance.res)) {
                            remote.options(p.copy(appearance = Appearance.entries[looks.indexOf(it)]))
                        }
                        Option(stringResource(R.string.sheet_vibration), p.haptics) {
                            remote.options(p.copy(haptics = it))
                        }
                        Option(stringResource(R.string.sheet_volume_keys), p.volumeKeys) {
                            remote.options(p.copy(volumeKeys = it))
                        }
                        Copy(stringResource(R.string.sheet_volume_keys_body))
                        Eyebrow(stringResource(R.string.sheet_sensitivity))
                        val speeds = Sensitivity.entries.map { stringResource(it.res) }
                        Choices(speeds, stringResource(p.sensitivity.res)) {
                            remote.options(p.copy(sensitivity = Sensitivity.entries[speeds.indexOf(it)]))
                        }
                        Copy(stringResource(R.string.sheet_sensitivity_body))
                        Eyebrow(stringResource(R.string.sheet_quick_button))
                        val options = listOf(Key.SOURCE, Key.GUIDE, Key.EXIT, Key.INFO)
                        val keys = options.map { it.text() }
                        Choices(keys, p.shortcut.text()) { name ->
                            remote.options(p.copy(shortcut = options[keys.indexOf(name)]))
                        }
                    }
                    Panel.ADVANCED -> {
                        Item(stringResource(R.string.sheet_diagnostics_item), stringResource(R.string.sheet_diagnostics_detail)) { show(Panel.DIAGNOSTICS) }
                        if (tv != null && s.saved) {
                            Item(stringResource(R.string.sheet_power_options), stringResource(R.string.sheet_power_options_detail), Glyph.POWER) { show(Panel.POWER) }
                            Item(stringResource(R.string.sheet_compat_test), stringResource(R.string.sheet_compat_test_detail)) { show(Panel.CHECKS) }
                            WakeSettings(tv, remote)
                            Item(stringResource(R.string.ui_pair_again), stringResource(R.string.sheet_request_new_approval), Glyph.TV) { show(Panel.REPAIR) }
                            TextButton(onClick = { show(Panel.FORGET) }) { Text(stringResource(R.string.sheet_forget_this_tv), color = c.error) }
                        }
                    }
                    Panel.DIAGNOSTICS -> {
                        val context = LocalContext.current
                        val version = BuildConfig.VERSION_NAME
                        val revision = BuildConfig.REVISION
                        val os = Build.VERSION.RELEASE
                        val details =
                            listOf(
                                R.string.diag_network to s.network,
                                R.string.diag_connection to stringResource(s.status.res),
                                R.string.diag_television to tv?.name,
                                R.string.diag_model to tv?.model,
                                R.string.diag_firmware to tv?.firmware,
                                R.string.diag_address to tv?.ip,
                                R.string.diag_protocol to s.protocol,
                                R.string.diag_pairing to stringResource(s.authRes),
                                R.string.diag_token_support to tv?.tokenSupport?.toString(),
                                R.string.diag_connect_time to s.timing?.let { stringResource(R.string.diag_ms, it) },
                                R.string.diag_wake_mac to tv?.mac,
                                R.string.diag_tv_network to tv?.networkType,
                                R.string.diag_power_field to tv?.reported?.name,
                                R.string.diag_apps_returned to s.apps?.size?.toString(),
                                R.string.diag_tv_keyboard to
                                    stringResource(if (s.ime) R.string.diag_active else R.string.diag_not_reported),
                                R.string.diag_build to "$version · $revision",
                                R.string.diag_android to os,
                            )
                        val chooser = stringResource(R.string.diag_share_chooser)
                        val unknown = stringResource(R.string.diag_unknown)
                        Copy(
                            stringResource(R.string.sheet_export_body)
                        )
                        Primary(stringResource(R.string.sheet_share_report)) {
                            val intent =
                                Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, s.report(version, os, revision))
                            context.startActivity(Intent.createChooser(intent, chooser))
                        }
                        details.forEach { (a, b) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.weight(.9f)) { Copy(stringResource(a)) }
                                Text(
                                    b?.takeIf(String::isNotBlank) ?: unknown,
                                    Modifier.weight(1.1f),
                                    fontSize = 15.sp,
                                )
                            }
                        }
                        if (s.saved) Details(s, remote)
                        Eyebrow(stringResource(R.string.sheet_recent_events))
                        Copy(
                            stringResource(R.string.sheet_queued_body)
                        )
                        s.history.asReversed().forEach { Copy(it) }
                    }
                    Panel.CHECKS -> {
                        Copy(
                            stringResource(R.string.sheet_checks_body)
                        )
                        val results = tv?.results.orEmpty()
                        val done =
                            checks.count {
                                results[it] in listOf("Passed", "Failed", "Unsupported")
                            }
                        LinearProgressIndicator(
                            progress = { done / checks.size.toFloat() },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Eyebrow(pluralStringResource(R.plurals.checks_progress, checks.size, done, checks.size))
                        // Stored results stay English. Choices match by position, not by text.
                        val stored = listOf("Passed", "Failed", "Unsupported")
                        val names =
                            listOf(R.string.checks_pass, R.string.checks_fail, R.string.checks_na)
                                .map { stringResource(it) }
                        checks.forEachIndexed { i, label ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(c.surfaceContainerLow, RoundedCornerShape(18.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.checks_item, i + 1, stringResource(checkRes(label))),
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Copy(stringResource(checkSteps[i]))
                                Choices(names, names.getOrElse(stored.indexOf(results[label])) { "" }) { name ->
                                    val result = stored[names.indexOf(name)]
                                    remote.mark(
                                        label,
                                        if (results[label] == result) "Untested" else result,
                                    )
                                }
                            }
                        }
                        Primary(stringResource(R.string.sheet_review_diagnostics)) { show(Panel.DIAGNOSTICS) }
                    }
                }
            }
        }
    }
}

@Composable
fun Option(label: String, value: Boolean, update: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = update)
    }
}

@Composable
fun Choices(labels: List<String>, value: String, select: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        labels.forEach { label ->
            Action(
                label,
                Modifier.weight(1f),
                background = if (value == label) colors.primary else colors.surfaceVariant,
                tint = if (value == label) colors.onPrimary else colors.onSurface,
            ) {
                select(label)
            }
        }
    }
}

@Composable
private fun Buttons(keys: List<Key>, count: Int, click: (Key) -> Unit) {
    keys.chunked(count).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { key ->
                val tint =
                    when (key) {
                        Key.RED -> Color(0xfffd8888)
                        Key.GREEN -> Color(0xff86edb3)
                        Key.YELLOW -> Color(0xfff2d57e)
                        Key.BLUE -> Color(0xff8dbdff)
                        else -> null
                    }
                val icon = Glyph.entries.firstOrNull { it.name == key.name }
                Action(
                    key.text(),
                    Modifier.weight(1f).height(58.dp),
                    icon,
                    background = tint ?: colors.surfaceVariant,
                    tint = if (tint != null) Color(0xff15222c) else colors.onSurface,
                    shape = RoundedCornerShape(20.dp),
                ) {
                    click(key)
                }
            }
            repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
