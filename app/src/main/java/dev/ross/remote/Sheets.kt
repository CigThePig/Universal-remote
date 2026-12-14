package dev.ross.remote

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    val title =
        when (panel) {
            Panel.MORE -> "More controls"
            Panel.CHECKS -> "Compatibility test"
            Panel.LEGACY -> "Unencrypted connection"
            Panel.TEXT -> "Type on TV"
            Panel.FORGET -> "Forget this TV?"
            else -> panel.name.lowercase().replaceFirstChar(Char::uppercase)
        }
    Column(Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(horizontal = 22.dp).imePadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Title(title) }
            Action("Close", icon = Glyph.CLOSE, background = Color.Transparent, click = close)
        }
        key(panel) {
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
                    Panel.POWER ->
                        when {
                            s.live -> {
                                Copy(
                                    "Send the power button to ${tv?.name}? On some models this can switch to Art Mode."
                                )
                                Primary("Send power") {
                                    hit(Key.POWER)
                                    close()
                                }
                            }
                            tv?.mac.isNullOrEmpty() -> {
                                Copy(
                                    "Add the TV’s network address in Settings before trying Wake-on-LAN."
                                )
                                Item("Settings") { show(Panel.SETTINGS) }
                            }
                            else -> {
                                Copy(
                                    "Enable Power On with Mobile in the TV’s network settings if available. Standby support varies by connection and model."
                                )
                                Primary("Send wake packet") {
                                    remote.retry(wake = true)
                                    close()
                                }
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
                            listOf(Key.HDMI, Key.HDMI1, Key.HDMI2, Key.HDMI3, Key.HDMI4),
                            3,
                            ::hit,
                        )
                        Copy(
                            "Some TVs ignore direct inputs. Use Source to select an input on screen."
                        )
                    }
                    Panel.APPS -> {
                        LaunchedEffect(s.live) {
                            if (s.live && s.apps == null && !s.requesting) remote.send(Command.Apps)
                        }
                        if (tv != null && tv.favorites.isNotEmpty()) {
                            Eyebrow("Favorites")
                            tv.favorites.forEach { AppRow(it, true, remote, close) }
                        }
                        Eyebrow("From your TV")
                        if (s.requesting) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else if (s.apps.isNullOrEmpty()) {
                            Copy("No app list returned. Some TVs only let you open apps from Home.")
                            Primary("Open Home", s.live) {
                                hit(Key.HOME)
                                close()
                            }
                        } else {
                            Copy("Tap a star to keep up to six shortcuts.")
                            s.apps
                                .filter { a -> tv?.favorites?.none { it.id == a.id } != false }
                                .forEach { AppRow(it, false, remote, close) }
                        }
                        OutlinedButton(
                            onClick = { remote.send(Command.Apps) },
                            enabled = s.live && !s.requesting,
                        ) {
                            Text("Refresh apps")
                        }
                    }
                    Panel.TEXT -> {
                        var text by remember { mutableStateOf("") }
                        Copy(
                            if (s.ime) "The TV reported a keyboard. Keep the field selected."
                            else
                                "Select a search field on the TV first. Some apps ignore remote text."
                        )
                        Copy("Avoid passwords or personal information.")
                        OutlinedTextField(
                            text,
                            { text = it.take(300) },
                            Modifier.fillMaxWidth(),
                            label = { Text("Text to send") },
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            maxLines = 4,
                        )
                        Primary("Send text", text.isNotEmpty() && s.live) {
                            remote.send(Command.Type(text))
                            text = ""
                            close()
                        }
                    }
                    Panel.SETTINGS -> {
                        Item("Diagnostics", "Connection details and private export") {
                            show(Panel.DIAGNOSTICS)
                        }
                        if (s.saved)
                            Item("Compatibility test", "Record what worked on your TV") {
                                show(Panel.CHECKS)
                            }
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
                        Copy("Volume keys work only while this app is in front and connected.")
                        Eyebrow("Quick button")
                        val options = listOf(Key.SOURCE, Key.GUIDE, Key.EXIT, Key.INFO)
                        Choices(options.map { it.label }, p.shortcut.label) { name ->
                            remote.options(p.copy(shortcut = options.first { it.label == name }))
                        }
                        if (tv != null && s.saved) {
                            Eyebrow("Wake-on-LAN")
                            Copy(
                                "Use the MAC for the TV’s active Wi-Fi or wired connection. Check Power On with Mobile on the TV."
                            )
                            var value by remember(tv.mac) { mutableStateOf(tv.mac) }
                            OutlinedTextField(
                                value,
                                { value = it.take(17) },
                                label = { Text("TV MAC address") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (value != tv.mac)
                                Primary(
                                    "Save address",
                                    value.isBlank() || normalizeMac(value).isNotEmpty(),
                                ) {
                                    remote.mac(value)
                                }
                            Item("Switch or add TV", tv.name, Glyph.TV) {
                                remote.devices()
                                close()
                            }
                            TextButton(onClick = { show(Panel.FORGET) }) {
                                Text("Forget this TV", color = c.error)
                            }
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
                                "Apps returned" to s.apps?.size?.toString(),
                                "TV keyboard" to if (s.ime) "Seen" else "Unknown",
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
                                "Choose a TV app from Apps.",
                                "Send a word to a TV search box.",
                                "Leave the app and reopen it.",
                                "Use Power when ready.",
                                "Use Wake TV and wait for reconnection.",
                            )
                        val results = tv?.results.orEmpty()
                        val done = results.values.count { it != "Untested" }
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
private fun AppRow(app: AppLink, favorite: Boolean, remote: RemoteController, close: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            app.name,
            Modifier.weight(1f)
                .clickable {
                    remote.send(Command.Launch(app))
                    close()
                }
                .padding(vertical = 16.dp),
            fontWeight = FontWeight.Medium,
        )
        Action(
            if (favorite) "Remove ${app.name}" else "Favorite ${app.name}",
            icon = Glyph.STAR,
            tint = if (favorite) colors.primary else colors.outline,
            background = Color.Transparent,
        ) {
            remote.favorite(app)
        }
    }
}

@Composable
private fun Option(label: String, value: Boolean, update: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = update)
    }
}

@Composable
private fun Choices(labels: List<String>, value: String, select: (String) -> Unit) {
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
