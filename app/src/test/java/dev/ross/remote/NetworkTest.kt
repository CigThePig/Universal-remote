package dev.ross.remote

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NetworkTest {
    private val host = "127.0.0.1"
    private val tv = Tv(host)
    private val ready = """{"event":"ms.channel.connect","data":{"token":"A+b &?"}}"""
    private val reject = """{"event":"ms.channel.unauthorized"}"""

    private fun net(server: MockWebServer, timeout: Long = 3000) =
        SamsungNetwork(server.port, server.port, { setOf(host) }, { it == host }, timeout)

    private fun tlsServer(): MockWebServer {
        val cert = HeldCertificate.Builder().commonName("simulated-tv").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        return MockWebServer().apply {
            useHttps(tls.sslSocketFactory())
            start()
        }
    }

    private fun socket(vararg initial: String, receive: (WebSocket, String) -> Unit = { _, _ -> }) =
        MockResponse.Builder()
            .webSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        initial.forEach(webSocket::send)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) =
                        receive(webSocket, text)

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(1000, null)
                    }
                }
            )
            .build()

    @Test
    fun realDiscoveryProbeAndParsing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse.Builder()
                    .body(
                        """{"type":"Samsung SmartTV","name":"Den","device":{"TokenAuthSupport":true,"modelName":"ABC"}}"""
                    )
                    .build()
            )
            assertEquals("Den", net(server).scan().single().name)
            assertEquals("/api/v2/", server.takeRequest().target)
        }
    }

    @Test
    fun selfSignedPairingReuseAndExpiry() = runBlocking {
        tlsServer().use { server ->
            server.enqueue(socket("bad", """{"event":"ms.channel.ready"}""", ready))
            server.enqueue(socket(ready))
            server.enqueue(socket(reject))
            val provider = net(server)
            val all = withTimeout(6000) { provider.session(tv, null, emptyFlow()).take(3).toList() }
            assertEquals(Signal.Pairing, all.first())
            assertEquals(Signal.Received(Event.Invalid), all[1])
            val approval = all.last() as Signal.Connected
            assertFalse(approval.pin.isEmpty())
            val request = server.takeRequest()
            assertEquals(Samsung.path, request.url.encodedPath)
            assertNull(request.url.queryParameter("token"))
            assertEquals("A+b &?", approval.token)
            val known = tv.copy(pin = approval.pin)
            val second =
                provider.session(known, approval.token, emptyFlow()).first {
                    it is Signal.Connected
                }
            assertEquals(approval.pin, (second as Signal.Connected).pin)
            assertEquals(approval.token, server.takeRequest().url.queryParameter("token"))
            assertEquals(
                Signal.End(Failure.AUTH),
                provider.session(known, "expired", emptyFlow()).last(),
            )
            assertEquals("expired", server.takeRequest().url.queryParameter("token"))
        }
    }

    @Test
    fun certificateChangeStopsBeforeToken() = runBlocking {
        tlsServer().use { server ->
            server.enqueue(socket(ready))
            val result =
                net(server).session(tv.copy(pin = "different"), "sensitive", emptyFlow()).last()
            assertEquals(Signal.End(Failure.PIN), result)
            assertNull(server.takeRequest(100, TimeUnit.MILLISECONDS)?.url?.queryParameter("token"))
        }
    }

    @Test
    fun plainCommandsAndUnsupportedResponse() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val frames = CopyOnWriteArrayList<String>()
            server.enqueue(
                socket(ready) { ws, data ->
                    frames.add(JSONObject(data).getJSONObject("params").getString("Cmd"))
                    if (frames.size == 3) {
                        ws.send("""{"event":"ms.error","data":{"message":"unavailable"}}""")
                        ws.close(1001, "shutdown")
                    }
                }
            )
            val commands = flowOf(Command.Button(Key.ENTER, true), Command.Button(Key.HOME))
            val events =
                withTimeout(5000) {
                    net(server).session(tv.copy(plain = true), "secret", commands).toList()
                }
            assertNull(server.takeRequest().url.queryParameter("token"))
            assertNull(events.filterIsInstance<Signal.Connected>().single().token)
            assertEquals(listOf("Press", "Release", "Click"), frames)
            assertTrue(events.contains(Signal.Queued(Command.Button(Key.HOME))))
            assertTrue(events.contains(Signal.Received(Event.Error)))
            assertEquals(Signal.End(Failure.CLOSED), events.last())
        }
    }

    @Test
    fun approvalTimeout() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(socket())
            assertEquals(
                Signal.End(Failure.TIMEOUT),
                net(server, 320).session(tv.copy(plain = true), null, emptyFlow()).last(),
            )
        }
    }

    @Test
    fun delayedRejectedPairing() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(
                MockResponse.Builder().headersDelay(150, TimeUnit.MILLISECONDS).code(403).build()
            )
            assertEquals(
                Signal.End(Failure.AUTH),
                net(server).session(tv.copy(plain = true), null, emptyFlow()).single(),
            )
        }
    }

    @Test
    fun keyboardLifecycleAndOptionalFinishAreSerializedOnSocket() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val frames = CopyOnWriteArrayList<JSONObject>()
            server.enqueue(
                socket(ready, """{"event":"ms.remote.imeStart"}""") { ws, text ->
                    frames.add(JSONObject(text))
                    if (frames.size == 4) {
                        ws.send("""{"event":"ms.remote.imeEnd"}""")
                        ws.send("""{"event":"ms.error"}""")
                        ws.close(1000, null)
                    }
                }
            )
            val sample = "  café 📺 + %\n열  "
            val events =
                withTimeout(5000) {
                    net(server)
                        .session(
                            tv.copy(plain = true),
                            null,
                            flowOf(
                                Command.Type(sample),
                                Command.Type("second", false),
                                Command.Button(Key.ENTER),
                            ),
                        )
                        .toList()
                }
            assertTrue(events.contains(Signal.Received(Event.TextField)))
            assertTrue(events.contains(Signal.Received(Event.TextClosed)))
            assertTrue(events.contains(Signal.Received(Event.Error)))
            assertTrue(frames.all { it.getString("method") == "ms.remote.control" })
            val p = frames.map { it.getJSONObject("params") }
            assertEquals(
                listOf("SendInputString", "SendInputEnd", "SendInputString", "SendRemoteKey"),
                p.map { it.getString("TypeOfRemote") },
            )
            assertEquals("base64", p.first().getString("DataOfCmd"))
            assertEquals(
                sample,
                String(
                    java.util.Base64.getDecoder().decode(p.first().getString("Cmd")),
                    Charsets.UTF_8,
                ),
            )
            assertEquals(1, p[1].length())
            assertEquals("KEY_ENTER", p.last().getString("DataOfCmd"))
            assertFalse(events.toString().contains("café"))
        }
    }

    @Test
    fun secureStateUsesSamePinAsRemoteAndNeverForwardsToken() = runBlocking {
        tlsServer().use { server ->
            server.enqueue(socket(ready))
            server.enqueue(MockResponse.Builder().body("""{"id":"abc","visible":true}""").build())
            val provider = net(server)
            val result =
                provider.session(tv, null, emptyFlow()).first { it is Signal.Connected }
                    as Signal.Connected
            server.takeRequest()
            assertEquals(
                AppStatus.VISIBLE,
                provider.app(tv.copy(pin = result.pin), "abc", Method.SECURE, false).status,
            )
            assertEquals("/api/v2/applications/abc", server.takeRequest().target)
            assertEquals(
                AppStatus.UNKNOWN,
                provider.app(tv.copy(pin = "changed"), "abc", Method.SECURE, false).status,
            )
            assertEquals(2, server.requestCount)
        }
    }
}
