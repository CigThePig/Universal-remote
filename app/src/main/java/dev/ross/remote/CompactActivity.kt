package dev.ross.remote

import androidx.compose.ui.res.stringResource
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class TvShortcut : LockedRemoteActivity()

open class LockedRemoteActivity : CompactActivity()

internal data class Press(val key: Key, val count: Int)

open class CompactActivity : ComponentActivity() {
    private var attached = false
    // The TV can reconnect while Android still owns input during the wake transition.
    private var focused by mutableStateOf(false)
    private var lastVolume = 0L
    private val held = mutableSetOf<Int>()
    private var feedback by mutableStateOf<Press?>(null)
    private fun allowedEntry(p: Preferences) = when (this) {
        is TvShortcut -> p.locked && p.shortcutIcon
        is LockedRemoteActivity -> p.locked
        else -> !lockedNow
    }

    private fun dispatch(cmd: Command) {
        if (cmd is Command.Button && session.remote.enqueue(cmd)) {
            val last = feedback
            feedback = Press(cmd.key, if (last?.key == cmd.key) last.count + 1 else 1)
        }
    }

    // Every control re-checks consent, the shown TV and the lock state at tap time.
    // The question dialog holds window focus, so it counts while it is showing.
    private fun controlsAllowed(power: Boolean, shown: String?): Boolean {
        val now = session.remote.state.value
        return !isFinishing && attached && (hasWindowFocus() || now.confirmPower) &&
            allowedEntry(now.prefs) && localAllowed() && !now.setup && now.saved && now.tv?.id == shown && now.tv?.quickEligible() == true &&
            (now.prefs.locked || !lockedNow) && (!power || now.prefs.lockedPower)
    }

    // Unlocked, follow the app's volume key setting. Locked, require the separate opt-in.
    private fun useVolume(keyCode: Int): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN)
            return false
        val s = session.remote.state.value
        val enabled =
            if (lockedNow) s.prefs.locked && s.prefs.lockedVolumeKeys else s.prefs.volumeKeys
        return enabled && hasWindowFocus() && s.live && controlsAllowed(false, s.tv?.id)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (event.repeatCount == 0) {
            held.remove(keyCode)
            if (!useVolume(keyCode)) return super.onKeyDown(keyCode, event)
            held.add(keyCode)
        }
        if (keyCode !in held) return super.onKeyDown(keyCode, event)
        if (useVolume(keyCode) && (event.repeatCount == 0 || event.eventTime - lastVolume >= 145)) {
            lastVolume = event.eventTime
            if (event.repeatCount == 0 && session.remote.state.value.prefs.haptics)
                window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            dispatch(Command.Button(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) Key.VOLUP else Key.VOLDOWN))
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        held.remove(keyCode) || super.onKeyUp(keyCode, event)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused = hasFocus
        if (!hasFocus) held.clear()
    }

    @Suppress("DEPRECATION")
    private fun configure(allowed: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(allowed)
        else if (allowed) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initial = session.remote.state.value
        if (!allowedEntry(initial.prefs)) {
            configure(false)
            finish()
            return
        }
        configure(this is LockedRemoteActivity)
        setContent {
            val remote = session.remote
            val s by remote.state.collectAsStateWithLifecycle()
            LaunchedEffect(s.prefs, s.tv?.id, s.setup) {
                if (!allowedEntry(s.prefs) || s.setup || s.tv?.id != initial.tv?.id) finish()
            }
            LaunchedEffect(feedback) { delay(900); feedback = null }
            val dark = when(s.prefs.appearance) {
                Appearance.System -> isSystemInDarkTheme()
                Appearance.Dark -> true
                Appearance.Light -> false
            }
            val view = LocalView.current
            SideEffect {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            BackHandler(enabled = !s.confirmPower) { finish() }
            MaterialTheme(colorScheme = if (dark) midnight else pearl) {
                CompositionLocalProvider(
                    LocalHaptics provides s.prefs.haptics,
                    LocalContentColor provides colors.onSurface,
                ) {
                    var shows by remember { mutableStateOf(false) }
                    val overLock = this@CompactActivity is LockedRemoteActivity
                    val eligible = !overLock || (s.prefs.locked && s.prefs.lockedShows)
                    Compact(s, remote, { finish() }, feedback, focused, ::dispatch,
                        openShows = if (!eligible) null else ({ if (controlsAllowed(false, initial.tv?.id)) shows = true })
                    ) { controlsAllowed(it, initial.tv?.id) }
                    if (shows && eligible) ShowSheet(s, remote, true, overLock) { shows = false }
                    LaunchedEffect(eligible) { if (!eligible) shows = false }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val s = session.remote.state.value
        if (isFinishing || !allowedEntry(s.prefs) || !s.saved || s.tv?.quickEligible() != true || s.setup || !localAllowed()) {
            finish()
            return
        }
        attached = true
        focused = hasWindowFocus()
        session.acquire(this)
        session.remote.systemEvent(if (this is TvShortcut) "TV Quick opened" else when (intent.action) {
            "tile" -> "Tile opened"
            "widget" -> "Widget opened"
            "notification" -> "Notification opened"
            else -> "Compact remote opened"
        })
    }

    override fun onStop() {
        if (attached) session.release(this)
        attached = false
        focused = false
        feedback = null
        held.clear()
        super.onStop()
    }
}

@Composable
internal fun PowerQuestion(s: State, remote: RemoteController, allowed: () -> Boolean = { true }) {
    if (s.confirmPower && s.live) {
        AlertDialog(
            onDismissRequest = remote::dismissPower,
            title = { Text(stringResource(R.string.compact_turn_off_title)) },
            text = { Text(stringResource(R.string.compact_turn_off_body)) },
            confirmButton = {
                // Check consent while the question is still showing. The compact check
                // reads confirmPower because the dialog holds window focus.
                Button(onClick = {
                    val ok = allowed()
                    remote.dismissPower()
                    if (ok) remote.send(Command.Button(Key.POWER))
                }) { Text(stringResource(R.string.compact_turn_off)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    val ok = allowed()
                    remote.dismissPower()
                    if (ok) remote.screenOn()
                }) { Text(stringResource(R.string.compact_turn_on)) }
            }
        )
    }
}

@Composable
internal fun Compact(
    s: State, remote: RemoteController, close: () -> Unit, feedback: Press?,
    focused: Boolean, send: (Command) -> Unit, openShows: (() -> Unit)? = null, allowed: (Boolean) -> Boolean
) {
    val c = colors
    val ready = s.live && focused
    fun press(command: Command) {
        if (ready && allowed(false)) send(command)
    }
    fun hit(key: Key) = press(Command.Button(key))
    val surface = Brush.verticalGradient(listOf(c.surface, c.background, c.secondaryContainer.copy(.55f)))
    BoxWithConstraints(Modifier.fillMaxSize().background(c.background).background(surface)
        .safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
        val scroll = rememberScrollState()
        var expanded by rememberSaveable { mutableStateOf(maxHeight >= 560.dp) }
        // On the short layout the unused upper area becomes a quiet, non-interactive
        // extension of the TV mark. Keep it out of the controls and accessibility tree.
        if (maxHeight > 490.dp) {
            androidx.compose.animation.AnimatedVisibility(!expanded, Modifier.align(Alignment.TopCenter),
                enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                Box(Modifier.height((maxHeight - 335.dp).coerceAtLeast(100.dp)).fillMaxWidth(),
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        val radius = size.minDimension * .29f
                        drawCircle(Brush.radialGradient(listOf(c.primary.copy(.11f), Color.Transparent),
                            radius = radius * 1.85f), radius * 1.85f)
                        for (i in 1..3) drawCircle(c.primary.copy(.15f / i), radius * (.56f + .32f * i),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    }
                    IconLine(Glyph.TV, 56.dp, c.primary.copy(.65f))
                }
            }
        }
        val diameter = minOf(270.dp, maxWidth - 62.dp, (maxHeight - 365.dp).coerceAtLeast(204.dp))
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().verticalScroll(scroll)
            .padding(horizontal = 22.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.tv_remote), fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(8.dp).background(if (ready) c.primary else c.outline, CircleShape))
                        Text(stringResource(when {
                            s.checkingPower -> R.string.ui_checking_tv
                            s.wakeGuard -> R.string.ui_starting_tv
                            s.recentPowerOff -> R.string.ui_power_requested
                            ready -> R.string.compact_ready
                            s.live -> R.string.compact_preparing
                            else -> s.status.res
                        }), color = if (ready) c.primary else c.onSurfaceVariant)
                    }
                }
                if (s.prefs.lockedPower) {
                    Action(stringResource(R.string.key_power), icon=Glyph.POWER,
                        background=c.error.copy(.12f), tint=c.error) { if (allowed(true)) remote.power() }
                    Spacer(Modifier.width(12.dp))
                }
                Action(stringResource(R.string.compact_close), icon=Glyph.CLOSE, click=close)
            }
            if (ready || (s.live && s.confirmPower)) {
                AnimatedVisibility(visible = expanded) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Pad(diameter, ::press)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Action(Key.RETURN.text(), Modifier.weight(1f).height(56.dp), Glyph.RETURN) { hit(Key.RETURN) }
                            Action(Key.HOME.text(), Modifier.weight(1f).height(56.dp), Glyph.HOME) { hit(Key.HOME) }
                            Rocker(Modifier.weight(2.3f), false, ::hit)
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Action(stringResource(if (expanded) R.string.compact_reduce else R.string.compact_expand),
                        Modifier.weight(1f).height(58.dp), if (expanded) Glyph.PAD else Glyph.UP, background = if (expanded) c.secondaryContainer else c.surfaceVariant,
                        tint = if (expanded) c.onSecondaryContainer else c.onSurface) { expanded = !expanded }
                    if (openShows != null) Action(stringResource(R.string.shows),
                        Modifier.weight(1f).height(58.dp), Glyph.MIC, background = c.primary,
                        tint = c.onPrimary, click = openShows)
                    Action(Key.PLAY.text(), Modifier.weight(1f).height(58.dp), Glyph.PLAY) { hit(Key.PLAY) }
                    Action(Key.PAUSE.text(), Modifier.weight(1f).height(58.dp), Glyph.PAUSE) { hit(Key.PAUSE) }
                }
                Row(Modifier.background(c.surface, RoundedCornerShape(40.dp)).padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((key, icon) in listOf(Key.VOLDOWN to Glyph.MINUS, Key.MUTE to Glyph.MUTE, Key.VOLUP to Glyph.PLUS)) {
                        val mute = key == Key.MUTE
                        Action(key.text(), Modifier.weight(if (mute) 1.25f else 1f).height(70.dp), icon,
                            size = 28.dp, repeat = !mute,
                            background = if (mute) c.primary else Color.Transparent,
                            tint = if (mute) c.onPrimary else c.onSurface) { hit(key) }
                    }
                }
                val message = when {
                    feedback == null -> stringResource(R.string.volume_label)
                    feedback.count == 1 -> feedback.key.text()
                    else -> stringResource(R.string.compact_feedback, feedback.key.text(), feedback.count)
                }
                Text(message, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    color = if (feedback == null) c.onSurfaceVariant else c.primary)
            } else if (s.live || s.status in listOf(Status.STARTING,Status.WAKE,Status.CONNECTING,Status.PAIR)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else if (s.status == Status.AUTH || s.status == Status.CHANGED || !s.permission) {
                Copy(stringResource(R.string.compact_unlock_reconnect))
            } else {
                Copy(stringResource(R.string.compact_same_wifi))
                Primary(stringResource(R.string.ui_reconnect)) { if (allowed(false)) remote.retry() }
            }
        }
    }
    if (s.prefs.lockedPower) PowerQuestion(s,remote) { allowed(true) }
}
