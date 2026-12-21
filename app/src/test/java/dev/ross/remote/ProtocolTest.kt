package dev.ross.remote

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test
    fun keySet() {
        val expected =
            "POWER UP DOWN LEFT RIGHT ENTER RETURN HOME SOURCE MENU EXIT VOLUP VOLDOWN MUTE CHUP CHDOWN PLAY PAUSE STOP FF REWIND CHDOWN CHUP INFO GUIDE TOOLS CH_LIST RED GREEN YELLOW BLUE HDMI HDMI1 HDMI2 HDMI3 HDMI4 0 1 2 3 4 5 6 7 8 9 TV POWERON"
                .split(" ")
        assertEquals(expected.map { "KEY_$it" }, Key.entries.map { it.code })
        for (key in Key.entries) {
            val json = JSONObject(Samsung.frame(Command.Button(key)))
            assertEquals("ms.remote.control", json.getString("method"))
            val p = json.getJSONObject("params")
            assertEquals("Click", p.getString("Cmd"))
            assertEquals(key.code, p.getString("DataOfCmd"))
            assertEquals("SendRemoteKey", p.getString("TypeOfRemote"))
            assertEquals("false", p.get("Option"))
        }
    }

    @Test
    fun textAndLaunch() {
        val text = JSONObject(Samsung.frame(Command.Type("café"))).getJSONObject("params")
        assertEquals("Y2Fmw6k=", text.getString("Cmd"))
        assertEquals("SendInputString", text.getString("TypeOfRemote"))
        val apps =
            Samsung.event(
                """{"event":"ed.installedApp.get","data":{"data":[{"name":"Example","appId":"1","app_type":1},{"name":"Missing ID"}]}}"""
            ) as Event.Apps
        assertEquals(listOf(AppLink("1", "Example", false)), apps.items)
        val launch =
            JSONObject(Samsung.frame(Command.Launch(apps.items.single()))).getJSONObject("params")
        assertEquals("ed.apps.launch", launch.getString("event"))
        assertEquals("NATIVE_LAUNCH", launch.getJSONObject("data").getString("action_type"))
        assertEquals("1", launch.getJSONObject("data").getString("appId"))
    }

    @Test
    fun capabilities() {
        assertNull(Samsung.info("192.168.1.5", "{}"))
        assertNull(Samsung.info("192.168.1.5", """{"device":{"modelName":"printer"}}"""))
        val old =
            Samsung.info(
                "10.0.0.2",
                """{"type":"Samsung SmartTV","device":{"TokenAuthSupport":"false","modelName":"K"}}""",
            )!!
        assertEquals(false, old.tokenSupport)
        assertEquals("10.0.0.2", old.id)
        val new =
            Samsung.info(
                "10.0.0.3",
                """{"device":{"modelName":"Q","duid":"uuid:abcd","TokenAuthSupport":true,"wifiMac":"10-20-30-40-50-60"}}""",
            )!!
        assertEquals("abcd", new.id)
        assertEquals("10:20:30:40:50:60", new.mac)
        assertEquals(true, new.tokenSupport)
        val spoof =
            Samsung.info(
                "10.0.0.4",
                JSONObject()
                    .put("name", "Den\u2067vt.exe\u2069\u202Etxt")
                    .put("device", JSONObject().put("modelName", "Q").put("TokenAuthSupport", true))
                    .toString(),
            )!!
        assertEquals("Denvt.exetxt", spoof.name)
    }

    @Test
    fun destinationFilter() {
        for (bad in
            listOf(
                "172.32.0.1",
                "127.0.0.1",
                "192.168.0.255",
                "10.1.2.3/",
                "10.0.0.001",
                "1.1.1.1",
                "10.0.0.1:90",
                "10.1.1.1@x",
            )) assertFalse(localAddress(bad))
        val reply =
            "HTTP/1.1 200 OK\r\nST: urn:samsung.com:device:RemoteControlReceiver:1\r\nLOCATION: http://example.org"
        assertEquals("172.18.1.3", ssdpReply(reply, "172.18.1.3"))
        assertNull(ssdpReply(reply, "8.8.8.8"))
        assertNull(ssdpReply("HTTP/1.1 200 OK\r\nprinter", "192.168.1.2"))
    }

    @Test
    fun wakeFormat() {
        assertEquals("", normalizeMac("ff:ff:ff:ff:ff:ff"))
        assertEquals("", normalizeMac("00:00:00:00:00:00"))
        val b = magicPacket("02:03:04:05:06:07")
        assertEquals(102, b.size)
        assertTrue(b.take(6).all { it.toInt() == -1 })
        for (i in 1..16) assertArrayEquals(
            byteArrayOf(2, 3, 4, 5, 6, 7),
            b.copyOfRange(6 * i, 6 * i + 6),
        )
    }

    @Test
    fun persistenceAndRedaction() {
        val a =
            Tv(
                "10.0.0.1",
                "id-secret",
                "private",
                "model-secret",
                "firmware-secret",
                "02:11:22:33:44:55",
                true,
                "private-pin",
                favorites = listOf(AppLink("private-app", "private")),
                results = mapOf("Pairing" to "Passed"),
            )
        val b = Tv("10.0.1.1", plain = true)
        val list =
            Profiles(prefs = Preferences(Appearance.Dark, false, true, true, Key.INFO))
                .upsert(a)
                .upsert(b)
                .upsert(a)
        val stored = Profiles.decode(list.encode())
        assertEquals(list, stored)
        assertEquals(listOf(a, b), stored.TVs)
        assertEquals(Profiles(), Profiles.decode("broken"))
        val report = State(stored, a, Status.LIVE).report("1", "17", "build")
        for (secret in listOf("secret", "private", "10.0", a.mac)) assertFalse(
            report.contains(secret)
        )
        assertTrue(report.contains("Pairing = Passed"))
    }
}
