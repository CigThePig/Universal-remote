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
        val saved = mutableMapOf<String, String?>()

        override suspend fun token(tv: Tv) = saved[tv.id]

        override suspend fun saveToken(tv: Tv, token: String?) {
            saved[tv.id] = token
        }
    }

    private val store = Memory()
    private val opens = mutableListOf<Pair<String, String?>>()
    private val calls = mutableListOf<Pair<String, Command>>()
    private var outage = false
    private var expired = false
    private var wakeCount = 0
    private var changeIp = false
    private val fake =
        object : Provider {
            override fun scan() = flowOf(other, moved)

            override suspend fun identify(ip: String) = moved

            override suspend fun wake(mac: String): WakeReceipt {
                wakeCount++
                return WakeReceipt(12, true)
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
                emit(Signal.Connected("pin", "token-" + tv.id))
                commands.collect {
                    calls.add(tv.id to it)
                    if (it == Command.Apps)
                        emit(Signal.Received(Event.Apps(listOf(AppLink("first", "First")))))
                    else if (it is Command.Button && it.key == Key.POWER)
                        emit(Signal.Queued("Power"))
                    else emit(Signal.Queued("Key"))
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
        assertTrue(remote.state.value.history.any { it.endsWith("Key queued") })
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
}
