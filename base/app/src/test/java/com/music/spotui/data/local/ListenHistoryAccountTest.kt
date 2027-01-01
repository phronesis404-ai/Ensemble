/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListenHistoryAccountTest {
    @Test fun switchingAccountsParksAndRestoresTheirOwnHistoricalRecaps() {
        val context = RuntimeEnvironment.getApplication()
        val accountA = "recap-test-a-${System.nanoTime()}"
        val accountB = "recap-test-b-${System.nanoTime()}"
        ListenHistory.init(context)
        ListenHistory.clear()
        ListenHistory.forget(accountA)
        ListenHistory.forget(accountB)
        try {
            ListenHistory.claim(accountA)
            ListenHistory.record(ListenHistory.Listen(1_000L, "spotify:track:a", "A track", "A artist", "", "", 60_000L, ListenHistory.Source.SPOTIFY))
            ListenHistory.park(accountA)

            ListenHistory.claim(accountB)
            ListenHistory.record(ListenHistory.Listen(2_000L, "local:2", "B track", "B artist", "", "", 90_000L, ListenHistory.Source.LOCAL))
            assertEquals(listOf("B track"), ListenHistory.all().map { it.title })

            ListenHistory.claim(accountA)
            assertEquals(listOf("A track"), ListenHistory.all().map { it.title })
            ListenHistory.claim(accountB)
            assertEquals(listOf("B track"), ListenHistory.all().map { it.title })
        } finally {
            ListenHistory.clear()
            ListenHistory.forget(accountA)
            ListenHistory.forget(accountB)
        }
    }
}
