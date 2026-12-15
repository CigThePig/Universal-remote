package dev.ross.remote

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
    val title =
        when (panel) {
            Panel.MORE -> "More controls"
            Panel.QUICK -> "Quick access"
            Panel.HELP -> "Connection help"
            Panel.ADVANCED -> "Advanced"
            Panel.PREFERENCES -> "Remote & display"
            Panel.CHECKS -> "Compatibility test"
            Panel.LEGACY -> "Unencrypted connection"
            Panel.TEXT -> "Type on TV"
            Panel.REPAIR -> "Pair again?"
            Panel.FORGET -> "Forget this TV?"
            else -> panel.name.lowercase().replaceFirstChar(Char::uppercase)
        }
    Column(Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(horizontal = 22.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Title(title) }
            Action("Close", icon = Glyph.CLOSE, background = Color.Transparent, click = close)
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
                            "You’ll need to approve Universal Remote again on the TV. Keep the original remote nearby. Your favorites and certificate check are preserved."
                        )
                        Primary("Request approval", s.saved && s.status != Status.CHANGED) {
                            remote.retry(reset = true)
                            close()
                        }
                    }
                    Panel.FORGET -> {
                        Copy(
                            "This removes ${tv?.name}, its pairing and the saved test results from this phone."
                        )
                        Primary("Forget TV") {
                            remote.forget()
                            close()
                        }
                    }
                    Panel.LEGACY -> {
                        Copy(
                            "Port 8001 has no encryption or identity check. Anyone on the network may see button presses and text. Use only on trusted Wi-Fi. A saved token is never sent."
                        )
                        Primary("Use port 8001") {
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
                            "Previous and Next use the channel keys. Playback support depends on the TV app."
                        )
                    }
                    Panel.MORE -> {
                        Buttons(
                            listOf(Key.SOURCE, Key.GUIDE, Key.INFO, Key.MENU, Key.TOOLS, Key.EXIT),
                            3,
                            ::hit,
                        )
                        Buttons(listOf(Key.RED, Key.GREEN, Key.YELLOW, Key.BLUE), 4, ::hit)
                        Eyebrow("Direct input")
                        Buttons(
                            listOf(Key.HDMI, Key.HDMI1, Key.HDMI2, Key.HDMI3, Key.HDMI4, Key.TV),
                            3,
                            ::hit,
                        )
                        Copy(
                            "Some TVs ignore direct inputs. Use Source to select an input on screen."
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
                            Eyebrow("Television")
                            Item(tv.name, "Switch or add TV", Glyph.TV) { remote.devices(); close() }
                        }
                        Eyebrow("Personalize")
                        Item("Quick access", "Lock screen, shortcuts and widget", Glyph.PAD) { show(Panel.QUICK) }
                        Item("Remote & display", "Theme, gestures and phone buttons", Glyph.SETTINGS) { show(Panel.PREFERENCES) }
                        Eyebrow("Support")
                        Item("Connection help", "Pairing and turning on your TV", Glyph.HOME) { show(Panel.HELP) }
                        Item("Advanced", "Compatibility and diagnostics", Glyph.MORE) { show(Panel.ADVANCED) }
                    }
                    Panel.QUICK -> QuickPreferences(s, remote)
                    Panel.HELP -> {
                        Eyebrow("TV won’t turn on?")
                        Copy("Check Settings → General → Network → Expert Settings → Power On with Mobile on the TV. Use the same home Wi-Fi on both devices.")
                        Eyebrow("Asked to approve again?")
                        Copy("On some Samsung TVs, open Settings → General → External Device Manager → Device Connection Manager. Set Access Notification to First Time Only. Check Device List for blocked phones. Each phone needs approval.")
                        Copy("If you lost the remote, try the TV controller or a supported USB keyboard. Menu names vary by model.")
                        Item("Advanced", "Power options and pairing", Glyph.SETTINGS) { show(Panel.ADVANCED) }
                    }
                    Panel.PREFERENCES -> {
                        Eyebrow("Appearance")
                        Choices(Appearance.entries.map { it.name }, p.appearance.name) {
                            remote.options(p.copy(appearance = Appearance.valueOf(it)))
                        }
                        Option("Button vibration", p.haptics) {
                            remote.options(p.copy(haptics = it))
                        }
                        Option("Use phone volume keys", p.volumeKeys) {
                            remote.options(p.copy(volumeKeys = it))
                        }
                        Copy("Volume keys work only while the remote or compact remote is in front and connected. Locked use has its own switch in Quick access.")
                        Eyebrow("Swipe sensitivity")
                        Choices(Sensitivity.entries.map { it.name }, p.sensitivity.name) {
                            remote.options(p.copy(sensitivity = Sensitivity.valueOf(it)))
                        }
                        Copy("Swipes send arrow presses. Fast needs less movement per step.")
                        Eyebrow("Quick button")
                        val options = listOf(Key.SOURCE, Key.GUIDE, Key.EXIT, Key.INFO)
                        Choices(options.map { it.label }, p.shortcut.label) { name ->
                            remote.options(p.copy(shortcut = options.first { it.label == name }))
                        }
                    }
                    Panel.ADVANCED -> {
                        Item("Diagnostics", "Connection details and private export") { show(Panel.DIAGNOSTICS) }
                        if (tv != null && s.saved) {
                            Item("Power options", "Manual screen and wake controls", Glyph.POWER) { show(Panel.POWER) }
                            Item("Compatibility test", "Record what worked on your TV") { show(Panel.CHECKS) }
                            WakeSettings(tv, remote)
                            Item("Pair again", "Request a new approval", Glyph.TV) { show(Panel.REPAIR) }
                            TextButton(onClick = { show(Panel.FORGET) }) { Text("Forget this TV", color = c.error) }
                        }
                    }
                    Panel.DIAGNOSTICS -> {
                        val context = LocalContext.current
                        val version = BuildConfig.VERSION_NAME
                        val revision = BuildConfig.REVISION
                        val os = Build.VERSION.RELEASE
                        val details =
                            listOf(
                                "Network" to s.network,
                                "Connection" to s.status.title,
                                "Television" to tv?.name,
                                "Model" to tv?.model,
                                "Firmware" to tv?.firmware,
                                "Address" to tv?.ip,
                                "Protocol" to s.protocol,
                                "Pairing" to s.auth,
                                "Token support" to tv?.tokenSupport?.toString(),
                                "Connect time" to s.timing?.let { "$it ms" },
                                "Wake MAC" to tv?.mac,
                                "TV network" to tv?.networkType,
                                "Last TV power field" to tv?.reported?.name,
                                "Apps returned" to s.apps?.size?.toString(),
                                "TV keyboard" to if (s.ime) "Active" else "Not reported",
                                "Build" to "$version · $revision",
                                "Android" to os,
                            )
                        Copy(
                            "Export excludes names, addresses, model, firmware, tokens, typed text and app titles."
                        )
                        Primary("Share safe report") {
                            val intent =
                                Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, s.report(version, os, revision))
                            context.startActivity(Intent.createChooser(intent, "Share diagnostics"))
                        }
                        details.forEach { (a, b) ->
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(Modifier.weight(.9f)) { Copy(a) }
                                Text(
                                    b?.takeIf(String::isNotBlank) ?: "Unknown",
                                    Modifier.weight(1.1f),
                                    fontSize = 15.sp,
                                )
                            }
                        }
                        if (s.saved) Details(s, remote)
                        Eyebrow("Recent events")
                        Copy(
                            "Queued means accepted by the phone’s socket. Confirm the effect on your TV."
                        )
                        s.history.asReversed().forEach { Copy(it) }
                    }
                    Panel.CHECKS -> {
                        Copy(
                            "Try each action on the remote, then record what you saw. This checklist sends no commands. Test power last."
                        )
                        val steps =
                            listOf(
                                "Did the TV appear in search?",
                                "Approve and connect.",
                                "Try arrows and OK.",
                                "Try volume and mute.",
                                "Try Home, then Back.",
                                "Try channel up and down with live TV.",
                                "Play or pause a video.",
                                "Open Smart Hub from Apps.",
                                "Launch one TV app directly.",
                                "Send a word to Samsung Internet.",
                                "Try a streaming app search field.",
                                "Leave the app and reopen it.",
                                "Use Power when ready.",
                                "Use Wake TV and wait for reconnection.",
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
                        Eyebrow("$done of ${checks.size} checked")
                        checks.forEachIndexed { i, label ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .background(c.surfaceContainerLow, RoundedCornerShape(18.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("${i+1}. $label", fontWeight = FontWeight.SemiBold)
                                Copy(steps[i])
                                Choices(
                                    listOf("Pass", "Fail", "N/A"),
                                    when (results[label]) {
                                        "Passed" -> "Pass"
                                        "Failed" -> "Fail"
                                        "Unsupported" -> "N/A"
                                        else -> ""
                                    },
                                ) { name ->
                                    val result =
                                        when (name) {
                                            "Pass" -> "Passed"
                                            "Fail" -> "Failed"
                                            else -> "Unsupported"
                                        }
                                    remote.mark(
                                        label,
                                        if (results[label] == result) "Untested" else result,
                                    )
                                }
                            }
                        }
                        Primary("Review diagnostics") { show(Panel.DIAGNOSTICS) }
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
                    key.label,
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
