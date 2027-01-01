/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import com.music.spotui.data.entity.SongsModel
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekAlbumReferenceTest {
    @Test fun persistedReferenceKeepsAlbumOrderModeAndOnlySuppliedMetadata() {
        val saved = SavedZeekAlbumReference(
            albumId = "album-123",
            title = "A considered record",
            artist = "An artist",
            mode = "PRIMARY",
            tracks = listOf(
                SongsModel(1, "Opening", "A considered record", "An artist", "", "", "track-a", durationMs = 180_000, artistIds = listOf("artist-a")),
                SongsModel(2, "Closer", "A considered record", "An artist", "", "", "track-b", durationMs = 210_000, artistIds = listOf("artist-a")),
            ),
        )
        val restored = Json.decodeFromString<SavedZeekAlbumReference>(Json.encodeToString(saved))

        assertEquals("PRIMARY", restored.mode)
        assertEquals(listOf("track-a", "track-b"), restored.tracks.map { it.spotifyTrackId })
        assertTrue(restored.tracks.all { it.durationMs > 0 })
    }
}
