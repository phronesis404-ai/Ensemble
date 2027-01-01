/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.automix

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/** Observed monthly history plus only the audio features actually available for that track. */
data class MonthlyMixTrack(
    val id: String,
    val artist: String,
    val energy: Double? = null,
    val bpm: Double? = null,
    /** 0..23 Camelot value (same representation used by [DjSetPlanner]). */
    val key: Int? = null,
    val danceability: Double? = null,
    val valence: Double? = null,
    val listens: Int = 1,
    val playedMs: Long = 0L,
)

/** Replay playlist ordering choices backed by Zeek's observed catalogue features. */
enum class MonthlyMixOrderMode { VIBE_FLOW, BPM_DESCENDING }

/** A scored ordering, not an AutoMix/crossfade plan: source playback remains source-specific. */
data class MonthlyMixOrder(val tracks: List<MonthlyMixTrack>, val transitionCosts: List<Double>)

/**
 * Orders a listener's own monthly plays into an energetic-to-calm journey. It balances a soft
 * descending energy envelope with local compatibility, so the result may breathe rather than
 * descend monotonically. Unknown features contribute no fabricated penalties or values.
 */
object MonthlyMixSequencer {
    const val MINIMUM_TRACKS = 5
    const val MAXIMUM_TRACKS = 40

    fun sequence(
        input: List<MonthlyMixTrack>,
        mode: MonthlyMixOrderMode = MonthlyMixOrderMode.VIBE_FLOW,
    ): MonthlyMixOrder {
        val tracks = input.asSequence()
            .filter { it.id.isNotBlank() }
            .distinctBy { it.id }
            .sortedWith(compareByDescending<MonthlyMixTrack> { it.listens }.thenByDescending { it.playedMs })
            .take(MAXIMUM_TRACKS)
            .toList()
        if (tracks.size < MINIMUM_TRACKS) return MonthlyMixOrder(emptyList(), emptyList())
        if (mode == MonthlyMixOrderMode.BPM_DESCENDING) {
            return sequenceByDescendingBpm(tracks)
        }
        val remaining = tracks.toMutableList()
        val result = ArrayList<MonthlyMixTrack>(tracks.size)
        val costs = ArrayList<Double>(tracks.size)
        while (remaining.isNotEmpty()) {
            val position = result.size
            val target = energyTarget(position, tracks.size)
            val previous = result.lastOrNull()
            val selected = remaining.minWithOrNull(compareBy<MonthlyMixTrack> {
                if (previous == null) startCost(it, target) else transitionCost(previous, it, position, tracks.size)
            }.thenByDescending { it.listens }.thenBy { it.id }) ?: break
            val cost = if (previous == null) startCost(selected, target) else transitionCost(previous, selected, position, tracks.size)
            result += selected
            costs += cost
            remaining.remove(selected)
        }
        return MonthlyMixOrder(result, costs)
    }

    /**
     * Orders observed tempos strictly high-to-low. BPM remains the primary constraint; exact-tempo
     * ties are softened by energy/key/danceability compatibility, and tracks without a measured
     * tempo follow the measured run in a gentle high-to-low energy order rather than inventing BPM.
     */
    private fun sequenceByDescendingBpm(tracks: List<MonthlyMixTrack>): MonthlyMixOrder {
        val known = tracks.filter { it.bpm != null && it.bpm.isFinite() && it.bpm > 0.0 }
        val unknown = tracks.filterNot { it.bpm != null && it.bpm.isFinite() && it.bpm > 0.0 }
            .sortedWith(compareByDescending<MonthlyMixTrack> { it.energy ?: -1.0 }
                .thenByDescending { it.listens }.thenBy { it.id })
        val orderedKnown = buildList {
            known.groupBy { it.bpm!! }.toSortedMap(compareByDescending<Double> { it }).values.forEach { tempoGroup ->
                val remainingAtTempo = tempoGroup.toMutableList()
                while (remainingAtTempo.isNotEmpty()) {
                    val previous = lastOrNull()
                    val position = size
                    val next = remainingAtTempo.minWithOrNull(compareBy<MonthlyMixTrack> {
                        if (previous == null) startCost(it, energyTarget(position, tracks.size))
                        else transitionCost(previous, it, position, tracks.size)
                    }.thenByDescending { it.listens }.thenBy { it.id }) ?: break
                    add(next)
                    remainingAtTempo.remove(next)
                }
            }
        }
        val ordered = orderedKnown + unknown
        val costs = ordered.mapIndexed { index, track ->
            val previous = ordered.getOrNull(index - 1)
            if (previous == null) startCost(track, energyTarget(0, ordered.size))
            else transitionCost(previous, track, index, ordered.size)
        }
        return MonthlyMixOrder(ordered, costs)
    }

    /** Lower is better. Half-time/double-time BPMs are compared as natural beat-family matches. */
    fun transitionCost(previous: MonthlyMixTrack, next: MonthlyMixTrack, position: Int, size: Int): Double {
        val progress = position.toDouble() / (size - 1).coerceAtLeast(1)
        val target = energyTarget(position, size)
        var cost = energyTargetCost(next.energy, target) * 0.38
        if (previous.energy != null && next.energy != null) {
            val jump = abs(next.energy - previous.energy)
            cost += jump * 0.20
            // Small rises are allowed to restore momentum; large rises late in the mix are discouraged.
            val uphill = next.energy - previous.energy
            if (progress > 0.18 && uphill > 0.12) cost += (uphill - 0.12).coerceAtLeast(0.0) * (0.25 + 0.25 * progress)
        }
        val bpmDistance = octaveAwareBpmDistance(previous.bpm, next.bpm)
        if (bpmDistance != null) cost += bpmDistance * 0.24
        if (previous.key != null && next.key != null) {
            cost += DjSetPlanner.harmonicDistance(previous.key, next.key) / 2.0 * 0.20
        }
        val sonicDistance = listOfNotNull(
            previous.danceability?.let { a -> next.danceability?.let { abs(a - it) } },
            previous.valence?.let { a -> next.valence?.let { abs(a - it) } },
        ).averageOrNull()
        if (sonicDistance != null) cost += sonicDistance * 0.12
        if (previous.artist.isNotBlank() && previous.artist.equals(next.artist, ignoreCase = true)) cost += 0.34
        // Plays determine inclusion/familiarity without letting the most replayed item dominate order.
        cost -= ln(1.0 + next.listens.coerceAtLeast(0)) * 0.018
        return cost
    }

    /** Returns normalized 0..1 distance after allowing a genuine half/double-time relation. */
    fun octaveAwareBpmDistance(a: Double?, b: Double?): Double? {
        if (a == null || b == null || !a.isFinite() || !b.isFinite() || a <= 0.0 || b <= 0.0) return null
        val candidates = listOf(b, b * 2.0, b / 2.0).filter { it in 40.0..240.0 }
        return candidates.minOf { candidate -> abs(a - candidate) / max(a, candidate) }
    }

    private fun startCost(track: MonthlyMixTrack, target: Double): Double =
        energyTargetCost(track.energy, target) * 0.42 - ln(1.0 + track.listens.coerceAtLeast(0)) * 0.012

    private fun energyTargetCost(energy: Double?, target: Double): Double =
        energy?.let { abs(it.coerceIn(0.0, 1.0) - target) } ?: 0.18

    private fun energyTarget(position: Int, size: Int): Double {
        val progress = position.toDouble() / (size - 1).coerceAtLeast(1)
        return 0.88 - 0.62 * progress
    }

    private fun List<Double>.averageOrNull(): Double? = takeIf { it.isNotEmpty() }?.average()
}
