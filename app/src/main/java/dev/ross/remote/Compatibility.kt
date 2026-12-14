package dev.ross.remote

import java.net.DatagramSocket
import org.json.JSONObject

enum class Sensitivity(val distance: Int) {
    Fine(52),
    Normal(36),
    Fast(24),
}

enum class ReportedPower {
    On,
    Standby,
    Off,
    Unknown,
}

enum class Feature(val label: String) {
    LIST("App list response"),
    REMOTE("Launch response"),
    KEYBOARD("TV keyboard event"),
    REST("REST app state"),
    DIAL("DIAL app state"),
    AUDIO("TV audio status"),
}

enum class Method(val title: String) {
    NATIVE("Native"),
    DEEP("Deep link"),
    SECURE("HTTPS"),
    LOCAL("REST"),
    DIAL("DIAL"),
}

val catalog =
    listOf(
        AppLink("11101200001", "Netflix"),
        AppLink("111299001912", "YouTube"),
        AppLink("3201512006785", "Prime Video"),
        AppLink("3201901017640", "Disney+"),
        AppLink("3201512006963", "Plex"),
        AppLink("org.tizen.browser", "Samsung Internet", false),
    )

fun validAppId(id: String) = id.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_.-]{0,95}")) && ".." !in id

fun dialName(id: String) =
    when (id) {
        "11101200001",
        "3201907018807" -> "Netflix"
        "111299001912" -> "YouTube"
        else -> null
    }

enum class AppStatus(val message: String) {
    VISIBLE("TV reports the app is visible."),
    RUNNING("TV reports the app is running. Check the screen."),
    STOPPED("TV reports the app is not running."),
    PRESENT("TV returned app details. Launch unconfirmed."),
    MISSING("App or endpoint unavailable on this route."),
    UNSUPPORTED("This request is unsupported on this route."),
    DENIED("TV refused this request."),
    UNKNOWN("No reliable app status. Check the screen."),
}

data class AppResult(val response: Int?, val status: AppStatus, val transmitted: Boolean = false) {
    val recognized
        get() =
            status in
                listOf(AppStatus.VISIBLE, AppStatus.RUNNING, AppStatus.STOPPED, AppStatus.PRESENT)
}

// Never follow an address, parse entities, or render text supplied by a status endpoint.
fun parseStatus(id: String, method: Method, body: String): AppStatus {
    if (method == Method.DIAL) {
        val name = dialName(id) ?: return AppStatus.UNKNOWN
        if (!Regex("<name>\\s*$name\\s*</name>", RegexOption.IGNORE_CASE).containsMatchIn(body))
            return AppStatus.UNKNOWN
        return when (
            Regex("<state>\\s*(running|stopped)\\s*</state>").find(body)?.groupValues?.get(1)
        ) {
            "running" -> AppStatus.RUNNING
            "stopped" -> AppStatus.STOPPED
            else -> AppStatus.UNKNOWN
        }
    }
    val obj = runCatching { JSONObject(body) }.getOrNull() ?: return AppStatus.UNKNOWN
    if (obj.optString("id", obj.optString("appId")) != id) return AppStatus.UNKNOWN
    return when {
        obj.optBoolean("visible") -> AppStatus.VISIBLE
        obj.optBoolean("running") -> AppStatus.RUNNING
        obj.optString("running").equals("false", true) -> AppStatus.STOPPED
        obj.has("name") -> AppStatus.PRESENT
        else -> AppStatus.UNKNOWN
    }
}

data class AudioState(val volume: Int?, val muted: Boolean?)

data class WakeReceipt(val sent: Int, val directed: Boolean)

class WakeRoute(val ip: String, val prefix: Int, val bind: (DatagramSocket) -> Unit)

// Compute a subnet broadcast from the chosen interface. Never assume a /24.
fun broadcast(ip: String, prefix: Int): String? {
    if (!localAddress(ip) || prefix !in 8..30) return null
    val bits = ip.split('.').fold(0) { acc, part -> (acc shl 8) or part.toInt() }
    val result = bits or (-1 ushr prefix)
    if ((bits and (-1 shl (32 - prefix))) == bits || result == bits) return null
    val minPrefix =
        when (ip.substringBefore('.')) {
            "10" -> 8
            "172" -> 12
            else -> 16
        }
    if (prefix < minPrefix) return null
    return (3 downTo 0).joinToString(".") { ((result ushr (it * 8)) and 255).toString() }
}

fun wakeTargets(route: WakeRoute): List<Pair<String, Int>> {
    val directed = broadcast(route.ip, route.prefix)
    return listOfNotNull(directed, "255.255.255.255").distinct().flatMap {
        listOf(it to 9, it to 7)
    }
}
