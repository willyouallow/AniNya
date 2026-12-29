package com.aninya.data.catalog

import com.aninya.core.model.Anime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnimeIdentityIndexTest {
    @Test
    fun onlyMergeVerifiedExternalIds() {
        val index = AnimeIdentityIndex()
        val original = Anime("libria:100", anilibertyId = 100, malId = 12, titleRu = "A")
        index.register(original)
        assertNull(index.match(Anime("shiki:12", shikimoriId = 12, titleRu = "A")))
        assertNull(index.match(Anime("libria:99", anilibertyId = 99, malId = 12, titleRu = "A")))
        assertEquals(original, index.match(Anime("mal:12", malId = 12, titleRu = "B")))
        val linked = original.copy(anilistId = 42)
        index.register(linked)
        assertEquals(linked, index.match(Anime("anilist:42", anilistId = 42, titleRu = "C")))
    }

    @Test
    fun aSharedTrackerIdCannotChooseBetweenTwoDifferentReleases() {
        val lookup = Anime("mal:9", malId = 9, titleRu = "A")
        val first = lookup.copy(id = "libria:51", anilibertyId = 51)
        val second = lookup.copy(id = "libria:52", anilibertyId = 52)
        val index = AnimeIdentityIndex()
        index.register(first)
        index.register(second)
        assertNull(index.match(lookup))
        assertEquals(first, index.match(first))
        assertEquals(second, index.match(lookup.copy(anilibertyId = 52)))
        assertNull(matchingReleaseId(lookup.copy(malId = 0), listOf(first.copy(malId = 0)), allowName = false))
        assertNull(matchingReleaseId(first, listOf(second)))
    }

    @Test
    fun aSparseFirstRecordDoesNotHideConflictingLaterIds() {
        val lookup = Anime("mal:9", malId = 9, titleRu = "Example")
        val index = AnimeIdentityIndex()
        index.register(lookup.copy(id = "sparse", anilibertyId = 0))
        index.register(lookup.copy(id = "first", anilibertyId = 14))
        index.register(lookup.copy(id = "second", anilibertyId = 18))
        assertNull(index.match(lookup))
        index.register(lookup.copy(id = "second", anilibertyId = 14))
        assertEquals("sparse", index.match(lookup)?.id)
    }

    @Test
    fun ambiguousNamesAndConflictingIdsNeverSelectASource() {
        val anime = Anime("shiki:1", shikimoriId = 1, malId = 10, titleRu = "Example", year = 2023)
        val release = Anime("libria:2", anilibertyId = 2, titleRu = "Example", year = 2023)
        assertNull(matchingReleaseId(anime, listOf(release.copy(shikimoriId = 2, malId = 10))))
        assertNull(matchingReleaseId(anime, listOf(release.copy(year = 1995))))
        assertNull(matchingReleaseId(anime, listOf(release, release.copy(anilibertyId = 3))))
        assertEquals(2L, matchingReleaseId(anime, listOf(release)))
        assertEquals(2L, matchingReleaseId(anime, listOf(release.copy(titleRu = "Different", malId = 10))))
    }
}
