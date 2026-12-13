package com.aninya.data.skip

import com.aninya.core.model.Episode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
