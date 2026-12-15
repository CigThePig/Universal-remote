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
    Manual("Until dismissed", 0L);

    fun valid(age: Long) = age >= 0 && (duration == 0L || age < duration)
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
)

data class Profiles(val TVs: List<Tv> = emptyList(), val prefs: Preferences = Preferences()) {
    fun upsert(tv: Tv) = copy(TVs = listOf(tv) + TVs.filterNot { it.id == tv.id })

    fun encode() =
        JSONObject()
            .put("theme", prefs.appearance.name)
            .put("locked", prefs.locked)
            .put("lockedPower", prefs.lockedPower)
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
        fun decode(raw: String): Profiles =
            runCatching {
                    val data = JSONObject(raw)
                    val prefs =
                        Preferences(
                            Appearance.valueOf(data.getString("theme")),
                            data.optBoolean("haptics", true),
                            data.optBoolean("volume"),
                            data.optBoolean("touch"),
                            Key.valueOf(data.getString("shortcut")),
                            Sensitivity.entries.find { it.name == data.optString("sensitivity") }
                                ?: Sensitivity.Normal,
                            data.optBoolean("locked"),
                            data.optBoolean("lockedPower"),
                            data.optBoolean("notification"),
                            Lifetime.entries.find { it.name == data.optString("lifetime") } ?: Lifetime.Evening,
                            data.optBoolean("navigation", true),
                        )
                    val tvs = data.getJSONArray("devices")
                    Profiles(
                        (0 until tvs.length())
                            .map { n ->
                                val o = tvs.getJSONObject(n)
                                val apps = o.getJSONArray("favorites")
                                val results = o.getJSONObject("results")
                                val features = o.optJSONArray("features") ?: JSONArray()
                                Tv(
                                    o.getString("ip"),
                                    o.getString("id"),
                                    o.getString("name"),
                                    o.optString("model"),
                                    o.optString("firmware"),
                                    o.optString("mac"),
                                    o.optString("tokenSupport").toBooleanStrictOrNull(),
                                    o.optString("pin"),
                                    o.optBoolean("plain"),
                                    (0 until apps.length()).map {
                                        val a = apps.getJSONObject(it)
                                        AppLink(
                                            a.getString("id"),
                                            a.getString("name"),
                                            a.getBoolean("deep"),
                                        )
                                    },
                                    results.keys().asSequence().associateWith {
                                        results.getString(it)
                                    },
                                    networkType = o.optString("network"),
                                    routes = o.optJSONObject("routes")?.let { routes ->
                                        routes.keys().asSequence().filter(::validAppId).take(80).mapNotNull { id ->
                                            Method.entries.find { it.name == routes.optString(id) }?.let { id to it }
                                        }.toMap()
                                    }.orEmpty(),
                                    wifiMac = o.optString("wifi"),
                                    wiredMac = o.optString("wired"),
                                    manualMac = o.optBoolean("manual"),
                                    evidence =
                                        Feature.entries
                                            .filter { f ->
                                                (0 until features.length()).any {
                                                    features.optString(it) == f.name
                                                }
                                            }
                                            .toSet(),
                                )
                            }
                            .filter { localAddress(it.ip) },
                        prefs,
                    )
                }
                .getOrDefault(Profiles())
    }
}

interface Store {
    var profiles: Profiles

    suspend fun token(tv: Tv): String?

    suspend fun saveToken(tv: Tv, token: String?)
}
