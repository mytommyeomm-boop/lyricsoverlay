package com.lyricsoverlay.lyrics

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

internal class FakeProvider(
    override val name: String = "Fake",
    private val handler: suspend (List<TrackQuery>) -> ProviderOutcome,
) : LyricsProvider {
    var calls = 0
    override suspend fun fetch(queries: List<TrackQuery>): ProviderOutcome {
        calls++
        return handler(queries)
    }
}

internal fun fakeData(title: String = "Song") =
    LyricsData.create("Fake", title, "Artist", 200.0, false, "[00:01.00]Hi", null)

class LyricsRepositoryTest {
    private val queries = listOf(TrackQuery("Song", "Artist", "Album", 200))

    private fun cache() = FileLyricsCache(Files.createTempDirectory("repo").toFile())

    private fun load(repo: LyricsRepository, force: Boolean = false, qs: List<TrackQuery> = queries) =
        runBlocking { repo.load(qs, force) }

    @Test fun foundIsCachedAndSecondLoadSkipsProviders() {
        val p = FakeProvider { ProviderOutcome.Found(fakeData()) }
        val repo = LyricsRepository(listOf(p), cache())
        assertEquals(false, (load(repo) as LoadResult.Found).fromCache)
        assertEquals(true, (load(repo) as LoadResult.Found).fromCache)
        assertEquals(1, p.calls)
    }

    @Test fun notFoundIsCachedToo() {
        val p = FakeProvider { ProviderOutcome.NotFound }
        val repo = LyricsRepository(listOf(p), cache())
        assertEquals(LoadResult.NotFound(fromCache = false), load(repo))
        assertEquals(LoadResult.NotFound(fromCache = true), load(repo))
        assertEquals(1, p.calls)
    }

    @Test fun failureIsNeverCached() {
        var fail = true
        val p = FakeProvider {
            if (fail) ProviderOutcome.Failure(FailureKind.NETWORK, "offline") else ProviderOutcome.Found(fakeData())
        }
        val repo = LyricsRepository(listOf(p), cache())
        assertEquals(FailureKind.NETWORK, (load(repo) as LoadResult.Failure).kind)
        fail = false
        assertTrue(load(repo) is LoadResult.Found)
        assertEquals(2, p.calls)
    }

    @Test fun forceBypassesCache() {
        val p = FakeProvider { ProviderOutcome.Found(fakeData()) }
        val repo = LyricsRepository(listOf(p), cache())
        load(repo)
        load(repo, force = true)
        assertEquals(2, p.calls)
    }

    @Test fun cachedNotFoundCanBeRetriedWithForce() {
        var found = false
        val p = FakeProvider { if (found) ProviderOutcome.Found(fakeData()) else ProviderOutcome.NotFound }
        val repo = LyricsRepository(listOf(p), cache())
        assertTrue(load(repo) is LoadResult.NotFound)
        found = true
        assertTrue(load(repo) is LoadResult.NotFound) // still cached
        assertTrue(load(repo, force = true) is LoadResult.Found)
    }

    @Test fun nextProviderIsTriedWhenFirstHasNothing() {
        val first = FakeProvider("A") { ProviderOutcome.NotFound }
        val second = FakeProvider("B") { ProviderOutcome.Found(fakeData()) }
        val repo = LyricsRepository(listOf(first, second), cache())
        assertTrue(load(repo) is LoadResult.Found)
        assertEquals(1, first.calls)
        assertEquals(1, second.calls)
    }

    @Test fun failureWithNotFoundElsewhereStaysAFailureAndIsNotCached() {
        val first = FakeProvider("A") { ProviderOutcome.NotFound }
        val second = FakeProvider("B") { ProviderOutcome.Failure(FailureKind.SERVER, "down") }
        val repo = LyricsRepository(listOf(first, second), cache())
        assertTrue(load(repo) is LoadResult.Failure)
        assertTrue(load(repo) is LoadResult.Failure)
        assertEquals(2, second.calls)
    }

    @Test fun failureOfOneProviderDoesNotHideLyricsFromAnother() {
        val first = FakeProvider("A") { ProviderOutcome.Failure(FailureKind.NETWORK, "x") }
        val second = FakeProvider("B") { ProviderOutcome.Found(fakeData()) }
        assertTrue(load(LyricsRepository(listOf(first, second), cache())) is LoadResult.Found)
    }

    @Test fun noQueriesMeansNoArtistFailureWithoutAnyRequest() {
        val p = FakeProvider { ProviderOutcome.NotFound }
        val r = load(LyricsRepository(listOf(p), cache()), qs = emptyList())
        assertEquals(FailureKind.NO_ARTIST, (r as LoadResult.Failure).kind)
        assertEquals(0, p.calls)
    }
}
