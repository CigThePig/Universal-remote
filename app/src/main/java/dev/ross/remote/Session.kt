package dev.ross.remote

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.ComponentName
import android.content.pm.PackageManager
import android.net.*
import android.os.Build
import java.net.Inet4Address
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class RemoteAppHost : Application() {
    internal var session: Session? = null

    override fun onCreate() {
        super.onCreate()
        Texts.resolve = { id, args -> getString(id, *args) }
    }
}

internal val Context.session: Session
    get() {
        val app = applicationContext as RemoteAppHost
        return app.session ?: Session(app).also { app.session = it }
    }

internal val Context.lockedNow: Boolean
    get() = getSystemService(KeyguardManager::class.java)!!.let { it.isKeyguardLocked || it.isDeviceLocked }

internal fun Context.localAllowed() = Build.VERSION.SDK_INT < 37 ||
    checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == PackageManager.PERMISSION_GRANTED

// Main-thread leases. A notification alone holds neither a socket nor a network callback.
internal class Session(private val app: Application, injected: RemoteController? = null) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)!!

    private fun route(): WakeRoute {
        val network = checkNotNull(connectivity.activeNetwork)
        val caps = checkNotNull(connectivity.getNetworkCapabilities(network))
        check(
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        )
        val link =
            checkNotNull(connectivity.getLinkProperties(network)).linkAddresses.first {
                it.address is Inet4Address && localAddress(it.address.hostAddress.orEmpty())
            }
        return WakeRoute(checkNotNull(link.address.hostAddress), link.prefixLength) { socket ->
            check(network == connectivity.activeNetwork)
            network.bindSocket(socket)
        }
    }


    val remote = injected ?: RemoteController(scope, Vault(app), SamsungNetwork(wakeRoute = ::route))
    private val surfaces = mutableSetOf<Any>()
    private var release: Job? = null
    private var registered = false
    private var shown = false
    private var lastOptions: Preferences? = null
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { scope.launch { refresh() } }
        override fun onLost(network: Network) { scope.launch { refresh() } }
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            scope.launch { refresh() }
        }
    }

    private fun enable(name: String, enabled: Boolean) {
        val component = ComponentName(app, "dev.ross.remote.$name")
        val pm = app.packageManager
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        if (pm.getComponentEnabledSetting(component) != state)
            pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
    }

    init {
        scope.launch {
            remote.state.map { s ->
                Triple(if (s.saved && !s.setup && s.tv?.quickEligible() == true) s.tv.id else null,
                    s.prefs, s.live && s.hasToken)
            }.distinctUntilChanged().collect { (id, prefs, connected) ->
                val previous = lastOptions
                lastOptions = prefs
                if (previous?.locked != prefs.locked || previous.shortcutIcon != prefs.shortcutIcon)
                    enable("TvShortcut", prefs.locked && prefs.shortcutIcon)
                if (Build.VERSION.SDK_INT >= 30 &&
                    (previous?.locked != prefs.locked || previous.deviceControls != prefs.deviceControls))
                    enable("TvControls", prefs.locked && prefs.deviceControls)
                if (previous != null && previous.locked != prefs.locked) RemoteWidget.refresh(app)
                if (previous != null && (previous.locked != prefs.locked ||
                        previous.lifetime != prefs.lifetime || previous.navigation != prefs.navigation)) {
                    QuickAccess.remove(app)
                    shown = false
                }
                if (id == null || !prefs.notification || !app.localAllowed()) {
                    QuickAccess.remove(app)
                    shown = false
                } else if (connected && !shown && surfaces.any { it is MainActivity }) {
                    shown = QuickAccess.post(app, id)
                    if (shown) remote.systemEvent("Shortcuts posted")
                }
            }
        }
    }

    fun acquire(owner: Any) {
        release?.cancel()
        surfaces.add(owner)
        if (!registered) {
            connectivity.registerDefaultNetworkCallback(callback)
            registered = true
        }
        refresh()
        val s = remote.state.value
        if (owner is MainActivity && !app.lockedNow && s.live && s.prefs.notification &&
            s.hasToken && s.tv?.quickEligible() == true && !shown) shown = QuickAccess.post(app, s.tv.id)
    }

    fun refresh() {
        if (surfaces.isEmpty()) return
        val full = surfaces.any { it is MainActivity } && !app.lockedNow
        remote.savedOnly = !full
        val n = connectivity.activeNetwork
        val caps = connectivity.getNetworkCapabilities(n)
        val label = when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Offline"
        }
        val allowed = app.localAllowed()
        if (!allowed) QuickAccess.remove(app)
        remote.foreground(allowed, label, n?.networkHandle?.takeIf { label == "Wi-Fi" || label == "Ethernet" })
    }

    fun release(owner: Any) {
        surfaces.remove(owner)
        if (surfaces.isNotEmpty()) { refresh(); return }
        release?.cancel()
        // Leaving a screen releases at once. A screen recreated for rotation, theme or
        // font changes keeps the session through the gap until its new instance starts.
        // Main.immediate runs delay(0) synchronously, so recreation needs a real grace.
        val recreating = (owner as? Activity)?.isChangingConfigurations == true
        val delayMs = when {
            recreating -> 2000L
            owner is MainActivity || owner is CompactActivity -> 0L
            else -> 650L
        }
        release = scope.launch {
            delay(delayMs)
            if (surfaces.isEmpty()) {
                shown = false
                remote.background()
                if (registered) connectivity.unregisterNetworkCallback(callback)
                registered = false
            }
        }
    }

    private var pendingTaps = 0

    private fun hint(text: Int) =
        android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_SHORT).show()

    suspend fun quick(key: Key, ticket: String?, widget: Boolean, controlId: String? = null): Boolean {
        val before = remote.state.value
        val tv = before.tv ?: return false
        fun permitted(ignoreLock: Boolean = false): Boolean {
            val s = remote.state.value
            return !s.setup && s.saved && s.tv?.id == tv.id && s.tv?.quickEligible() == true &&
                app.localAllowed() && (ignoreLock || !app.lockedNow || s.prefs.locked) &&
                when {
                    controlId != null -> s.controlKey(controlId) == key
                    widget -> true
                    else -> s.prefs.notification && QuickAccess.valid(app, tv.id, ticket)
                }
        }
        if (key !in QuickAccess.keys || pendingTaps >= 6) return false
        if (!permitted()) {
            // A current shortcut tapped on a lock screen without locked access. The pad on
            // a swipe-only lock screen has no system unlock prompt, so say why nothing happened.
            if (permitted(ignoreLock = true)) hint(R.string.quick_unlock)
            return false
        }
        pendingTaps++
        val owner = Any()
        try {
            acquire(owner)
            val start = remote.state.value
            val ready = withTimeoutOrNull(4500) {
                remote.state.first { it.live || it.status !in listOf(Status.CONNECTING, Status.PAIR) }
            }
            if (ready?.live != true || !ready.hasToken || !permitted() ||
                ready.attempt != start.attempt) {
                remote.systemEvent("Shortcut expired or unavailable")
                if (permitted()) hint(R.string.quick_reconnect)
                return false
            }
            remote.systemEvent(if (controlId != null) "Device controls" else if (widget) "Widget" else "Notification")
            if (!remote.enqueue(Command.Button(key))) return false
            delay(350)
            return true
        } finally { pendingTaps--; release(owner) }
    }
}
