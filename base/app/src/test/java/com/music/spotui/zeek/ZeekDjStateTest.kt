/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import app.myspoti.automix.DjVibe
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.SongPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekDjStateTest {
    private fun queueItem(id: String, uid: String = id) = SongPlayer.QueueItem(
        song = SongsModel(
            id = id.hashCode(),
            title = "Track $id",
            album = "Album $id",
            singer = "Artist $id",
            coverUri = "",
            url = "spotify:track:$id",
            spotifyTrackId = id,
        ),
        uri = "spotify:track:$id",
        uid = uid,
        provider = "",
    )

    @Test fun doesNotRefreshOnTrackChangeWhileDjModeActive() {
        assertFalse(ZeekSetStore.shouldRefreshOnTrackChange(djActive = true))
        assertTrue(ZeekSetStore.shouldRefreshOnTrackChange(djActive = false))
    }

    @Test fun skipsRefillWhenOutOfQueueTrackIsSelectedInDjMode() {
        assertTrue(ZeekSetStore.shouldRefillQueue(djActive = true, currentId = "seed", externalId = "", inDjQueue = true))
        assertFalse(ZeekSetStore.shouldRefillQueue(djActive = true, currentId = "outside", externalId = "outside", inDjQueue = false))
        assertTrue(ZeekSetStore.shouldRefillQueue(djActive = true, currentId = "queued1", externalId = "outside", inDjQueue = true))
        assertFalse(ZeekSetStore.shouldRefillQueue(djActive = false, currentId = "queued1", externalId = "", inDjQueue = true))
    }

    @Test fun buildUpcomingDjRowsAssignsUniqueStableKeysForDuplicateUris() {
        val rows = buildUpcomingDjRows(
            queued = listOf(queueItem("a", uid = "1"), queueItem("a", uid = "1"), queueItem("b", uid = "2")),
            nextUp = listOf(queueItem("c", uid = "3")),
            limit = 8,
        )
        assertEquals(4, rows.size)
        assertEquals(4, rows.map { it.key }.distinct().size)
        assertEquals(listOf(true, true, true, false), rows.map { it.queued })
    }

    @Test fun arcProgressAdvancesBehindQueuedTracksAndCapsAtOne() {
        assertEquals(0.25, ZeekSetStore.arcProgressForAppend(playedInArc = 0, upcoming = 1, maxSetSize = 8), 0.0001)
        assertEquals(0.50, ZeekSetStore.arcProgressForAppend(playedInArc = 2, upcoming = 1, maxSetSize = 8), 0.0001)
        assertEquals(1.0, ZeekSetStore.arcProgressForAppend(playedInArc = 1, upcoming = 7, maxSetSize = 8), 0.0001)
        assertEquals(1.0, ZeekSetStore.arcProgressForAppend(playedInArc = 9, upcoming = 0, maxSetSize = 8), 0.0001)
    }

    @Test fun settledVibeSwapsOnlyAfterFullRampCompletes() {
        assertNull(ZeekSetStore.settledVibeIfComplete(DjVibe.ASCEND, playedInArc = 0, maxSetSize = 8))
        assertNull(ZeekSetStore.settledVibeIfComplete(DjVibe.ASCEND, playedInArc = 7, maxSetSize = 8))
        assertEquals(DjVibe.WORKOUT, ZeekSetStore.settledVibeIfComplete(DjVibe.ASCEND, playedInArc = 8, maxSetSize = 8))
        assertEquals(DjVibe.CHILL, ZeekSetStore.settledVibeIfComplete(DjVibe.DESCEND, playedInArc = 8, maxSetSize = 8))
        assertNull(ZeekSetStore.settledVibeIfComplete(DjVibe.PARTY, playedInArc = 12, maxSetSize = 8))
    }

    @Test fun queuePauseGuardRepausesOnlyUnexpectedResumeDuringWindow() {
        assertTrue(
            com.music.spotui.di.QueuePauseGuard.shouldRepause(
                guardUntilMs = 5_000L,
                nowMs = 2_000L,
                userIntendedPlay = false,
                engineIsPaused = false,
                localActive = false,
            ),
        )
        assertFalse(
            com.music.spotui.di.QueuePauseGuard.shouldRepause(
                guardUntilMs = 5_000L,
                nowMs = 5_000L,
                userIntendedPlay = false,
                engineIsPaused = false,
                localActive = false,
            ),
        )
        assertFalse(
            com.music.spotui.di.QueuePauseGuard.shouldRepause(
                guardUntilMs = 5_000L,
                nowMs = 2_000L,
                userIntendedPlay = true,
                engineIsPaused = false,
                localActive = false,
            ),
        )
        assertFalse(
            com.music.spotui.di.QueuePauseGuard.shouldRepause(
                guardUntilMs = 5_000L,
                nowMs = 2_000L,
                userIntendedPlay = false,
                engineIsPaused = true,
                localActive = false,
            ),
        )
        assertFalse(
            com.music.spotui.di.QueuePauseGuard.shouldRepause(
                guardUntilMs = 5_000L,
                nowMs = 2_000L,
                userIntendedPlay = false,
                engineIsPaused = false,
                localActive = true,
            ),
        )
    }
}
