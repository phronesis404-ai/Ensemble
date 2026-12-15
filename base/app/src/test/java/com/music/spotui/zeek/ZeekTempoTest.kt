/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekTempoTest {
    @Test fun deezerZeroBpmIsUnknownNotATempo() {
        assertNull(ZeekTempo.parseDeezerBpm("""{"id":1,"bpm":0}"""))
        assertEquals(125.9, ZeekTempo.parseDeezerBpm("""{"id":1,"bpm":125.9}""")!!, 0.0)
    }

    @Test fun implausibleTemposAreRejected() {
        assertNull(ZeekTempo.parseDeezerBpm("""{"bpm":9}"""))
        assertNull(ZeekTempo.parseDeezerBpm("""{"bpm":900}"""))
    }

    @Test fun deezerErrorsArriveAsOkResponses() {
        assertTrue(ZeekTempo.isDeezerError("""{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}"""))
        assertFalse(ZeekTempo.isDeezerError("""{"data":[]}"""))
    }

    @Test fun sonoVaultShapesMatchTheExtension() {
        assertEquals(118.0, ZeekTempo.parseSonoVaultBpm("""{"results":[{"bpm":117.6}]}""")!!, 0.0)
        assertEquals(90.0, ZeekTempo.parseSonoVaultBpm("""{"data":[{"bpm":90}]}""")!!, 0.0)
        assertEquals(100.0, ZeekTempo.parseSonoVaultBpm("""{"track":{"bpm":100}}""")!!, 0.0)
        assertEquals(128.0, ZeekTempo.parseSonoVaultBpm("""{"bpm":128}""")!!, 0.0)
        assertNull(ZeekTempo.parseSonoVaultBpm("""{"results":[]}"""))
    }

    @Test fun featuringAndRemasterSuffixesDoNotChangeTheSong() {
        assertEquals("Blinding Lights", ZeekTempo.cleanTitle("Blinding Lights (feat. Someone)"))
        assertEquals("Heroes", ZeekTempo.cleanTitle("Heroes - 2017 Remastered Version"))
    }

    @Test fun aRemixIsNotTheOriginalTrack() {
        val remix = ZeekTempo.DeezerHit(1, "Song (Club Remix)", "Artist")
        val original = ZeekTempo.DeezerHit(2, "Song", "Artist")
        assertFalse(ZeekTempo.matches(remix, "Song", "Artist"))
        assertTrue(ZeekTempo.matches(original, "Song", "Artist"))
    }

    @Test fun accentsAndCaseDoNotBreakMatching() {
        val hit = ZeekTempo.DeezerHit(1, "Déjà Vu", "Beyoncé")
        assertTrue(ZeekTempo.matches(hit, "deja vu", "Beyonce"))
    }

    @Test fun tempoRangeFoldsHalfAndDoubleTimeOnlyWhenAsked() {
        assertTrue(TempoRange.NORMAL.accepts(120.0, 124.0, halfDouble = false))
        assertFalse(TempoRange.TIGHT.accepts(120.0, 126.0, halfDouble = false))
        assertTrue(TempoRange.NORMAL.accepts(140.0, 70.0, halfDouble = true))
        assertFalse(TempoRange.NORMAL.accepts(140.0, 70.0, halfDouble = false))
    }

    @Test fun liveVersionDoesNotMatchStudioTrackAndLeadArtistSplitsFeatures() {
        val live = ZeekTempo.DeezerHit(1, "Song (Live)", "Artist")
        assertFalse(ZeekTempo.matches(live, "Song", "Artist"))
        assertEquals("Daft Punk", ZeekTempo.leadArtist("Daft Punk feat. Pharrell Williams"))
        assertEquals("Beyoncé", ZeekTempo.leadArtist("Beyoncé, Jay-Z"))
    }
}
