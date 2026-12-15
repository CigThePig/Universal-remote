package dev.ross.remote

import org.junit.Assert.*
import org.junit.Test

class AccessTest {
    @Test fun lifetimeLimits() {
        assertTrue(Lifetime.Short.valid(1799999))
        assertFalse(Lifetime.Short.valid(1800000))
        assertFalse(Lifetime.Evening.valid(7200000))
        assertTrue(Lifetime.Manual.valid(86400000))
        Lifetime.entries.forEach { assertFalse(it.valid(-1)) }
    }

    @Test fun restartAndMigration() {
        val prefs = Preferences(locked = true, notification = true, navigation = false, lifetime = Lifetime.Manual)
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
        assertFalse(Profiles.decode("broken").prefs.locked)
    }
}
