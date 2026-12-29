/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechPcmGainTest {
    @Test fun unityIsUnchangedAndExtraGainActuallyRaisesOrdinarySpeechSamples() {
        assertEquals(0.6f, SpeechPcmGain.softClip(0.6f, 1f), 0.0001f)
        assertTrue(SpeechPcmGain.softClip(0.4f, 1.5f) > SpeechPcmGain.softClip(0.4f, 1f))
    }

    @Test fun overloadUsesSmoothSoftKneeAndNeverExceedsFullScale() {
        val beforeKnee = SpeechPcmGain.softClip(0.8f, 1.5f)
        val atFullScale = SpeechPcmGain.softClip(1f, 1.5f)
        val overloaded = SpeechPcmGain.softClip(1f, 3f)
        assertTrue(beforeKnee < atFullScale)
        assertTrue(atFullScale < 1f)
        assertTrue(overloaded <= 1f)
        assertTrue(overloaded > atFullScale)
        assertEquals(-overloaded, SpeechPcmGain.softClip(-1f, 3f), 0.0001f)
    }

    @Test fun pcm16AppliesLiveGainAndPreservesTrailingIncompleteByte() {
        val bytes = byteArrayOf(0x00, 0x20, 0x33)
        SpeechPcmGain.applyPcm16(bytes, gain = 1.5f)
        val sample = ((bytes[0].toInt() and 0xff) or (bytes[1].toInt() shl 8)).toShort().toInt()
        assertTrue(sample > 8192)
        assertEquals(0x33.toByte(), bytes[2])
    }
}
