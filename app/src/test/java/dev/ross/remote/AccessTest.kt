package dev.ross.remote

import org.junit.Assert.*
import org.junit.Test

class AccessTest {
    @Test fun lifetimeLimits() {
        assertTrue(Lifetime.Short.valid(1799999))
        assertFalse(Lifetime.Short.valid(1800000))
        assertFalse(Lifetime.Evening.valid(7200000))
        assertTrue(Lifetime.Extended.valid(86400000))
        assertFalse(Lifetime.Extended.valid(259200000))
        Lifetime.entries.forEach { assertFalse(it.valid(-1)) }
    }

    @Test fun restartAndMigration() {
        val prefs = Preferences(locked = true, notification = true, navigation = false, lifetime = Lifetime.Extended, lockedVolumeKeys = true, shortcutIcon = true, deviceControls = true)
        val encoded = Profiles(prefs = prefs).encode()
        assertEquals(prefs, Profiles.decode(encoded).prefs)
        val old = org.json.JSONObject(encoded).apply {
            remove("lifetime")
            remove("navigation")
        }
        val migrated = Profiles.decode(old.toString()).prefs
        assertTrue(migrated.navigation)
        assertEquals(Lifetime.Evening, migrated.lifetime)
        assertFalse(migrated.lockedPower)
        old.remove("lockedVolume")
        assertFalse(Profiles.decode(old.toString()).prefs.lockedVolumeKeys)
        assertFalse(Profiles.decode("broken").prefs.locked)
    }

    @Test fun systemFavoritesAreBoundToApproval() {
        val tv = Tv("10.0.0.4", "12345", "Private room", pin = "pinned")
        val prefs = Preferences(locked = true, deviceControls = true)
        fun state(t: Tv, p: Preferences = prefs) = State(Profiles(listOf(t), p), t, setup = false)
        val s = state(tv)
        val ids = s.controlIds()
        assertEquals(setOf(Key.MUTE, Key.PAUSE, Key.PLAY, Key.VOLDOWN, Key.VOLUP), ids.values.toSet())
        for ((id, key) in ids) {
            assertEquals(key, s.controlKey(id))
            assertFalse(id.contains(tv.name) || id.contains(tv.ip) || id.contains(tv.pin))
            assertNull(state(tv.copy(pin = "changed")).controlKey(id))
            assertNull(state(tv.copy(id = "other")).controlKey(id))
        }
        assertNull(s.controlKey(ids.keys.first().substringBefore('.') + ".POWER"))
        assertTrue(state(tv, prefs.copy(locked = false)).controlIds().isEmpty())
        assertTrue(state(tv, prefs.copy(deviceControls = false)).controlIds().isEmpty())
        assertTrue(state(tv.copy(plain = true)).controlIds().isEmpty())
        assertTrue(s.copy(setup = true).controlIds().isEmpty())
        assertTrue(s.copy(profiles = Profiles(prefs = prefs)).controlIds().isEmpty())
    }

    @Test fun oldConsentNeverEnablesSystemPickers() {
        val prefs = Profiles.decode("""{"locked":true}""").prefs
        assertTrue(prefs.locked)
        assertFalse(prefs.shortcutIcon)
        assertFalse(prefs.deviceControls)
        assertFalse(prefs.lockedVolumeKeys)
    }

    @Test fun oneBadValueNeverDiscardsSavedTvs() {
        val kept = Tv("10.0.0.7", "kept", "Den", pin = "cert", favorites = listOf(AppLink("good.app", "Good")))
        val data = org.json.JSONObject(Profiles(listOf(kept), Preferences(locked = true)).encode())
        // A future build renamed an enum value, and one stored entry is damaged.
        data.put("theme", "Sepia").put("shortcut", "KEY_RETIRED").remove("haptics")
        val devices = data.getJSONArray("devices")
        devices.getJSONObject(0).getJSONArray("favorites")
            .put(org.json.JSONObject().put("name", "No ID"))
            .put("not an object")
        devices.getJSONObject(0).getJSONObject("routes").put("good.app", "TELEPATHY")
        devices.put(org.json.JSONObject().put("ip", "10.0.0.8")).put(42)
        val decoded = Profiles.decode(data.toString())
        assertEquals(listOf(kept), decoded.TVs)
        assertTrue(decoded.prefs.locked)
        assertEquals(Appearance.System, decoded.prefs.appearance)
        assertEquals(Key.SOURCE, decoded.prefs.shortcut)
        assertTrue(decoded.prefs.haptics)
    }
}
