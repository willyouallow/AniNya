package com.aninya.data.tracker

import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.model.Anime4kPreset
import com.aninya.core.model.UserPreferences
import com.aninya.core.model.WatchStatus
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerModuleTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `bbcode parser extracts spoilers and quotes cleanly`() {
        val raw = "Отличная серия! [b]Рекомендую[/b] [spoiler=Концовка]Главный герой победит[/spoiler] [quote=User1]Согласен[/quote]"
        val nodes = BbCodeParser.parse(raw)

        assertEquals(3, nodes.size)
        assertEquals(BbCodeNode.PlainText("Отличная серия! Рекомендую"), nodes[0])
        assertEquals(BbCodeNode.Spoiler("Концовка", "Главный герой победит"), nodes[1])
        assertEquals(BbCodeNode.Quote("User1", "Согласен"), nodes[2])
    }

    @Test
    fun `anixart importer parses nested status lists and flat arrays`() {
        val nestedJson = """
            {
              "watching": [
                {"title_ru": "Поднятие уровня в одиночку", "title_original": "Solo Leveling", "episodes": 7, "my_vote": 5}
              ],
              "completed": [
                {"title": "Фрирен", "episodes_watched": 28, "score": 10}
              ]
            }
        """.trimIndent()
        val parsed = AnixartImporter.parseAnixartJson(json, nestedJson)
        assertEquals(2, parsed.size)
        val first = parsed.first { it.title == "Поднятие уровня в одиночку" }
        assertEquals(WatchStatus.WATCHING, first.status)
        assertEquals(7, first.episodesWatched)
        assertEquals(10, first.score)

        val second = parsed.first { it.title == "Фрирен" }
        assertEquals(WatchStatus.COMPLETED, second.status)
        assertEquals(28, second.episodesWatched)
    }

    @Test
    fun stableAndPreviewBackupsKeepTitleAndEpisodeHistory() {
        for (version in 2..4) {
            val snapshot = AniNyaBackupSnapshot(
                schemaVersion = version,
                libraryEntries = listOf(BackupLibraryEntryDto(
                    animeId = "A", status = WatchStatus.WATCHING,
                    rewatchCount = if (version == 2) 0 else 3,
                    userNote = if (version == 2) null else "note",
                )),
                episodeProgress = listOf(BackupEpisodeProgressDto(
                    animeId = "A", episodeNumber = 1, positionMs = 42, durationMs = 100, isWatched = false,
                    repeatCount = if (version == 3) 0 else 2, showInHistory = version == 3,
                )),
            )
            val restored = BackupManager.decodeGzip(json, BackupManager.encodeGzip(json, snapshot))
            assertEquals(snapshot.libraryEntries, restored.libraryEntries)
            assertEquals(snapshot.episodeProgress, restored.episodeProgress)
        }
    }

    @Test
    fun `backup gzip round trip preserves library progress and preferences`() {
        val snapshot = AniNyaBackupSnapshot(
            animeCache = listOf(BackupAnimeDto(id = "libria:100", titleRu = "Тест")),
            libraryEntries = listOf(BackupLibraryEntryDto(animeId = "libria:100", status = WatchStatus.WATCHING, watchedEpisodesCount = 5)),
            episodeProgress = listOf(BackupEpisodeProgressDto(animeId = "libria:100", episodeNumber = 5, positionMs = 120_000L, durationMs = 1_440_000L, isWatched = false)),
            sourceMappings = listOf(BackupSourceMappingDto(animeId = "libria:100", providerId = "aniyomi:ru.test", remoteUrl = "/test", remoteTitle = "Тест", isManualOverride = true)),
            userPreferences = UserPreferences(anime4kPreset = Anime4kPreset.BALANCED, autoSkipOpening = true),
        )
        val gz = BackupManager.encodeGzip(json, snapshot)
        assertTrue(gz.size > 10)
        val restored = BackupManager.decodeGzip(json, gz)

        assertEquals(1, restored.libraryEntries.size)
        assertEquals(5, restored.libraryEntries.first().watchedEpisodesCount)
        assertEquals(120_000L, restored.episodeProgress.first().positionMs)
        assertEquals(Anime4kPreset.BALANCED, restored.userPreferences.anime4kPreset)
        assertTrue(restored.userPreferences.autoSkipOpening)
    }

    @Test
    fun `sync merge keeps max episode and lastModifiedWins for status`() {
        val local = LibraryEntryEntity(
            animeId = "libria:1",
            status = WatchStatus.WATCHING,
            score = 8,
            watchedEpisodesCount = 9,
            updatedAt = 2_000L,
        )
        val merged = ShikimoriSyncRepository.mergeEntry(
            animeId = "libria:1",
            local = local,
            remoteStatus = WatchStatus.ON_HOLD,
            remoteEpisodes = 6,
            remoteScore = 7,
            remoteUpdatedAtMs = 1_000L,
        )
        // Локальная запись новее и с большим числом серий
        assertEquals(WatchStatus.WATCHING, merged.status)
        assertEquals(9, merged.watchedEpisodesCount)
        assertEquals(8, merged.score)

        // Удалённая запись новее, но серий меньше → статус обновится, а серии останутся max(9, 6) = 9!
        val mergedRemoteNewer = ShikimoriSyncRepository.mergeEntry(
            animeId = "libria:1",
            local = local,
            remoteStatus = WatchStatus.COMPLETED,
            remoteEpisodes = 6,
            remoteScore = 9,
            remoteUpdatedAtMs = 5_000L,
        )
        assertEquals(WatchStatus.COMPLETED, mergedRemoteNewer.status)
        assertEquals(9, mergedRemoteNewer.watchedEpisodesCount)
        assertEquals(9, mergedRemoteNewer.score)
    }

    @Test
    fun `anilist token extraction and status mapping work cleanly`() {
        val uri = "aninya://auth/anilist#access_token=eyJhbGciOiJSUzI1NiJ9.payload.sig&token_type=Bearer&expires_in=31536000"
        assertEquals("eyJhbGciOiJSUzI1NiJ9.payload.sig", AniListTrackerClient.extractAccessToken(uri))
        assertEquals("eyJhbGciOiJSUzI1NiJ9.payload.sig", AniListTrackerClient.extractAccessToken("eyJhbGciOiJSUzI1NiJ9.payload.sig"))

        with(AniListTrackerClient) {
            assertEquals("CURRENT", WatchStatus.WATCHING.toAniListStatus())
            assertEquals("PLANNING", WatchStatus.PLANNED.toAniListStatus())
            assertEquals("PAUSED", WatchStatus.ON_HOLD.toAniListStatus())
            assertEquals(WatchStatus.WATCHING, "REPEATING".fromAniListStatus())
            assertEquals(WatchStatus.COMPLETED, "COMPLETED".fromAniListStatus())
        }
    }

    @Test
    fun `mal pkce verifier meets RFC 7636 constraints and maps statuses`() {
        val verifier = MalTrackerClient.generatePkceVerifier(64)
        assertEquals(64, verifier.length)
        assertTrue(verifier.all { it.isLetterOrDigit() || it in "-._~" })

        with(MalTrackerClient) {
            assertEquals("plan_to_watch", WatchStatus.PLANNED.toMalStatus())
            assertEquals("on_hold", WatchStatus.ON_HOLD.toMalStatus())
            assertEquals(WatchStatus.WATCHING, "watching".fromMalStatus())
            assertEquals(WatchStatus.DROPPED, "dropped".fromMalStatus())
        }
    }

    @Test
    fun `mal xml export and parse round trip preserves titles, special chars, scores and statuses`() {
        val entries = listOf(
            MalXmlEntry(
                malId = 52991L,
                title = "Frieren: Beyond Journey's End & More <TV>",
                totalEpisodes = 28,
                watchedEpisodes = 28,
                score = 10,
                status = WatchStatus.COMPLETED,
            ),
            MalXmlEntry(
                malId = 16498L,
                title = "Attack on Titan",
                totalEpisodes = 25,
                watchedEpisodes = 12,
                score = 9,
                status = WatchStatus.WATCHING,
            ),
            MalXmlEntry(
                malId = 5114L,
                title = "Fullmetal Alchemist: Brotherhood",
                totalEpisodes = 64,
                watchedEpisodes = 0,
                score = 0,
                status = WatchStatus.PLANNED,
            ),
        )

        val xml = MalXmlExporter.generateXml(entries, username = "Tester&Co")
        assertTrue(xml.contains("<user_name>Tester&amp;Co</user_name>"))
        assertTrue(xml.contains("<user_total_anime>3</user_total_anime>"))

        val parsed = MalXmlExporter.parseXml(xml)
        assertEquals(3, parsed.size)
        assertEquals(entries[0], parsed[0])
        assertEquals(entries[1], parsed[1])
        assertEquals(entries[2], parsed[2])
    }

    @Test
    fun `anixart importer ignores release airing status inside section lists`() {
        val raw = """
            {
              "completed": [
                {"title_ru": "Ван-Пис", "status": "ongoing", "episodes": 1100}
              ],
              "watching": [
                {"title_ru": "Фрирен", "status": "released", "episodes": 12}
              ]
            }
        """.trimIndent()
        val parsed = AnixartImporter.parseAnixartJson(json, raw)
        assertEquals(2, parsed.size)
        assertEquals(WatchStatus.COMPLETED, parsed.first { it.title == "Ван-Пис" }.status)
        assertEquals(WatchStatus.WATCHING, parsed.first { it.title == "Фрирен" }.status)
    }

    @Test
    fun `mal xml round trip preserves split CDATA tokens in title`() {
        val tricky = MalXmlEntry(
            malId = 777L,
            title = "Anime ]]> Special ]]> Edition",
            totalEpisodes = 12,
            watchedEpisodes = 5,
            score = 8,
            status = WatchStatus.WATCHING,
        )
        val xml = MalXmlExporter.generateXml(listOf(tricky))
        val parsed = MalXmlExporter.parseXml(xml)
        assertEquals(1, parsed.size)
        assertEquals(tricky.title, parsed.first().title)
    }

    @Test
    fun `backup snapshot round trip preserves user collections and refs`() {
        val snapshot = AniNyaBackupSnapshot(
            schemaVersion = 2,
            userCollections = listOf(BackupCollectionDto(id = 7L, name = "Уютные", emoji = "☕", createdAt = 1234L)),
            collectionRefs = listOf(BackupCollectionRefDto(collectionId = 7L, animeId = "shiki:52991", addedAt = 5678L)),
        )
        val gz = BackupManager.encodeGzip(json, snapshot)
        val restored = BackupManager.decodeGzip(json, gz)
        assertEquals(2, restored.schemaVersion)
        assertEquals(1, restored.userCollections.size)
        assertEquals("Уютные", restored.userCollections.first().name)
        assertEquals("shiki:52991", restored.collectionRefs.first().animeId)
    }

    @Test
    fun `shikimori iso timestamp parser supports numeric timezone offsets`() {
        val withOffset = ShikimoriSyncRepository.parseIsoTimestampMs("2026-04-10T18:30:00+03:00")
        val withUtc = ShikimoriSyncRepository.parseIsoTimestampMs("2026-04-10T15:30:00Z")
        assertTrue(withOffset > 0L)
        assertEquals(withUtc, withOffset)
    }

    @Test
    fun `backup never imports trust repositories or update source`() {
        val prefs = UserPreferences(
            trustedExtensionSignatures = mapOf("pkg" to "signature"),
            extensionRepoUrls = listOf("https://example.org"),
            githubUpdateRepo = "owner/project",
            oledDarkMode = false,
        )
        val legacy = json.encodeToString(AniNyaBackupSnapshot(userPreferences = prefs))
        val decoded = BackupManager.decodeGzip(json, legacy.toByteArray())
        assertEquals(UserPreferences(oledDarkMode = false), decoded.userPreferences)
        val local = UserPreferences(githubUpdateRepo = "mine/app")
        assertEquals(local.copy(oledDarkMode = false), BackupManager.portablePreferences(decoded.userPreferences, local))
        val exported = BackupManager.encodeGzip(json, AniNyaBackupSnapshot(userPreferences = prefs))
        val exportedText = java.util.zip.GZIPInputStream(exported.inputStream()).bufferedReader().use { it.readText() }
        assertTrue("owner/project" !in exportedText && "signature" !in exportedText && "example.org" !in exportedText)
    }

    @Test
    fun `backup checks expanded size and schema before restore`() {
        val large = AniNyaBackupSnapshot(appVersion = "a".repeat(16000))
        val bytes = BackupManager.encodeGzip(json, large)
        assertTrue(bytes.size < 1024)
        assertTrue(runCatching { BackupManager.readBackup(json, bytes.inputStream(), 1024) }.isFailure)
        val future = BackupManager.encodeGzip(json, AniNyaBackupSnapshot(schemaVersion = 999))
        assertTrue(runCatching { BackupManager.decodeGzip(json, future) }.isFailure)
    }

    @Test
    fun `oauth state must match and be fresh`() {
        val state = "s".repeat(43)
        assertTrue(OAuthSessions.matches("1000:$state", state, 1200))
        assertTrue(!OAuthSessions.matches("1000:$state", "z".repeat(43), 1200))
        assertTrue(!OAuthSessions.matches("1000:$state", state, 601001))
        assertTrue(!OAuthSessions.matches("1000:$state", state, 999))
    }

    @Test
    fun webDavRestrictsDestinationsAndRedactsSecrets() {
        val config = WebDavConfig("https://example.org/folder/", "user", "private-password")
        assertTrue(config.isConfigured)
        assertTrue(!config.toString().contains("private-password"))
        for (invalid in listOf("http://host/", "https://u:p@host/", "https://", "https://host/?token=key", "https://host/#x")) {
            assertTrue(!config.copy(baseUrl = invalid).isConfigured)
        }
    }

    @Test
    fun rejectUnversionedOrTruncatedBackupAndUnsafePaths() {
        assertTrue(runCatching { BackupManager.decodeGzip(json, "{}".toByteArray()) }.isFailure)
        val data = BackupManager.encodeGzip(json, AniNyaBackupSnapshot())
        assertTrue(runCatching { BackupManager.decodeGzip(json, data.copyOf(data.size - 4)) }.isFailure)
        assertTrue(BackupManager.isBackupFilename(BackupManager.DEFAULT_BACKUP_FILENAME))
        assertTrue(BackupManager.isBackupFilename("aninya-automatic_00112233-0000-0000-0000-001122334455.anibackup.json.gz"))
        for (value in listOf("../", "%2e%2e/", "https://example.test/", "?")) {
            assertFalse(BackupManager.isBackupFilename(value + BackupManager.DEFAULT_BACKUP_FILENAME))
        }
    }

    @Test
    fun accountEndpointsCannotBeReplacedByCatalogueConfiguration() {
        val configured = listOf(
            "https://shikimori.one/", "https://example.test", "https://shikimori.io.example.test",
            "http://shikimori.io", "https://shikimori.io@example.test", "https://shikimori.io",
        )
        assertEquals(listOf("https://shikimori.one", "https://shikimori.io"), ShikimoriClient.accountMirrors(configured))
    }
}
