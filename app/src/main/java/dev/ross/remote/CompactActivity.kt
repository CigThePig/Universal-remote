package dev.ross.remote

import androidx.compose.ui.res.stringResource
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class LockedRemoteActivity : CompactActivity()

open class CompactActivity : ComponentActivity() {
    private var attached = false
    private var lastVolume = 0L

    // Every control re-checks consent, the shown TV and the lock state at tap time.
    // The question dialog holds window focus, so it counts while it is showing.
    private fun controlsAllowed(power: Boolean, shown: String?): Boolean {
        val now = session.remote.state.value
        return !isFinishing && attached && (hasWindowFocus() || now.confirmPower) &&
            now.tv?.id == shown && now.tv?.quickEligible() == true &&
            (now.prefs.locked || !lockedNow) && (!power || now.prefs.lockedPower)
    }

    // Unlocked, follow the app's volume key setting. Locked, require the separate opt-in.
    private fun useVolume(keyCode: Int): Boolean {
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP && keyCode != KeyEvent.KEYCODE_VOLUME_DOWN)
            return false
        val s = session.remote.state.value
        val enabled =
            if (lockedNow) s.prefs.locked && s.prefs.lockedVolumeKeys else s.prefs.volumeKeys
        return enabled && s.live && controlsAllowed(false, s.tv?.id)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!useVolume(keyCode)) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0 || event.eventTime - lastVolume >= 140) {
            lastVolume = event.eventTime
            session.remote.send(
                Command.Button(if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) Key.VOLUP else Key.VOLDOWN)
            )
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        useVolume(keyCode) || super.onKeyUp(keyCode, event)

    @Suppress("DEPRECATION")
    private fun configure(allowed: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(allowed)
        else if (allowed) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val optedIn = session.remote.state.value.prefs.locked
        if (this is LockedRemoteActivity && !optedIn) {
            configure(false)
            finish()
            return
        }
        configure(this is LockedRemoteActivity && optedIn)
        setContent {
            val remote = session.remote
            val s by remote.state.collectAsStateWithLifecycle()
            LaunchedEffect(s.prefs.locked) {
                configure(this@CompactActivity is LockedRemoteActivity && s.prefs.locked)
                if (this@CompactActivity is LockedRemoteActivity && !s.prefs.locked) finish()
            }
            MaterialTheme(colorScheme = midnight) {
                CompositionLocalProvider(LocalHaptics provides s.prefs.haptics) {
                    Compact(s, remote, { finish() }) { controlsAllowed(it, s.tv?.id) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val s = session.remote.state.value
        if (isFinishing || (this is LockedRemoteActivity && !s.prefs.locked) || (!s.prefs.locked && lockedNow) || !s.saved || s.tv?.quickEligible() != true || s.setup || !localAllowed()) {
            finish()
            return
        }
        attached = true
        session.acquire(this)
        session.remote.systemEvent(when (intent.action) {
            "tile" -> "Tile opened"
            "widget" -> "Widget opened"
            "notification" -> "Notification opened"
            else -> "Compact remote opened"
        })
    }

    override fun onStop() {
        if (attached) session.release(this)
        attached = false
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
internal fun Compact(s: State, remote: RemoteController, close: () -> Unit, allowed: (Boolean) -> Boolean) {
    val c = colors
    fun press(command: Command) {
        if (s.live && allowed(false)) remote.send(command)
    }
    fun hit(key: Key) = press(Command.Button(key))
    Surface(color = c.background, modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
            val diameter = minOf(268.dp, maxWidth - 68.dp, (maxHeight - 386.dp).coerceAtLeast(200.dp))
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.tv_remote), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(when {
                            s.checkingPower -> R.string.ui_checking_tv
                            s.wakeGuard -> R.string.ui_starting_tv
                            s.recentPowerOff -> R.string.ui_power_requested
                            else -> s.status.res
                        }),color = if(s.live) c.primary else c.onSurfaceVariant)
                    }
                    if (s.prefs.lockedPower) Action(stringResource(R.string.key_power), icon=Glyph.POWER,
                        background=c.error.copy(.12f), tint=c.error) { if (allowed(true)) remote.power() }
                    Spacer(Modifier.width(12.dp))
                    Action(stringResource(R.string.compact_close), icon=Glyph.CLOSE, click=close)
                }
                if (s.live) {
                    Pad(diameter, ::press)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf(Key.RETURN to Glyph.RETURN, Key.HOME to Glyph.HOME,
                            Key.PLAY to Glyph.PLAY, Key.PAUSE to Glyph.PAUSE).forEach { (key, icon) ->
                            Action(key.text(), Modifier.weight(1f).height(60.dp), icon) { hit(key) }
                        }
                    }
                    Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Rocker(Modifier.weight(1f), true, ::hit)
                        Action(stringResource(R.string.key_mute),Modifier.size(56.dp),Glyph.MUTE) { hit(Key.MUTE) }
                        Rocker(Modifier.weight(1f), false, ::hit)
                    }
                } else if (s.status in listOf(Status.STARTING,Status.WAKE,Status.CONNECTING,Status.PAIR)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (s.status == Status.AUTH || s.status == Status.CHANGED || !s.permission) {
                    Copy(stringResource(R.string.compact_unlock_reconnect))
                } else {
                    Copy(stringResource(R.string.compact_same_wifi))
                    Primary(stringResource(R.string.ui_reconnect)) { if (allowed(false)) remote.retry() }
                }
                Text(stringResource(R.string.compact_quick_controls), color=c.onSurfaceVariant, fontSize=13.sp)
            }
        }
    }
    if (s.prefs.lockedPower) PowerQuestion(s,remote) { allowed(true) }
}
