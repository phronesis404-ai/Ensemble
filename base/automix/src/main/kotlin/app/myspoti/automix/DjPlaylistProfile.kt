/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.automix

import kotlin.math.abs
import kotlin.math.roundToInt

/** Playlist-wide musical summary. Values are aggregates, never inferred from one seed track. */
data class DjPlaylistProfile(
    val trackCount: Int,
    val knownBpmCount: Int,
    val medianBpm: Double?,
    val bpmLow: Double?,
    val bpmHigh: Double?,
    val meanEnergy: Double?,
    val meanDanceability: Double?,
    val meanValence: Double?,
    val meanAcousticness: Double?,
    val meanInstrumentalness: Double?,
    val meanSpeechiness: Double?,
    val meanLoudnessDb: Double?,
    val genres: Map<String, Double>,
) {
    companion object {
        fun from(tracks: List<DjTrackCandidate>): DjPlaylistProfile {
            fun values(select: (DjTrackCandidate) -> Double?): List<Double> =
                tracks.mapNotNull(select).filter(Double::isFinite)
            fun mean(values: List<Double>) = values.takeIf { it.isNotEmpty() }?.average()
            val bpms = values { it.tempo }.sorted()
            fun percentile(p: Double): Double? = bpms.takeIf { it.isNotEmpty() }?.let {
                it[((it.lastIndex * p).roundToInt()).coerceIn(0, it.lastIndex)]
            }
            val genreCounts = mutableMapOf<String, Double>()
            tracks.forEach { track ->
                val tags = track.genres.map { it.trim().lowercase() }.filter(String::isNotBlank).toSet()
                if (tags.isNotEmpty()) tags.forEach { tag -> genreCounts[tag] = genreCounts.getOrDefault(tag, 0.0) + 1.0 / tags.size }
            }
            val genreTotal = genreCounts.values.sum().coerceAtLeast(1.0)
            return DjPlaylistProfile(
                trackCount = tracks.size,
                knownBpmCount = bpms.size,
                medianBpm = percentile(0.5),
                bpmLow = percentile(0.1),
                bpmHigh = percentile(0.9),
                meanEnergy = mean(values { it.effectiveEnergy }),
                meanDanceability = mean(values { it.externalDanceability }),
                meanValence = mean(values { it.externalValence }),
                meanAcousticness = mean(values { it.externalAcousticness }),
                meanInstrumentalness = mean(values { it.externalInstrumentalness }),
                meanSpeechiness = mean(values { it.externalSpeechiness }),
                meanLoudnessDb = mean(values { it.externalLoudnessDb }),
                genres = genreCounts.mapValues { it.value.toDouble() / genreTotal },
            )
        }
    }

    /** Soft, collective fit; the central tempo is preferred but the observed range stays valid. */
    fun fit(candidate: DjTrackCandidate): Pair<Double, Double>? {
        val parts = mutableListOf<Pair<Double, Double>>()
        candidate.tempo?.let { bpm ->
            val mid = medianBpm
            val low = bpmLow
            val high = bpmHigh
            if (mid != null && low != null && high != null) {
                val fit = when {
                    bpm in low..high -> 0.86 + 0.14 * (1.0 - abs(bpm - mid) / (high - low).coerceAtLeast(1.0))
                    else -> (1.0 - minOf(abs(bpm - low), abs(bpm - high)) / 55.0).coerceIn(0.0, 0.82)
                }
                parts += fit.coerceIn(0.0, 1.0) to 1.0
            }
        }
        fun feature(actual: Double?, target: Double?) {
            if (actual != null && target != null) parts += (1.0 - abs(actual - target)).coerceIn(0.0, 1.0) to 0.7
        }
        feature(candidate.effectiveEnergy, meanEnergy)
        feature(candidate.externalDanceability, meanDanceability)
        feature(candidate.externalValence, meanValence)
        feature(candidate.externalAcousticness, meanAcousticness)
        feature(candidate.externalInstrumentalness, meanInstrumentalness)
        feature(candidate.externalSpeechiness, meanSpeechiness)
        if (candidate.externalLoudnessDb != null && meanLoudnessDb != null) {
            parts += (1.0 - abs(candidate.externalLoudnessDb - meanLoudnessDb) / 70.0).coerceIn(0.0, 1.0) to 0.45
        }
        val candidateGenres = candidate.genres.map { it.trim().lowercase() }.toSet()
        if (candidateGenres.isNotEmpty() && genres.isNotEmpty()) {
            val genreFit = candidateGenres.mapNotNull(genres::get).maxOrNull() ?: 0.0
            parts += genreFit.coerceIn(0.0, 1.0) to 0.7
        }
        if (parts.isEmpty()) return null
        return parts.sumOf { it.first * it.second } / parts.sumOf { it.second } to
            (parts.sumOf { it.second } / 6.35).coerceIn(0.0, 1.0)
    }
}

/**
 * Returns input indexes in a DJ-friendly alternative sequence. Compatibility is scored locally
 * at each handoff while energy follows a gently interpolated arc from the original set; it is not
 * a BPM sort. Callers must expose this only behind an explicit user action.
 */
object DjPlaylistRearranger {
    fun order(tracks: List<DjTrackCandidate>): List<Int> {
        if (tracks.size < 3) return tracks.indices.toList()
        val knownEnergies = tracks.mapNotNull { it.effectiveEnergy }
        val meanEnergy = knownEnergies.averageOrNull() ?: 0.5
        val startEnergy = tracks.first().effectiveEnergy ?: meanEnergy
        val endEnergy = tracks.last().effectiveEnergy ?: startEnergy
        val remaining = tracks.indices.toMutableSet()
        val result = mutableListOf<Int>()
        // Keep the first track closest to the original opening energy and sonic character.
        val first = remaining.maxWithOrNull(compareBy<Int> {
            val e = tracks[it].effectiveEnergy
            if (e == null) 0.0 else 1.0 - abs(e - startEnergy)
        }.thenByDescending { -it }) ?: return tracks.indices.toList()
        result += first
        remaining -= first
        while (remaining.isNotEmpty()) {
            val previous = tracks[result.last()]
            val progress = result.size.toDouble() / (tracks.size - 1)
            val targetEnergy = startEnergy + (endEnergy - startEnergy) * progress
            val best = remaining.maxWithOrNull(compareBy<Int> { index ->
                handoff(previous, tracks[index]) * 0.62 +
                    energyArcFit(tracks[index].effectiveEnergy, targetEnergy) * 0.30 +
                    diversity(tracks, result, index) * 0.08
            }.thenByDescending { -it }) ?: break
            result += best
            remaining -= best
        }
        return result
    }

    private fun handoff(a: DjTrackCandidate, b: DjTrackCandidate): Double {
        val parts = mutableListOf<Double>()
        a.tempo?.let { x -> b.tempo?.let { y ->
            val direct = abs(x - y)
            val halfDouble = minOf(abs(x - y * 2.0), abs(x * 2.0 - y))
            parts += (1.0 - minOf(direct, halfDouble) / 45.0).coerceIn(0.0, 1.0)
        } }
        a.effectiveEnergy?.let { x -> b.effectiveEnergy?.let { y -> parts += (1.0 - abs(x - y) / 0.55).coerceIn(0.0, 1.0) } }
        a.effectiveKey?.let { x -> b.effectiveKey?.let { y ->
            val distance = minOf(kotlin.math.abs(x - y), 24 - kotlin.math.abs(x - y))
            parts += (1.0 - distance / 6.0).coerceIn(0.0, 1.0)
        } }
        listOf(a.externalDanceability to b.externalDanceability, a.externalValence to b.externalValence,
            a.externalAcousticness to b.externalAcousticness).forEach { (x, y) -> if (x != null && y != null) parts += 1.0 - abs(x - y) }
        val ga = a.genres.map { it.lowercase() }.toSet()
        val gb = b.genres.map { it.lowercase() }.toSet()
        if (ga.isNotEmpty() && gb.isNotEmpty()) parts += (if (ga.intersect(gb).isNotEmpty()) 1.0 else 0.25)
        return parts.averageOrNull() ?: 0.5
    }

    private fun energyArcFit(energy: Double?, target: Double) = energy?.let { (1.0 - abs(it - target) / 0.60).coerceIn(0.0, 1.0) } ?: 0.5
    private fun diversity(tracks: List<DjTrackCandidate>, chosen: List<Int>, candidate: Int): Double {
        val artists = tracks[candidate].artistIds
        if (artists.isEmpty()) return 0.5
        val recent = chosen.takeLast(3).flatMap { tracks[it].artistIds }.toSet()
        return if (artists.any(recent::contains)) 0.25 else 1.0
    }

    private fun List<Double>.averageOrNull(): Double? = takeIf { it.isNotEmpty() }?.average()
}
