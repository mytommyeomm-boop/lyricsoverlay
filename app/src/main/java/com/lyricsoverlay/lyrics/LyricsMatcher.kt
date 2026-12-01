package com.lyricsoverlay.lyrics

import kotlin.math.abs

/** A record returned by a provider, before we decide whether it is really the playing song. */
data class LyricsCandidate(
    val trackName: String,
    val artistName: String,
    val albumName: String?,
    val durationSec: Double?,
    val instrumental: Boolean,
    val plain: String?,
    val synced: String?,
) {
    /** Has something to show: instrumental flag, plain text, or usable timestamps. */
    val hasContent: Boolean
        get() = instrumental || !plain.isNullOrBlank() ||
            (!synced.isNullOrBlank() && LrcParser.isUsable(LrcParser.parse(synced)))
}

/**
 * Wrong lyrics are worse than none, so a candidate must pass all of: title similarity >= 0.85,
 * artist similarity >= 0.7, (when both durations are known) duration within 5 s, and the same version
 * markers as the playing title. Markers live/acoustic/remix/instrumental/karaoke/demo/cover/sped/slowed/
 * reverb/nightcore must match exactly (an instrumental often has the same length as the vocal track, so
 * duration cannot rescue a mismatch). Markers edit/mix/extended may differ only when both durations are
 * known and within 2 s. Thresholds are my own choice, not validated on real data.
 */
object LyricsMatcher {
    const val TITLE_MIN = 0.85
    const val ARTIST_MIN = 0.7
    const val DURATION_MAX_DIFF_SEC = 5.0
    const val VERSION_MISMATCH_MAX_DIFF_SEC = 2.0

    data class Scored(val candidate: LyricsCandidate, val score: Double)

    fun artistSimilarity(query: String, candidate: String): Double {
        val fq = TextMatch.fold(TitleCleaner.cleanArtist(query))
        val fc = TextMatch.fold(TitleCleaner.cleanArtist(candidate))
        if (fq.isEmpty() || fc.isEmpty()) return 0.0
        if (fq == fc) return 1.0
        var best = TextMatch.textSimilarity(fq, fc)
        val pq = TitleCleaner.artistParts(query).map { TextMatch.fold(it) }
        val pc = TitleCleaner.artistParts(candidate).map { TextMatch.fold(it) }
        for (a in pq) for (b in pc) best = maxOf(best, TextMatch.textSimilarity(a, b))
        return best
    }

    fun titleSimilarity(query: String, candidate: String): Double =
        TextMatch.textSimilarity(
            TextMatch.fold(TitleCleaner.heavyTitle(query)),
            TextMatch.fold(TitleCleaner.heavyTitle(candidate)),
        )

    /** Null = rejected. */
    fun score(q: TrackQuery, c: LyricsCandidate): Double? {
        val t = titleSimilarity(q.title, c.trackName)
        if (t < TITLE_MIN) return null
        val a = artistSimilarity(q.artist, c.artistName)
        if (a < ARTIST_MIN) return null
        val qd = q.durationSec
        val cd = c.durationSec
        val candidateTags = TitleCleaner.versionTags(c.trackName)
        val tagDifference = (q.tags - candidateTags) + (candidateTags - q.tags)
        if (tagDifference.isNotEmpty()) {
            if (tagDifference.any { it in TitleCleaner.STRICT_VERSION_TAGS }) return null
            if (qd == null || cd == null || abs(qd - cd) > VERSION_MISMATCH_MAX_DIFF_SEC) return null
        }
        val d = if (qd != null && cd != null) {
            val diff = abs(qd - cd)
            if (diff > DURATION_MAX_DIFF_SEC) return null
            1.0 - 0.5 * (diff / DURATION_MAX_DIFF_SEC)
        } else {
            0.6
        }
        val syncedBonus = if (!c.synced.isNullOrBlank()) 0.08 else 0.0
        return 0.45 * t + 0.3 * a + 0.25 * d + syncedBonus
    }

    fun best(queries: List<TrackQuery>, candidates: List<LyricsCandidate>): Scored? {
        var best: Scored? = null
        for (c in candidates) {
            if (!c.hasContent) continue
            val s = queries.mapNotNull { score(it, c) }.maxOrNull() ?: continue
            if (best == null || s > best.score) best = Scored(c, s)
        }
        return best
    }
}
