package dev.ross.remote

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*

enum class Status(val title: String) {
    IDLE("Disconnected"),
    CONNECTING("Connecting"),
    PAIR("Allow on TV"),
    LIVE("Connected"),
    UNREACHABLE("Unreachable"),
    AUTH("Approval needed"),
    STANDBY("Possible standby"),
    UNSUPPORTED("Unsupported"),
    CHANGED("Certificate changed"),
    WAKE("Waking TV"),
}

val checks =
    listOf(
        "Discovery",
        "Pairing",
        "Navigation",
        "Volume",
        "Home & back",
        "Channels",
        "Playback",
        "Launch app",
        "Send text",
        "Reconnect",
        "Power off",
        "Wake TV",
    )

data class State(
    val profiles: Profiles = Profiles(),
    val tv: Tv? = null,
    val status: Status = Status.IDLE,
    val network: String = "Offline",
    val permission: Boolean = false,
    val setup: Boolean = true,
    val scanning: Boolean = false,
    val nearby: List<Tv> = emptyList(),
    val problem: String = "",
    val apps: List<AppLink>? = null,
    val requesting: Boolean = false,
    val ime: Boolean = false,
    val timing: Long? = null,
    val hasToken: Boolean = false,
    val history: List<String> = emptyList(),
    val feedback: String = "",
    val allowPlain: Boolean = false,
) {
    val prefs
        get() = profiles.prefs

    val live
        get() = status == Status.LIVE

    val saved
        get() = tv != null && profiles.TVs.any { it.id == tv.id }

    val protocol
        get() = if (tv?.plain == true) "WS · 8001" else "WSS · 8002"

    val auth
        get() =
            when {
                status == Status.AUTH -> "Needs approval"
                hasToken -> "Saved token"
                live -> "Approved session"
                else -> "No active session"
            }

    fun report(version: String, os: String, revision: String) = buildString {
        appendLine("Universal Remote $version ($revision) • Android $os")
        appendLine("Samsung • $network • ${status.title} • $protocol")
        appendLine("$auth • ${timing?.let { "$it ms" } ?: "No timing"}")
        appendLine("Token advertised = ${tv?.tokenSupport ?: "unknown"}")
        appendLine("Wake address configured = ${!tv?.mac.isNullOrBlank()}")
        appendLine("Apps returned = ${apps?.size ?: "unknown"} • IME seen = $ime")
        appendLine("Session events (queued does not verify execution)")
        history.forEach { appendLine(it) }
        appendLine("Owner observations")
        checks.forEach { appendLine("$it = ${tv?.results?.get(it) ?: "Untested"}") }
    }
}

// Called from the main dispatcher. Each connection owns its queue, timer and callbacks.
class RemoteController(
    private val scope: CoroutineScope,
    private val store: Store,
    private val provider: Provider,
) {
    private val initial = store.profiles
    private val mutable =
        MutableStateFlow(State(initial, initial.TVs.firstOrNull(), setup = initial.TVs.isEmpty()))
    val state = mutable.asStateFlow()
    private var s: State
        get() = mutable.value
        set(value) {
            mutable.value = value
        }

    private var active = false
    private var connection: Job? = null
    private var scanning: Job? = null
    private var appTimeout: Job? = null
    private var queue: Channel<Command>? = null
    private var powerAt = 0L
    private var networkId: Long? = null
    private var lastPowerRequest = 0L

    private fun log(msg: String) {
        s = s.copy(history = (s.history + msg).takeLast(20))
    }

    private fun notice(msg: String) {
        log(msg)
        s = s.copy(feedback = msg)
    }

    fun clearFeedback() {
        s = s.copy(feedback = "")
    }

    private fun save(profiles: Profiles) {
        store.profiles = profiles
        s = s.copy(profiles = profiles)
    }

    private fun update(tv: Tv) {
        s = s.copy(tv = tv)
        save(s.profiles.upsert(tv))
    }

    fun options(prefs: Preferences) = save(s.profiles.copy(prefs = prefs))

    fun favorite(app: AppLink) {
        val tv = s.tv ?: return
        if (!s.saved) return
        val keep = tv.favorites.filterNot { it.id == app.id }
        update(
            tv.copy(
                favorites =
                    if (keep.size == tv.favorites.size) (listOf(app) + keep).take(6) else keep
            )
        )
    }

    fun mac(value: String) {
        s.tv?.takeIf { s.saved }?.let { update(it.copy(mac = normalizeMac(value))) }
    }

    fun mark(check: String, result: String) {
        val tv = s.tv ?: return
        if (
            s.saved &&
                check in checks &&
                result in listOf("Passed", "Failed", "Unsupported", "Untested")
        )
            update(tv.copy(results = tv.results + (check to result)))
    }

    fun forget() {
        val tv = s.tv ?: return
        stopWork()
        scope.launch { runCatching { store.saveToken(tv, null) } }
        save(s.profiles.copy(TVs = s.profiles.TVs.filterNot { it.id == tv.id }))
        s = State(s.profiles, permission = s.permission, network = s.network)
        if (s.profiles.TVs.isNotEmpty()) select(s.profiles.TVs.first())
    }

    fun foreground(allowed: Boolean, network: String, id: Long?) {
        val changed = !active || networkId != id || s.permission != allowed
        active = true
        networkId = id
        s = s.copy(permission = allowed, network = network)
        if (!changed) return
        stopWork()
        if (!allowed || id == null) {
            s =
                s.copy(
                    status = Status.IDLE,
                    problem =
                        if (!allowed) "Local access is required." else "Connect to your home Wi-Fi.",
                )
        } else if (
            !s.setup &&
                s.tv != null &&
                s.status !in listOf(Status.AUTH, Status.CHANGED, Status.STANDBY)
        ) {
            connect(s.tv!!)
        }
    }

    fun background() {
        active = false
        stopWork()
        if (s.status in listOf(Status.CONNECTING, Status.PAIR, Status.LIVE, Status.WAKE))
            s = s.copy(status = Status.IDLE)
    }

    private fun stopWork() {
        scanning?.cancel()
        connection?.cancel()
        appTimeout?.cancel()
        queue?.cancel()
        queue = null
        s = s.copy(scanning = false, requesting = false)
    }

    private fun available(): Boolean {
        if (active && s.permission && networkId != null) return true
        s =
            s.copy(
                problem =
                    if (!s.permission) "Allow local network access."
                    else "Connect to your home Wi-Fi."
            )
        return false
    }

    fun devices() {
        stopWork()
        s = s.copy(setup = true, status = Status.IDLE, problem = "", nearby = emptyList())
    }

    fun scan(ip: String? = null) {
        if (!available()) return
        if (ip != null && !localAddress(ip)) {
            s = s.copy(problem = "Enter a private IPv4 address, like 192.168.1.40.")
            return
        }
        stopWork()
        s = s.copy(setup = true, scanning = true, nearby = emptyList(), problem = "")
        scanning =
            scope.launch {
                try {
                    if (ip == null) {
                        provider.scan().collect { tv ->
                            s = s.copy(nearby = (s.nearby + tv).distinctBy { it.id })
                        }
                    } else {
                        val tv = provider.identify(ip)
                        if (tv != null) select(tv)
                        else {
                            s =
                                s.copy(
                                    nearby = listOf(Tv(ip)),
                                    problem =
                                        "No TV details returned. Tap the address to try a direct connection.",
                                )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    s = s.copy(problem = "Search failed. Check Wi-Fi and try the TV address.")
                }
                if (isActive)
                    s =
                        s.copy(
                            scanning = false,
                            problem =
                                s.problem.ifBlank {
                                    if (s.nearby.isEmpty())
                                        "No TVs found. Turn the TV on or enter its IP address."
                                    else ""
                                },
                        )
            }
    }

    fun select(found: Tv) {
        val old = s.profiles.TVs.find { it.id == found.id }
        val tv =
            if (old == null) found
            else
                old.copy(
                    ip = found.ip,
                    model = found.model.ifBlank { old.model },
                    name = found.name,
                    firmware = found.firmware.ifBlank { old.firmware },
                    mac = old.mac.ifBlank { found.mac },
                )
        powerAt = 0L
        lastPowerRequest = 0L
        s = State(s.profiles, tv, network = s.network, permission = s.permission, setup = false)
        connect(tv)
    }

    fun retry(reset: Boolean = false, legacy: Boolean = false, wake: Boolean = false) {
        val tv = s.tv ?: return
        if (legacy && (!s.allowPlain || tv.pin.isNotBlank())) return
        if (wake && tv.mac.isEmpty()) return
        powerAt = 0L
        connect(if (legacy) tv.copy(plain = true) else tv, reset, wake)
    }

    private fun connect(target: Tv, reset: Boolean = false, wake: Boolean = false) {
        if (!available()) return
        // Invalidate the previous writer before exposing a new connection.
        stopWork()
        s =
            s.copy(
                tv = target,
                status = if (wake) Status.WAKE else Status.CONNECTING,
                setup = false,
                problem = "",
                allowPlain = false,
                timing = null,
                hasToken = false,
                feedback = "",
                apps = null,
                ime = false,
            )
        connection =
            scope.launch {
                var tv = target
                if (wake) {
                    try {
                        provider.wake(tv.mac)
                        log("Wake packet sent")
                        delay(3500)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        fail(Failure.OFFLINE, tv)
                        return@launch
                    }
                }
                var token =
                    runCatching {
                            if (reset) store.saveToken(tv, null)
                            store.token(tv)
                        }
                        .getOrElse {
                            log("Credential unavailable")
                            null
                        }
                ensureActive()
                val ordinary = listOf(900L, 2600L)
                var retries = if (wake) listOf(2000L, 4000L, 6500L, 8500L) else ordinary
                var attempts = 0
                var recoveringWake = wake
                var searched = false
                var since = System.nanoTime()
                while (isActive) {
                    val channel = Channel<Command>(8)
                    queue = channel
                    var failure = Failure.CLOSED
                    var approved = false
                    var pairing = false
                    try {
                        provider.session(tv, token, channel.receiveAsFlow()).collect { signal ->
                            when (signal) {
                                Signal.Pairing -> {
                                    pairing = true
                                    s =
                                        s.copy(
                                            status =
                                                if (token == null) Status.PAIR
                                                else Status.CONNECTING
                                        )
                                }
                                is Signal.Connected -> {
                                    approved = true
                                    if (recoveringWake) {
                                        recoveringWake = false
                                        retries = ordinary
                                        attempts = 0
                                    }
                                    tv = tv.copy(pin = signal.pin)
                                    var savedToken = token != null
                                    if (!signal.token.isNullOrEmpty()) {
                                        token = signal.token
                                        savedToken =
                                            runCatching { store.saveToken(tv, token) }.isSuccess
                                        ensureActive()
                                        if (!savedToken)
                                            notice(
                                                "Could not save pairing. Approval may be needed again."
                                            )
                                    }
                                    update(tv)
                                    s =
                                        s.copy(
                                            status = Status.LIVE,
                                            hasToken = savedToken,
                                            problem = "",
                                            timing = (System.nanoTime() - since) / 1_000_000,
                                        )
                                    log("Channel approved")
                                    since = System.nanoTime()
                                }
                                is Signal.Received ->
                                    when (val event = signal.event) {
                                        is Event.Apps -> {
                                            appTimeout?.cancel()
                                            s = s.copy(apps = event.items, requesting = false)
                                            log("App list received")
                                        }
                                        Event.Invalid -> log("Malformed TV message ignored")
                                        Event.TextField -> s = s.copy(ime = true)
                                        Event.Error ->
                                            notice(
                                                "The TV reported an error. This feature may be unsupported."
                                            )
                                        else -> Unit
                                    }
                                is Signal.Queued -> {
                                    log("${signal.label} queued")
                                    if (signal.label == Key.POWER.label) powerAt = System.nanoTime()
                                }
                                is Signal.End -> failure = signal.reason
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failure = Failure.OFFLINE
                    }
                    channel.cancel()
                    queue = null
                    appTimeout?.cancel()
                    s = s.copy(requesting = false)
                    if (powerAt != 0L && System.nanoTime() - powerAt in 0L..15_000_000_000L) {
                        s =
                            s.copy(
                                status = Status.STANDBY,
                                problem = "The TV disconnected after Power. It may be asleep.",
                            )
                        return@launch
                    }
                    if (approved) {
                        tv = s.tv ?: tv
                        if (System.nanoTime() - since > 30_000_000_000L) {
                            attempts = 0
                            searched = false
                        }
                    }
                    log("Connection ended · ${failure.name}")
                    if (
                        failure !in listOf(Failure.OFFLINE, Failure.CLOSED) ||
                            attempts >= retries.size ||
                            (pairing && !approved) ||
                            (!s.saved && !approved)
                    ) {
                        fail(
                            if (
                                pairing &&
                                    !approved &&
                                    failure in listOf(Failure.CLOSED, Failure.OFFLINE)
                            )
                                Failure.AUTH
                            else failure,
                            tv,
                        )
                        return@launch
                    }
                    s = s.copy(status = Status.CONNECTING)
                    delay(retries[attempts++])
                    if (
                        !searched &&
                            !approved &&
                            tv.id != tv.ip &&
                            (!recoveringWake || attempts == 3)
                    ) {
                        searched = true
                        val found =
                            runCatching { provider.scan().firstOrNull { it.id == tv.id } }
                                .getOrNull()
                        ensureActive()
                        if (found != null) tv = tv.copy(ip = found.ip)
                    }
                    since = System.nanoTime()
                }
            }
    }

    private fun fail(error: Failure, tv: Tv) {
        val (status, message) =
            when (error) {
                Failure.AUTH,
                Failure.TIMEOUT ->
                    Status.AUTH to "Check the TV’s device list, then pair again and choose Allow."
                Failure.PIN ->
                    Status.CHANGED to
                        "TV identity could not be verified. Check the TV before forgetting it and pairing again."
                Failure.UNSUPPORTED ->
                    Status.UNSUPPORTED to "The TV did not offer this remote protocol."
                else ->
                    Status.UNREACHABLE to
                        "Check the TV is on and both devices are on the same home network."
            }
        s =
            s.copy(
                status = status,
                problem = message,
                allowPlain =
                    tv.pin.isBlank() &&
                        !tv.plain &&
                        error in listOf(Failure.OFFLINE, Failure.CLOSED, Failure.UNSUPPORTED),
            )
    }

    fun send(cmd: Command) {
        val power = cmd is Command.Button && cmd.key == Key.POWER
        val now = System.nanoTime()
        if (power && lastPowerRequest != 0L && now - lastPowerRequest in 0L..1_500_000_000L) return
        if (!active || !s.live) {
            notice("Connect to the TV first.")
            return
        }
        // Install the timeout before queuing. A local provider may respond inline.
        if (cmd == Command.Apps) {
            appTimeout?.cancel()
            s = s.copy(requesting = true)
            appTimeout =
                scope.launch {
                    delay(5000)
                    s = s.copy(requesting = false, apps = s.apps.orEmpty())
                    log("App list timed out")
                }
        }
        if (queue?.trySend(cmd)?.isSuccess != true) {
            if (cmd == Command.Apps) {
                appTimeout?.cancel()
                s = s.copy(requesting = false)
            }
            notice("Busy. Try again.")
            return
        }
        if (power) lastPowerRequest = now
    }
}
