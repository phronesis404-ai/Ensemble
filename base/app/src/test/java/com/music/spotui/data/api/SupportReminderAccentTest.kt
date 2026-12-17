/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.api

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportReminderAccentTest {
    @Test fun adaptiveUsesLiveCoverAccentWhenPresent() {
        val cover = Color(0xFF3FA9F5)
        val fallback = Color(0xFFFF4F7B)
        assertEquals(cover, SupportReminder.resolveAccentColor(SupportReminder.Accent.ADAPTIVE, cover, fallback))
    }

    @Test fun adaptiveFallsBackWhenNoCoverAccentIsAvailable() {
        val fallback = Color(0xFF1ED760)
        assertEquals(fallback, SupportReminder.resolveAccentColor(SupportReminder.Accent.ADAPTIVE, null, fallback))
    }

    @Test fun staticAccentIgnoresLiveCoverAccent() {
        val cover = Color(0xFF3FA9F5)
        val fallback = Color(0xFFFF4F7B)
        assertEquals(
            SupportReminder.Accent.PINK.color,
            SupportReminder.resolveAccentColor(SupportReminder.Accent.PINK, cover, fallback),
        )
    }

    @Test fun adaptiveIsExcludedFromLauncherIconAliases() {
        assertTrue(SupportReminder.Accent.ADAPTIVE.isAdaptive)
        assertFalse(SupportReminder.Accent.iconEntries.contains(SupportReminder.Accent.ADAPTIVE))
        assertEquals(5, SupportReminder.Accent.iconEntries.size)
    }
}
