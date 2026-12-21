package dev.ross.remote

import java.text.Normalizer
import java.util.Locale

// The only value accepted from a catalog entry or a pasted URL is a decimal title ID.
private val validId = Regex("[1-9][0-9]{4,8}")
private val link = Regex("""https://(?:www\.)?netflix\.com/(?:[a-z]{2}(?:-[a-z]{2})?/)?(?:title|watch)/([1-9][0-9]{4,8})/?(?:[?#]\S*)?""", RegexOption.IGNORE_CASE)

enum class TitleRoute { CATALOG, WATCH, DETAILS, CLASSIC, PAIRED }

data class NetflixRequest(val id: String, val route: TitleRoute) {
    init { require(validId.matches(id)) }
    val payload get() = when (route) {
        TitleRoute.CATALOG -> "m=https://api-global.netflix.com/catalog/titles/movies/$id&source_type=4"
        TitleRoute.CLASSIC -> "v=$id"
        TitleRoute.DETAILS -> "m=https://www.netflix.com/title/$id&source_type=4"
        else -> "m=https://www.netflix.com/watch/$id&source_type=4"
    }
}

internal data class Show(val id: String, val year: String, val kind: String, val title: String) {
    val key = fold(title)
    val compact = key.replace(" ", "")
    val detail get() = listOf(kind, year).filter { it != "-" }.joinToString("  ·  ")
}

private val marks = Regex("""\p{M}+|['’]""")
private val separators = Regex("""[^\p{L}\p{Nd}]+""")
private fun fold(raw: String) = Normalizer.normalize(raw.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
    .replace(marks, "").replace("&", " and ").replace(separators, " ").trim()

internal data class Search(val items: List<Show>, val exact: Show? = null, val invalidLink: Boolean = false)

internal class ShowIndex(private val shows: List<Show>) {
    companion object {
        fun read(rows: Sequence<String>) = ShowIndex(rows.mapNotNull {
            val p = it.split('\t', limit = 4)
            if (p.size == 4 && validId.matches(p[0]) && p[3].isNotBlank())
                Show(p[0], p[1], p[2], p[3]) else null
        }.toList())
    }

    fun find(raw: String): Search {
        val input = raw.trim()
        val id = link.matchEntire(input)?.groupValues?.get(1)
        if (id != null) {
            val show = shows.firstOrNull { it.id == id } ?: Show(id, "-", "Netflix", "Title $id")
            return Search(listOf(show), show)
        }
        if ("://" in input || "netflix.com/" in input.lowercase()) return Search(emptyList(), invalidLink = true)
        val q = fold(input)
        if (q.isEmpty()) return Search(emptyList())
        val condensed = q.replace(" ", "")
        val withArticle = "the $q"
        val year = q.substringAfterLast(' ').takeIf { it.length == 4 && (it.toIntOrNull() ?: 0) in 1900..2099 && it != q }
        val base = if (year == null) q else q.substringBeforeLast(' ')
        val hits = ArrayList<Pair<Int, Show>>()
        for (show in shows) {
            val rank = when {
                show.key == q || (year == show.year && base == show.key) -> 0
                show.compact == condensed || show.key == withArticle -> 1
                show.key.startsWith(q) -> 2
                q.length < 2 -> continue
                show.key.contains(q) -> 3
                condensed.length >= 5 && closeSpelling(condensed, show.compact) -> 4
                else -> continue
            }
            hits.add(rank to show)
        }
        hits.sortWith(compareBy({ it.first }, { it.second.key.length }, { it.second.key }, { it.second.year }))
        val top = hits.asSequence().map { it.second }.distinctBy { it.id }.take(8).toList()
        val exact = hits.firstOrNull()?.takeIf { it.first == 0 }?.second?.takeIf { candidate ->
            hits.none { it.first <= 1 && it.second.id != candidate.id }
        }
        return Search(top, exact)
    }

    // At most one insertion, deletion or substitution. Near matches always need a tap.
    private fun closeSpelling(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < minOf(a.length, b.length) && a[i] == b[i]) i++
        val x = i + if (a.length >= b.length) 1 else 0
        val y = i + if (b.length >= a.length) 1 else 0
        return i == minOf(a.length, b.length) || a.regionMatches(x, b, y, a.length - x)
    }
}

internal sealed interface Spoken {
    data class Title(val text: String, val play: Boolean, val app: AppLink) : Spoken
    data class Open(val app: AppLink) : Spoken
    data class Press(val key: Key) : Spoken
    data object Cancel : Spoken
    data object Incomplete : Spoken
}

private val services = mapOf(
    "netflix" to catalog[0], "net flix" to catalog[0], "youtube" to catalog[1],
    "you tube" to catalog[1], "prime video" to catalog[2], "amazon prime" to catalog[2],
    "amazon prime video" to catalog[2], "disney plus" to catalog[3], "disney+" to catalog[3],
    "plex" to catalog[4]
)
private val keys = mapOf("pause" to Key.PAUSE, "pause tv" to Key.PAUSE, "play" to Key.PLAY,
    "resume" to Key.PLAY, "resume playback" to Key.PLAY, "mute" to Key.MUTE,
    "volume up" to Key.VOLUP, "volume down" to Key.VOLDOWN, "go home" to Key.HOME,
    "go back" to Key.RETURN, "rewind" to Key.REWIND, "fast forward" to Key.FF)
private val prefix = Regex("""^(?:(?:can|could|would) you )?(?:please )?(continue watching|resume watching|start playing|put on|play|watch|resume|start|find|search for|look up|show me|open|launch)\s+""", RegexOption.IGNORE_CASE)
private val requestSuffix = Regex(
    """[, ]+(?:on|in|from) +(${services.keys.joinToString("|") { Regex.escape(it) }})$""",
    RegexOption.IGNORE_CASE,
)
private val episode = Regex("""\b(?:season|episode)\s+(?:[0-9]+|one|two|three|four|five|six|seven|eight|nine|ten)\b|\bnext episode\b""", RegexOption.IGNORE_CASE)

internal fun spoken(raw: String): Spoken {
    val words = raw.take(256).trim().trimEnd('.', '?', '!').replace(Regex("\\s+"), " ")
        .replace(Regex(",? please$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("^turn on (?:the )?(?:tv|television) and ", RegexOption.IGNORE_CASE), "")
    val lower = words.lowercase(Locale.ROOT)
    if (lower in listOf("cancel", "never mind", "nevermind")) return Spoken.Cancel
    keys[lower]?.let { return Spoken.Press(it) }
    val verb = prefix.find(words)
    var name = words.drop(verb?.value?.length ?: 0)
    services[name.lowercase(Locale.ROOT)]?.let { return Spoken.Open(it) }
    val suffix = requestSuffix.find(name)
    val service = suffix?.let { services[it.groupValues[1].lowercase(Locale.ROOT)] }
    if (suffix != null && service != null) name = name.take(suffix.range.first).trim()
    if (name.isBlank() || lower in listOf("put on", "find", "watch", "search for", "open", "continue watching"))
        return Spoken.Incomplete
    val play = verb?.groupValues?.get(1)?.lowercase(Locale.ROOT) in
        setOf("continue watching", "resume watching", "start playing", "put on", "play", "watch", "resume", "start")
    val clean = name.replace(episode, "").trim(' ', ',')
    if (clean.isBlank()) return Spoken.Incomplete
    return Spoken.Title(clean, play && clean == name, service ?: catalog.first())
}

internal fun autoMatch(index: ShowIndex, speech: Spoken.Title, alternatives: List<String>, confidence: Float?): Show? {
    if (!speech.play || speech.app != catalog.first() || (confidence != null && confidence >= 0 && confidence < .72f)) return null
    val exact = index.find(speech.text).exact ?: return null
    for (other in alternatives.take(2)) {
        val candidate = spoken(other)
        if (candidate !is Spoken.Title || candidate.app != speech.app || !candidate.play) return null
        val different = index.find(candidate.text).exact
        if (different?.id != exact.id && fold(candidate.text) != fold(speech.text)) return null
    }
    return exact
}
