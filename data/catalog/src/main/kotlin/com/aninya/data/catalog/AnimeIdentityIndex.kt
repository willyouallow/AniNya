package com.aninya.data.catalog

import com.aninya.core.model.Anime

private fun Long?.known() = this != null && this > 0

internal fun Anime.conflictsWith(other: Anime): Boolean {
    fun conflict(a: Long?, b: Long?) = a.known() && b.known() && a != b
    return conflict(shikimoriId, other.shikimoriId) || conflict(anilibertyId, other.anilibertyId) ||
        conflict(malId, other.malId) || conflict(anilistId, other.anilistId)
}

/** Match only identifiers in the same namespace. Never infer identity from a title. */
internal class AnimeIdentityIndex {
    private val byKey = mutableMapOf<String, MutableSet<String>>()
    private val records = linkedMapOf<String, Anime>()

    private fun keys(anime: Anime) = listOfNotNull(
        anime.id,
        anime.shikimoriId?.takeIf { it > 0 }?.let { "shiki:$it" },
        anime.anilibertyId?.takeIf { it > 0 }?.let { "libria:$it" },
        anime.malId?.takeIf { it > 0 }?.let { "mal:$it" },
        anime.anilistId?.takeIf { it > 0 }?.let { "anilist:$it" },
    )

    fun register(anime: Anime) {
        records.put(anime.id, anime)?.let { old ->
            keys(old).forEach { byKey[it]?.remove(old.id) }
        }
        keys(anime).forEach { byKey.getOrPut(it) { linkedSetOf() }.add(anime.id) }
    }

    fun match(anime: Anime): Anime? {
        // A stored primary key is stable, including legacy libraries with duplicate external IDs.
        records[anime.id]?.let { return it }
        val candidates = keys(anime).flatMap { byKey[it].orEmpty() }.distinct()
            .mapNotNull(records::get).filterNot { it.conflictsWith(anime) }
        val first = candidates.firstOrNull() ?: return null
        // Two separate releases can share a tracker ID. Their order in a response is not evidence.
        if (candidates.size > 1) {
            fun disagrees(id: (Anime) -> Long?): Boolean {
                var known: Long? = null
                for (candidate in candidates) {
                    val value = id(candidate)?.takeIf { it > 0 } ?: continue
                    if (known != null && known != value) return true
                    known = value
                }
                return false
            }
            if (disagrees(Anime::shikimoriId) || disagrees(Anime::anilibertyId) ||
                disagrees(Anime::malId) || disagrees(Anime::anilistId)
            ) return null
        }
        return first
    }
}

/** Source discovery is separate from deduplicating the library. A conflicting ID always wins over a title. */
internal fun matchingReleaseId(anime: Anime, candidates: List<Anime>, allowName: Boolean = true): Long? {
    fun Anime.names() = listOfNotNull(titleRu, titleEn, titleRomaji)
        .map { it.trim().lowercase() }.filter { it.length >= 2 }.toSet()
    val eligible = candidates.filter { it.anilibertyId.known() && !it.conflictsWith(anime) }
    val exact = eligible.filter {
        (anime.shikimoriId.known() && anime.shikimoriId == it.shikimoriId) ||
            (anime.malId.known() && anime.malId == it.malId) ||
            (anime.anilistId.known() && anime.anilistId == it.anilistId) ||
            anime.anilibertyId == it.anilibertyId
    }.mapNotNull { it.anilibertyId }.distinct()
    if (exact.isNotEmpty() || !allowName || anime.year == null) return exact.singleOrNull()
    val titles = anime.names()
    return eligible.filter { it.year == anime.year && it.names().any(titles::contains) }
        .mapNotNull { it.anilibertyId }.distinct().singleOrNull()
}
