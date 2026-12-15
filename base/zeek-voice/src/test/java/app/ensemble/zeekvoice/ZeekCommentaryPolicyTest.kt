/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekCommentaryPolicyTest {
    @Test fun respectsOffFrequencyExceptTestPreview() {
        val policy = ZeekCommentaryPolicy()
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.VIBE_SHIFT, vibeName = "Workout", nowMs = 1_000L), CommentaryFrequency.OFF))
        assertNotNull(policy.decide(CommentaryContext(CommentaryTrigger.TEST_PREVIEW, trackTitle = "Starboy", nowMs = 2_000L), CommentaryFrequency.OFF))
    }

    @Test fun suppressesDuringPauseSeekOrUserInteraction() {
        val policy = ZeekCommentaryPolicy()
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.VIBE_SHIFT, vibeName = "Chill", isPaused = true, nowMs = 1_000L), CommentaryFrequency.HIGH))
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.VIBE_SHIFT, vibeName = "Chill", isSeeking = true, nowMs = 2_000L), CommentaryFrequency.HIGH))
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.VIBE_SHIFT, vibeName = "Chill", isUserInteracting = true, nowMs = 3_000L), CommentaryFrequency.HIGH))
        assertTrue(policy.shouldSuppressForInteraction(lastInteractionAtMs = 10_000L, nowMs = 15_000L))
        assertFalse(policy.shouldSuppressForInteraction(lastInteractionAtMs = 10_000L, nowMs = 20_000L))
    }

    @Test fun enforcesMinGapAndDoesNotAnnounceEveryTrack() {
        val policy = ZeekCommentaryPolicy()
        val first = policy.decide(CommentaryContext(CommentaryTrigger.VIBE_SHIFT, vibeName = "Night drive", nowMs = 100_000L), CommentaryFrequency.MEDIUM)
        assertNotNull(first)
        // Too soon after previous announcement
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.VIBE_SHIFT, vibeName = "Party", nowMs = 120_000L), CommentaryFrequency.MEDIUM))
        // After cooldown, track intro still waits for trackIntroEveryN == 4
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.TRACK_START, trackTitle = "A", artistName = "B", nowMs = 200_000L), CommentaryFrequency.MEDIUM))
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.TRACK_START, trackTitle = "C", artistName = "D", nowMs = 201_000L), CommentaryFrequency.MEDIUM))
        assertNull(policy.decide(CommentaryContext(CommentaryTrigger.TRACK_START, trackTitle = "E", artistName = "F", nowMs = 202_000L), CommentaryFrequency.MEDIUM))
        assertNotNull(policy.decide(CommentaryContext(CommentaryTrigger.TRACK_START, trackTitle = "G", artistName = "H", nowMs = 203_000L), CommentaryFrequency.MEDIUM))
    }

    @Test fun avoidsRepeatingLinesBackToBack() {
        val policy = ZeekCommentaryPolicy()
        val a = policy.decide(CommentaryContext(CommentaryTrigger.TRACK_LIKED, nowMs = 100_000L), CommentaryFrequency.HIGH)
        val b = policy.decide(CommentaryContext(CommentaryTrigger.TRACK_LIKED, nowMs = 200_000L), CommentaryFrequency.HIGH)
        assertNotNull(a)
        assertNotNull(b)
        assertNotEquals(a, b)
    }

    @Test fun stripsRemasterClutterAndEnsuresPunctuation() {
        assertEquals("Midnight City", ZeekCommentaryPolicy.cleanTrackTitle("Midnight City (2023 Remaster)"))
        assertEquals("Starboy featuring Daft Punk", ZeekCommentaryPolicy.cleanTrackTitle("Starboy feat. Daft Punk"))
        assertEquals("Switching the mood to Chill.", ZeekCommentaryPolicy.formatForSpeech("Switching the mood to Chill"))
    }

    @Test fun voiceStylesProduceDistinctScriptsAndProsodyMultipliers() {
        val ctx = CommentaryContext(CommentaryTrigger.TEST_PREVIEW, trackTitle = "Starboy")
        val neutral = ZeekCommentaryPolicy().decide(ctx, CommentaryFrequency.MEDIUM, VoiceStyle.NEUTRAL)
        val balanced = ZeekCommentaryPolicy().decide(ctx, CommentaryFrequency.MEDIUM, VoiceStyle.BALANCED)
        val energetic = ZeekCommentaryPolicy().decide(ctx, CommentaryFrequency.MEDIUM, VoiceStyle.ENERGETIC)
        assertNotEquals(neutral, energetic)
        assertNotEquals(balanced, energetic)
        assertTrue(VoiceStyle.NEUTRAL.rateMultiplier < VoiceStyle.BALANCED.rateMultiplier)
        assertTrue(VoiceStyle.ENERGETIC.rateMultiplier > VoiceStyle.BALANCED.rateMultiplier)
        assertTrue(VoiceStyle.NEUTRAL.pitchMultiplier < VoiceStyle.BALANCED.pitchMultiplier)
        assertTrue(VoiceStyle.ENERGETIC.pitchMultiplier > VoiceStyle.BALANCED.pitchMultiplier)
    }
}
