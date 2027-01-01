/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import com.music.spotui.data.entity.SongsModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import com.music.spotui.di.MixedQueuePlan
import org.junit.Test

class MonthlyMixPersistenceTest {
    @Test fun generatedMonthHasStableIdentityAndReplacementSemantics() {
        val first = LocalPlaylists.putMonthlyMix("2025-03", "Ensemble Monthly Mix — March 2025", emptyList(), owner = "profile-a")
        val second = LocalPlaylists.putMonthlyMix("2025-03", "Ensemble Monthly Mix — March 2025", listOf(
            LocalItem.ofSong(SongsModel(1, "Track", "Album", "Artist", "cover", "spotify:track:0123456789012345678901", "0123456789012345678901"), "SPOTIFY", "stable-track"),
        ), owner = "profile-a")
        assertEquals(first.id, second.id)
        assertEquals(1, LocalPlaylists.playlists.values.count { it.id == first.id })
        assertNotEquals(first.id, LocalPlaylists.monthlyMixId("2025-03", "profile-b"))
        assertTrue(second.isMonthlyMix)
        assertEquals("2025-03", second.generatedMonth)
        assertEquals("SPOTIFY", second.items.single().source)
        assertEquals("0123456789012345678901", second.items.single().toSongModel()?.spotifyTrackId)
    }

    @Test fun generatedPlaylistRetainsOnlineAndDeviceFileSourcesForMixedPlayback() {
        val spotify = LocalItem.ofSong(
            SongsModel(1, "Online", "Album", "Artist", "cover", "spotify:track:0123456789012345678901", "0123456789012345678901"),
            "SPOTIFY", "online",
        )
        val local = LocalItem.ofSong(
            SongsModel(2, "On phone", "Album", "Artist", "file://cover", "local:content://media/audio/2"),
            "LOCAL", "local",
        )
        val songs = listOf(spotify, local).mapNotNull { it.toSongModel() }
        assertEquals("SPOTIFY", spotify.source)
        assertEquals("LOCAL", local.source)
        assertTrue(MixedQueuePlan.isMixed(songs))
    }
}
