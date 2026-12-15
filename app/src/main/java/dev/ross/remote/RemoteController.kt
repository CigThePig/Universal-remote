package dev.ross.remote

import java.time.LocalTime
import java.time.format.DateTimeFormatter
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
    WAKE("Wake requested"),
    STARTING("Waiting for TV"),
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
        "Smart Hub",
        "Launch app",
        "Browser text",
        "Streaming text",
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
    val appMessage: String = "",
    val busy: Boolean = false,
    val audio: AudioState? = null,
    val wakeGuard: Boolean = false,
    val displayHint: String = "",
    val recentPowerOff: Boolean = false,
    val listingTimedOut: Boolean = false,
    val checkingPower: Boolean = false,
    val confirmPower: Boolean = false,
    val attempt: Long = 0,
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
        appendLine("Apps returned = ${apps?.size ?: "unknown"} • IME active = $ime")
        appendLine(
            "TV link = ${tv?.networkType?.ifBlank { "unknown" } ?: "unknown"} • manual MAC = ${tv?.manualMac == true}"
        )
        appendLine(
            "Observed responses = ${tv?.evidence?.joinToString { it.label }.orEmpty().ifEmpty { "none" }}"
        )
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
    private val clock: () -> Long = System::nanoTime,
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
    internal var savedOnly = false
    private var checking: Job? = null
    private var powerTap: Long? = null

    internal fun systemEvent(source: String) = log("Quick access · $source")

    fun rememberRoute(app: AppLink, method: Method?) {
        val tv = s.tv ?: return
        if (!s.saved || !validAppId(app.id)) return
        val routes = tv.routes - app.id
        update(tv.copy(routes = if (method == null) routes else
            (mapOf(app.id to method) + routes).entries.take(80).associate { it.toPair() }))
    }

    fun dismissPower() { s = s.copy(confirmPower = false) }

    fun power() {
        val now = clock()
        if (!active || s.confirmPower || powerTap?.let { now - it in 0..2_500_000_000L } == true) return
        powerTap = now
        val tv = s.tv ?: return
        when (powerChoice(s)) {
            PowerAction.WAKE -> { log("Power · offline wake"); retry(wake = true) }
            PowerAction.SCREEN -> screenOn()
            PowerAction.CHECK -> {
                s = s.copy(checkingPower = true)
                checking = scope.launch {
                    val fresh = try {
                        withTimeoutOrNull(850) { provider.power(tv) } ?: ReportedPower.Unknown
                    } catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { ReportedPower.Unknown }
                    ensureActive()
                    s = s.copy(checkingPower = false)
                    if (!s.live || s.tv?.id != tv.id) return@launch
                    log("Power · fresh display field $fresh")
                    when (powerChoice(s, fresh)) {
                        PowerAction.SCREEN -> screenOn()
                        PowerAction.OFF -> send(Command.Button(Key.POWER))
                        PowerAction.ASK -> s = s.copy(confirmPower = true)
                        else -> Unit
                    }
                }
            }
            PowerAction.HELP -> notice("Check your Wi-Fi and TV connection. See Help in Settings.")
            else -> Unit
        }
    }
    private var connection: Job? = null
    private var scanning: Job? = null
    private var appTimeout: Job? = null
    private var queue: Channel<Command>? = null
    private var serviceJob: Job? = null
    private var guardJob: Job? = null
    // The Samsung launch reply has no request ID. Never present a previous
    // selection's status on a newly opened app or a different transport.
    private var selection = 0L
    private var awaitingSocketReply = false
    private var lastLaunch = 0L
    private var nextAttempt = 0L
    private var powerAt = 0L
    private var offHint: Job? = null
    private var networkId: Long? = null
    private var lastPowerRequest = 0L

    private fun log(msg: String) {
        val time = LocalTime.now().format(DateTimeFormatter.ISO_LOCAL_TIME).take(8)
        s = s.copy(history = (s.history + "$time  $msg").takeLast(60))
    }

    private fun notice(msg: String) {
        log(msg)
        s = s.copy(feedback = msg)
    }

    fun clearAppMessage() {
        selection++
        awaitingSocketReply = false
        s = s.copy(appMessage = "")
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
        val tv = s.tv?.takeIf { s.saved } ?: return
        val manual = normalizeMac(value)
        if (value.isNotBlank() && manual.isEmpty()) return
        val detected = if (tv.networkType == "Ethernet") tv.wiredMac else tv.wifiMac
        update(tv.copy(mac = manual.ifEmpty { detected }, manualMac = manual.isNotEmpty()))
        notice(if (manual.isEmpty()) "Using detected wake address" else "Manual wake address saved")
    }

    private fun observed(feature: Feature) {
        val tv = s.tv ?: return
        if (s.saved && feature !in tv.evidence) update(tv.copy(evidence = tv.evidence + feature))
    }

    fun resetEvidence() {
        s.tv?.takeIf { s.saved }?.let { update(it.copy(evidence = emptySet())) }
        s = s.copy(apps = null, audio = null, appMessage = "", listingTimedOut = false)
        notice("Observations cleared. Your pairing and test results are unchanged.")
    }

    fun promote(app: AppLink) {
        val tv = s.tv ?: return
        if (s.saved && app in tv.favorites)
            update(tv.copy(favorites = listOf(app) + (tv.favorites - app)))
    }

    private fun request(block: suspend (Tv) -> Unit) {
        val tv = s.tv ?: return
        if (!active || !s.live || s.busy) return
        s = s.copy(busy = true, appMessage = "")
        serviceJob =
            scope.launch {
                try {
                    block(tv)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice("Local service unavailable. Use the remote buttons.")
                } finally {
                    if (isActive) s = s.copy(busy = false)
                }
            }
    }

    fun readAudio() = request { tv ->
        val result = provider.audio(tv)
        currentCoroutineContext().ensureActive()
        s = s.copy(audio = result)
        if (result.volume != null || result.muted != null) {
            observed(Feature.AUDIO)
            log("Audio · RenderingControl response")
        } else log("Audio · no readable status")
    }

    fun refreshInfo() = request { tv ->
        val fresh = provider.identify(tv.ip)
        currentCoroutineContext().ensureActive()
        val current = s.tv ?: return@request
        if (fresh == null || fresh.id != tv.id) notice("No matching device details returned.")
        else {
            update(mergeInfo(current, fresh))
            log("Metadata · refreshed, power field ${fresh.reported}")
            notice("TV details refreshed.")
        }
    }

    private fun mergeInfo(old: Tv, found: Tv): Tv {
        val manual = old.manualMac
        val sameLink = found.networkType.isBlank() || old.networkType == found.networkType
        return old.copy(
            ip = found.ip,
            name = found.name,
            model = found.model.ifBlank { old.model },
            firmware = found.firmware.ifBlank { old.firmware },
            tokenSupport = found.tokenSupport ?: old.tokenSupport,
            mac = if (manual) old.mac else found.mac.ifBlank { if (sameLink) old.mac else "" },
            wifiMac = found.wifiMac.ifEmpty { old.wifiMac },
            wiredMac = found.wiredMac.ifEmpty { old.wiredMac },
            networkType = found.networkType.ifBlank { old.networkType },
            reported = found.reported,
        )
    }

    fun launchApp(app: AppLink) {
        val tv = s.tv ?: return
        if (!s.live) { notice("Connect to your TV first."); return }
        application(app, tv.preferred(app), everyday = true)
    }

    fun application(app: AppLink, method: Method, launch: Boolean = true, everyday: Boolean = false) {
        val tv = s.tv ?: return
        if (!s.live || !active || s.busy || !validAppId(app.id)) return
        if (method == Method.DIAL && dialName(app.id) == null) return
        if (method == Method.SECURE && (tv.pin.isBlank() || tv.plain)) return
        val now = clock()
        if (launch && lastLaunch != 0L && now - lastLaunch in 0..1_500_000_000L) {
            notice("Wait a moment before another launch.")
            return
        }
        if (launch) lastLaunch = now
        clearAppMessage()
        val requestSelection = selection
        if (everyday) s = s.copy(appMessage = "Opening on your TV…")
        if (method in listOf(Method.NATIVE, Method.DEEP)) {
            if (!launch) return
            val deep = method == Method.DEEP
            val action = if (deep) "deep link" else "native"
            awaitingSocketReply = true
            s = s.copy(appMessage = "Check your TV for the app.")
            log("Apps · WebSocket $action requested")
            send(Command.Launch(app.copy(deep = deep)))
            return
        }
        request { current ->
            val kind = if (launch) "launch" else "status"
            log("Apps · ${method.name} $kind requested")
            val result = provider.app(current, app.id, method, launch)
            currentCoroutineContext().ensureActive()
            if (result.recognized)
                observed(if (method == Method.DIAL) Feature.DIAL else Feature.REST)
            val response =
                result.response?.let { "HTTP $it" }
                    ?: if (result.transmitted) "Sent, no reply" else "No reply"
            log("Apps · ${method.name} $response · ${result.status.name}")
            if (requestSelection == selection)
                s = s.copy(appMessage = if (everyday) when (result.status) {
                    AppStatus.VISIBLE -> "The TV reports the app is open."
                    AppStatus.RUNNING -> "The app is running. Check the TV screen."
                    AppStatus.MISSING, AppStatus.DENIED, AppStatus.UNSUPPORTED -> "Couldn’t open it this way. Tap Manage to change how it opens."
                    else -> "Check your TV. If nothing changed, tap Manage."
                } else "$response · ${result.status.message}")
        }
    }

    private fun guardPower() {
        guardJob?.cancel()
        offHint?.cancel()
        s = s.copy(wakeGuard = true, recentPowerOff = false)
        guardJob =
            scope.launch {
                delay(10000)
                s = s.copy(wakeGuard = false)
            }
    }

    fun screenOn() {
        if (!s.live || !active || s.wakeGuard) return
        guardPower()
        send(Command.Button(Key.POWERON))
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
                s.status !in listOf(Status.AUTH, Status.CHANGED) &&
                (s.status != Status.STANDBY ||
                    (!savedOnly && clock() - powerAt > 15_000_000_000L))
        ) {
            connect(s.tv!!)
        }
    }

    fun background() {
        active = false
        stopWork()
        if (
            s.status in
                listOf(Status.CONNECTING, Status.PAIR, Status.LIVE, Status.WAKE, Status.STARTING)
        )
            s = s.copy(status = Status.IDLE)
    }

    private fun stopWork() {
        cancelCheck()
        clearAppMessage()
        offHint?.cancel()
        scanning?.cancel()
        serviceJob?.cancel()
        connection?.cancel()
        appTimeout?.cancel()
        queue?.cancel()
        queue = null
        s = s.copy(scanning = false, requesting = false, busy = false, ime = false)
    }

    private fun cancelCheck() {
        checking?.cancel()
        s = s.copy(checkingPower = false, confirmPower = false)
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
        log(if (ip == null) "Discovery · SSDP started" else "Discovery · manual probe")
        scanning =
            scope.launch {
                try {
                    if (ip == null) {
                        provider.scan().collect { tv ->
                            s = s.copy(nearby = (s.nearby + tv).distinctBy { it.id })
                            log("Discovery · Samsung response")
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
        val tv = if (old == null) found else mergeInfo(old, found)
        val history = s.history.filter { "Discovery ·" in it }.takeLast(3)
        lastLaunch = 0L
        powerTap = null
        powerAt = 0L
        lastPowerRequest = 0L
        s =
            State(
                s.profiles,
                tv,
                network = s.network,
                permission = s.permission,
                setup = false,
                history = history,
                wakeGuard = tv.id == s.tv?.id && s.wakeGuard,
            )
        connect(tv)
    }

    fun retry(reset: Boolean = false, legacy: Boolean = false, wake: Boolean = false) {
        val tv = s.tv ?: return
        if (legacy && (!s.allowPlain || tv.pin.isNotBlank())) return
        if (
            wake &&
                (tv.mac.isEmpty() ||
                    s.live ||
                    !s.saved ||
                    s.status in listOf(Status.WAKE, Status.STARTING, Status.PAIR, Status.CHANGED))
        )
            return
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
                attempt = ++nextAttempt,
                setup = false,
                problem = "",
                allowPlain = false,
                timing = null,
                hasToken = false,
                feedback = "",
                apps = null,
                audio = null,
                appMessage = "",
                displayHint = "",
                recentPowerOff = false,
                ime = false,
            )
        connection =
            scope.launch {
                var tv = target
                if (wake) {
                    try {
                        val receipt = provider.wake(tv.mac)
                        log(
                            "Wake · ${receipt.sent} UDP packets · ports 7/9 attempted · subnet sent ${receipt.directed}"
                        )
                        ensureActive()
                        s = s.copy(status = Status.STARTING)
                        delay(2400)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        log("Wake · local broadcast unavailable")
                        s =
                            s.copy(
                                status = Status.UNREACHABLE,
                                problem =
                                    "Could not send wake packets. Check Wi-Fi, VPN and the TV address.",
                            )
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
                if (savedOnly && (token.isNullOrEmpty() || !tv.quickEligible())) {
                    fail(Failure.AUTH, tv)
                    return@launch
                }
                val ordinary = listOf(900L, 2600L)
                var retries = if (wake) listOf(2000L, 4000L, 6500L, 8500L) else ordinary
                var attempts = 0
                var recoveringWake = wake
                var searched = false
                var since = clock()
                while (isActive) {
                    if (attempts > 0) s = s.copy(attempt = ++nextAttempt)
                    val channel = Channel<Command>(8)
                    queue = channel
                    var failure = Failure.CLOSED
                    var approved = false
                    var pairing = false
                    log(
                        "Connection · attempt ${attempts + 1} · ${s.protocol} · " +
                            if (token != null) "saved credential" else "no credential"
                    )
                    try {
                        provider.session(tv, token, channel.receiveAsFlow()).collect { signal ->
                            when (signal) {
                                Signal.Pairing -> {
                                    pairing = true
                                    s =
                                        s.copy(
                                            status =
                                                if (token == null) Status.PAIR
                                                else if (recoveringWake) Status.STARTING
                                                else Status.CONNECTING
                                        )
                                }
                                is Signal.Connected -> {
                                    approved = true
                                    val sendScreenOn = recoveringWake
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
                                            timing = (clock() - since) / 1_000_000,
                                        )
                                    log("Pairing · channel approved")
                                    if (sendScreenOn) {
                                        guardPower()
                                        s =
                                            s.copy(
                                                displayHint =
                                                    "Connection restored. Waiting to request screen on."
                                            )
                                        delay(900)
                                        ensureActive()
                                        // One non-toggle request. It never follows an ordinary
                                        // reconnect.
                                        if (!channel.trySend(Command.Button(Key.POWERON)).isSuccess)
                                            notice("Screen on could not be queued.")
                                    }
                                    since = clock()
                                }
                                is Signal.Received ->
                                    when (val event = signal.event) {
                                        is Event.Apps -> {
                                            appTimeout?.cancel()
                                            s =
                                                s.copy(
                                                    apps = event.items,
                                                    requesting = false,
                                                    listingTimedOut = false,
                                                )
                                            observed(Feature.LIST)
                                            log("Apps · list returned ${event.items.size} entries")
                                        }
                                        Event.Invalid -> log("Malformed TV message ignored")
                                        Event.TextField -> {
                                            s = s.copy(ime = true)
                                            observed(Feature.KEYBOARD)
                                            log("Text · IME opened")
                                        }
                                        Event.TextClosed -> {
                                            s = s.copy(ime = false)
                                            log("Text · IME closed")
                                        }
                                        is Event.LaunchReply -> {
                                            observed(Feature.REMOTE)
                                            val code = event.code?.let { " $it" }.orEmpty()
                                            log("Apps · launch response$code · state unknown")
                                            if (awaitingSocketReply) {
                                                awaitingSocketReply = false
                                                val result =
                                                    when (event.code) {
                                                        401,
                                                        403 -> AppStatus.DENIED.message
                                                        404 -> AppStatus.MISSING.message
                                                        405,
                                                        501 -> AppStatus.UNSUPPORTED.message
                                                        else -> "App visibility unconfirmed."
                                                    }
                                                s = s.copy(appMessage = "TV replied$code. $result")
                                            }
                                        }
                                        Event.Error ->
                                            notice(
                                                "The TV reported an error. This feature may be unsupported."
                                            )
                                        else -> Unit
                                    }
                                is Signal.Queued -> {
                                    log(
                                        if (signal.label.singleOrNull()?.isDigit() == true)
                                            "Number key queued"
                                        else "${signal.label} queued"
                                    )
                                    when (signal.label) {
                                        Key.POWER.label -> {
                                            powerAt = clock()
                                            s =
                                                s.copy(
                                                    recentPowerOff = true,
                                                    displayHint =
                                                        "Power requested. Check the TV.",
                                                )
                                            offHint?.cancel()
                                            offHint =
                                                scope.launch {
                                                    delay(15000)
                                                    s =
                                                        s.copy(
                                                            recentPowerOff = false,
                                                            displayHint = "",
                                                        )
                                                }
                                        }
                                        Key.POWERON.label -> {
                                            powerAt = 0
                                            s =
                                                s.copy(
                                                    displayHint =
                                                        "Turning on… Check the TV."
                                                )
                                            notice("Screen on requested. Check the display.")
                                        }
                                        "Launch" ->
                                            if (awaitingSocketReply)
                                                s =
                                                    s.copy(
                                                        appMessage =
                                                            "Request sent. Check your TV."
                                                    )
                                        "Text + input end",
                                        "Text only",
                                        "Input end" ->
                                            notice("Check the selected TV field.")
                                    }
                                }
                                is Signal.End -> failure = signal.reason
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        failure = Failure.OFFLINE
                    }
                    cancelCheck()
                    channel.cancel()
                    clearAppMessage()
                    queue = null
                    appTimeout?.cancel()
                    serviceJob?.cancel()
                    s =
                        s.copy(
                            requesting = false,
                            busy = false,
                            ime = false,
                            appMessage = "",
                            audio = null,
                        )
                    log("Connection ended · ${failure.name}")
                    if (powerAt != 0L && clock() - powerAt in 0L..15_000_000_000L) {
                        s =
                            s.copy(
                                status = Status.STANDBY,
                                problem = "The TV disconnected after Power. It may be asleep.",
                            )
                        return@launch
                    }
                    if (approved) {
                        tv = s.tv ?: tv
                        if (clock() - since > 30_000_000_000L) {
                            attempts = 0
                            searched = false
                        }
                    }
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
                    s = s.copy(status = if (recoveringWake) Status.STARTING else Status.CONNECTING)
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
                        if (found != null) {
                            tv = mergeInfo(tv, found)
                            log("Discovery · saved identity matched")
                        }
                    }
                    since = clock()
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
        val now = clock()
        if (power && s.wakeGuard) {
            notice("Wait for startup before using Power.")
            return
        }
        if (power && lastPowerRequest != 0L && now - lastPowerRequest in 0L..1_500_000_000L) return
        if (!active || !s.live) {
            notice("Connect to the TV first.")
            return
        }
        // Install the timeout before queuing. A local provider may respond inline.
        if (cmd == Command.Apps) {
            appTimeout?.cancel()
            s = s.copy(requesting = true, listingTimedOut = false)
            appTimeout =
                scope.launch {
                    delay(5000)
                    s = s.copy(requesting = false, apps = s.apps.orEmpty(), listingTimedOut = true)
                    log("App list timed out")
                }
        }
        if (queue?.trySend(cmd)?.isSuccess != true) {
            if (cmd == Command.Apps) {
                appTimeout?.cancel()
                s = s.copy(requesting = false)
            }
            if (cmd is Command.Launch) {
                awaitingSocketReply = false
                s = s.copy(appMessage = "Queue full. Launch not sent.")
            }
            notice("Busy. Try again.")
            return
        }
        if (power) lastPowerRequest = now
    }
}
