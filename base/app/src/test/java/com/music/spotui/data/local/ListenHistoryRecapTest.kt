/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

class ListenHistoryRecapTest {
    @Test fun calendarIntervalsAreLocaleAndTimezoneAwareAndHalfOpen() {
        val zone = TimeZone.getTimeZone("America/Los_Angeles")
        val now = Calendar.getInstance(zone, Locale.US).apply {
            set(2025, Calendar.MARCH, 12, 12, 0, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val usWeek = ListenHistory.calendarInterval(ListenHistory.CalendarPeriod.WEEK, 0, now, zone, Locale.US)
        val ukWeek = ListenHistory.calendarInterval(ListenHistory.CalendarPeriod.WEEK, 0, now, zone, Locale.UK)
        val usStart = Calendar.getInstance(zone).apply { timeInMillis = usWeek.fromMs }
        val ukStart = Calendar.getInstance(zone).apply { timeInMillis = ukWeek.fromMs }
        assertEquals(Calendar.SUNDAY, usStart.get(Calendar.DAY_OF_WEEK))
        assertEquals(Calendar.MONDAY, ukStart.get(Calendar.DAY_OF_WEEK))
        val usEnd = Calendar.getInstance(zone).apply { timeInMillis = usWeek.untilMs }
        assertEquals(0, usStart.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, usEnd.get(Calendar.HOUR_OF_DAY))
        val expectedWeekEnd = (usStart.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 7) }
        assertEquals(expectedWeekEnd.timeInMillis, usWeek.untilMs)

        val month = ListenHistory.calendarInterval(ListenHistory.CalendarPeriod.MONTH, -1, now, zone, Locale.US)
        val monthStart = Calendar.getInstance(zone).apply { timeInMillis = month.fromMs }
        assertEquals(Calendar.FEBRUARY, monthStart.get(Calendar.MONTH))
        assertEquals(1, monthStart.get(Calendar.DAY_OF_MONTH))
        assertTrue(month.untilMs > month.fromMs)
        val leapNow = Calendar.getInstance(zone, Locale.US).apply {
            set(2024, Calendar.MARCH, 12, 12, 0, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val leapFeb = ListenHistory.calendarInterval(ListenHistory.CalendarPeriod.MONTH, -1, leapNow, zone, Locale.US)
        val leapStart = Calendar.getInstance(zone).apply { timeInMillis = leapFeb.fromMs }
        assertEquals(29, leapStart.getActualMaximum(Calendar.DAY_OF_MONTH))
    }

    @Test fun exactIntervalExcludesAdjacentEventsAndDeduplicatesOnlySameEvent() {
        val interval = ListenHistory.Interval(100_000, 200_000)
        fun listen(at: Long, key: String, title: String, ms: Long = 60_000, album: String = "") =
            ListenHistory.Listen(at, key, title, "Artist", album, "cover", ms, ListenHistory.Source.SPOTIFY)
        val result = ListenHistory.recap(
            listOf(
                listen(99_999, "before", "Before"),
                listen(100_000, "one", "Song", album = "Album"),
                listen(100_000, "one", "Song", album = "Album"),
                listen(150_000, "two", "Song", album = "Album"),
                listen(160_000, "short", "Skip", 29_999),
                listen(200_000, "after", "After"),
            ), interval, TimeZone.getTimeZone("UTC"),
        )
        assertEquals(2, result.listens)
        assertEquals(1, result.uniqueTracks)
        assertEquals(1, result.uniqueArtists)
        assertEquals("Song", result.topTracks.first().name)
        assertEquals(2, result.topTracks.first().count)
        assertEquals(2, result.topAlbums.first().count)
        assertEquals(2L, result.minutes)
        assertEquals(interval.fromMs, result.fromMs)
        assertEquals(interval.untilMs, result.untilMs)
    }

    @Test fun emptyAndMissingMetadataDoNotInventRankings() {
        val empty = ListenHistory.recap(emptyList(), ListenHistory.Interval(0, 1))
        assertEquals(0, empty.listens)
        assertTrue(empty.topTracks.isEmpty())
        assertTrue(empty.topAlbums.isEmpty())
        assertNull(empty.mostActiveDay)

        val listen = ListenHistory.Listen(10, "k", "Untitled metadata", "", "", "", 30_000,
            ListenHistory.Source.LOCAL, emptyList())
        val recap = ListenHistory.recap(listOf(listen), ListenHistory.Interval(0, 20))
        assertTrue(recap.topAlbums.isEmpty())
        assertTrue(recap.topArtists.isEmpty())
        assertEquals(1, recap.topTracks.size)
    }
}
