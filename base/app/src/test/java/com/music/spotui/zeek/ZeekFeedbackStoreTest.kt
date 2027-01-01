/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.app.Application
import app.myspoti.automix.SonicFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ZeekFeedbackStoreTest {
    @Test fun thumbsVotesStayTrackSpecificAndLearnFromAvailableFeaturesLocally() {
        val context = RuntimeEnvironment.getApplication()
        val store = ZeekFeedbackStore(context)
        store.clear()
        val now = System.currentTimeMillis()

        store.rateTrack("track-a", artistIds = listOf("artist-a"), liked = true, genres = setOf("ambient"))
        store.recordSonicFeedback(
            trackId = "track-a",
            liked = true,
            features = SonicFeatures(instrumentalness = 0.92, speechiness = 0.08, loudnessDb = -12.0),
            nowMs = now,
        )

        val restored = ZeekFeedbackStore(context).snapshot()
        assertEquals(setOf("track-a"), restored.likedTracks)
        assertTrue(restored.likedArtists.isEmpty())
        assertTrue(restored.likedGenres.isEmpty())
        val match = restored.sonicTaste.match(SonicFeatures(instrumentalness = 0.9, speechiness = 0.1, loudnessDb = -11.0))
        assertTrue(match != null)
        assertTrue(match!!.score > 0.85)
        assertTrue("one song is not strong enough to dominate ranking", match.confidence < 0.1)
    }

    @Test fun removingTrackFeedbackAlsoRemovesItsLearnedFeatureExample() {
        val context = RuntimeEnvironment.getApplication()
        val store = ZeekFeedbackStore(context)
        store.clear()
        val now = System.currentTimeMillis()
        store.rateTrackOnly("track-b", liked = false)
        store.recordSonicFeedback("track-b", liked = false, features = SonicFeatures(valence = 0.1), nowMs = now)
        assertFalse(store.snapshot().dislikedTracks.isEmpty())

        store.removeTrack("track-b", liked = false)

        val restored = ZeekFeedbackStore(context).snapshot()
        assertTrue(restored.dislikedTracks.isEmpty())
        assertNull(restored.sonicTaste.match(SonicFeatures(valence = 0.1)))
    }
}
