package com.aninya.data.catalog

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceMoeClientTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun `parseSearchResponse parses episodes, deduplicates and sorts by similarity`() {
        val sample = """
            {
              "frameCount": 123456,
              "error": "",
              "result": [
                {
                  "anilist": {
                    "id": 154587,
                    "idMal": 52991,
                    "title": { "native": "葬送のフリーレン", "romaji": "Sousou no Frieren", "english": "Frieren: Beyond Journey's End" },
                    "isAdult": false
                  },
                  "filename": "frieren_01.mkv",
                  "episode": 1,
                  "from": 125.4,
                  "to": 128.0,
                  "similarity": 0.942,
                  "image": "https://media.trace.moe/image/1.jpg"
                },
                {
                  "anilist": {
                    "id": 154587,
                    "idMal": 52991,
                    "title": { "romaji": "Sousou no Frieren" },
                    "isAdult": false
                  },
                  "filename": "frieren_01_dup.mkv",
                  "episode": "1",
                  "from": 126.0,
                  "to": 127.0,
                  "similarity": 0.91,
                  "image": "https://media.trace.moe/image/2.jpg"
                },
                {
                  "anilist": {
                    "id": 16498,
                    "idMal": 16498,
                    "title": { "romaji": "Shingeki no Kyojin" },
                    "isAdult": false
                  },
                  "filename": "aot_05.mkv",
                  "episode": "5-6",
                  "from": 3725.0,
                  "to": 3730.0,
                  "similarity": 0.87,
                  "image": "https://media.trace.moe/image/3.jpg"
                }
              ]
            }
        """.trimIndent()

        val matches = TraceMoeClient.parseSearchResponse(sample, json)
        assertEquals(2, matches.size)
        assertEquals(52991L, matches[0].malId)
        assertEquals("shiki:52991", matches[0].animeId)
        assertEquals(1, matches[0].episode)
        assertEquals(94, matches[0].similarityPercent)
        assertEquals("02:05", matches[0].timecodeFormatted)

        assertEquals(16498L, matches[1].malId)
        assertEquals(5, matches[1].episode)
        assertEquals("1:02:05", matches[1].timecodeFormatted)
        assertTrue(matches[0].similarity > matches[1].similarity)
    }

    @Test
    fun `formatTimecode handles minutes and hours`() {
        assertEquals("00:00", TraceMoeClient.formatTimecode(0.0))
        assertEquals("04:19", TraceMoeClient.formatTimecode(259.2))
        assertEquals("1:01:05", TraceMoeClient.formatTimecode(3665.0))
    }
}
