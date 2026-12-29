package com.aninya.app.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterLogicTest {

    @Test
    fun `normalizeRepoSlug accepts shorthand and GitHub URLs`() {
        assertEquals("octocat/aninya", ReleaseUpdateLogic.normalizeRepoSlug("octocat/aninya"))
        assertEquals("octocat/aninya", ReleaseUpdateLogic.normalizeRepoSlug("https://github.com/octocat/aninya"))
        assertEquals("octocat/aninya", ReleaseUpdateLogic.normalizeRepoSlug("https://github.com/octocat/aninya.git"))
        assertEquals("octocat/aninya", ReleaseUpdateLogic.normalizeRepoSlug("github.com/octocat/aninya/"))
        assertNull(ReleaseUpdateLogic.normalizeRepoSlug("not a valid repo"))
        assertNull(ReleaseUpdateLogic.normalizeRepoSlug(""))
    }

    @Test
    fun `isNewerVersion handles SemVer, v prefix, debug suffix and prereleases`() {
        assertTrue(ReleaseUpdateLogic.isNewerVersion("v0.1.0", "0.1.0-alpha01"))
        assertTrue(ReleaseUpdateLogic.isNewerVersion("v0.1.0", "0.1.0-alpha01-debug"))
        assertTrue(ReleaseUpdateLogic.isNewerVersion("0.1.1", "0.1.0"))
        assertTrue(ReleaseUpdateLogic.isNewerVersion("v0.2.0", "0.1.9"))
        assertTrue(ReleaseUpdateLogic.isNewerVersion("0.1.0-beta01", "0.1.0-alpha02"))

        assertFalse(ReleaseUpdateLogic.isNewerVersion("v0.1.0", "0.1.0"))
        assertFalse(ReleaseUpdateLogic.isNewerVersion("v0.1.0", "0.1.0-debug"))
        assertFalse(ReleaseUpdateLogic.isNewerVersion("0.1.0-alpha01", "0.1.0"))
        assertFalse(ReleaseUpdateLogic.isNewerVersion("0.0.9", "0.1.0"))
    }

    @Test
    fun `selectBestApkAsset prefers full flavor and primary device ABI`() {
        val assets = listOf(
            ReleaseAsset("SHA256SUMS.txt", "https://example.com/SHA256SUMS.txt", 256),
            ReleaseAsset("AniNya-store-arm64-v8a-v0.2.0.apk", "https://example.com/store-arm64.apk", 30_000_000),
            ReleaseAsset("AniNya-full-armeabi-v7a-v0.2.0.apk", "https://example.com/full-v7a.apk", 48_000_000),
            ReleaseAsset("AniNya-full-arm64-v8a-v0.2.0.apk", "https://example.com/full-arm64.apk", 52_000_000),
            ReleaseAsset("AniNya-full-x86_64-v0.2.0.apk", "https://example.com/full-x64.apk", 54_000_000),
        )

        val arm64 = ReleaseUpdateLogic.selectBestApkAsset(
            assets = assets,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            preferFullFlavor = true,
        )
        assertEquals("AniNya-full-arm64-v8a-v0.2.0.apk", arm64?.name)

        val x64 = ReleaseUpdateLogic.selectBestApkAsset(
            assets = assets,
            supportedAbis = listOf("x86_64"),
            preferFullFlavor = true,
        )
        assertEquals("AniNya-full-x86_64-v0.2.0.apk", x64?.name)
    }

    @Test
    fun `extractSha256ForFile parses SHA256SUMS format and release notes`() {
        val arm64Hash = "a".repeat(64)
        val v7aHash = "b".repeat(64)
        val sums = """
            $v7aHash  AniNya-full-armeabi-v7a-v0.2.0.apk
            $arm64Hash *AniNya-full-arm64-v8a-v0.2.0.apk
        """.trimIndent()

        assertEquals(arm64Hash, ReleaseUpdateLogic.extractSha256ForFile(sums, "AniNya-full-arm64-v8a-v0.2.0.apk"))
        assertEquals(v7aHash, ReleaseUpdateLogic.extractSha256ForFile(sums, "AniNya-full-armeabi-v7a-v0.2.0.apk"))
        assertNull(ReleaseUpdateLogic.extractSha256ForFile(sums, "AniNya-full-x86_64-v0.2.0.apk"))

        val singleHashNote = "Release v0.2.0\nSHA-256: `${"c".repeat(64)}`"
        assertEquals("c".repeat(64), ReleaseUpdateLogic.extractSha256ForFile(singleHashNote, "anything.apk"))
    }

    @Test
    fun onlyAcceptInstalledPackageAndCompleteSigningSet() {
        val current = setOf("first", "second")
        assertTrue(ReleaseUpdateLogic.acceptsPackage("app", current, "app", current))
        assertFalse(ReleaseUpdateLogic.acceptsPackage("app", current, "app", setOf("first")))
        assertFalse(ReleaseUpdateLogic.acceptsPackage("app", current, "other", current))
        assertFalse(ReleaseUpdateLogic.acceptsPackage("app", emptySet(), "app", emptySet()))
    }
}
