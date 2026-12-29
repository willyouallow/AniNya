package com.aninya.app.updater

import com.aninya.core.common.AppResult

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
)

data class AppUpdateInfo(
    val versionTag: String,
    val normalizedVersion: String,
    val releaseName: String,
    val changelog: String,
    val htmlUrl: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String?,
)

interface AppUpdater {
    val isSupported: Boolean

    suspend fun checkForUpdate(
        repoSlug: String,
        currentVersion: String,
    ): AppResult<AppUpdateInfo?>

    suspend fun downloadAndInstall(
        update: AppUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): AppResult<Unit>
}

/**
 * Чистая логика сравнения версий SemVer, подбора ABI-сборки APK и разбора SHA-256.
 * Вынесена отдельно для 100% покрытия unit-тестами без Android-зависимостей.
 */
object ReleaseUpdateLogic {
    internal fun acceptsPackage(
        installedId: String, installedSigners: Set<String>, candidateId: String, candidateSigners: Set<String>,
    ): Boolean = installedId == candidateId && installedSigners.isNotEmpty() && installedSigners == candidateSigners


    private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
    private val HEX_64_REGEX = Regex("(?i)\\b([a-f0-9]{64})\\b")

    fun normalizeRepoSlug(raw: String): String? {
        val trimmed = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .removePrefix("github.com/")
            .removeSuffix(".git")
            .trim('/')
        return trimmed.takeIf { REPO_SLUG_REGEX.matches(it) }
    }

    fun normalizeVersion(version: String): String {
        return version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .removeSuffix("-debug")
            .removeSuffix("-DEBUG")
    }

    /**
     * Возвращает true, если [candidate] строго новее [current].
     * Поддерживает SemVer с пререлизами: 0.1.0-alpha01 < 0.1.0-beta01 < 0.1.0 < 0.1.1 < 0.2.0.
     */
    fun isNewerVersion(candidate: String, current: String): Boolean {
        val c = parseSemVer(candidate) ?: return false
        val cur = parseSemVer(current) ?: return false
        if (c.major != cur.major) return c.major > cur.major
        if (c.minor != cur.minor) return c.minor > cur.minor
        if (c.patch != cur.patch) return c.patch > cur.patch
        return when {
            c.preRelease == null && cur.preRelease != null -> true
            c.preRelease != null && cur.preRelease == null -> false
            c.preRelease == null && cur.preRelease == null -> false
            else -> comparePreRelease(c.preRelease!!, cur.preRelease!!) > 0
        }
    }

    fun selectBestApkAsset(
        assets: List<ReleaseAsset>,
        supportedAbis: List<String>,
        preferFullFlavor: Boolean = true,
    ): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apks.isEmpty()) return null

        val flavorFiltered = if (preferFullFlavor) {
            val nonStore = apks.filterNot { it.name.contains("store", ignoreCase = true) }
            nonStore.ifEmpty { apks }
        } else {
            val storeOnly = apks.filter { it.name.contains("store", ignoreCase = true) }
            storeOnly.ifEmpty { apks }
        }

        // Сначала ищем точное совпадение по приоритету ABI устройства (arm64-v8a → armeabi-v7a → x86_64)
        for (abi in supportedAbis) {
            val match = flavorFiltered.firstOrNull { it.name.contains(abi, ignoreCase = true) }
            if (match != null) return match
        }

        // Фоллбэк: universal APK или первый доступный APK
        return flavorFiltered.firstOrNull { it.name.contains("universal", ignoreCase = true) }
            ?: flavorFiltered.firstOrNull()
    }

    /**
     * Извлекает ожидаемую SHA-256 сумму для конкретного файла [fileName] из `SHA256SUMS.txt`
     * или из Markdown-описания GitHub Release.
     */
    fun extractSha256ForFile(checksumText: String, fileName: String): String? {
        if (checksumText.isBlank()) return null
        val targetLower = fileName.lowercase()

        // 1. Строгий построчный поиск: строка содержит имя файла и 64-символьный hex
        for (line in checksumText.lineSequence()) {
            if (line.lowercase().contains(targetLower)) {
                val hash = HEX_64_REGEX.find(line)?.groupValues?.get(1)
                if (hash != null) return hash.lowercase()
            }
        }

        // 2. Фоллбэк для одиночной строки `SHA256: <hex>` в описании релиза (только если в тексте ровно один хэш)
        val allHashes = HEX_64_REGEX.findAll(checksumText)
            .map { it.groupValues[1].lowercase() }
            .distinct()
            .toList()
        return if (allHashes.size == 1) allHashes.first() else null
    }

    private data class SemVer(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: String?,
    )

    private fun parseSemVer(raw: String): SemVer? {
        val clean = normalizeVersion(raw)
        if (clean.isBlank()) return null
        val dashIdx = clean.indexOf('-')
        val core = if (dashIdx >= 0) clean.substring(0, dashIdx) else clean
        val pre = if (dashIdx >= 0) clean.substring(dashIdx + 1).ifBlank { null } else null
        val parts = core.split('.')
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
        return SemVer(major, minor, patch, pre)
    }

    private fun comparePreRelease(a: String, b: String): Int {
        val aParts = a.split('.', '-')
        val bParts = b.split('.', '-')
        val maxLen = maxOf(aParts.size, bParts.size)
        for (i in 0 until maxLen) {
            val pa = aParts.getOrNull(i) ?: return -1
            val pb = bParts.getOrNull(i) ?: return 1
            val na = pa.toIntOrNull()
            val nb = pb.toIntOrNull()
            val cmp = when {
                na != null && nb != null -> na.compareTo(nb)
                else -> pa.compareTo(pb, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }
}
