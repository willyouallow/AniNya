package com.aninya.data.tracker

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.common.AppMessages
import com.aninya.core.common.AppResult
import com.aninya.core.common.LocalProfiles
import com.aninya.core.database.AniNyaDatabase
import com.aninya.core.database.entity.EpisodeProgressEntity
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.WatchStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.zip.GZIPInputStream

class WebDavBackupTest {
    @Test
    fun automaticUploadThenRestoreByFilenameKeepsDeviceTrustAndProfileBoundaries() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName.endsWith(".test"))
        AppMessages.install(context.resources)
        val profiles = LocalProfiles(context)
        val originalId = profiles.active.value.id
        val fixture = WebDavConfig("https://example.invalid/dav/", "fixture", "never-export-this")
        var saved: ByteArray? = null
        var savedPath = ""
        val methods = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            assertEquals("example.invalid", request.url.host)
            assertEquals(Credentials.basic(fixture.username, fixture.password), request.header("Authorization"))
            methods += request.method
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
            when (request.method) {
                "PUT" -> {
                    assertTrue(path.startsWith("/dav/aninya-automatic_"))
                    savedPath = path
                    saved = Buffer().also { request.body!!.writeTo(it) }.readByteArray()
                    response.code(201).body("".toResponseBody())
                }
                "GET" -> {
                    assertEquals(savedPath, path)
                    response.code(200).body(requireNotNull(saved).toResponseBody())
                }
                else -> error("Unexpected WebDAV method")
            }.build()
        }.build()
        fun database() = Room.inMemoryDatabaseBuilder(context, AniNyaDatabase::class.java).build()
        fun backup(db: AniNyaDatabase, token: SecureTokenStore) = BackupManager(
            context, db, db.animeDao(), db.libraryDao(), db.episodeProgressDao(), db.sourceMappingDao(),
            db.collectionDao(), SettingsRepository(context, token), token, client, Json, Dispatchers.IO,
        )
        val source = database()
        val destination = database()
        try {
            assertTrue(profiles.createAndSelect("source-" + UUID.randomUUID().toString().take(8)))
            val owner = SecureTokenStore(context, profiles.forInjection())
            val sourceSettings = SettingsRepository(context, owner)
            sourceSettings.updateUserPreferences { it.copy(
                seekStepSeconds = 30, githubUpdateRepo = "test/source",
                trustedExtensionSignatures = mapOf("source" to "unsigned"),
                extensionRepoUrls = listOf("https://example.invalid/repo"),
            ) }
            val entry = LibraryEntryEntity("A", WatchStatus.WATCHING, updatedAt = 123)
            val progress = EpisodeProgressEntity("A", 3, 5000, 9000, true, "p", "v", 124,
                showInHistory = false, nextEpisodeNumber = 5, rewatching = true, repeatCount = 2)
            source.libraryDao().upsert(entry)
            source.episodeProgressDao().upsert(progress)
            val sender = backup(source, owner)
            assertTrue(sender.saveWebDavConfig(fixture))
            assertTrue(sender.uploadToWebDav(fixture, automatic = true) is AppResult.Success)
            val payload = GZIPInputStream(requireNotNull(saved).inputStream()).bufferedReader().use { it.readText() }
            listOf(fixture.password, "test/source", "unsigned", "https://example.invalid/repo").forEach {
                assertFalse(it in payload)
            }

            assertTrue(profiles.createAndSelect("dest-" + UUID.randomUUID().toString().take(8)))
            val receiver = SecureTokenStore(context, profiles.forInjection())
            val manager = backup(destination, receiver)
            val settings = SettingsRepository(context, receiver)
            settings.updateUserPreferences { it.copy(
                githubUpdateRepo = "test/destination",
                extensionRepoUrls = listOf("https://example.invalid/local"),
                trustedExtensionSignatures = mapOf("local" to "trusted"),
            ) }
            assertFalse(manager.getWebDavConfig().isConfigured)
            assertNull(destination.libraryDao().getEntry("A"))
            val filename = sender.backupFilename(automatic = true)
            assertTrue(filename != manager.backupFilename(automatic = true))
            assertTrue(manager.downloadFromWebDav(fixture, automatic = true, filename = filename) is AppResult.Success)
            assertEquals(entry, destination.libraryDao().getEntry("A"))
            assertEquals(progress, destination.episodeProgressDao().getForEpisode("A", 3))
            val restored = settings.userPreferences.first()
            assertEquals(30, restored.seekStepSeconds)
            assertEquals("test/destination", restored.githubUpdateRepo)
            assertEquals(listOf("https://example.invalid/local"), restored.extensionRepoUrls)
            assertEquals(mapOf("local" to "trusted"), restored.trustedExtensionSignatures)
            assertEquals(listOf("PUT", "GET"), methods)
            assertFalse(manager.getWebDavConfig().isConfigured)
        } finally {
            source.close()
            destination.close()
            check(profiles.select(originalId))
        }
    }
}
