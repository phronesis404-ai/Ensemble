/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonthlyMixSequencerTest {
    @Test fun ordersObservedTracksAlongAnEnergeticToCalmArc() {
        val input = listOf(
            MonthlyMixTrack("calm", "A", energy = 0.18, bpm = 72.0, key = 8, listens = 2),
            MonthlyMixTrack("peak", "B", energy = 0.91, bpm = 140.0, key = 9, listens = 4),
            MonthlyMixTrack("mid2", "C", energy = 0.58, bpm = 116.0, key = 10, listens = 3),
            MonthlyMixTrack("mid1", "D", energy = 0.74, bpm = 128.0, key = 9, listens = 5),
            MonthlyMixTrack("soft", "E", energy = 0.33, bpm = 88.0, key = 8, listens = 1),
        )
        val order = MonthlyMixSequencer.sequence(input)
        assertEquals(input.map { it.id }.toSet(), order.tracks.map { it.id }.toSet())
        assertTrue(order.tracks.first().energy!! > order.tracks.last().energy!!)
        assertEquals(order.tracks.size, order.transitionCosts.size)
        assertTrue(order.transitionCosts.all { it.isFinite() })
    }

    @Test fun recognizesHalfTimeAndDoubleTimeAndPenalizesAbruptTempoChanges() {
        assertEquals(0.0, MonthlyMixSequencer.octaveAwareBpmDistance(70.0, 140.0)!!, 0.0001)
        val base = MonthlyMixTrack("a", "A", bpm = 100.0)
        val natural = MonthlyMixTrack("b", "B", bpm = 102.0)
        val jarring = MonthlyMixTrack("c", "C", bpm = 185.0)
        val naturalCost = MonthlyMixSequencer.transitionCost(base, natural, 2, 8)
        val jarringCost = MonthlyMixSequencer.transitionCost(base, jarring, 2, 8)
        assertTrue(naturalCost < jarringCost)
    }

    @Test fun usesCamelotDistanceAndDoesNotFabricateUnknownFeatures() {
        val prior = MonthlyMixTrack("a", "Artist", energy = 0.65, bpm = 110.0, key = 3)
        val compatible = MonthlyMixTrack("b", "Other", energy = 0.60, bpm = 111.0, key = 4)
        val clash = MonthlyMixTrack("c", "Third", energy = 0.60, bpm = 111.0, key = 14)
        assertTrue(MonthlyMixSequencer.transitionCost(prior, compatible, 3, 8) <
            MonthlyMixSequencer.transitionCost(prior, clash, 3, 8))
        val unknown = MonthlyMixTrack("unknown", "", listens = 1)
        val unknownCost = MonthlyMixSequencer.transitionCost(prior, unknown, 3, 8)
        assertTrue(unknownCost.isFinite())
        assertTrue(MonthlyMixSequencer.octaveAwareBpmDistance(null, 120.0) == null)
        assertFalse(MonthlyMixSequencer.sequence(listOf(prior, compatible)).tracks.isNotEmpty())
    }

    @Test fun sameArtistRunIsAvoidedWhenAnotherTrackFits() {
        val order = MonthlyMixSequencer.sequence(listOf(
            MonthlyMixTrack("a1", "A", energy = 0.9, listens = 3),
            MonthlyMixTrack("a2", "A", energy = 0.86, listens = 3),
            MonthlyMixTrack("b", "B", energy = 0.84, listens = 2),
            MonthlyMixTrack("c", "C", energy = 0.5, listens = 1),
            MonthlyMixTrack("d", "D", energy = 0.25, listens = 1),
        ))
        assertFalse(order.tracks.zipWithNext().any { (a, b) -> a.artist == b.artist })
    }
}
