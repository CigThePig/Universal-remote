package dev.ross.remote

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ShowSearchTest {
    private val index = ShowIndex.read(sequenceOf(
        "80057281\t2016\tSeries\tStranger Things",
        "70136112\t2001\tSeries\tThe Office",
        "70136120\t2005\tSeries\tThe Office",
        "80234304\t2020\tSeries\tThe Queen’s Gambit",
        "81231974\t2022\tSeries\tWednesday",
    ))

    @Test fun nameOnlyAndFindWaitForSelection() {
        for (name in listOf("Wednesday", "Find Wednesday on Netflix", "Search for Wednesday")) {
            val title = spoken(name) as Spoken.Title
            assertEquals("Wednesday", title.text)
            assertNull(autoMatch(index, title, listOf(), .98f))
        }
    }

    @Test fun playsOnlyUniqueExplicitCommands() {
        for (phrase in listOf("Play", "Put on", "Continue watching", "Can you please play", "Resume")) {
            val value = spoken("$phrase Stranger Things on Netflix please.") as Spoken.Title
            assertEquals("80057281", autoMatch(index, value, emptyList(), -1f)?.id)
            assertNull(autoMatch(index, value, emptyList(), .34f))
            assertNull(autoMatch(index, value, listOf("Play Wednesday"), .99f))
        }
        assertEquals(Spoken.Cancel, spoken("Never mind"))
        assertEquals(Spoken.Press(Key.PAUSE), spoken("Pause"))
        assertEquals(Spoken.Open(catalog.first()), spoken("Open Netflix"))
        assertEquals(Spoken.Incomplete, spoken("Next episode"))
        assertFalse((spoken("Play Wednesday season two") as Spoken.Title).play)
        assertNull(autoMatch(index, spoken("Play Wednesday on Prime Video") as Spoken.Title, emptyList(), 1f))
    }

    @Test fun resolvesYearsButNeverGuessesBetweenRemakesOrTypos() {
        assertNull(index.find("The Office").exact)
        assertEquals(2, index.find("The Office").items.size)
        assertEquals("70136120", index.find("The Office 2005").exact?.id)
        assertNull(index.find("Stranger Thngs").exact)
        assertEquals("80057281", index.find("Stranger Thngs").items.single().id)
        assertEquals("80234304", index.find("The Queen's Gambit").exact?.id)
    }

    @Test fun prepositionsInsideATitleArePreserved() {
        val result = spoken("Play The Man in the High Castle on Prime Video") as Spoken.Title
        assertEquals("The Man in the High Castle", result.text)
        assertEquals("Prime Video", result.app.name)
        val explicit = spoken("Turn on the TV and play Stranger Things, on Netflix please") as Spoken.Title
        assertEquals("Stranger Things", explicit.text)
        assertTrue(explicit.play)
        assertNull(autoMatch(index, explicit, listOf("play stranger wings"), .9f))
    }

    @Test fun linksOnlySupplyIds() {
        assertEquals("81231974", index.find("https://www.netflix.com/ca/title/81231974?s=1").exact?.id)
        assertEquals("12345678", index.find("https://netflix.com/watch/12345678").exact?.id)
        assertTrue(index.find("https://netflix.com.example/title/81231974").invalidLink)
        for (id in listOf("a", "1234567&bad=1", "00001", "80057281\n", "https://example.org")) {
            assertThrows(IllegalArgumentException::class.java) { NetflixRequest(id, TitleRoute.WATCH) }
        }
        assertEquals("m=https://api-global.netflix.com/catalog/titles/movies/80057281&source_type=4", NetflixRequest("80057281", TitleRoute.CATALOG).payload)
        val show = NetflixRequest("80057281", TitleRoute.PAIRED)
        val cmd = Command.Launch(catalog.first(), show)
        val data = JSONObject(Samsung.frame(cmd)).getJSONObject("params").getJSONObject("data")
        assertEquals("m=https://www.netflix.com/watch/80057281&source_type=4", data.getString("metaTag"))
        assertEquals("DEEP_LINK", data.getString("action_type"))
        assertFalse(cmd.label.contains(show.id))
        assertThrows(IllegalArgumentException::class.java) { Command.Launch(catalog[1], show) }
    }

    @Test fun bundledIndexIsSearchable() {
        val full = File("src/main/assets/netflix.tsv").useLines { ShowIndex.read(it) }
        assertEquals("80057281", full.find("Stranger Things").exact?.id)
        assertEquals("81231974", full.find("Wednesday").exact?.id)
        assertNull(full.find("The Office").exact)
    }

    @Test fun preferenceUpgradeDefaultsOff() {
        val tv = Tv("192.168.0.3", titleRoute = TitleRoute.CLASSIC)
        val profile = Profiles(listOf(tv), Preferences(locked = true, lockedShows = true))
        assertEquals(profile, Profiles.decode(profile.encode()))
        assertFalse(Profiles.decode("""{"locked":true}""").prefs.lockedShows)
        assertFalse(Profiles.decode("""{"lockedShows":true}""").prefs.lockedShows)
    }
}
