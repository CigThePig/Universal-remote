package dev.ross.remote

import org.json.JSONArray
import org.json.JSONObject

enum class Appearance {
    System,
    Dark,
    Light,
}

enum class Lifetime(val label: String, val duration: Long) {
    Short("30 min", 1_800_000L),
    Evening("2 hours", 7_200_000L),
    Extended("3 days", 259_200_000L);

    fun valid(age: Long) = age in 0 until duration
}

data class Preferences(
    val appearance: Appearance = Appearance.System,
    val haptics: Boolean = true,
    val volumeKeys: Boolean = false,
    val touch: Boolean = false,
    val shortcut: Key = Key.SOURCE,
    val sensitivity: Sensitivity = Sensitivity.Normal,
    val locked: Boolean = false,
    val lockedPower: Boolean = false,
    val notification: Boolean = false,
    val lifetime: Lifetime = Lifetime.Evening,
    val navigation: Boolean = true,
    val lockedVolumeKeys: Boolean = false,
    val shortcutIcon: Boolean = false,
    val deviceControls: Boolean = false,
    val lockedShows: Boolean = false,
)

data class Profiles(val TVs: List<Tv> = emptyList(), val prefs: Preferences = Preferences()) {
    fun upsert(tv: Tv) = copy(TVs = listOf(tv) + TVs.filterNot { it.id == tv.id })

    fun encode() =
        JSONObject()
            .put("theme", prefs.appearance.name)
            .put("locked", prefs.locked)
            .put("lockedShows", prefs.locked && prefs.lockedShows)
            .put("lockedPower", prefs.lockedPower)
            .put("lockedVolume", prefs.lockedVolumeKeys)
            .put("shortcutIcon", prefs.shortcutIcon)
            .put("deviceControls", prefs.deviceControls)
            .put("notification", prefs.notification)
            .put("lifetime", prefs.lifetime.name)
            .put("navigation", prefs.navigation)
            .put("haptics", prefs.haptics)
            .put("volume", prefs.volumeKeys)
            .put("touch", prefs.touch)
            .put("shortcut", prefs.shortcut.name)
            .put("sensitivity", prefs.sensitivity.name)
            .put(
                "devices",
                JSONArray().apply {
                    TVs.forEach { t ->
                        put(
                            JSONObject()
                                .put("ip", t.ip)
                                .put("id", t.id)
                                .put("name", t.name)
                                .put("titleRoute", t.titleRoute?.name)
                                .put("model", t.model)
                                .put("firmware", t.firmware)
                                .put("mac", t.mac)
                                .put("network", t.networkType)
                                .put("wifi", t.wifiMac)
                                .put("wired", t.wiredMac)
                                .put("manual", t.manualMac)
                                .put("features", JSONArray(t.evidence.map { it.name }))
                                .put("tokenSupport", t.tokenSupport)
                                .put("pin", t.pin)
                                .put("plain", t.plain)
                                .put("routes", JSONObject(t.routes.mapValues { it.value.name }))
                                .put("results", JSONObject(t.results))
                                .put(
                                    "favorites",
                                    JSONArray().apply {
                                        t.favorites.forEach {
                                            put(
                                                JSONObject()
                                                    .put("id", it.id)
                                                    .put("name", it.name)
                                                    .put("deep", it.deep)
                                            )
                                        }
                                    },
                                )
                        )
                    }
                },
            )
            .toString()

    companion object {
        // Each field and each TV is read on its own. A renamed enum, a malformed entry or a
        // missing field falls back to its default instead of discarding every saved pairing.
        fun decode(raw: String): Profiles {
            val data = runCatching { JSONObject(raw) }.getOrNull() ?: return Profiles()
            val d = Preferences()
            val prefs =
                Preferences(
                    data.enumOr("theme", d.appearance),
                    data.optBoolean("haptics", d.haptics),
                    data.optBoolean("volume", d.volumeKeys),
                    data.optBoolean("touch", d.touch),
                    data.enumOr("shortcut", d.shortcut),
                    data.enumOr("sensitivity", d.sensitivity),
                    data.optBoolean("locked", d.locked),
                    data.optBoolean("lockedPower", d.lockedPower),
                    data.optBoolean("notification", d.notification),
                    data.enumOr("lifetime", d.lifetime),
                    data.optBoolean("navigation", d.navigation),
                    data.optBoolean("lockedVolume", d.lockedVolumeKeys),
                    data.optBoolean("shortcutIcon", false),
                    data.optBoolean("deviceControls", false),
                    data.optBoolean("locked", false) && data.optBoolean("lockedShows", false),
                )
            val devices = data.optJSONArray("devices") ?: JSONArray()
            val tvs =
                (0 until devices.length())
                    .mapNotNull { n -> devices.optJSONObject(n)?.let(::device) }
                    .filter { localAddress(it.ip) }
                    .distinctBy { it.id }
            return Profiles(tvs, prefs)
        }

        private inline fun <reified T : Enum<T>> JSONObject.enumOr(key: String, default: T): T =
            enumValues<T>().find { it.name == optString(key) } ?: default

        private fun device(o: JSONObject): Tv? {
            val ip = o.optString("ip")
            val id = o.optString("id")
            if (ip.isEmpty() || id.isEmpty()) return null
            val apps = o.optJSONArray("favorites") ?: JSONArray()
            val results = o.optJSONObject("results") ?: JSONObject()
            val features = o.optJSONArray("features") ?: JSONArray()
            val names = (0 until features.length()).map { features.optString(it) }.toSet()
            return Tv(
                ip,
                id,
                o.optString("name").ifEmpty { "Samsung TV" },
                o.optString("model"),
                o.optString("firmware"),
                o.optString("mac"),
                o.optString("tokenSupport").toBooleanStrictOrNull(),
                o.optString("pin"),
                o.optBoolean("plain"),
                (0 until apps.length()).mapNotNull {
                    val a = apps.optJSONObject(it) ?: return@mapNotNull null
                    val app = a.optString("id")
                    if (!validAppId(app)) null
                    else AppLink(app, a.optString("name").ifEmpty { app }, a.optBoolean("deep", true))
                },
                results.keys().asSequence().filter { it in checks }.associateWith {
                    results.optString(it)
                },
                networkType = o.optString("network"),
                titleRoute = TitleRoute.entries.find { it.name == o.optString("titleRoute") },
                routes = o.optJSONObject("routes")?.let { routes ->
                    routes.keys().asSequence().filter(::validAppId).take(80).mapNotNull { app ->
                        Method.entries.find { it.name == routes.optString(app) }?.let { app to it }
                    }.toMap()
                }.orEmpty(),
                wifiMac = o.optString("wifi"),
                wiredMac = o.optString("wired"),
                manualMac = o.optBoolean("manual"),
                evidence = Feature.entries.filter { it.name in names }.toSet(),
            )
        }
    }
}

interface Store {
    var profiles: Profiles

    suspend fun token(tv: Tv): String?

    suspend fun saveToken(tv: Tv, token: String?)
}
