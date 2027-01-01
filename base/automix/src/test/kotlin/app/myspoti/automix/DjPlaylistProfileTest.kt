/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DjPlaylistProfileTest {
    private fun track(
        id: String,
        bpm: Double,
        energy: Double,
        genre: String,
        dance: Double = energy,
        valence: Double = energy,
        acoustic: Double = 1.0 - energy,
    ) = DjTrackCandidate(
        id = id,
        title = id,
        artist = "Artist $id",
        source = DjTrackSource.SPOTIFY_STREAM,
        externalBpm = bpm,
        externalBpmSource = "fixture",
        externalEnergy = energy,
        externalDanceability = dance,
        externalValence = valence,
        externalAcousticness = acoustic,
        genres = setOf(genre),
    )

    @Test fun `profile is collective and keeps tempo spread genres and sonic averages`() {
        val profile = DjPlaylistProfile.from(listOf(
            track("a", 80.0, 0.2, "indie"),
            track("b", 100.0, 0.4, "indie"),
            track("c", 120.0, 0.6, "soul"),
            track("d", 180.0, 0.8, "soul"),
        ))

        assertEquals(4, profile.trackCount)
        assertEquals(4, profile.knownBpmCount)
        assertEquals(120.0, profile.medianBpm!!, 0.0)
        assertEquals(80.0, profile.bpmLow!!, 0.0)
        assertEquals(180.0, profile.bpmHigh!!, 0.0)
        assertEquals(0.5, profile.meanEnergy!!, 0.0001)
        assertEquals(0.5, profile.genres["indie"]!!, 0.0)
        assertTrue(profile.fit(track("fit", 95.0, 0.5, "indie"))!!.first > profile.fit(track("outlier", 250.0, 0.95, "metal"))!!.first)
    }

    @Test fun `rearrangement makes a compatible non numeric sequence and retains every row index`() {
        val tracks = listOf(
            track("a", 150.0, 0.82, "dance"),
            track("b", 82.0, 0.24, "ambient"),
            track("c", 144.0, 0.78, "dance"),
            track("d", 86.0, 0.28, "ambient"),
            track("e", 128.0, 0.58, "soul"),
        )
        val order = DjPlaylistRearranger.order(tracks)

        assertEquals(tracks.indices.toSet(), order.toSet())
        assertNotEquals(tracks.indices.toList(), order)
        val orderedBpm = order.map { tracks[it].tempo!! }
        assertTrue(orderedBpm != orderedBpm.sorted())
        assertEquals(tracks.first().effectiveEnergy!!, tracks[order.first()].effectiveEnergy!!, 0.0)
    }
}
