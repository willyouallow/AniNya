package com.aninya.core.model

/**
 * Existing integer episode IDs stay unchanged. Negative IDs store fractional
 * specials in thousandths so 1.5 never marks regular episode 2 as watched.
 */
fun episodeKey(number: Double): Int {
    require(number.isFinite() && number in 0.0..1_000_000.0)
    val scaled = kotlin.math.round(number * 1000).toInt()
    return if (scaled % 1000 == 0) scaled / 1000 else -scaled
}

fun Int.episodeOrder(): Long = if (this < 0) -toLong() else toLong() * 1000

fun Int.episodeLabel(): String {
    if (this >= 0) return toString()
    val scaled = -toLong()
    if (scaled % 1000 == 0L) return "${scaled / 1000}+"
    val fraction = (scaled % 1000).toString().padStart(3, '0').trimEnd('0')
    return "${scaled / 1000}.$fraction"
}
