/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import android.net.Uri
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.preferences.StreamingQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LocalLibraryMatcherTest {
    private fun local(
        id: Long,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 200_000L,
        mime: String = "audio/flac",
        displayName: String = "track.flac",
        sizeBytes: Long = 30_000_000L,
        bitrateBps: Int = 0,
    ) = LocalTrack(
        id = id,
        uri = Uri.parse("content://media/external/audio/media/$id"),
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        artUri = Uri.EMPTY,
        mimeType = mime,
        sizeBytes = sizeBytes,
        bitrateBps = bitrateBps,
        displayName = displayName,
    )

    private fun song(
        id: String,
        title: String,
        artist: String,
        album: String = "",
        durationMs: Int = 200_000,
    ) = SongsModel(
        id = id.hashCode(),
        title = title,
        album = album,
        singer = artist,
        coverUri = "",
        url = "spotify:track:$id",
        spotifyTrackId = id,
        durationMs = durationMs,
    )

    @Test fun matchesFlacDespiteAccentsRemasterAndFeaturingNoise() {
        val flac = local(1, "Café Blue (2020 Remaster)", "Daft Punk feat. Pharrell", "Random Access Memories", 240_400L)
        val index = LocalLibraryIndex.build(listOf(flac))
        val hit = LocalLibraryIndex.match(song("s1", "Cafe Blue", "Daft Punk", "Random Access Memories", 240_000), index)
        assertNotNull(hit)
        assertEquals(1L, hit!!.track.id)
        assertTrue(hit.albumMatched)
        assertEquals(400L, hit.durationDeltaMs)
    }

    @Test fun refusesEditionMismatchesLiveRemixAndAcoustic() {
        val live = local(1, "Midnight City (Live)", "M83", "Hurry Up", 243_000L)
        val remix = local(2, "Midnight City - Eric Prydz Remix", "M83", "Remixes", 243_000L)
        val acoustic = local(3, "Midnight City (Acoustic)", "M83", "Sessions", 243_000L)
        val index = LocalLibraryIndex.build(listOf(live, remix, acoustic))

        assertNull(LocalLibraryIndex.match(song("studio", "Midnight City", "M83", "Hurry Up", 243_000), index))
        assertEquals(1L, LocalLibraryIndex.match(song("live", "Midnight City (Live)", "M83", "Hurry Up", 243_000), index)?.track?.id)
        assertEquals(2L, LocalLibraryIndex.match(song("rmx", "Midnight City (Remix)", "M83", "Remixes", 243_000), index)?.track?.id)
        assertEquals(2L, LocalLibraryIndex.match(song("rmx2", "Midnight City (Eric Prydz Remix)", "M83", "Remixes", 243_000), index)?.track?.id)
        assertEquals(3L, LocalLibraryIndex.match(song("ac", "Midnight City - Acoustic", "M83", "Sessions", 243_000), index)?.track?.id)
        assertEquals(3L, LocalLibraryIndex.match(song("ac2", "Midnight City – Acoustic", "M83", "Sessions", 243_000), index)?.track?.id)
        assertEquals(1L, LocalLibraryIndex.match(song("liverem", "Midnight City (Remastered 2009) (Live)", "M83", "Hurry Up", 243_000), index)?.track?.id)
    }

    @Test fun rejectsDurationOutsideToleranceAndDifferentArtist() {
        val flac = local(1, "Dreams", "Fleetwood Mac", "Rumours", 257_000L)
        val alice = local(2, "Rooster", "Alice in Chains", "Dirt", 375_000L)
        val index = LocalLibraryIndex.build(listOf(flac, alice))

        assertNull(LocalLibraryIndex.match(song("s-dur", "Dreams", "Fleetwood Mac", "Rumours", 265_000), index))
        assertNull(LocalLibraryIndex.match(song("s-art", "Dreams", "The Cranberries", "No Need", 257_000), index))
        assertNull(LocalLibraryIndex.match(song("s-short-art", "Rooster", "Al", "Dirt", 375_000), index))
        assertNotNull(LocalLibraryIndex.match(song("s-ok", "Dreams", "Fleetwood Mac", "Rumours", 259_500), index))
    }

    @Test fun prefersHigherQualityFlacOverMp3ForDuplicateLocalFiles() {
        val mp3 = local(1, "Time", "Pink Floyd", "Dark Side", 413_000L, mime = "audio/mpeg", displayName = "time.mp3", sizeBytes = 10_000_000L, bitrateBps = 192_000)
        val flac = local(2, "Time", "Pink Floyd", "Dark Side", 413_000L, mime = "audio/flac", displayName = "time.flac", sizeBytes = 42_000_000L)
        val index = LocalLibraryIndex.build(listOf(mp3, flac))

        val hit = LocalLibraryIndex.match(song("t1", "Time", "Pink Floyd", "Dark Side", 413_000), index)
        assertEquals(2L, hit?.track?.id)
    }

    @Test fun recognizesFullAndPartialLocalCollections() {
        val index = LocalLibraryIndex.build(
            listOf(
                local(1, "Track One", "Artist A", "Album X", 180_000L),
                local(2, "Track Two", "Artist A", "Album X", 200_000L),
            ),
        )
        val album = listOf(
            song("a", "Track One", "Artist A", "Album X", 180_000),
            song("b", "Track Two", "Artist A", "Album X", 200_000),
        )
        val full = LocalLibraryIndex.matchCollection(album, index)
        assertTrue(full.allMatched)
        assertEquals(2, full.matchedCount)

        val partial = LocalLibraryIndex.matchCollection(album + song("c", "Track Three", "Artist A", "Album X", 210_000), index)
        assertFalse(partial.allMatched)
        assertTrue(partial.anyMatched)
        assertEquals(2, partial.matchedCount)
        assertEquals(3, partial.totalTrackCount)
    }

    @Test fun parsesFlacStreamInfoHeaderAndFormatsLabels() {
        // Build a valid 42-byte fLaC + STREAMINFO block: 96000 Hz, 2 ch, 24-bit, 960000 samples (10 s)
        val head = ByteArray(42)
        head[0] = 'f'.code.toByte(); head[1] = 'L'.code.toByte(); head[2] = 'a'.code.toByte(); head[3] = 'C'.code.toByte()
        head[4] = 0x80.toByte(); head[5] = 0; head[6] = 0; head[7] = 34
        val sampleRate = 96_000L
        val channelsField = 1L // 2 channels - 1
        val bpsField = 23L     // 24 bits - 1
        val totalSamples = 960_000L
        val packed = (sampleRate shl 44) or (channelsField shl 41) or (bpsField shl 36) or totalSamples
        for (i in 0..7) {
            head[18 + i] = ((packed ushr ((7 - i) * 8)) and 0xFF).toByte()
        }
        val info = LocalAudioMetaParser.parseFlacHeader(head, sizeBytes = 4_000_000L)
        assertNotNull(info)
        assertEquals("FLAC", info!!.codec)
        assertEquals(96_000, info.sampleRateHz)
        assertEquals(24, info.bitDepth)
        assertEquals(2, info.channels)
        assertTrue(info.isLossless)
        assertEquals("FLAC · 24-bit · 96 kHz", info.summaryLabel())

        // Invalid magic rejected
        assertNull(LocalAudioMetaParser.parseFlacHeader(ByteArray(42)))
    }

    @Test fun comparesLocalQualityAgainstStreamingTiersHonestly() {
        val flac = LocalAudioInfo(codec = "FLAC", sampleRateHz = 44_100, bitDepth = 16, isLossless = true)
        assertTrue(flac.beatsStreaming(StreamingQuality.LOW))
        assertTrue(flac.beatsStreaming(StreamingQuality.HIGH))
        assertTrue(flac.beatsStreaming(StreamingQuality.VERY_HIGH))

        val mp3Low = LocalAudioInfo(codec = "MP3", bitrateKbps = 128, isLossless = false)
        assertTrue(mp3Low.beatsStreaming(StreamingQuality.NORMAL))
        assertFalse(mp3Low.beatsStreaming(StreamingQuality.HIGH))

        val mp3High = LocalAudioInfo(codec = "MP3", bitrateKbps = 320, isLossless = false)
        assertTrue(mp3High.beatsStreaming(StreamingQuality.HIGH))
        assertTrue(mp3High.beatsStreaming(StreamingQuality.VERY_HIGH))
        assertEquals("MP3 · 320 kbps", mp3High.summaryLabel())
    }
}
