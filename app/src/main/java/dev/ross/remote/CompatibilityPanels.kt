package dev.ross.remote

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
    var tab by rememberSaveable { mutableStateOf("On TV") }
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
    Item("Open Smart Hub", "Show Home on the TV", Glyph.HOME) {
        remote.send(Command.Button(Key.HOME))
        close()
    }
    if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (s.appMessage.isNotEmpty()) Hint(s.appMessage)
    if (tv.favorites.isNotEmpty()) {
        Eyebrow("Favorites")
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
        Box(Modifier.weight(1f)) { Choices(listOf("On TV", "Catalog"), tab) { tab = it } }
        TextButton(onClick = { managing = !managing; tab="On TV"; remote.clearAppMessage() }) {
            Text(if (managing) "Done" else "Manage")
        }
    }
    if (managing) {
        Copy("Pick an app to change launch options or reorder favorites.")
        TextButton(onClick = { tab = "Add ID" }) { Text("Add by ID") }
    }
    if (tab == "Add ID") {
        Copy(
            "Enter a Samsung app ID for this TV. Open its launch options to test it or save it as a favorite."
        )
        OutlinedTextField(
            custom,
            { custom = it.take(96) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("App ID") },
        )
        OutlinedTextField(
            alias,
            { alias = it.take(35) },
            Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Shortcut name (optional)") },
        )
        Primary("Launch options", validAppId(custom)) {
            choose(AppLink(custom, alias.ifBlank { custom }))
        }
        return
    }
    val installed = s.apps.orEmpty()
    if (tab == "Catalog") Copy("Candidate IDs only. Availability depends on your TV and region.")
    else {
        if (s.requesting) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            s.listingTimedOut -> Copy("No new list arrived. Try Catalog or Smart Hub.")
            s.apps?.isEmpty() == true ->
                Copy("The TV returned an empty list. Try Catalog or Smart Hub.")
            s.requesting -> Copy("Requesting the TV’s app list…")
            else -> Copy("Tap to open. Star up to six favorites.")
        }
    }
    val list = if (tab == "Catalog") catalog else installed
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
                        if (installed.any { it.id == app.id }) "TV listed" else "Unverified ID",
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            Action(
                if (favorite) "Remove ${app.name}" else "Favorite ${app.name}",
                icon = Glyph.STAR,
                background = if (favorite) colors.primary else colors.surfaceContainerLow,
                tint = if (favorite) colors.onPrimary else colors.onSurfaceVariant,
            ) {
                remote.favorite(app)
            }
        }
    }
    if (limit < list.size) TextButton(onClick = { limit += 16 }) { Text("Show more") }
    if (tab == "On TV")
        OutlinedButton(onClick = { remote.send(Command.Apps) }, enabled = s.live && !s.requesting) {
            Text("Refresh apps")
        }
}

@Composable
fun LaunchOptions(app: AppLink, s: State, remote: RemoteController, back: () -> Unit) {
    val tv = s.tv ?: return
    var method by rememberSaveable { mutableStateOf(tv.preferred(app)) }
    val favorite = tv.favorites.any { it.id == app.id }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Action("Apps list", icon = Glyph.LEFT, click = back)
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
            if (favorite) "Remove favorite" else "Save favorite",
            icon = Glyph.STAR,
            tint = if (favorite) colors.onPrimary else colors.onSurface,
            background = if (favorite) colors.primary else colors.surfaceVariant,
        ) {
            remote.favorite(app)
        }
    }
    if (favorite && tv.favorites.firstOrNull()?.id != app.id)
        TextButton(onClick = { remote.promote(app) }) { Text("Move to first shortcut") }
    Eyebrow("Launch method")
    val ws = listOf(Method.DEEP, Method.NATIVE)
    val http = buildList {
        if (!tv.plain && tv.pin.isNotEmpty()) add(Method.SECURE)
        add(Method.LOCAL)
        if (dialName(app.id) != null) add(Method.DIAL)
    }
    listOf(ws, http).forEach { row ->
        Choices(row.map { it.title }, method.title) { title ->
            if (!s.busy) {
                method = row.first { it.title == title }
                remote.clearAppMessage()
            }
        }
    }
    Copy(
        when (method) {
            Method.SECURE -> "Use the paired TV’s pinned HTTPS service on port 8002."
            Method.LOCAL ->
                "Use local HTTP on port 8001. The app ID is unencrypted. No pairing token is sent."
            Method.DIAL ->
                "Use DIAL on port 8080. The app name is unencrypted. No pairing token is sent."
            else ->
                "Use the paired remote connection. If nothing happens, try another method yourself."
        }
    )
    if (!s.live) Hint("Disconnected. Reconnect before launching.")
    if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (s.appMessage.isNotEmpty()) Hint(s.appMessage)
    Primary("Launch app", s.live && !s.busy) { remote.application(app, method) }
    if (method in http)
        OutlinedButton(
            onClick = { remote.application(app, method, false) },
            enabled = s.live && !s.busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("Check state only")
        }
    OutlinedButton(onClick = { remote.rememberRoute(app,method); back() }) {
        Text("Use this method for this app")
    }
    if (tv.routes.containsKey(app.id)) TextButton(onClick = { remote.rememberRoute(app,null); back() }) { Text("Restore automatic choice") }
    Copy("Only save a method if you saw the app open on your TV.")
}

@Composable
fun TextPanel(s: State, remote: RemoteController) {
    // Survives rotation. Leaving the panel or a disconnect still clears the draft.
    var value by rememberSaveable(s.live) { mutableStateOf("") }
    var finish by rememberSaveable { mutableStateOf(true) }
    Hint(
        if (s.ime) "TV keyboard detected. Keep the field focused."
        else "No active TV keyboard reported."
    )
    Copy(
        "Select a field in Samsung Internet first. Some streaming apps use their own keyboard and only accept arrows and OK."
    )
    OutlinedTextField(
        value,
        { if (it.length <= 300) value = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Text to send") },
        maxLines = 4,
        minLines = 2,
        enabled = s.live,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = { value = "" }, enabled = value.isNotEmpty()) { Text("Clear draft") }
        TextButton(
            onClick = {
                value = value.dropLast(if (value.lastOrNull()?.isLowSurrogate() == true) 2 else 1)
            },
            enabled = value.isNotEmpty(),
        ) {
            Text("Backspace draft")
        }
    }
    Option("Finish TV input after sending", finish) { finish = it }
    Copy(
        if (finish) "Ends the TV input session. Use Enter separately if needed."
        else "Sends text without closing the TV keyboard."
    )
    Primary("Send text", value.isNotEmpty() && s.live) {
        remote.send(Command.Type(value, finish))
        value = ""
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Action("Finish input", Modifier.weight(1f)) { remote.send(Command.Finish) }
        Action("Enter / OK", Modifier.weight(1f)) { remote.send(Command.Button(Key.ENTER)) }
    }
    Copy(
        "Use Android’s paste menu to paste. Avoid sensitive text. The draft clears when you leave this panel."
    )
}

private const val wakeHelp =
    "On a 2018 Samsung, check Settings → General → Network → Expert Settings → Power On with Mobile. Menu names vary."

@Composable
fun PowerPanel(s: State, remote: RemoteController, close: () -> Unit, settings: () -> Unit) {
    val tv = s.tv ?: return
    if (s.live) {
        if (s.displayHint.isNotEmpty()) Hint(s.displayHint)
        Copy("Connected to the remote service. The screen can still be off.")
        Primary(if (s.wakeGuard) "Waiting for startup…" else "Screen on", !s.wakeGuard) {
            remote.screenOn()
            close()
        }
        Copy(
            "Screen on sends a single on-only command. The power toggle can switch an already awake TV off."
        )
        OutlinedButton(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            onClick = {
                remote.send(Command.Button(Key.POWER))
                close()
            },
            enabled = !s.wakeGuard,
        ) {
            Text("Send power toggle", color = colors.error)
        }
    } else if (s.status in listOf(Status.WAKE, Status.STARTING, Status.PAIR)) {
        Hint("Waiting for a connection. No second wake request is needed.")
    } else if (!s.saved || s.status == Status.CHANGED) {
        Copy("Connect and approve this TV first. Check its identity before trying to wake it.")
    } else {
        Copy(wakeHelp)
        if (tv.mac.isEmpty()) Copy("Set the active TV MAC address in Settings first.")
        else {
            Hint(
                "Wake via ${tv.networkType.ifBlank { "local network" }} · ${if(tv.manualMac)"manual address" else "detected address"}"
            )
            Copy(
                "Sends local wake packets, then requests Screen on once after reconnection. Give the TV up to a minute."
            )
            Primary("Wake TV") {
                remote.retry(wake = true)
                close()
            }
        }
        Item("Wake settings", "Check the TV’s network address", Glyph.SETTINGS, settings)
    }
}

@Composable
fun WakeSettings(tv: Tv, remote: RemoteController) {
    Eyebrow("Wake-on-LAN")
    Copy(wakeHelp)
    Copy(
        "Use the MAC of the active connection. Wi-Fi and Ethernet can have different addresses. Deep standby or Wi-Fi isolation may block wake."
    )
    if (tv.wifiMac.isNotEmpty()) Copy("Wi-Fi  ·  ${tv.wifiMac}")
    if (tv.wiredMac.isNotEmpty()) Copy("Ethernet  ·  ${tv.wiredMac}")
    var address by rememberSaveable(tv.mac, tv.manualMac) { mutableStateOf(tv.mac) }
    OutlinedTextField(
        address,
        { if (it.length <= 17) address = it },
        label = { Text(if (tv.manualMac) "Manual MAC" else "Wake MAC") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (address != tv.mac)
        Primary("Save override", normalizeMac(address).isNotBlank()) { remote.mac(address) }
    if (tv.manualMac) TextButton(onClick = { remote.mac("") }) { Text("Use detected address") }
}

@Composable
fun Details(s: State, remote: RemoteController) {
    val tv = s.tv ?: return
    Eyebrow("TV capabilities")
    Copy(
        "Observed means a response was received on this TV. A missing or late response stays unknown."
    )
    Feature.entries.forEach { feature ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(feature.label, Modifier.weight(1f))
            Text(
                if (feature in tv.evidence) "Observed" else "Unknown",
                color = if (feature in tv.evidence) colors.primary else colors.onSurfaceVariant,
            )
        }
    }
    Copy(
        "Refresh uses the local TV information service. Audio reads volume and mute via unencrypted local UPnP on port 9197."
    )
    if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(
            onClick = remote::refreshInfo,
            enabled = s.live && !s.busy,
            modifier = Modifier.weight(1f),
        ) {
            Text("Refresh TV")
        }
        OutlinedButton(
            onClick = remote::readAudio,
            enabled = s.live && !s.busy,
            modifier = Modifier.weight(1f),
        ) {
            Text("Read audio")
        }
    }
    s.audio?.let { audio ->
        Hint(
            "Volume  ${audio.volume ?: "unknown"}     Mute  ${when(audio.muted){true->"on"
 false->"off"
 else->"unknown"}}"
        )
    }
    TextButton(onClick = remote::resetEvidence, enabled = !s.busy) {
        Text("Clear observed capabilities")
    }
}
