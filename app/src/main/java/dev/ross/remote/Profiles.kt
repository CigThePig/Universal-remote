package dev.ross.remote

import org.json.JSONArray
import org.json.JSONObject

enum class Appearance {
    System,
    Dark,
    Light,
}

data class Preferences(
    val appearance: Appearance = Appearance.System,
    val haptics: Boolean = true,
    val volumeKeys: Boolean = false,
    val touch: Boolean = false,
    val shortcut: Key = Key.SOURCE,
)

data class Profiles(val TVs: List<Tv> = emptyList(), val prefs: Preferences = Preferences()) {
    fun upsert(tv: Tv) = copy(TVs = listOf(tv) + TVs.filterNot { it.id == tv.id })

    fun encode() =
        JSONObject()
            .put("theme", prefs.appearance.name)
            .put("haptics", prefs.haptics)
            .put("volume", prefs.volumeKeys)
            .put("touch", prefs.touch)
            .put("shortcut", prefs.shortcut.name)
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
                                .put("tokenSupport", t.tokenSupport)
                                .put("pin", t.pin)
                                .put("plain", t.plain)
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
                        )
                    val tvs = data.getJSONArray("devices")
                    Profiles(
                        (0 until tvs.length())
                            .map { n ->
                                val o = tvs.getJSONObject(n)
                                val apps = o.getJSONArray("favorites")
                                val results = o.getJSONObject("results")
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
