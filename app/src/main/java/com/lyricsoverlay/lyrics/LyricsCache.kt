package com.lyricsoverlay.lyrics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

sealed interface CacheEntry {
    data class Found(val data: LyricsData) : CacheEntry
    data object NotFound : CacheEntry
}

interface LyricsCache {
    /** Returns a fresh entry for this song and version (by duration), or null. */
    fun get(q: TrackQuery): CacheEntry?
    fun putFound(q: TrackQuery, data: LyricsData)
    fun putNotFound(q: TrackQuery)
}

/**
 * Small memory LRU in front of JSON files in [dir] (the app's cache dir, so Android may clear it).
 * One file per title+artist holds up to [MAX_VERSIONS] versions (studio, live, edit...), told apart by
 * duration (+-5 s), so playing two versions alternately does not make them evict each other.
 * "Not found" is remembered per duration too, so it never blocks another version of the song.
 * Lifetimes (my choice): synced 90 days, plain-only 3 days, instrumental 30 days, not found 6 hours.
 * Network failures are never cached. At most [maxFiles] files are kept.
 */
class FileLyricsCache(
    private val dir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxFiles: Int = 200,
) : LyricsCache {

    companion object {
        const val TTL_SYNCED = 90L * 24 * 3600 * 1000
        const val TTL_PLAIN = 3L * 24 * 3600 * 1000
        const val TTL_INSTRUMENTAL = 30L * 24 * 3600 * 1000
        const val TTL_NOT_FOUND = 6L * 3600 * 1000
        const val DURATION_TOLERANCE_SEC = 5.0
        const val MAX_VERSIONS = 4
        private const val MEMORY_ENTRIES = 32
        private const val FORMAT = 2
    }

    private class Version(val savedAt: Long, val queryDurationSec: Int?, val entry: CacheEntry)

    private val memory = object : LinkedHashMap<String, List<Version>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Version>>?): Boolean =
            size > MEMORY_ENTRIES
    }

    override fun get(q: TrackQuery): CacheEntry? = synchronized(this) {
        val key = keyOf(q)
        val versions = memory[key] ?: readFile(key)?.also { memory[key] = it } ?: return@synchronized null
        val now = clock()
        val live = versions.filter { isFresh(it, now) }
        if (live.size != versions.size) store(key, live)

        val compatible = live.filter { isCompatible(it, q) }
        val best = compatible.filter { it.entry is CacheEntry.Found }.minByOrNull { closeness(it, q) }
            ?: compatible.firstOrNull { it.entry is CacheEntry.NotFound }
        if (best != null) fileOf(key).setLastModified(now)
        best?.entry
    }

    override fun putFound(q: TrackQuery, data: LyricsData) = put(q, CacheEntry.Found(data))

    override fun putNotFound(q: TrackQuery) = put(q, CacheEntry.NotFound)

    private fun put(q: TrackQuery, entry: CacheEntry) = synchronized(this) {
        val key = keyOf(q)
        val now = clock()
        val existing = (memory[key] ?: readFile(key) ?: emptyList()).filter { isFresh(it, now) }
        val fresh = Version(now, q.durationSec, entry)
        val kept = existing.filter { old -> !replaces(fresh, old) }
        store(key, (listOf(fresh) + kept).take(MAX_VERSIONS))
        prune()
    }

    // ---------- version rules ----------

    private fun compatible(a: Double?, b: Double?): Boolean =
        a == null || b == null || abs(a - b) <= DURATION_TOLERANCE_SEC

    private fun isCompatible(v: Version, q: TrackQuery): Boolean = when (val e = v.entry) {
        is CacheEntry.Found -> compatible(q.durationSec?.toDouble(), e.data.matchedDurationSec)
        CacheEntry.NotFound -> compatible(q.durationSec?.toDouble(), v.queryDurationSec?.toDouble())
    }

    private fun closeness(v: Version, q: TrackQuery): Double {
        val e = v.entry as? CacheEntry.Found ?: return Double.MAX_VALUE
        val qd = q.durationSec
        val md = e.data.matchedDurationSec
        return if (qd != null && md != null) abs(qd - md) else DURATION_TOLERANCE_SEC / 2
    }

    /** A new entry replaces an old one when both describe the same recording / the same unanswered query. */
    private fun replaces(new: Version, old: Version): Boolean {
        val n = new.entry
        val o = old.entry
        return when {
            n is CacheEntry.Found && o is CacheEntry.Found ->
                compatible(n.data.matchedDurationSec, o.data.matchedDurationSec)
            n is CacheEntry.Found && o is CacheEntry.NotFound ->
                compatible(new.queryDurationSec?.toDouble(), old.queryDurationSec?.toDouble())
            n is CacheEntry.NotFound && o is CacheEntry.NotFound ->
                compatible(new.queryDurationSec?.toDouble(), old.queryDurationSec?.toDouble())
            else -> false // a new "not found" never deletes a cached find
        }
    }

    private fun isFresh(v: Version, now: Long): Boolean {
        val ttl = when (val e = v.entry) {
            CacheEntry.NotFound -> TTL_NOT_FOUND
            is CacheEntry.Found -> when {
                e.data.instrumental -> TTL_INSTRUMENTAL
                e.data.hasSynced -> TTL_SYNCED
                else -> TTL_PLAIN
            }
        }
        return (now - v.savedAt) in 0L..ttl
    }

    // ---------- storage ----------

    private fun keyOf(q: TrackQuery): String {
        val text = TextMatch.fold(TitleCleaner.heavyTitle(q.title)) + "|" + TextMatch.fold(TitleCleaner.cleanArtist(q.artist))
        return MessageDigest.getInstance("SHA-1").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun fileOf(key: String) = File(dir, "$key.json")

    /** Updates memory and disk. Disk problems never break lyrics display (memory still holds the data). */
    private fun store(key: String, versions: List<Version>) {
        if (versions.isEmpty()) {
            memory.remove(key)
            fileOf(key).delete()
            return
        }
        memory[key] = versions
        try {
            dir.mkdirs()
            val tmp = File(dir, "$key.tmp")
            tmp.writeText(toJson(versions), Charsets.UTF_8)
            val target = fileOf(key)
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        } catch (e: Exception) {
            // keep memory-only
        }
    }

    private fun prune() {
        try {
            val files = dir.listFiles { f -> f.isFile && f.extension == "json" } ?: return
            if (files.size <= maxFiles) return
            files.sortedBy { it.lastModified() }.take(files.size - maxFiles).forEach { it.delete() }
        } catch (e: Exception) {
            // ignore
        }
    }

    private fun toJson(versions: List<Version>): String {
        val arr = JSONArray()
        for (v in versions) {
            val o = JSONObject()
            o.put("ts", v.savedAt)
            v.queryDurationSec?.let { o.put("qdur", it) }
            when (val e = v.entry) {
                CacheEntry.NotFound -> o.put("kind", "notfound")
                is CacheEntry.Found -> {
                    val d = e.data
                    o.put("kind", "found")
                    o.put("provider", d.provider)
                    o.put("title", d.matchedTitle)
                    o.put("artist", d.matchedArtist)
                    d.matchedDurationSec?.let { o.put("dur", it) }
                    o.put("instr", d.instrumental)
                    d.syncedRaw?.let { o.put("synced", it) }
                    d.plain?.let { o.put("plain", it) }
                }
            }
            arr.put(o)
        }
        return JSONObject().put("v", FORMAT).put("versions", arr).toString()
    }

    private fun readFile(key: String): List<Version>? {
        val f = fileOf(key)
        if (!f.isFile) return null
        return try {
            val root = JSONObject(f.readText(Charsets.UTF_8))
            if (root.optInt("v", 0) != FORMAT) throw IllegalStateException("format")
            val arr = root.getJSONArray("versions")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val entry = when (o.getString("kind")) {
                    "notfound" -> CacheEntry.NotFound
                    "found" -> CacheEntry.Found(
                        LyricsData.create(
                            provider = o.getString("provider"),
                            matchedTitle = o.getString("title"),
                            matchedArtist = o.getString("artist"),
                            durationSec = if (o.isNull("dur")) null else o.getDouble("dur"),
                            instrumental = o.optBoolean("instr", false),
                            syncedRaw = if (o.isNull("synced")) null else o.getString("synced"),
                            plain = if (o.isNull("plain")) null else o.getString("plain"),
                        )
                    )
                    else -> throw IllegalStateException("kind")
                }
                Version(o.getLong("ts"), if (o.isNull("qdur")) null else o.getInt("qdur"), entry)
            }
        } catch (e: Exception) {
            f.delete() // corrupt or old format
            null
        }
    }
}
