package dev.ross.remote

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

enum class Key(val label: String, val wire: String = "", val repeat: Boolean = false) {
    POWER("Power"),
    UP("Up", repeat = true),
    DOWN("Down", repeat = true),
    LEFT("Left", repeat = true),
    RIGHT("Right", repeat = true),
    ENTER("OK"),
    RETURN("Back"),
    HOME("Home"),
    SOURCE("Source"),
    MENU("Menu"),
    EXIT("Exit"),
    VOLUP("Volume up", repeat = true),
    VOLDOWN("Volume down", repeat = true),
    MUTE("Mute"),
    CHUP("Channel up", repeat = true),
    CHDOWN("Channel down", repeat = true),
    PLAY("Play"),
    PAUSE("Pause"),
    STOP("Stop"),
    FF("Fast forward"),
    REWIND("Rewind"),
    PREVIOUS("Previous", "CHDOWN"),
    NEXT("Next", "CHUP"),
    INFO("Info"),
    GUIDE("Guide"),
    TOOLS("Tools"),
    CH_LIST("Channels"),
    RED("Red"),
    GREEN("Green"),
    YELLOW("Yellow"),
    BLUE("Blue"),
    HDMI("HDMI"),
    HDMI1("HDMI 1"),
    HDMI2("HDMI 2"),
    HDMI3("HDMI 3"),
    HDMI4("HDMI 4"),
    D0("0", "0"),
    D1("1", "1"),
    D2("2", "2"),
    D3("3", "3"),
    D4("4", "4"),
    D5("5", "5"),
    D6("6", "6"),
    D7("7", "7"),
    D8("8", "8"),
    D9("9", "9"),
    TV("Live TV"),
    POWERON("Screen on");

    val code
        get() = "KEY_" + wire.ifEmpty { name }
}

data class Tv(
    val ip: String,
    val id: String = ip,
    val name: String = "Samsung TV",
    val model: String = "",
    val firmware: String = "",
    val mac: String = "",
    val tokenSupport: Boolean? = null,
    val pin: String = "",
    val plain: Boolean = false,
    val favorites: List<AppLink> = emptyList(),
    val results: Map<String, String> = emptyMap(),
    val networkType: String = "",
    val wifiMac: String = "",
    val wiredMac: String = "",
    val manualMac: Boolean = false,
    val evidence: Set<Feature> = emptySet(),
    val reported: ReportedPower = ReportedPower.Unknown,
    val routes: Map<String, Method> = emptyMap(),
    val titleRoute: TitleRoute? = null,
)

data class AppLink(val id: String, val name: String, val deep: Boolean = true)

sealed interface Command {
    data class Button(val key: Key, val hold: Boolean = false) : Command

    data object Apps : Command

    data class Launch(val app: AppLink, val show: NetflixRequest? = null) : Command {
        init { require(show == null || (show.route == TitleRoute.PAIRED && dialName(app.id) == "Netflix" && app.deep)) }
    }

    class Type(val text: String, val finish: Boolean = true) : Command

    data object Finish : Command
}

// Diagnostic name for the session history. Never includes typed text or app titles.
val Command.label: String
    get() =
        when (this) {
            is Command.Button -> key.label
            is Command.Type -> if (finish) "Text + input end" else "Text only"
            Command.Finish -> "Input end"
            is Command.Launch -> "Launch"
            Command.Apps -> "App list"
        }

sealed interface Event {
    class Ready(val token: String?) : Event

    data object Denied : Event

    data object Error : Event

    data object Other : Event

    data object Invalid : Event

    data object TextField : Event

    data object TextClosed : Event

    data class LaunchReply(val code: Int?) : Event

    data class Apps(val items: List<AppLink>) : Event
}

fun localAddress(ip: String): Boolean {
    val parts = ip.split('.')
    if (parts.size != 4) return false
    val n =
        parts.map { s ->
            val v = s.toIntOrNull() ?: return false
            if (v !in 0..255 || v.toString() != s) return false
            v
        }
    return n[3] in 1..254 &&
        (n[0] == 10 || n[0] == 172 && n[1] in 16..31 || n[0] == 192 && n[1] == 168)
}

fun normalizeMac(value: String): String {
    val raw = value.trim().uppercase()
    if (
        !(Regex("[0-9A-F]{12}").matches(raw) ||
            Regex("[0-9A-F]{2}([:-])[0-9A-F]{2}(?:\\1[0-9A-F]{2}){4}").matches(raw))
    )
        return ""
    val s = raw.replace(":", "").replace("-", "")
    if (s == "000000000000" || s.take(2).toInt(16) % 2 != 0) return ""
    return s.chunked(2).joinToString(":")
}

fun magicPacket(mac: String): ByteArray {
    require(normalizeMac(mac).isNotEmpty())
    val bytes = normalizeMac(mac).split(":").map { it.toInt(16).toByte() }
    return ByteArray(102) { if (it < 6) (-1).toByte() else bytes[it % 6] }
}

private fun JSONObject.field(key: String) =
    optString(key)
        .take(100)
        // Drop bidi embeddings, overrides and isolates so a TV name cannot reorder text.
        .filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
        .trim()
        .takeUnless { it == "null" }
        .orEmpty()

object Samsung {
    fun encoded(value: String): String = Base64.getEncoder().encodeToString(value.toByteArray())

    const val path = "/api/v2/channels/samsung.remote.control"

    fun info(ip: String, raw: String): Tv? =
        runCatching {
                val root = JSONObject(raw)
                val d = root.getJSONObject("device")
                val model = d.field("modelName").ifEmpty { d.field("model") }
                if (
                    !root.field("type").contains("Samsung", true) &&
                        d.field("type") != "Samsung SmartTV" &&
                        !(model.isNotEmpty() &&
                            (d.has("TokenAuthSupport") || d.field("OS") == "Tizen"))
                )
                    return null
                val wifi = normalizeMac(d.field("wifiMac"))
                val wired =
                    normalizeMac(d.field("ethernetMac")).ifEmpty {
                        normalizeMac(d.field("wiredMac"))
                    }
                val generic = normalizeMac(d.field("mac"))
                val kind =
                    when (d.field("networkType").lowercase()) {
                        "wired",
                        "ethernet" -> "Ethernet"
                        "wireless",
                        "wifi",
                        "wi-fi" -> "Wi-Fi"
                        else -> ""
                    }
                val mac =
                    when (kind) {
                        "Ethernet" -> wired.ifEmpty { generic }
                        "Wi-Fi" -> wifi.ifEmpty { generic }
                        else -> generic.ifEmpty { wifi.ifEmpty { wired } }
                    }
                val power =
                    when (d.field("PowerState").lowercase()) {
                        "on" -> ReportedPower.On
                        "standby" -> ReportedPower.Standby
                        "off" -> ReportedPower.Off
                        else -> ReportedPower.Unknown
                    }
                val id =
                    d.field("duid")
                        .ifEmpty { root.field("id") }
                        .removePrefix("uuid:")
                        .ifEmpty { mac }
                        .ifEmpty { ip }
                val name = root.field("name").ifEmpty { d.field("name") }.ifEmpty { "Samsung TV" }
                Tv(
                    ip,
                    id,
                    name,
                    model,
                    d.field("firmwareVersion").ifEmpty { d.field("firmware") },
                    mac,
                    d.field("TokenAuthSupport").lowercase().toBooleanStrictOrNull(),
                    networkType = kind,
                    wifiMac = wifi,
                    wiredMac = wired,
                    reported = power,
                )
            }
            .getOrNull()

    fun frame(command: Command, release: Boolean = false): String {
        val params = JSONObject()
        val remote =
            command is Command.Button || command is Command.Type || command == Command.Finish
        when (command) {
            is Command.Button ->
                params
                    .put(
                        "Cmd",
                        when {
                            release -> "Release"
                            command.hold -> "Press"
                            else -> "Click"
                        },
                    )
                    .put("DataOfCmd", command.key.code)
                    .put("Option", "false")
                    .put("TypeOfRemote", "SendRemoteKey")
            is Command.Type ->
                params
                    .put("Cmd", encoded(command.text))
                    .put("DataOfCmd", "base64")
                    .put("TypeOfRemote", "SendInputString")
            Command.Finish -> params.put("TypeOfRemote", "SendInputEnd")
            Command.Apps -> params.put("event", "ed.installedApp.get").put("to", "host")
            is Command.Launch ->
                params
                    .put("event", "ed.apps.launch")
                    .put("to", "host")
                    .put(
                        "data",
                        JSONObject()
                            .put("appId", command.app.id)
                            .put("metaTag", command.show?.payload.orEmpty())
                            .put(
                                "action_type",
                                if (command.app.deep) "DEEP_LINK" else "NATIVE_LAUNCH",
                            ),
                    )
        }
        return JSONObject()
            .put("method", if (remote) "ms.remote.control" else "ms.channel.emit")
            .put("params", params)
            .toString()
    }

    fun event(raw: String): Event =
        try {
            val obj = JSONObject(raw)
            when (obj.getString("event")) {
                "ms.channel.connect" ->
                    Event.Ready(
                        obj.optJSONObject("data")?.optString("token")?.takeIf {
                            it.isNotBlank() && it != "null" && it.length <= 2048
                        }
                    )
                "ms.channel.unauthorized",
                "ms.channel.timeOut" -> Event.Denied
                "ms.error" -> Event.Error
                "ms.remote.imeStart" -> Event.TextField
                "ms.remote.imeEnd" -> Event.TextClosed
                "ed.apps.launch" -> Event.LaunchReply(obj.optInt("data").takeIf { it in 100..599 })
                "ed.installedApp.get" -> {
                    val data = obj.get("data")
                    val apps = data as? JSONArray ?: (data as JSONObject).getJSONArray("data")
                    Event.Apps(
                        (0 until minOf(500, apps.length()))
                            .mapNotNull {
                                val app = apps.optJSONObject(it) ?: return@mapNotNull null
                                val id =
                                    app.optString("appId")
                                        .takeUnless { app.isNull("appId") }
                                        .orEmpty()
                                if (!validAppId(id)) null
                                else
                                    AppLink(
                                        id,
                                        app.field("name").ifEmpty { id },
                                        app.optInt("app_type", 2) == 2,
                                    )
                            }
                            .distinctBy { it.id }
                            .sortedBy { it.name.lowercase() }
                    )
                }
                else -> Event.Other
            }
        } catch (_: Exception) {
            Event.Invalid
        }
}
