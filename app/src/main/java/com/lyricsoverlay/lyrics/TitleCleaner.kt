package com.lyricsoverlay.lyrics

import java.text.Normalizer

/** Text comparison helpers. Keeps Thai/CJK marks intact; only strips accents from Latin/Greek/Cyrillic. */
object TextMatch {
    private val spaces = Regex("\\s+")

    fun fold(s: String): String {
        val nfd = Normalizer.normalize(s, Normalizer.Form.NFD)
        val sb = StringBuilder(nfd.length)
        var lastScript: Character.UnicodeScript? = null
        var i = 0
        while (i < nfd.length) {
            val cp = nfd.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            when {
                type == Character.NON_SPACING_MARK.toInt() -> {
                    val latinLike = lastScript == Character.UnicodeScript.LATIN ||
                        lastScript == Character.UnicodeScript.GREEK ||
                        lastScript == Character.UnicodeScript.CYRILLIC
                    if (!latinLike) sb.appendCodePoint(cp)
                }
                type == Character.COMBINING_SPACING_MARK.toInt() -> sb.appendCodePoint(cp)
                Character.isLetterOrDigit(cp) -> {
                    sb.appendCodePoint(Character.toLowerCase(cp))
                    lastScript = Character.UnicodeScript.of(cp)
                }
                cp == '&'.code -> sb.append(" and ")
                cp == '\''.code || cp == 0x2019 || cp == 0x2018 || cp == 0x60 -> Unit
                else -> sb.append(' ')
            }
        }
        return Normalizer.normalize(sb.toString(), Normalizer.Form.NFC).replace(spaces, " ").trim()
    }

    /** 1.0 = identical. Token overlap for multi-word text, character bigrams for single words (Thai, CJK). */
    fun textSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val ta = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val tb = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (ta.size >= 2 && tb.size >= 2) {
            return ta.intersect(tb).size.toDouble() / ta.union(tb).size
        }
        return bigramDice(a.replace(" ", ""), b.replace(" ", ""))
    }

    private fun bigramDice(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val counts = HashMap<String, Int>()
        for (i in 0 until a.length - 1) {
            val g = a.substring(i, i + 2)
            counts[g] = (counts[g] ?: 0) + 1
        }
        var shared = 0
        for (i in 0 until b.length - 1) {
            val g = b.substring(i, i + 2)
            val c = counts[g] ?: 0
            if (c > 0) {
                shared++
                counts[g] = c - 1
            }
        }
        return 2.0 * shared / ((a.length - 1) + (b.length - 1))
    }
}

object TitleCleaner {
    private val bracketGroup = Regex("""\s*[(\[（【]([^)\]）】]*)[)\]）】]""")
    private val lightNoise = Regex("""(?i)\b(?:feat|ft|featuring|official|video|audio|lyrics?|visuali[sz]er|explicit|hd|hq|4k|mv)\b""")
    private val withPrefix = Regex("""(?i)^\s*with\s""")
    private val heavyNoise = Regex("""(?i)\b(?:remaster(?:ed)?|version|edit|mix|mono|stereo|live|single|deluxe|bonus|soundtrack|from|anniversary)\b""")
    private val featSuffix = Regex("""(?i)\s+(?:feat\.?|ft\.?|featuring)\s+.*$""")
    private val dashSuffix = Regex("""(?i)\s+[-–—]\s+[^-–—]*\b(?:remaster(?:ed)?|version|edit|mix|mono|stereo|live|single|deluxe|bonus|soundtrack|from)\b.*$""")
    private val multiSpace = Regex("\\s+")
    private val topicSuffix = Regex("""(?i)\s*[-–—]\s*topic$""")
    private val vevoSuffix = Regex("""(?i)\s*vevo$""")
    /** Different recording or different content: a mismatch on any of these is always a different song version. */
    val STRICT_VERSION_TAGS = setOf(
        "live", "acoustic", "remix", "instrumental", "karaoke", "demo", "cover", "sped", "slowed", "reverb", "nightcore",
    )
    private val dashSeparator = Regex("""\s+[-–—]\s+""")
    private val versionWords = setOf(
        "live", "acoustic", "remix", "instrumental", "karaoke", "demo", "extended", "edit", "mix",
        "sped", "slowed", "reverb", "nightcore", "cover",
    )
    private val artistSplit =
        Regex("""(?i)\s*(?:,|;|\s+feat\.?\s+|\s+ft\.?\s+|\s+featuring\s+|\s+x\s+|\s*&\s*|\s+and\s+|\s*\+\s*)\s*""")

    /** Removes featuring credits and video/audio tags. Keeps remaster/version/live info. */
    fun lightTitle(title: String): String = process(title, heavy = false)

    /** Also removes remaster/version/edit/mix/live info (brackets and " - suffix" forms). */
    fun heavyTitle(title: String): String = process(title, heavy = true)

    private fun process(title: String, heavy: Boolean): String {
        val src = title.trim()
        var s = bracketGroup.replace(src) { m ->
            val inner = m.groupValues[1]
            val noisy = lightNoise.containsMatchIn(inner) ||
                withPrefix.containsMatchIn(inner) ||
                (heavy && heavyNoise.containsMatchIn(inner))
            // "รักนะ (Love You)": a bracket in another script than the rest is a translation, not part of the title.
            val translation = heavy && isTranslation(inner, src.removeRange(m.range).toString())
            if (noisy || translation) "" else m.value
        }
        s = featSuffix.replace(s, "")
        if (heavy) s = dashSuffix.replace(s, "")
        s = s.replace(multiSpace, " ").trim().trim('-', '–', '—', ' ')
        return s.ifBlank { title.trim() }
    }

    /**
     * Version markers found only in bracketed parts and " - suffix" parts of the title ("Song (Live)",
     * "Song - Radio Edit"), never in the title itself ("Live Forever" has none). Two recordings whose
     * markers differ are different versions even when their titles match after cleaning.
     */
    fun versionTags(title: String): Set<String> {
        val segments = ArrayList<String>()
        for (m in bracketGroup.findAll(title)) segments.add(m.groupValues[1])
        segments.addAll(title.split(dashSeparator).drop(1))
        val tags = HashSet<String>()
        for (seg in segments) {
            for (token in TextMatch.fold(seg).split(' ')) if (token in versionWords) tags.add(token)
        }
        return tags
    }

    private fun isTranslation(inner: String, outer: String): Boolean {
        val a = dominantScript(inner) ?: return false
        val b = dominantScript(outer) ?: return false
        return a != b
    }

    private fun dominantScript(text: String): Character.UnicodeScript? {
        val counts = HashMap<Character.UnicodeScript, Int>()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (!Character.isLetter(cp)) continue
            val script = Character.UnicodeScript.of(cp)
            counts[script] = (counts[script] ?: 0) + 1
        }
        return counts.maxByOrNull { it.value }?.key
    }

    /** Drops YouTube auto-generated suffixes: "Artist - Topic", "ArtistVEVO". */
    fun cleanArtist(artist: String): String =
        artist.trim().replace(topicSuffix, "").replace(vevoSuffix, "").trim()

    /** "A, B", "A feat. B", "A & B", "A x B" -> [A, B]. */
    fun artistParts(artist: String): List<String> =
        cleanArtist(artist).split(artistSplit).map { it.trim() }.filter { it.isNotEmpty() }

    fun primaryArtist(artist: String): String = artistParts(artist).firstOrNull() ?: cleanArtist(artist)
}

/** Builds the ordered list of search candidates for one playing track (at most 5, deduplicated). */
object QueryBuilder {
    private const val YOUTUBE = "com.google.android.youtube"
    private val artistDashTitle = Regex("""^(.{1,80}?)\s+[-–—]\s+(.+)$""")

    fun build(pkg: String, title: String, artist: String, album: String?, durationMs: Long?): List<TrackQuery> {
        val duration = durationMs?.let { ((it + 500) / 1000).toInt() }?.takeIf { it > 0 }
        val tags = TitleCleaner.versionTags(title)
        val fullArtist = TitleCleaner.cleanArtist(artist)
        val out = LinkedHashMap<String, TrackQuery>()

        fun add(q: TrackQuery) {
            if (q.title.isBlank() || q.artist.isBlank()) return
            out.putIfAbsent(TextMatch.fold(q.title) + "|" + TextMatch.fold(q.artist), q)
        }

        // Regular YouTube: title is usually "Artist - Title", the artist field is the channel name.
        if (pkg == YOUTUBE) {
            artistDashTitle.find(title.trim())?.let { m ->
                val a = TitleCleaner.cleanArtist(m.groupValues[1])
                val t = m.groupValues[2]
                val splitTags = TitleCleaner.versionTags(t)
                add(TrackQuery(TitleCleaner.lightTitle(t), a, null, duration, splitTags))
                add(TrackQuery(TitleCleaner.heavyTitle(t), a, null, duration, splitTags))
            }
        }
        add(TrackQuery(TitleCleaner.lightTitle(title), fullArtist, album, duration, tags))
        add(TrackQuery(TitleCleaner.heavyTitle(title), fullArtist, album, duration, tags))
        add(TrackQuery(TitleCleaner.heavyTitle(title), TitleCleaner.primaryArtist(artist), album, duration, tags))
        return out.values.toList()
    }
}
