/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class ListenHistoryMonthPulseTest {
    @Test fun monthlyLeadersAndMinutesComeOnlyFromTheRequestedYear() {
        val zone = TimeZone.getTimeZone("UTC")
        fun at(year: Int, month: Int, day: Int = 10) = Calendar.getInstance(zone).apply {
            set(year, month, day, 12, 0, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        fun listen(at: Long, title: String, artist: String, key: String) = ListenHistory.Listen(
            at, key, title, artist, "", "", 60_000, ListenHistory.Source.SPOTIFY, listOf(artist),
        )
        val interval = ListenHistory.Interval(at(2025, Calendar.JANUARY, 1), at(2026, Calendar.JANUARY, 1))
        val pulses = ListenHistory.monthlyPulse(listOf(
            listen(at(2024, Calendar.DECEMBER), "Old", "Prior year", "old"),
            listen(at(2025, Calendar.JANUARY), "A", "January leader", "j1"),
            listen(at(2025, Calendar.JANUARY, 11), "B", "January leader", "j2"),
            listen(at(2025, Calendar.FEBRUARY), "C", "February leader", "f1"),
            listen(at(2026, Calendar.JANUARY), "Future", "Next year", "next"),
        ), interval, zone)
        assertEquals(2, pulses.size)
        assertEquals("January leader", pulses[0].topArtist)
        assertEquals(2, pulses[0].listens)
        assertEquals("February leader", pulses[1].topArtist)
    }
}
