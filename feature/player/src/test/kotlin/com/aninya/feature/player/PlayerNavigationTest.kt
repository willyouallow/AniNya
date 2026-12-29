package com.aninya.feature.player

import com.aninya.core.model.Anime
import com.aninya.core.player.SyncPlayEvent
import com.aninya.core.player.SyncPlayEventType
import com.aninya.core.model.Episode
import com.aninya.core.model.episodeKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNavigationTest {
    @Test
    fun unorderedEpisodesRespectGapsAndSpecials() {
        val special = episodeKey(1.5)
        val numbers = listOf(9, 3, 1, special)
        val episodes = numbers.map { Episode("title", it) }
        val state = PlayerScreenUiState(episodes = episodes, currentEpisode = episodes[2])
        assertFalse(state.hasPreviousEpisode)
        assertTrue(state.hasNextEpisode)
        assertEquals(special, state.adjacent(1, forward = true)?.number)
        assertEquals(special, state.adjacent(3, forward = false)?.number)
        assertEquals(3, numbers.nextAfter(special))
        assertEquals(9, numbers.nextAfter(3))
        assertNull(numbers.nextAfter(9))
        assertNull(state.adjacent(9, forward = true))
    }

    @Test
    fun roomEventsMustIdentifyTheSameAnimeAndAnAvailableEpisode() {
        val title = Anime("shiki:1", shikimoriId = 1, malId = 11, titleRu = "Example")
        val episodes = listOf(Episode(title.id, 1), Episode(title.id, 3))
        val state = PlayerScreenUiState(anime = title, episodes = episodes, currentEpisode = episodes.first())
        val event = SyncPlayEvent(SyncPlayEventType.STATE, "peer", "guest", animeId = "mal:11", episodeNumber = 3)
        assertEquals(episodes.last(), state.roomTarget(event))
        assertNull(state.roomTarget(event.copy(animeId = "mal:1")))
        assertNull(state.roomTarget(event.copy(episodeNumber = 2)))
    }
}
