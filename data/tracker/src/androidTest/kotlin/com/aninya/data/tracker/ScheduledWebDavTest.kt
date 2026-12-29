package com.aninya.data.tracker

import android.content.Context
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.WorkManagerTestInitHelper
import com.aninya.core.common.AppMessages
import com.aninya.core.common.AppResult
import com.aninya.core.common.LocalProfile
import com.aninya.core.common.LocalProfiles
import com.aninya.core.database.AniNyaDatabase
import com.aninya.core.database.entity.LibraryEntryEntity
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.WatchStatus
import java.net.Proxy
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** scripts/check_webdav.py supplies an ephemeral localhost server and public test certificate. */
class ScheduledWebDavTest {
    @Test
    fun secondDailyUploadReplacesTheFirstAndRestores() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("davPort"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.aninya.data.tracker.test")
        val port = requireNotNull(args.getString("davPort")).toInt()
        require(port in 1024..65535)
        val config = WebDavConfig("https://127.0.0.1:$port/dav", "fixture", requireNotNull(args.getString("davPassword")))
        val client = loopbackClient(requireNotNull(args.getString("davCertificate")))
        AppMessages.install(context.resources)
        val profiles = LocalProfiles(context)
        val originalId = profiles.active.value.id
        val database = Room.inMemoryDatabaseBuilder(context, AniNyaDatabase::class.java).build()
        try {
            check(profiles.createAndSelect("dav-" + UUID.randomUUID().toString().take(8)))
            val owner = profiles.active.value
            val store = SecureTokenStore(context, owner)
            val schedule = ScheduledBackup(context, store, Json)
            val backup = BackupManager(
                context, database, database.animeDao(), database.libraryDao(), database.episodeProgressDao(),
                database.sourceMappingDao(), database.collectionDao(), SettingsRepository(context, store),
                store, client, Json, Dispatchers.IO,
            )
            val factory = object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context, workerClassName: String, workerParameters: WorkerParameters,
                ): ListenableWorker? {
                    if (workerClassName != BackupWorker::class.java.name) return null
                    check(workerParameters.inputData.getString(LocalProfile.WORK_KEY) == owner.id)
                    return BackupWorker(appContext, workerParameters, schedule, backup)
                }
            }
            WorkManagerTestInitHelper.initializeTestWorkManager(
                context, Configuration.Builder().setWorkerFactory(factory).build(),
                WorkManagerTestInitHelper.ExecutorsMode.PRESERVE_EXECUTORS,
            )
            val work = WorkManager.getInstance(context)
            val driver = checkNotNull(WorkManagerTestInitHelper.getTestDriver(context))
            val name = owner.scopedName("aninya_automatic_webdav")
            fun job() = work.getWorkInfosForUniqueWork(name).get(5, TimeUnit.SECONDS).single()
            val library = database.libraryDao()
            val entry = LibraryEntryEntity("A", WatchStatus.WATCHING, watchedEpisodesCount = 1, updatedAt = 123)
            val updated = entry.copy(watchedEpisodesCount = 2, updatedAt = 456)
            try {
                library.upsert(entry)
                check(schedule.setDestination(config))
                val request = job()
                assertEquals(TimeUnit.DAYS.toMillis(1), request.periodicityInfo?.repeatIntervalMillis)
                suspend fun awaitUpload(after: Long): Long = withTimeout(20_000) {
                    val attempt = schedule.lastAttempt.first { it != null && it.timestamp > after }!!
                    assertTrue("Scheduled upload failed", attempt.successful)
                    while (job().state != WorkInfo.State.ENQUEUED) delay(50)
                    attempt.timestamp
                }
                driver.setAllConstraintsMet(request.id)
                val first = awaitUpload(0)
                library.upsert(updated)
                driver.setPeriodDelayMet(request.id)
                driver.setAllConstraintsMet(request.id)
                awaitUpload(first)
                library.delete("A")
                assertTrue(backup.downloadFromWebDav(config, automatic = true) is AppResult.Success)
                assertEquals(updated, library.getEntry("A"))
            } finally {
                check(schedule.setDestination(null))
                WorkManagerTestInitHelper.closeWorkDatabase()
            }
        } finally {
            database.close()
            client.connectionPool.evictAll()
            check(profiles.select(originalId))
        }
        Unit
    }

    private fun loopbackClient(encoded: String): OkHttpClient {
        val der = Base64.getUrlDecoder().decode(encoded)
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream())
        val trust = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("localhost", cert)
        }
        val managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trust)
        }.trustManagers
        val tls = SSLContext.getInstance("TLS").apply { init(null, managers, null) }
        return OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
            .sslSocketFactory(tls.socketFactory, managers.filterIsInstance<X509TrustManager>().single())
            .build()
    }
}
