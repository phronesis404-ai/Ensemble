/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.SongPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
}
