package com.aninya.core.common

import kotlin.math.max
import kotlin.math.min

/**
 * Утилиты нормализации названий аниме и нечёткого сравнения (Jaro-Winkler)
 * для точного сопоставления мета-каталога с внешними источниками (Aniyomi / AniLiberty).
 */
object TitleNormalizer {

    private val punctuationRegex = Regex("""[^\p{L}\p{N}\s]""")
    private val whitespaceRegex = Regex("""\s+""")
    private val seasonSuffixRegex = Regex("""\b(tv|season|сезон|часть|part)\b""")

    fun normalize(raw: String): String = raw
        .lowercase()
        .replace('ё', 'е')
        .replace(punctuationRegex, " ")
        .replace(whitespaceRegex, " ")
        .trim()

    fun stripSeasonNoise(raw: String): String = normalize(raw)
        .replace(seasonSuffixRegex, " ")
        .replace(whitespaceRegex, " ")
        .trim()

    /**
     * Вычисляет сходство строк по алгоритму Jaro-Winkler в диапазоне [0.0, 1.0].
     */
    fun jaroWinklerSimilarity(a: String, b: String): Double {
        val s1 = normalize(a)
        val s2 = normalize(b)
        if (s1 == s2) return 1.0
        if (s1.isEmpty() || s2.isEmpty()) return 0.0

        val matchDistance = max(s1.length, s2.length) / 2 - 1
        val s1Matches = BooleanArray(s1.length)
        val s2Matches = BooleanArray(s2.length)

        var matches = 0
        for (i in s1.indices) {
            val start = max(0, i - matchDistance)
            val end = min(i + matchDistance + 1, s2.length)
            for (j in start until end) {
                if (s2Matches[j] || s1[i] != s2[j]) continue
                s1Matches[i] = true
                s2Matches[j] = true
                matches++
                break
            }
        }
        if (matches == 0) return 0.0

        var t = 0
        var k = 0
        for (i in s1.indices) {
            if (!s1Matches[i]) continue
            while (!s2Matches[k]) k++
            if (s1[i] != s2[k]) t++
            k++
        }
        val m = matches.toDouble()
        val jaro = (m / s1.length + m / s2.length + (m - t / 2.0) / m) / 3.0

        var prefix = 0
        val maxPrefix = min(4, min(s1.length, s2.length))
        for (i in 0 until maxPrefix) {
            if (s1[i] == s2[i]) prefix++ else break
        }
        return jaro + prefix * 0.1 * (1.0 - jaro)
    }
}
