package com.aninya.data.skip

import com.aninya.core.model.Episode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SkipRepositoryTest {

    @Test
    fun `aniliberty opening overrides aniskip while aniskip fills missing ending`() = runTest {
        var remoteCalls = 0
        val fakeRemote = object : AniSkipRemoteSource {
            override suspend fun fetchSkipSegments(
                malId: Long,
                episodeNumber: Int,
                episodeLengthSec: Double,
            ): List<SkipSegment> {
                remoteCalls++
                return listOf(
                    SkipSegment(SkipSegmentType.OPENING, 80.0, 170.0, SkipSource.ANISKIP),
                    SkipSegment(SkipSegmentType.ENDING, 1300.0, 1390.0, SkipSource.ANISKIP),
                )
            }
        }
        val repo = SkipRepository(fakeRemote)
        val ep = Episode(
            animeId = "libria:1",
            number = 1,
            title = "Ep 1",
            openingStartSec = 90,
            openingEndSec = 180,
            endingStartSec = null,
            endingEndSec = null,
        )

        val result = repo.getSkipTimes(ep, malId = 52991L, episodeLengthSec = 1440.0)
        assertEquals(1, remoteCalls)
        assertEquals(SkipSource.ANILIBERTY, result.opening?.source)
        assertEquals(90.0, result.opening?.startSec ?: 0.0, 0.01)
        assertEquals(SkipSource.ANISKIP, result.ending?.source)
        assertEquals(1300.0, result.ending?.startSec ?: 0.0, 0.01)

        // Повторный вызов использует кэш без сетевого запроса.
        repo.getSkipTimes(ep, malId = 52991L)
        assertEquals(1, remoteCalls)
    }

    @Test
    fun `skips remote call when both opening and ending exist locally`() = runTest {
        var remoteCalls = 0
        val fakeRemote = object : AniSkipRemoteSource {
            override suspend fun fetchSkipSegments(
                malId: Long,
                episodeNumber: Int,
                episodeLengthSec: Double,
            ): List<SkipSegment> {
                remoteCalls++
                return emptyList()
            }
        }
        val repo = SkipRepository(fakeRemote)
        val ep = Episode(
            animeId = "libria:1",
            number = 2,
            openingStartSec = 60,
            openingEndSec = 150,
            endingStartSec = 1280,
            endingEndSec = 1370,
        )

        val result = repo.getSkipTimes(ep, malId = 52991L)
        assertEquals(0, remoteCalls)
        assertEquals(SkipSegmentType.OPENING, result.activeSegmentAt(100.0)?.type)
        assertEquals(SkipSegmentType.ENDING, result.activeSegmentAt(1300.0)?.type)
        assertNull(result.activeSegmentAt(500.0))
    }

    @Test
    fun `negative caches 404 responses, preserves multiple segments of same type, and bounds LRU at 200`() = runTest {
        var calls = 0
        val fakeRemote = object : AniSkipRemoteSource {
            override suspend fun fetchSkipSegments(malId: Long, episodeNumber: Int, episodeLengthSec: Double): List<SkipSegment> = emptyList()
            override suspend fun fetchSkipResult(malId: Long, episodeNumber: Int, episodeLengthSec: Double): AniSkipFetchResult {
                calls++
                return if (malId == 404L) {
                    AniSkipFetchResult.NotFound
                } else {
                    AniSkipFetchResult.Found(
                        listOf(
                            SkipSegment(SkipSegmentType.RECAP, 0.0, 45.0, SkipSource.ANISKIP),
                            SkipSegment(SkipSegmentType.RECAP, 50.0, 90.0, SkipSource.ANISKIP),
                        ),
                    )
                }
            }
        }
        val repo = SkipRepository(fakeRemote)

        // 404 negative-cached for same duration state
        val ep404 = Episode(animeId = "a", number = 1)
        assertTrue(repo.getSkipTimes(ep404, malId = 404L, episodeLengthSec = 1400.0).segments.isEmpty())
        assertTrue(repo.getSkipTimes(ep404, malId = 404L, episodeLengthSec = 1400.0).segments.isEmpty())
        assertEquals(1, calls)

        // Multiple segments of same type preserved
        val multi = repo.getSkipTimes(Episode(animeId = "b", number = 1), malId = 100L, episodeLengthSec = 1400.0)
        assertEquals(2, multi.segments.count { it.type == SkipSegmentType.RECAP })

        // Bounded LRU cache <= 200
        for (i in 1..250) {
            repo.getSkipTimes(Episode(animeId = "c", number = i), malId = 1000L + i, episodeLengthSec = 1400.0)
        }
        assertTrue(repo.cacheSize() <= SkipRepository.MAX_CACHE_ENTRIES)
    }

    @Test
    fun `chaptersToSkipSegments converts MKV OP and ED chapters cleanly`() {
        val chapters = listOf(
            ChapterMarker("Prologue", 0.0),
            ChapterMarker("OP", 95.0),
            ChapterMarker("Part A", 185.0),
            ChapterMarker("Ending", 1310.0),
            ChapterMarker("Preview", 1400.0),
        )
        val segments = SkipRepository.chaptersToSkipSegments(chapters, durationSec = 1430.0)
        assertEquals(2, segments.size)
        assertEquals(SkipSegmentType.OPENING, segments[0].type)
        assertEquals(95.0, segments[0].startSec, 0.01)
        assertEquals(185.0, segments[0].endSec, 0.01)
        assertEquals(SkipSource.CHAPTERS, segments[0].source)
        assertEquals(SkipSegmentType.ENDING, segments[1].type)
        assertEquals(1310.0, segments[1].startSec, 0.01)
        assertEquals(1400.0, segments[1].endSec, 0.01)
    }
}
