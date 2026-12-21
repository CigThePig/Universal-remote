package dev.ross.remote

import java.net.Proxy
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CompatibilityTest {
    private val host = "127.0.0.1"
    private val tv = Tv(host, "private", pin = "certificate")
    private val netflix = "11101200001"
    private val info =
        """{"name":"Den","device":{"modelName":"UN55NU7100","duid":"uuid:private","TokenAuthSupport":"true","wifiMac":"20:11:22:33:44:55","networkType":"wireless"}}"""

    @Test
    fun simulatedNu7100AndWiredVariant() {
        val wifi = Samsung.info("192.168.1.34", info)!!
        assertEquals("Wi-Fi", wifi.networkType)
        assertEquals(wifi.wifiMac, wifi.mac)
        assertEquals(ReportedPower.Unknown, wifi.reported)
        val cable = info.replace("wireless", "wired")
        assertEquals("", Samsung.info(wifi.ip, cable)!!.mac)
        val fields = JSONObject(cable)
        fields
            .getJSONObject("device")
            .put("ethernetMac", "10-20-30-40-50-60")
            .put("PowerState", "standby")
        val wired = Samsung.info(wifi.ip, fields.toString())!!
        assertEquals("10:20:30:40:50:60", wired.mac)
        assertEquals(wifi.id, wired.id)
        assertEquals(ReportedPower.Standby, wired.reported)
    }

    @Test
    fun directedWakeFollowsMaskAndMacMustBeUnicast() {
        val route = WakeRoute("192.168.2.37", 23) {}
        assertEquals(
            listOf(
                "192.168.3.255" to 9,
                "192.168.3.255" to 7,
                "255.255.255.255" to 9,
                "255.255.255.255" to 7,
            ),
            wakeTargets(route),
        )
        assertEquals("10.34.1.127", broadcast("10.34.1.65", 26))
        assertEquals("172.19.255.255", broadcast("172.19.2.43", 16))
        for (prefix in listOf(-1, 8, 15, 31, 32, 33)) assertNull(broadcast(route.ip, prefix))
        assertNull(broadcast("8.8.8.8", 24))
        assertNull(broadcast("10.0.0.64", 26))
        assertNull(broadcast("10.0.0.127", 26))
        assertEquals("A2:BB:CC:DD:EE:FF", normalizeMac("a2bbccddeeff"))
        listOf(
                "33:11:22:33:44:55",
                "22:11:22:33:44",
                "2:211:22:33:44:55",
                "22:11-22:33:44:55",
                "000000000000",
            )
            .forEach { assertTrue(runCatching { magicPacket(it) }.isFailure) }
    }

    @Test
    fun appListsAndManualIdsAreConstrained() {
        val empty = Samsung.event("""{"event":"ed.installedApp.get","data":{"data":[]}}""")
        assertEquals(Event.Apps(emptyList()), empty)
        assertEquals(
            Event.Invalid,
            Samsung.event("""{"event":"ed.installedApp.get","data":false}"""),
        )
        val list =
            Samsung.event(
                """{"event":"ed.installedApp.get","data":[{"appId":"../x"},{"appId":"org.tizen.browser","app_type":"2"},{"appId":"org.tizen.browser"}]}"""
            ) as Event.Apps
        val app = list.items.single()
        assertEquals("org.tizen.browser", app.id)
        val frame = JSONObject(Samsung.frame(Command.Launch(app)))
        assertEquals("ms.channel.emit", frame.getString("method"))
        val params = frame.getJSONObject("params")
        assertEquals("host", params.getString("to"))
        assertEquals("DEEP_LINK", params.getJSONObject("data").getString("action_type"))
        assertEquals(
            Event.LaunchReply(404),
            Samsung.event("""{"event":"ed.apps.launch","data":404}"""),
        )
        assertTrue(catalog.all { validAppId(it.id) })
        listOf("", "../", "x?token=z", "http://remote", "x\ny", "a".repeat(97)).forEach {
            assertFalse(validAppId(it))
        }
        assertNull(dialName("org.tizen.browser"))
    }

    @Test
    fun noVisibilityClaimWithoutMatchingResponse() {
        assertEquals(
            AppStatus.UNKNOWN,
            parseStatus(netflix, Method.LOCAL, """{"id":"other","visible":true}"""),
        )
        assertEquals(
            AppStatus.UNKNOWN,
            parseStatus(netflix, Method.DIAL, "<name>YouTube</name><state>running</state>"),
        )
        assertEquals(AppStatus.UNKNOWN, parseStatus(netflix, Method.SECURE, "{"))
        assertEquals(
            AppStatus.STOPPED,
            parseStatus(netflix, Method.SECURE, """{"id":"11101200001","running":false}"""),
        )
        assertEquals(
            AppStatus.RUNNING,
            parseStatus(
                netflix,
                Method.LOCAL,
                """{"id":"11101200001","running":true,"visible":false}""",
            ),
        )
    }

    private fun client(server: MockWebServer) =
        LocalServices(
            OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
            { it == host },
            server.port,
            server.port,
            server.port,
            server.port,
        )

    @Test
    fun restAndDialEachWriteOnceThenReadState() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = client(server)
            for (method in listOf(Method.LOCAL, Method.DIAL)) {
                val dial = method == Method.DIAL
                val body =
                    if (dial) "<service><name>Netflix</name><state>running</state></service>"
                    else """{"id":"11101200001","visible":true}"""
                server.enqueue(MockResponse.Builder().code(201).build())
                server.enqueue(MockResponse.Builder().body(body).build())
                val result = api.app(tv, netflix, method, true)
                assertTrue(result.transmitted)
                assertEquals(201, result.response)
                assertEquals(if (dial) AppStatus.RUNNING else AppStatus.VISIBLE, result.status)
                for (verb in listOf("POST", "GET")) {
                    val call = server.takeRequest()
                    assertEquals(verb, call.method)
                    assertEquals(
                        if (dial) "/ws/app/Netflix" else "/api/v2/applications/$netflix",
                        call.target,
                    )
                    assertNull(call.headers["Authorization"])
                    assertEquals(0L, call.bodySize)
                }
            }
            assertEquals(4, server.requestCount)
        }
    }

    @Test
    fun refusingRedirectingAndBusyEndpointsDoNotTriggerReplay() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = client(server)
            val errors =
                mapOf(
                    404 to AppStatus.MISSING,
                    405 to AppStatus.UNSUPPORTED,
                    403 to AppStatus.DENIED,
                    307 to AppStatus.UNKNOWN,
                    503 to AppStatus.UNKNOWN,
                )
            for ((code, status) in errors) {
                server.enqueue(
                    MockResponse.Builder()
                        .code(code)
                        .addHeader("Location", "/other")
                        .addHeader("Retry-After", "0")
                        .build()
                )
                assertEquals(status, api.app(tv, netflix, Method.LOCAL, true).status)
            }
            assertTrue(runCatching { api.app(tv, "foo/../x", Method.LOCAL, true) }.isFailure)
            assertTrue(
                runCatching { api.app(tv.copy(ip = "8.8.8.8"), netflix, Method.LOCAL, true) }
                    .isFailure
            )
            assertEquals(errors.size, server.requestCount)
        }
    }

    @Test
    fun volumeReadsOnlyRenderingControlAndRejectsOutOfRangeValues() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val api = client(server)
            for ((vol, mute) in listOf(18 to 1, 110 to 2)) {
                server.enqueue(
                    MockResponse.Builder().body("<CurrentVolume>$vol</CurrentVolume>").build()
                )
                server.enqueue(
                    MockResponse.Builder().body("<CurrentMute>$mute</CurrentMute>").build()
                )
                assertEquals(
                    if (vol == 18) AudioState(18, true) else AudioState(null, null),
                    api.audio(tv),
                )
                for (field in listOf("Volume", "Mute")) {
                    val req = server.takeRequest()
                    assertEquals("/upnp/control/RenderingControl1", req.target)
                    assertTrue(req.headers["SOAPACTION"]!!.contains("#Get$field"))
                }
            }
        }
    }

    @Test
    fun oldProfilesLoadAndNewEvidenceIsPrivate() {
        val old =
            Profiles.decode(
                """{"theme":"Dark","shortcut":"SOURCE","devices":[{"ip":"10.0.0.1","id":"private","name":"Living space","pin":"certvalue","mac":"A2:11:22:33:44:55","results":{"Navigation":"Passed"},"favorites":[]}]}"""
            )
        val saved = old.TVs.single()
        assertEquals(Sensitivity.Normal, old.prefs.sensitivity)
        assertFalse(saved.manualMac)
        val changed =
            saved.copy(
                networkType = "Wi-Fi",
                manualMac = true,
                evidence = setOf(Feature.LIST),
                favorites = listOf(AppLink(netflix, "A private show")),
            )
        val profiles = old.upsert(changed)
        assertEquals(profiles, Profiles.decode(profiles.encode()))
        val report =
            State(profiles, tv = changed, apps = changed.favorites).report("2", "17", "test")
        listOf(saved.ip, saved.id, saved.name, saved.pin, saved.mac, netflix, "A private show")
            .forEach { assertFalse(report.contains(it)) }
        assertTrue(report.contains("App list response"))
        assertTrue(report.contains("Navigation = Passed"))
    }

    @Test fun titlesUseOneWriteOnTheRecognizedPathOnly() = runBlocking {
        val xml = "<service><name>Netflix</name><state>running</state></service>"
        for ((route, expected) in listOf(
            TitleRoute.CATALOG to "m=https://api-global.netflix.com/catalog/titles/movies/80057281&source_type=4",
            TitleRoute.WATCH to "m=https://www.netflix.com/watch/80057281&source_type=4",
            TitleRoute.DETAILS to "m=https://www.netflix.com/title/80057281&source_type=4",
            TitleRoute.CLASSIC to "v=80057281"
        )) MockWebServer().use { server ->
            server.start()
            if (route == TitleRoute.DETAILS) server.enqueue(MockResponse.Builder().code(404).build())
            server.enqueue(MockResponse.Builder().body(xml).build())
            server.enqueue(MockResponse.Builder().code(201).build())
            server.enqueue(MockResponse.Builder().body(xml).build())
            val result = client(server).title(tv, NetflixRequest("80057281", route))
            assertEquals(201, result.response)
            assertEquals(AppStatus.RUNNING, result.status)
            if (route == TitleRoute.DETAILS) {
                val probe = server.takeRequest()
                assertEquals("GET", probe.method)
                assertEquals("close", probe.headers["Connection"])
            }
            val path = if (route in listOf(TitleRoute.CATALOG, TitleRoute.WATCH)) "/ws/apps/Netflix" else "/ws/app/Netflix"
            for (verb in listOf("GET", "POST", "GET")) {
                val req = server.takeRequest()
                assertEquals(verb, req.method)
                assertEquals(path, req.target)
                assertEquals("close", req.headers["Connection"])
                assertNull(req.headers["Authorization"])
                if (verb == "POST") assertEquals(expected, req.body?.utf8())
            }
        }
    }

    @Test fun refusedOrAmbiguousLaunchNeverReplays() = runBlocking {
        for (code in listOf(403, 307, 503)) MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(405).build())
            server.enqueue(MockResponse.Builder().code(404).build())
            server.enqueue(MockResponse.Builder().code(code).addHeader("Retry-After", "0").build())
            val result = client(server).title(tv, NetflixRequest("80057281", TitleRoute.WATCH))
            assertEquals(code, result.response)
            assertEquals(3, server.requestCount)
        }
    }
}
