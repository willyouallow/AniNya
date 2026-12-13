package com.aninya.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleNormalizerTest {

    @Test
    fun `normalize collapses punctuation, case and yo letter`() {
        assertEquals(
            "звездный рубеж 2",
            TitleNormalizer.normalize("Звёздный Рубеж: 2!"),
        )
    }

    @Test
    fun `jaroWinklerSimilarity scores close titles high and unrelated low`() {
        val close = TitleNormalizer.jaroWinklerSimilarity(
            "Поднятие уровня в одиночку",
            "Поднятие уровня в одиночку 2",
        )
        val unrelated = TitleNormalizer.jaroWinklerSimilarity(
            "Наруто",
            "Магическая битва",
        )
        assertTrue("Expected close similarity > 0.90, got $close", close > 0.90)
        assertTrue("Expected unrelated similarity < 0.60, got $unrelated", unrelated < 0.60)
    }
}
