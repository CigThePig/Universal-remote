package dev.ross.remote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private val TitleRoute.label get() = when (this) {
    TitleRoute.CATALOG -> R.string.shows_catalog
    TitleRoute.WATCH -> R.string.shows_auto
    TitleRoute.DETAILS -> R.string.shows_details
    TitleRoute.CLASSIC -> R.string.shows_classic
    TitleRoute.PAIRED -> R.string.shows_paired
}

// Ephemeral. Never restore a recording or pending launch on rotation or process restart.
private class Picker {
    var hearing by mutableStateOf<Hearing>(Hearing.Idle)
    var query by mutableStateOf("")
    var selected by mutableStateOf<Show?>(null)
    var sending by mutableStateOf(false)
    var waking by mutableStateOf(false)
    var message by mutableIntStateOf(0)
    var methods by mutableStateOf(false)
    var manual by mutableStateOf<AppLink?>(null)
    var typed by mutableStateOf(false)
    var opened by mutableStateOf<AppLink?>(null)

    val listening get() = hearing is Hearing.Listening || hearing is Hearing.Starting

    fun edit(text: String = "") {
        hearing = Hearing.Idle
        selected = null
        manual = null
        opened = null
        methods = false
        typed = false
        message = 0
        query = text.take(512)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShowSheet(s: State, remote: RemoteController, voice: Boolean, restricted: Boolean, close: () -> Unit) {
    val tv = s.tv ?: return
    val original = remember { tv }
    val ctx = LocalContext.current
    val life = LocalLifecycleOwner.current.lifecycle
    val mic = LocalShowMic.current ?: remember { AndroidShowMic(ctx.applicationContext) }
    val p = remember { Picker() }
    val active = remember { mutableStateOf(true) }
    var audioSession by remember { mutableIntStateOf(0) }
    val index by produceState<ShowIndex?>(null) { value = OfflineCatalog.load(ctx.applicationContext) }
    var route by remember { mutableStateOf(tv.titleRoute ?: TitleRoute.CATALOG) }
    var begin by remember { mutableStateOf(voice) }
    var resumed by remember { mutableStateOf(life.currentState == Lifecycle.State.RESUMED) }
    var permissionPending by remember { mutableStateOf(false) }
    var voiceAttempt by remember { mutableLongStateOf(s.attempt) }
    val locked = restricted || ctx.lockedNow
    val search by key(p.query) { produceState<Search?>(null, index) {
        value = null
        val text = p.query
        if (text.isNotBlank()) {
            delay(90)
            value = withContext(Dispatchers.Default) { index?.find(text) }
        }
    } }
    fun valid(): Boolean {
        val now = remote.state.value
        return active.value && life.currentState == Lifecycle.State.RESUMED && now.permission &&
            !now.setup && now.saved && now.tv?.id == original.id && now.tv.pin == original.pin &&
            if (restricted) now.prefs.locked && now.prefs.lockedShows && now.tv.quickEligible()
            else !ctx.lockedNow
    }
    fun stopVoice() {
        begin = false
        audioSession++
        mic.cancel()
        p.hearing = Hearing.Idle
    }
    fun dismiss() {
        active.value = false
        stopVoice()
        close()
    }
    DisposableEffect(mic, life) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> {
                    resumed = false
                    stopVoice()
                    p.waking = false
                }
                Lifecycle.Event.ON_STOP -> dismiss()
                else -> Unit
            }
        }
        life.addObserver(observer)
        onDispose {
            active.value = false
            mic.cancel()
            life.removeObserver(observer)
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionPending = false
        if (granted) begin = true else p.hearing = Hearing.Problem(R.string.shows_denied)
    }
    LaunchedEffect(begin, resumed) {
        if (!begin || !resumed || permissionPending) return@LaunchedEffect
        begin = false
        if (!valid()) return@LaunchedEffect
        if (!tv.quickEligible() || locked && tv.titleRoute == null) return@LaunchedEffect
        if (!mic.supported) {
            p.hearing = Hearing.Problem(R.string.shows_no_engine)
        } else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
            mic is AndroidShowMic) {
            if (locked) p.hearing = Hearing.Problem(R.string.shows_unlock)
            else {
                permissionPending = true
                permission.launch(Manifest.permission.RECORD_AUDIO)
            }
        } else {
            voiceAttempt = remote.state.value.attempt
            val epoch = ++audioSession
            mic.listen { if (epoch == audioSession && valid()) p.hearing = it }
        }
    }
    LaunchedEffect(p.listening) {
        if (p.listening) {
            delay(15000)
            stopVoice()
            p.hearing = Hearing.Problem(R.string.shows_no_match)
        }
    }
    LaunchedEffect(s.attempt, s.live, s.tv?.pin) {
        if (tv.id != original.id || tv.pin != original.pin ||
            (!s.live && p.sending) || (!p.waking && s.attempt != voiceAttempt && p.listening)) dismiss()
    }

    fun send(show: Show, method: TitleRoute) {
        if (!valid() || p.sending || p.waking) return
        val state = remote.state.value
        p.methods = false
        p.selected = show
        route = method
        if (restricted && method != state.tv?.titleRoute) {
            p.message = R.string.shows_setup
            return
        }
        if (!state.live) {
            if (!locked && powerChoice(state) == PowerAction.WAKE) {
                p.waking = true
                remote.retry(wake = true)
            } else p.message = R.string.shows_disconnected
            return
        }
        if (state.tv?.titleRoute != method) remote.titleMethod(original, method)
        p.sending = true
        p.message = 0
        val ok = remote.showRequest(original, state.attempt, NetflixRequest(show.id, method)) { reply ->
            p.sending = false
            p.message = when {
                method == TitleRoute.PAIRED -> R.string.shows_queued
                reply.response != null && reply.response in 200..299 -> R.string.shows_sent
                reply.response == null && reply.transmitted -> R.string.shows_unsure
                else -> R.string.shows_failed
            }
        }
        if (!ok) {
            p.sending = false
            p.message = R.string.shows_busy
        }
    }
    // A deliberate Wake & play tap lasts only while this sheet and TV remain in front.
    LaunchedEffect(p.waking) {
        if (p.waking) {
            val connected = withTimeoutOrNull(32000) {
                remote.state.first { it.live || it.status in setOf(Status.AUTH, Status.CHANGED, Status.UNREACHABLE, Status.UNSUPPORTED) }.takeIf { it.live }
            }
            if (connected != null) delay(1800)
            if (p.waking && valid()) {
                p.waking = false
                val now = remote.state.value
                if (connected != null && now.live && now.attempt == connected.attempt)
                    p.selected?.let { send(it, route) }
                else p.message = R.string.shows_disconnected
            }
        }
    }
    fun open(app: AppLink) {
        if (!valid() || !remote.state.value.live || remote.state.value.busy) return
        val installed = (s.apps.orEmpty() + tv.favorites).firstOrNull {
            it.name.equals(app.name, true) || (app == catalog.first() && dialName(it.id) == "Netflix")
        }
        remote.launchApp(installed ?: app)
        p.opened = app
    }
    val final = p.hearing as? Hearing.Final
    LaunchedEffect(final, index) {
        val result = final ?: return@LaunchedEffect
        val library = index ?: return@LaunchedEffect
        if (!valid() || voiceAttempt != remote.state.value.attempt) {
            p.hearing = Hearing.Problem(R.string.shows_disconnected)
            return@LaunchedEffect
        }
        when (val action = spoken(result.words.first())) {
            Spoken.Cancel -> dismiss()
            Spoken.Incomplete -> p.hearing = Hearing.Problem(R.string.shows_no_match)
            is Spoken.Title -> {
                val exact = withContext(Dispatchers.Default) {
                    autoMatch(library, action, result.words.drop(1), result.confidence)
                }
                if (!valid() || voiceAttempt != remote.state.value.attempt || p.hearing != result) return@LaunchedEffect
                p.edit(action.text)
                if (action.app != catalog.first()) p.manual = action.app
                else if (exact != null && tv.quickEligible()) {
                    p.selected = exact
                    if (tv.titleRoute != null && s.live && s.attempt == voiceAttempt) send(exact, tv.titleRoute)
                }
            }
            is Spoken.Open -> {
                p.edit()
                if (s.live) open(action.app) else p.hearing = Hearing.Problem(R.string.shows_disconnected)
            }
            is Spoken.Press -> {
                if (s.live && remote.enqueue(Command.Button(action.key))) dismiss()
                else p.hearing = Hearing.Problem(R.string.shows_disconnected)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = ::dismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        containerColor = colors.surface, contentColor = colors.onSurface,
    ) {
        val focus = LocalFocusManager.current
        val scroll = rememberScrollState()
        LaunchedEffect(p.selected, p.methods, p.manual) {
            if (p.selected != null || p.manual != null) focus.clearFocus()
            scroll.scrollTo(0)
        }
        val picked = p.selected
        val busy = p.waking || p.sending
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(scroll)
            .padding(start = 22.dp, end = 22.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow(p.manual?.name ?: p.opened?.name ?: "Netflix")
                    Title(stringResource(when {
                        p.methods -> R.string.shows_methods
                        p.manual != null -> R.string.shows_search
                        picked != null -> R.string.shows_destination
                        else -> R.string.shows_find
                    }))
                }
                Action(stringResource(R.string.ui_close), icon = Glyph.CLOSE) { dismiss() }
            }
            when {
                !tv.quickEligible() -> Copy(stringResource(R.string.shows_only_paired))
                locked && tv.titleRoute == null -> Copy(stringResource(R.string.shows_setup))
                p.methods && !locked -> {
                    TitleRoute.entries.forEach { method ->
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                            .background(if (method == route) colors.secondaryContainer else colors.surfaceContainerLow)
                            .clickable { route = method }.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(method == route, { route = method })
                            Text(stringResource(method.label), fontWeight = FontWeight.Medium)
                        }
                    }
                    Copy(stringResource(R.string.shows_save_method))
                    Copy(stringResource(if (route == TitleRoute.PAIRED) R.string.shows_paired_intro else R.string.shows_wifi))
                    if (picked != null) Primary(stringResource(R.string.shows_go)) { send(picked, route) }
                    else TextButton(onClick = { p.methods = false }) { Text(stringResource(R.string.shows_back)) }
                    if (tv.titleRoute != null) TextButton(onClick = {
                        if (valid()) remote.titleMethod(original, null)
                        p.methods = false
                    }) { Text(stringResource(R.string.shows_reset)) }
                }
                p.manual != null -> {
                    val app = checkNotNull(p.manual)
                    Title(p.query)
                    Copy(stringResource(if (app == catalog.first()) R.string.shows_search_help else R.string.shows_app_help, app.name))
                    OutlinedButton({ open(app) }, Modifier.fillMaxWidth(), enabled = s.live && !s.busy) {
                        Text(stringResource(R.string.shows_open, app.name))
                    }
                    if (p.opened != null && s.appMessage.isNotBlank()) Copy(s.appMessage)
                    Navigation(s.live) { if (valid()) remote.send(Command.Button(it)) }
                    if (!locked) Primary(stringResource(R.string.shows_type, p.query), s.live && !s.busy) {
                        if (valid()) p.typed = remote.enqueue(Command.Type(p.query))
                    }
                    if (p.typed) Copy(stringResource(R.string.shows_type_sent))
                    TextButton(onClick = { p.edit(p.query) }) { Text(stringResource(R.string.shows_back)) }
                }
                picked != null -> {
                    ShowCard(picked)
                    if (busy) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Copy(stringResource(if (p.waking) R.string.shows_waking else R.string.shows_sending, tv.name))
                    } else {
                        if (p.message != 0) {
                            Text(stringResource(p.message, tv.name),
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                fontWeight = FontWeight.Medium, color = colors.primary)
                            if (p.message in listOf(R.string.shows_sent, R.string.shows_queued, R.string.shows_unsure)) {
                                Copy(stringResource(R.string.shows_profile))
                                Navigation(s.live) { if (valid()) remote.send(Command.Button(it)) }
                            }
                        } else if (tv.titleRoute != route) {
                            Copy(stringResource(if (route == TitleRoute.PAIRED) R.string.shows_paired_intro else R.string.shows_wifi))
                        }
                        Primary(stringResource(when {
                            !s.live -> R.string.shows_wake
                            p.message != 0 -> R.string.shows_resend
                            route == TitleRoute.CATALOG || route == TitleRoute.WATCH -> R.string.shows_first
                            else -> R.string.shows_send
                        }), !s.busy && (s.live || (!locked && powerChoice(s) == PowerAction.WAKE))) { send(picked, route) }
                        if (!locked) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { p.methods = true }) {
                                Text(stringResource(if (p.message == 0) R.string.shows_methods else R.string.shows_try))
                            }
                            TextButton(onClick = { p.query = picked.title; p.manual = catalog.first() }) {
                                Text(stringResource(R.string.shows_search))
                            }
                        }
                        TextButton(onClick = { p.edit(p.query) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text(stringResource(R.string.shows_back))
                        }
                    }
                }
                else -> {
                    if (p.opened != null) Copy(s.appMessage.ifBlank { stringResource(R.string.shows_opening, p.opened!!.name) })
                    if (p.query.isBlank() && p.opened == null) VoiceHero(p.hearing)
                    val problem = p.hearing as? Hearing.Problem
                    if (problem != null) {
                        val needsUnlock = locked && problem.message != R.string.shows_no_match
                        Copy(stringResource(if (needsUnlock) R.string.shows_unlock else problem.message))
                        if (!locked && problem.message == R.string.shows_language && mic is AndroidShowMic &&
                            android.os.Build.VERSION.SDK_INT >= 33) TextButton(onClick = {
                            if (valid()) p.hearing = Hearing.Problem(
                                if (mic.requestEnglish()) R.string.shows_download_requested else R.string.shows_language
                            )
                        }) { Text(stringResource(R.string.shows_download)) }
                        if (!locked && problem.message == R.string.shows_denied) TextButton(onClick = {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${ctx.packageName}".toUri()))
                        }) { Text(stringResource(R.string.shows_permission)) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (!locked) OutlinedTextField(
                            value = p.query, onValueChange = { stopVoice(); p.edit(it) },
                            singleLine = true, placeholder = { Text(stringResource(R.string.shows_input), maxLines = 1) },
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.weight(1f).onFocusChanged { if (it.isFocused) stopVoice() },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                            leadingIcon = { IconLine(Glyph.FIND, 21.dp, colors.onSurfaceVariant) },
                            trailingIcon = if (p.query.isEmpty()) null else ({
                                val clearLabel = stringResource(R.string.shows_clear)
                                IconButton(onClick = { p.edit() }, modifier = Modifier.semantics { contentDescription = clearLabel }) {
                                    IconLine(Glyph.CLOSE, 19.dp)
                                }
                            })
                        ) else Text(p.query, Modifier.weight(1f))
                        if (mic.supported) Action(stringResource(if (p.listening) R.string.shows_stop else R.string.shows_speak),
                            Modifier.size(56.dp), if (p.listening) Glyph.STOP else Glyph.MIC,
                            background = colors.primary, tint = colors.onPrimary) {
                            focus.clearFocus()
                            if (p.listening) stopVoice() else { p.edit(); begin = true }
                        }
                    }
                    if (p.query.isNotBlank()) {
                        Results(search, p.query, locked, { show ->
                            focus.clearFocus()
                            p.selected = show
                            if (tv.titleRoute == route && s.live) send(show, route)
                        }) { p.manual = catalog.first() }
                    } else if (!p.listening) Copy(stringResource(R.string.shows_how))
                    if (!locked && tv.titleRoute != null && !p.listening && p.query.isBlank())
                        TextButton(onClick = { p.methods = true }) { Text(stringResource(R.string.shows_methods)) }
                }
            }
        }
    }
}

@Composable
private fun VoiceHero(state: Hearing) {
    val input = state as? Hearing.Listening
    val level by animateFloatAsState(input?.volume ?: 0f)
    val c = colors
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.fillMaxWidth().height(82.dp)) {
            val middle = size.width / 2
            val span = minOf(size.width / 36f, 9.dp.toPx())
            val stroke = span * .52f
            val profile = listOf(.46f,.69f,.97f,.64f,.29f,.55f,.76f,.52f,.27f,.34f,.49f,.31f,.17f,.26f,.14f,.08f)
            for (i in -15..15) {
                val x = middle + i * span
                val amp = profile[kotlin.math.abs(i)] * (if (input == null) .5f else .65f + level * .35f)
                val height = size.height * amp
                drawRoundRect(c.primary.copy(.35f + amp * .65f),
                    androidx.compose.ui.geometry.Offset(x - stroke / 2, center.y - height / 2),
                    androidx.compose.ui.geometry.Size(stroke, height), androidx.compose.ui.geometry.CornerRadius(stroke / 2))
            }
        }
        Text(input?.words?.takeIf { it.isNotBlank() } ?: stringResource(when (state) {
            is Hearing.Starting -> R.string.shows_starting
            is Hearing.Listening -> R.string.shows_listening
            is Hearing.Final -> R.string.shows_matching
            else -> R.string.shows_prompt
        }), fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 25.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (input != null) Text(stringResource(R.string.shows_example), fontSize = 14.sp, color = c.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun ShowCard(show: Show) {
    val c = colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.linearGradient(listOf(c.secondaryContainer, c.surfaceContainerLow))).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(52.dp).background(c.primary, CircleShape), contentAlignment = Alignment.Center) {
            IconLine(Glyph.PLAY, 24.dp, c.onPrimary)
        }
        Column {
            Text(show.title, fontWeight = FontWeight.SemiBold, fontSize = 21.sp, lineHeight = 26.sp)
            Copy(show.detail)
        }
    }
}

@Composable
private fun Results(search: Search?, query: String, locked: Boolean, select: (Show) -> Unit, manual: () -> Unit) {
    when {
        search == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        search.invalidLink -> Copy(stringResource(R.string.shows_bad_link))
        else -> {
            if (search.items.isEmpty()) Copy(stringResource(R.string.shows_none))
            else {
                Eyebrow(stringResource(R.string.shows_matched))
                Column(Modifier.clip(RoundedCornerShape(22.dp)).background(colors.surfaceContainerLow)) {
                    search.items.forEachIndexed { i, show ->
                        if (i != 0) HorizontalDivider(Modifier.padding(start = 56.dp), color = colors.outline.copy(.17f))
                        Row(Modifier.fillMaxWidth().clickable { select(show) }.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(15.dp)) {
                            IconLine(if (show == search.exact) Glyph.PLAY else Glyph.TV, 22.dp, colors.primary)
                            Column(Modifier.weight(1f)) {
                                Text(show.title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                                val duplicate = search.items.count { it.key == show.key && it.detail == show.detail } > 1
                                Text(show.detail + if (duplicate) "  ·  #${show.id}" else "",
                                    color = colors.onSurfaceVariant, fontSize = 14.sp)
                            }
                            IconLine(Glyph.RIGHT, 18.dp, colors.onSurfaceVariant)
                        }
                    }
                }
            }
            if (!locked && query.length <= 140 && !query.contains("://")) TextButton(onClick = manual) {
                Text(stringResource(R.string.shows_search))
            }
            Text(stringResource(R.string.shows_index), fontSize = 13.sp, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun Navigation(enabled: Boolean, send: (Key) -> Unit) {
    if (!enabled) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Key.LEFT, Key.UP, Key.ENTER, Key.DOWN, Key.RIGHT).forEach { key ->
            Action(key.text(), Modifier.weight(1f).height(52.dp),
                if (key == Key.ENTER) null else Glyph.valueOf(key.name),
                background = if (key == Key.ENTER) colors.secondaryContainer else colors.surfaceContainerLow) { send(key) }
        }
    }
}
