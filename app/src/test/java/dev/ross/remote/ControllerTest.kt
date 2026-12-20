package dev.ross.remote

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ControllerTest {
    private val tv = Tv("10.0.0.2", "first", mac = "20:11:12:13:14:15")
    private val moved = tv.copy(ip = "10.0.0.5")
    private val other = Tv("10.0.0.3", "second")

    private class Memory : Store {
        override var profiles = Profiles()
        var writes = 0
        val saved = mutableMapOf<String, String?>()

        override suspend fun token(tv: Tv) = saved[tv.id]

        override suspend fun saveToken(tv: Tv, token: String?) {
            writes++
            saved[tv.id] = token
        }
    }

    private val store = Memory()
    private val opens = mutableListOf<Pair<String, String?>>()
    private val calls = mutableListOf<Pair<String, Command>>()
    private var powerReport = ReportedPower.Unknown
    private var outage = false
    private var rotated = false
    private var expired = false
    private var wakeCount = 0
    private var changeIp = false
    private var quiet = false
    private var shutdown = false
    private val fake =
        object : Provider {
            override suspend fun power(tv: Tv) = powerReport
            override fun scan() = flowOf(other, moved)

            override suspend fun identify(ip: String) = moved

            override suspend fun wake(mac: String): WakeReceipt {
                wakeCount++
                return WakeReceipt(12, true)
            }

            override suspend fun app(
                tv: Tv,
                id: String,
                method: Method,
                launch: Boolean,
            ): AppResult {
                delay(1500)
                return AppResult(201, AppStatus.VISIBLE, true)
            }

            override fun session(tv: Tv, token: String?, commands: Flow<Command>) = flow {
                opens.add(tv.ip to token)
                if (outage || changeIp && tv.ip != moved.ip) {
                    emit(Signal.End(Failure.OFFLINE))
                    return@flow
                }
                emit(Signal.Pairing)
                if (expired && token != null) {
                    emit(Signal.End(Failure.AUTH))
                    return@flow
                }
                emit(Signal.Connected("pin", if (rotated) "new-token" else "token-" + tv.id))
                commands.collect {
                    calls.add(tv.id to it)
                    if (it == Command.Apps && !quiet)
                        emit(Signal.Received(Event.Apps(listOf(AppLink("first", "First")))))
                    else {
                        emit(Signal.Queued(it))
                        if (shutdown && it == Command.Button(Key.POWER)) throw java.io.IOException()
                    }
                }
            }
        }

    private fun TestScope.start(): RemoteController {
        val remote = RemoteController(backgroundScope, store, fake)
        remote.foreground(true, "Wi-Fi", 1L)
        remote.select(tv)
        runCurrent()
        return remote
    }

    @Test
    fun wakeReusesSavedTokenButPersistsRotation() = runTest {
        val remote = start()
        val writes = store.writes
        repeat(3) {
            remote.background()
            remote.foreground(true, "Wi-Fi", 1L)
            runCurrent()
            assertTrue(remote.state.value.hasToken)
        }
        assertEquals(writes, store.writes)
        rotated = true
        remote.background()
        remote.foreground(true, "Wi-Fi", 1L)
        runCurrent()
        assertEquals(writes + 1, store.writes)
        assertEquals("new-token", store.token(tv))
        remote.background()
    }

    @Test
    fun foregroundAndQueueOwnership() = runTest {
        val remote = start()
        assertTrue(remote.state.value.live)
        remote.send(Command.Button(Key.MUTE))
        remote.background()
        runCurrent()
        assertEquals(Status.IDLE, remote.state.value.status)
        assertTrue(calls.isEmpty())
        remote.foreground(true, "Wi-Fi", 1L)
        runCurrent()
        assertEquals("token-first", opens.last().second)
        remote.select(other)
        runCurrent()
        assertEquals(null, opens.last().second)
        remote.send(Command.Button(Key.HOME))
        runCurrent()
        assertEquals(listOf("second" to Command.Button(Key.HOME)), calls)
        assertEquals(2, store.profiles.TVs.size)
        assertTrue(remote.state.value.tv!!.results.isEmpty())
        assertTrue(remote.state.value.history.any { it.endsWith("Home queued") })
        remote.mark("Navigation", "Passed")
        assertEquals("Passed", store.profiles.TVs.first().results["Navigation"])
        remote.forget()
        runCurrent()
        assertEquals(1, store.profiles.TVs.size)
        assertEquals(null, store.saved["second"])
    }

    @Test
    fun manualResetAfterExpiredToken() = runTest {
        val remote = start()
        expired = true
        remote.retry()
        runCurrent()
        assertEquals(Status.AUTH, remote.state.value.status)
        assertFalse(remote.state.value.allowPlain)
        remote.retry(reset = true)
        runCurrent()
        assertTrue(remote.state.value.live)
        assertNull(opens.last().second)
    }

    @Test
    fun restoresOnNewIpAndStopsAfterBoundedOutage() = runTest {
        val remote = start()
        changeIp = true
        remote.foreground(true, "Wi-Fi", 2L)
        advanceTimeBy(1100)
        runCurrent()
        assertEquals(moved.ip, remote.state.value.tv?.ip)
        assertEquals("token-first", opens.last().second)
        outage = true
        opens.clear()
        remote.retry()
        advanceTimeBy(60000)
        runCurrent()
        assertEquals(3, opens.size)
        assertEquals(Status.UNREACHABLE, remote.state.value.status)
        assertFalse(remote.state.value.allowPlain)
        assertEquals(0, wakeCount)
        remote.retry(wake = true)
        advanceTimeBy(30000)
        runCurrent()
        assertEquals(1, wakeCount)
        assertEquals(8, opens.size)
    }

    @Test
    fun permissionsAndNetworkLoss() = runTest {
        val remote = start()
        remote.foreground(false, "Wi-Fi", 1L)
        remote.scan()
        remote.retry()
        runCurrent()
        assertFalse(remote.state.value.live)
        assertEquals(1, opens.size)
        remote.foreground(true, "Offline", null)
        runCurrent()
        assertEquals(1, opens.size)
        remote.foreground(true, "Wi-Fi", 3L)
        runCurrent()
        assertEquals(2, opens.size)
        assertTrue(remote.state.value.live)
    }

    @Test
    fun immediateAppsAndDoublePower() = runTest {
        val remote =
            RemoteController(
                CoroutineScope(
                    backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)
                ),
                store,
                fake,
            )
        remote.foreground(true, "Wi-Fi", 1L)
        remote.select(tv)
        remote.send(Command.Apps)
        assertEquals("First", remote.state.value.apps?.first()?.name)
        assertFalse(remote.state.value.requesting)
        remote.send(Command.Button(Key.POWER))
        remote.send(Command.Button(Key.POWER))
        assertEquals(1, calls.count { it.second == Command.Button(Key.POWER) })
        remote.background()
    }

    @Test
    fun delayedWakeQueuesOnlyOneOnCommandAndNeverAToggle() = runTest {
        val remote = start()
        outage = true
        remote.retry()
        advanceTimeBy(4500)
        remote.retry(wake = true)
        remote.retry(wake = true)
        runCurrent()
        assertEquals(Status.STARTING, remote.state.value.status)
        advanceTimeBy(2600)
        assertFalse(remote.state.value.live)
        assertTrue(calls.isEmpty())
        outage = false
        advanceTimeBy(3500)
        runCurrent()
        assertTrue(remote.state.value.live)
        assertEquals("token-first", opens.last().second)
        remote.screenOn()
        remote.send(Command.Button(Key.POWER))
        remote.background()
        remote.foreground(true, "Wi-Fi", 2L)
        advanceTimeBy(20000)
        runCurrent()
        assertEquals(1, wakeCount)
        assertEquals(listOf(tv.id to Command.Button(Key.POWERON)), calls)
        assertFalse(remote.state.value.wakeGuard)
    }

    @Test
    fun cancellationDuringStartupNeverReplaysWake() = runTest {
        val remote = start()
        outage = true
        remote.retry()
        advanceTimeBy(5000)
        remote.retry(wake = true)
        runCurrent()
        remote.background()
        outage = false
        advanceTimeBy(60000)
        remote.foreground(true, "Wi-Fi", 1L)
        advanceTimeBy(5000)
        assertEquals(1, wakeCount)
        assertTrue(remote.state.value.live)
        assertTrue(calls.isEmpty())
    }

    @Test
    fun evidenceAndOverrideSurviveRediscoveryWithoutLeakingAcrossTvs() = runTest {
        val remote = start()
        remote.send(Command.Apps)
        runCurrent()
        remote.mac("02-11-22-33-44-55")
        remote.select(other)
        runCurrent()
        assertTrue(remote.state.value.tv!!.evidence.isEmpty())
        assertFalse(remote.state.value.tv!!.manualMac)
        remote.select(moved)
        runCurrent()
        assertEquals(moved.ip, remote.state.value.tv!!.ip)
        assertEquals(setOf(Feature.LIST), remote.state.value.tv!!.evidence)
        assertEquals("02:11:22:33:44:55", remote.state.value.tv!!.mac)
        remote.resetEvidence()
        assertTrue(remote.state.value.tv!!.evidence.isEmpty())
        assertEquals("token-first", store.token(tv))
    }

    @Test
    fun throttlesLaunchAndBoundsEventHistory() = runTest {
        val remote = start()
        val app = AppLink("custom.id", "Never export this")
        remote.application(app, Method.NATIVE)
        remote.application(app, Method.DEEP)
        runCurrent()
        assertEquals(listOf(tv.id to Command.Launch(app.copy(deep = false))), calls)
        repeat(80) {
            remote.send(Command.Button(Key.UP))
            runCurrent()
        }
        assertEquals(60, remote.state.value.history.size)
        assertFalse(remote.state.value.report("2", "17", "test").contains(app.name))
    }

    @Test
    fun standbyOnlyAfterOwnerPowerAndNoReconnectLoop() = runTest {
        val remote = start()
        shutdown = true
        remote.send(Command.Button(Key.POWER))
        advanceTimeBy(40000)
        assertEquals(Status.STANDBY, remote.state.value.status)
        assertEquals(1, opens.size)
        assertEquals(0, wakeCount)
        assertEquals(1, calls.size)
    }

    @Test
    fun listSilenceIsUnknownAndRetryStillWorks() = runTest {
        val remote = start()
        quiet = true
        remote.send(Command.Apps)
        advanceTimeBy(5400)
        assertTrue(remote.state.value.listingTimedOut)
        assertFalse(remote.state.value.requesting)
        assertTrue(remote.state.value.tv!!.evidence.isEmpty())
        quiet = false
        remote.send(Command.Apps)
        runCurrent()
        assertFalse(remote.state.value.listingTimedOut)
        assertTrue(Feature.LIST in remote.state.value.tv!!.evidence)
    }

    @Test
    fun delayedAppResponseCannotOverwriteANewSelectionOrDevice() = runTest {
        val remote = start()
        remote.application(catalog.first(), Method.DIAL)
        runCurrent()
        assertTrue(remote.state.value.busy)
        remote.clearAppMessage()
        advanceTimeBy(2000)
        assertEquals("", remote.state.value.appMessage)
        assertTrue(Feature.DIAL in remote.state.value.tv!!.evidence)
        remote.application(catalog.first(), Method.LOCAL, false)
        runCurrent()
        remote.select(other)
        advanceTimeBy(2300)
        assertEquals("", remote.state.value.appMessage)
        assertTrue(remote.state.value.tv!!.evidence.isEmpty())
        assertFalse(remote.state.value.busy)
    }

    @Test
    fun numberPadHistoryIsRedacted() = runTest {
        val remote = start()
        remote.send(Command.Button(Key.D4))
        runCurrent()
        assertTrue(remote.state.value.history.last().endsWith("Number key queued"))
    }

    @Test fun powerRequiresFreshEvidenceAndRejectsDoubleTaps() = runTest {
        val remote = start()
        powerReport = ReportedPower.On
        remote.power()
        remote.power()
        runCurrent()
        assertEquals(listOf(tv.id to Command.Button(Key.POWER)), calls)
        assertTrue(remote.state.value.recentPowerOff)
        assertEquals(PowerAction.SCREEN, powerChoice(remote.state.value))
    }

    @Test fun unknownDisplayNeedsIntentAndStaleMetadataCannotSwitchOff() = runTest {
        val remote = start()
        remote.select(tv.copy(reported = ReportedPower.On))
        runCurrent()
        remote.power()
        runCurrent()
        assertTrue(remote.state.value.confirmPower)
        assertTrue(calls.isEmpty())
        remote.background()
        assertFalse(remote.state.value.confirmPower)
    }

    @Test fun externalStandbyUsesOnlyScreenOn() = runTest {
        val remote = start()
        powerReport = ReportedPower.Standby
        remote.power()
        runCurrent()
        assertEquals(listOf(tv.id to Command.Button(Key.POWERON)), calls)
        assertEquals(PowerAction.WAIT, powerChoice(remote.state.value))
    }

    @Test fun disconnectedAndNoNetworkAreDifferent() = runTest {
        val remote = start()
        val s = remote.state.value
        assertEquals(PowerAction.WAKE,powerChoice(s.copy(status=Status.UNREACHABLE)))
        assertEquals(PowerAction.HELP,powerChoice(s.copy(status=Status.CHANGED)))
        assertEquals(PowerAction.HELP,powerChoice(s.copy(network="Offline")))
        assertEquals(PowerAction.WAIT,powerChoice(s.copy(status=Status.STARTING)))
    }

    @Test fun routeOverridesBelongToOneTvAndOneId() = runTest {
        val remote = start()
        val target = tv.copy(pin="pin", model="UN55NU7100FXZA")
        val app = catalog.first()
        assertEquals(Method.SECURE,target.preferred(app))
        assertEquals(Method.DEEP,tv.copy(pin="pin").preferred(app))
        assertEquals(Method.DEEP,target.copy(plain=true).preferred(app))
        remote.rememberRoute(app, Method.NATIVE)
        remote.options(Preferences(locked=true,notification=true))
        val profiles = Profiles.decode(store.profiles.encode())
        assertEquals(store.profiles,profiles)
        val saved=profiles.TVs.first()
        assertEquals(Method.NATIVE,saved.preferred(app))
        assertEquals(Method.DEEP,saved.preferred(catalog[1]))
        assertTrue(other.routes.isEmpty())
        remote.rememberRoute(app,null)
        assertTrue(remote.state.value.tv!!.routes.isEmpty())
    }

    @Test fun quickSurfaceNeverStartsFirstPairing() = runTest {
        store.profiles=Profiles(listOf(tv.copy(pin="pin")))
        val remote = RemoteController(backgroundScope,store,fake)
        remote.savedOnly=true
        remote.foreground(true,"Wi-Fi",1L)
        runCurrent()
        assertTrue(opens.isEmpty())
        assertEquals(Status.AUTH,remote.state.value.status)
        // The quick surface's own network refresh keeps the pending retry.
        remote.foreground(true,"Wi-Fi",1L)
        remote.background()
        // Opening the full app retries once instead of leaving Approval needed.
        remote.savedOnly=false
        remote.foreground(true,"Wi-Fi",1L)
        runCurrent()
        assertEquals(1, opens.size)
        assertTrue(remote.state.value.live)
        // A real approval refusal from the full app still waits for the owner.
        expired = true
        remote.retry()
        runCurrent()
        assertEquals(Status.AUTH,remote.state.value.status)
        remote.background()
        remote.foreground(true,"Wi-Fi",1L)
        runCurrent()
        assertEquals(2, opens.size)
        assertEquals(Status.AUTH,remote.state.value.status)
    }

    @Test fun resumeAfterStandbyChecksForExternalStartupWithoutToggling() = runTest {
        var now = 1L
        val remote = RemoteController(backgroundScope, store, fake) { now }
        remote.foreground(true, "Wi-Fi", 1L)
        remote.select(tv)
        runCurrent()
        val first = remote.state.value.attempt
        shutdown = true
        remote.send(Command.Button(Key.POWER))
        runCurrent()
        assertEquals(Status.STANDBY, remote.state.value.status)
        remote.background()
        now += 20_000_000_000L
        remote.savedOnly = true
        remote.foreground(true, "Wi-Fi", 1L)
        runCurrent()
        assertEquals(1, opens.size)
        remote.background()
        remote.savedOnly = false
        remote.foreground(true, "Wi-Fi", 1L)
        runCurrent()
        assertTrue(remote.state.value.live)
        assertTrue(remote.state.value.attempt > first)
        assertEquals(1, calls.size)
        assertEquals(0, wakeCount)
        val active = remote.state.value.attempt
        remote.select(other)
        runCurrent()
        assertTrue(remote.state.value.attempt > active)
    }

    @Test fun showLaunchIsBoundToConsentAndCurrentConnection() = runTest {
        val remote = start()
        val saved = remote.state.value.tv!!
        val attempt = remote.state.value.attempt
        val request = NetflixRequest("80057281", TitleRoute.PAIRED)
        fun launch(shown: Tv = saved) = remote.showRequest(shown, attempt, request) {}
        assertFalse(launch())
        remote.titleMethod(saved, TitleRoute.PAIRED)
        assertFalse(launch(other))
        assertTrue(launch())
        assertFalse(launch())
        runCurrent()
        assertEquals(request, (calls.single().second as Command.Launch).show)
        assertFalse(remote.state.value.report("1", "17", "test").contains(request.id))
        remote.background()
        remote.foreground(true, "Wi-Fi", 1L)
        runCurrent()
        assertFalse(launch())
        assertEquals(1, calls.size)
    }
}
