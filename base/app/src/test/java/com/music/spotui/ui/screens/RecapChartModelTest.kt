/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import com.music.spotui.data.local.ListenHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class RecapChartModelTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun date(year: Int, month: Int, day: Int): Long = Calendar.getInstance(utc).apply {
        clear()
        set(year, month, day, 0, 0, 0)
    }.timeInMillis

    @Test fun `one elapsed day uses the whole month scale instead of a full width single bar`() {
        val start = date(2027, Calendar.JANUARY, 1)
        val end = date(2027, Calendar.FEBRUARY, 1)
        val now = start + 10 * 60 * 60_000L
        val series = recapDaySeries(
            ListenHistory.Interval(start, end),
            listOf(ListenHistory.Day(start, listens = 5, minutes = 12)),
            now,
            utc,
        )

        assertEquals(31, series.slotCount)
        assertEquals(1, series.elapsedDays)
        assertEquals(1, series.activeDays)
        assertEquals(listOf(12f), series.minutes)
    }

    @Test fun `unfinished month compares matching elapsed time from prior month`() {
        val currentStart = date(2027, Calendar.JANUARY, 1)
        val currentEnd = date(2027, Calendar.FEBRUARY, 1)
        val previousStart = date(2026, Calendar.DECEMBER, 1)
        val previousEnd = currentStart
        val now = currentStart + 10 * 60 * 60_000L
        val current = ListenHistory.Interval(currentStart, currentEnd)
        val previous = ListenHistory.Interval(previousStart, previousEnd)

        val comparable = comparablePreviousInterval(current, previous, now, currentPeriodIsUnfinished = true)

        assertEquals(previousStart, comparable.fromMs)
        assertEquals(previousStart + 10 * 60 * 60_000L + 1L, comparable.untilMs)
        assertTrue(comparable.untilMs < previous.untilMs)
        assertEquals(previous, comparablePreviousInterval(current, previous, now, currentPeriodIsUnfinished = false))
    }
}
