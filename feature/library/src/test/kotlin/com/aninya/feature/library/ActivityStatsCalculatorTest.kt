package com.aninya.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ActivityStatsCalculatorTest {

    @Test
    fun `computes 84-day heatmap, current streak, and best streak accurately`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 6, 15)
        fun tsForDaysAgo(daysAgo: Long, hour: Int = 12): Long =
            today.minusDays(daysAgo).atTime(hour, 0).toInstant(zone).toEpochMilli()

        val timestamps = listOf(
            // Current 3-day streak: today, yesterday, 2 days ago (2 eps today)
            tsForDaysAgo(0, 10),
            tsForDaysAgo(0, 18),
            tsForDaysAgo(1, 20),
            tsForDaysAgo(2, 21),
            // Older 5-day best streak: 10..14 days ago
            tsForDaysAgo(10),
            tsForDaysAgo(11),
            tsForDaysAgo(12),
            tsForDaysAgo(13),
            tsForDaysAgo(14),
        )

        val summary = ActivityStatsCalculator.compute(
            watchedTimestampsMs = timestamps,
            nowMs = tsForDaysAgo(0, 23),
            zoneId = zone,
        )

        assertEquals(84, summary.heatmapDays.size)
        assertEquals(3, summary.currentStreakDays)
        assertEquals(5, summary.bestStreakDays)
        assertEquals(8, summary.activeDaysLast12Weeks)
        assertEquals(2, summary.heatmapDays.last().count)
        assertEquals(2, summary.heatmapDays.last().level)
    }

    @Test
    fun `keeps current streak alive when last watched was yesterday`() {
        val zone = ZoneOffset.UTC
        val today = LocalDate.of(2026, 6, 15)
        fun tsForDaysAgo(daysAgo: Long): Long =
            today.minusDays(daysAgo).atTime(15, 0).toInstant(zone).toEpochMilli()

        val summary = ActivityStatsCalculator.compute(
            watchedTimestampsMs = listOf(tsForDaysAgo(1), tsForDaysAgo(2)),
            nowMs = tsForDaysAgo(0),
            zoneId = zone,
        )
        assertEquals(2, summary.currentStreakDays)
        assertEquals(2, summary.bestStreakDays)
    }
}
