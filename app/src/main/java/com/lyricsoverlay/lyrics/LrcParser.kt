package com.lyricsoverlay.lyrics

/**
 * Parses LRC text: "[mm:ss.xx] text", several timestamps per line, optional word tags "<mm:ss.xx>".
 * Metadata tags ([ti:], [ar:], ...) are skipped. The [offset:] tag is deliberately NOT applied:
 * its sign convention differs between players and applying it would be guessing.
 */
object LrcParser {
    private val leadingTimestamps = Regex("""^((?:\[\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?])+)""")
    private val oneTimestamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val wordTags = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

    fun parse(raw: String): List<LyricsLine> {
        val out = ArrayList<LyricsLine>()
        for (rawLine in raw.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val lead = leadingTimestamps.find(line) ?: continue
            val text = line.substring(lead.value.length).replace(wordTags, "").trim()
            for (t in oneTimestamp.findAll(lead.value)) {
                val minutes = t.groupValues[1].toLong()
                val seconds = t.groupValues[2].toLong()
                if (seconds > 59) continue
                val frac = t.groupValues[3]
                val millis = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100
                    2 -> frac.toLong() * 10
                    else -> frac.toLong()
                }
                out.add(LyricsLine((minutes * 60 + seconds) * 1000 + millis, text))
            }
        }
        return out.sortedBy { it.timeMs }
    }

    /** A parse result is usable only if at least one line has text. */
    fun isUsable(lines: List<LyricsLine>): Boolean = lines.any { it.text.isNotBlank() }
}

object LyricsSync {
    /** Index of the last line whose timestamp is <= [positionMs]; -1 before the first line. No lead/lag is added. */
    fun activeIndex(lines: List<LyricsLine>, positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var answer = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) {
                answer = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return answer
    }
}
