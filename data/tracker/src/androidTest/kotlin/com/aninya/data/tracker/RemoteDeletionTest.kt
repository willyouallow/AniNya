package com.aninya.data.tracker

import androidx.test.platform.app.InstrumentationRegistry
import com.aninya.core.common.AppMessages
import com.aninya.core.common.AppResult
import com.aninya.core.common.LocalProfiles
import com.aninya.core.datastore.SecureTokenStore
import com.aninya.core.datastore.SettingsRepository
import com.aninya.core.model.WatchStatus
import com.aninya.core.network.MirrorConfigManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only the library test APK is used. Every request terminates inside the interceptor. */
class RemoteDeletionTest {
    @Test
    fun removalUsesTheAuthenticatedListEntryAndHandlesAlreadyMissingItems() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        AppMessages.install(context.resources)
        val store = SecureTokenStore(context, LocalProfiles(context).forInjection())
        val expires = (System.currentTimeMillis() + 3600000).toString()
        assertTrue(store.putSecrets(mapOf(
            "mal_access_token" to "fixture", "mal_expires_at" to expires,
            "shiki_access_token" to "fixture", "shiki_expires_at" to expires,
            "anilist_access_token" to "fixture",
        )))
        val calls = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("Bearer fixture", request.header("Authorization"))
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            calls.add(request.method + " " + request.url.encodedPath)
            val (code, response) = when (calls.size) {
                1 -> {
                    assertEquals("17", request.url.queryParameter("user_id"))
                    assertEquals("33", request.url.queryParameter("target_id"))
                    200 to """[{"user_id":17,"id":80,"target_id":33,"target_type":"Anime"}]"""
                }
                2 -> 204 to ""
                3 -> 200 to """[{"user_id":18,"id":81,"target_id":33,"target_type":"Anime"}]"""
                4 -> {
                    assertTrue(body.contains("Media(id: 66)"))
                    200 to """{"data":{"Media":{"mediaListEntry":{"id":98}}}}"""
                }
                5 -> {
                    assertTrue(body.contains("DeleteMediaListEntry(id: 98)"))
                    200 to """{"data":{"DeleteMediaListEntry":{"deleted":true}}}"""
                }
                6 -> 200 to """{"data":{"Media":{"mediaListEntry":null}}}"""
                7 -> 404 to ""
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
                .message("test").body(response.toResponseBody()).build()
        }.build()
        val io = Dispatchers.IO
        val json = Json { ignoreUnknownKeys = true }
        val mirrors = MirrorConfigManager(client, SettingsRepository(context, store), json, io)
        val shiki = ShikimoriClient(client, mirrors, store, ShikimoriOAuthConfig(), json, io)
        val list = AniListTrackerClient(client, store, AniListOAuthConfig(), json, io)
        val mal = MalTrackerClient(client, store, MalOAuthConfig(), json, io)
        assertTrue(shiki.deleteUserRate(17, 33) is AppResult.Success)
        assertTrue(shiki.deleteUserRate(17, 33) is AppResult.Error)
        assertTrue(list.deleteAnimeEntry(44, 66) is AppResult.Success)
        assertTrue(list.deleteAnimeEntry(44, 66) is AppResult.Success)
        assertTrue(mal.upsertAnimeStatus(44, WatchStatus.PLANNED, 0, 0, delete = true) is AppResult.Success)
        assertEquals(7, calls.size)
        assertEquals("DELETE /api/v2/user_rates/80", calls[1])
        assertEquals("DELETE /v2/anime/44/my_list_status", calls.last())
    }
}
