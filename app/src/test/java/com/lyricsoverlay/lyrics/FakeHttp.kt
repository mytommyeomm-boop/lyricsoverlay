package com.lyricsoverlay.lyrics

/** Test double for the network layer. Bodies are canned strings in LRCLIB's documented JSON shape. */
internal class FakeHttp(private val handler: (String) -> HttpResponse) : HttpClient {
    val urls = mutableListOf<String>()
    val headerLog = mutableListOf<Map<String, String>>()
    var lastHeaders: Map<String, String> = emptyMap()

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
        urls.add(url)
        headerLog.add(headers)
        lastHeaders = headers
        return handler(url)
    }
}

/** Like [FakeHttp] but the handler may suspend (to simulate a hung server). */
internal class SuspendFakeHttp(private val handler: suspend (String) -> HttpResponse) : HttpClient {
    val urls = mutableListOf<String>()

    override suspend fun get(url: String, headers: Map<String, String>): HttpResponse {
        urls.add(url)
        return handler(url)
    }
}

internal fun lrclibRecord(
    title: String = "Song",
    artist: String = "Artist",
    album: String = "Album",
    duration: Double = 200.0,
    synced: String? = "[00:01.00]Hello\\n[00:05.00]World",
    plain: String? = "Hello\\nWorld",
    instrumental: Boolean = false,
): String {
    fun js(s: String?) = if (s == null) "null" else "\"$s\""
    return """{"id":1,"trackName":"$title","artistName":"$artist","albumName":"$album","duration":$duration,""" +
        """"instrumental":$instrumental,"plainLyrics":${js(plain)},"syncedLyrics":${js(synced)}}"""
}

internal fun ok(body: String) = HttpResponse(200, body, null)
internal fun notFoundResponse() = HttpResponse(404, """{"message":"Failed to find specified track","name":"TrackNotFound","statusCode":404}""", null)
