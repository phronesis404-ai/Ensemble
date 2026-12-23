/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.automix

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** Normalized catalogue descriptors used for local, on-device preference learning. */
data class SonicFeatures(
    val energy: Double? = null,
    val danceability: Double? = null,
    val valence: Double? = null,
    val acousticness: Double? = null,
    val instrumentalness: Double? = null,
    val speechiness: Double? = null,
    /** Catalogue loudness in dBFS; normalized only while comparing feature vectors. */
    val loudnessDb: Double? = null,
) {
    fun values(): Map<String, Double> = buildMap {
        energy?.let { put(ENERGY, it) }
        danceability?.let { put(DANCEABILITY, it) }
        valence?.let { put(VALENCE, it) }
        acousticness?.let { put(ACOUSTICNESS, it) }
        instrumentalness?.let { put(INSTRUMENTALNESS, it) }
        speechiness?.let { put(SPEECHINESS, it) }
        loudnessDb?.let { put(LOUDNESS, ((it + 60.0) / 70.0).coerceIn(0.0, 1.0)) }
    }

    val isEmpty: Boolean get() = values().isEmpty()

    init {
        listOf(energy, danceability, valence, acousticness, instrumentalness, speechiness).forEach {
            require(it == null || (it.isFinite() && it in 0.0..1.0)) { "normalized sonic features must be in 0..1" }
        }
        require(loudnessDb == null || (loudnessDb.isFinite() && loudnessDb in -60.0..10.0)) {
            "loudness must be in -60..10 dBFS"
        }
    }

    companion object {
        const val ENERGY = "energy"
        const val DANCEABILITY = "danceability"
        const val VALENCE = "valence"
        const val ACOUSTICNESS = "acousticness"
        const val INSTRUMENTALNESS = "instrumentalness"
        const val SPEECHINESS = "speechiness"
        const val LOUDNESS = "loudness"
        val DIMENSIONS = listOf(ENERGY, DANCEABILITY, VALENCE, ACOUSTICNESS, INSTRUMENTALNESS, SPEECHINESS, LOUDNESS)

        fun fromValues(values: Map<String, Double?>): SonicFeatures = SonicFeatures(
            energy = values[ENERGY],
            danceability = values[DANCEABILITY],
            valence = values[VALENCE],
            acousticness = values[ACOUSTICNESS],
            instrumentalness = values[INSTRUMENTALNESS],
            speechiness = values[SPEECHINESS],
            loudnessDb = values[LOUDNESS]?.let { (it.coerceIn(0.0, 1.0) * 70.0) - 60.0 },
        )
    }
}

/** One explicit, track-level vote paired with only the features that were actually available. */
data class SonicFeedbackExample(
    val trackId: String,
    val liked: Boolean,
    val features: SonicFeatures,
    val timestampMs: Long,
) {
    init {
        require(trackId.isNotBlank())
        require(timestampMs >= 0L) { "feedback timestamp must not be negative" }
    }
}

data class SonicTasteMatch(val score: Double, val confidence: Double)

/**
 * A bounded, decayed profile learned from distinct explicitly rated tracks.
 * One example has deliberately low confidence; missing dimensions are never inferred.
 */
data class SonicTasteProfile private constructor(
    private val dimensions: Map<String, DimensionEvidence>,
    private val sampleWeight: Double,
) {
    private data class DimensionEvidence(
        val likedMean: Double?,
        val likedWeight: Double,
        val dislikedMean: Double?,
        val dislikedWeight: Double,
    )

    /** Weighted similarity to liked sonic traits and distance from disliked traits, both confidence-aware. */
    fun match(candidate: SonicFeatures, weightScale: Double = 1.0): SonicTasteMatch? {
        val available = candidate.values()
        if (available.isEmpty() || sampleWeight <= 0.0) return null
        var scoreTotal = 0.0
        var dimensionWeightTotal = 0.0
        var confidenceTotal = 0.0
        var dimensionsUsed = 0

        for ((name, value) in available) {
            val evidence = dimensions[name] ?: continue
            val support = evidence.likedWeight + evidence.dislikedWeight
            if (support <= 0.0) continue
            val likedFit = evidence.likedMean?.let { (1.0 - abs(value - it)).coerceIn(0.0, 1.0) }
            val dislikedFit = evidence.dislikedMean?.let { (1.0 - abs(value - it)).coerceIn(0.0, 1.0) }
            val dimensionScore = when {
                likedFit != null && dislikedFit != null -> {
                    val total = evidence.likedWeight + evidence.dislikedWeight
                    ((likedFit * evidence.likedWeight) + ((1.0 - dislikedFit) * evidence.dislikedWeight)) / total
                }
                likedFit != null -> likedFit
                dislikedFit != null -> 1.0 - dislikedFit
                else -> continue
            }
            // Four independent track examples roughly saturate confidence; a lone vote stays a soft nudge.
            val confidence = (support / (support + EVIDENCE_SMOOTHING)).coerceIn(0.0, 1.0)
            scoreTotal += dimensionScore * confidence
            dimensionWeightTotal += confidence
            confidenceTotal += confidence
            dimensionsUsed++
        }
        if (dimensionWeightTotal <= 0.0 || dimensionsUsed == 0) return null
        val coverageConfidence = (sampleWeight / (sampleWeight + EVIDENCE_SMOOTHING)).coerceIn(0.0, 1.0)
        val averageFeatureConfidence = confidenceTotal / dimensionsUsed
        val confidence = (coverageConfidence * averageFeatureConfidence * weightScale.coerceIn(0.0, 1.0)).coerceIn(0.0, 1.0)
        return SonicTasteMatch((scoreTotal / dimensionWeightTotal).coerceIn(0.0, 1.0), confidence)
    }

    companion object {
        private const val HALF_LIFE_MS = 90.0 * 24.0 * 60.0 * 60.0 * 1000.0
        private const val MAX_AGE_MS = 365L * 24L * 60L * 60L * 1000L
        private const val EVIDENCE_SMOOTHING = 4.0

        fun fromExamples(examples: List<SonicFeedbackExample>, nowMs: Long = System.currentTimeMillis()): SonicTasteProfile {
            data class Accumulator(var sum: Double = 0.0, var weight: Double = 0.0)
            class PairAccumulator {
                val liked = Accumulator()
                val disliked = Accumulator()
            }

            val byDimension = SonicFeatures.DIMENSIONS.associateWith { PairAccumulator() }
            var totalSampleWeight = 0.0
            examples.asSequence()
                .filter { it.trackId.isNotBlank() && !it.features.isEmpty }
                .distinctBy { it.trackId }
                .forEach { example ->
                    val ageMs = (nowMs - example.timestampMs).coerceAtLeast(0L)
                    if (ageMs > MAX_AGE_MS) return@forEach
                    val recencyWeight = exp(-ln(2.0) * ageMs / HALF_LIFE_MS)
                    totalSampleWeight += recencyWeight
                    val values = example.features.values()
                    for ((name, value) in values) {
                        val acc = byDimension[name] ?: continue
                        val target = if (example.liked) acc.liked else acc.disliked
                        target.sum += value * recencyWeight
                        target.weight += recencyWeight
                    }
                }

            val dimensions = byDimension.mapNotNull { (name, pair) ->
                if (pair.liked.weight + pair.disliked.weight <= 0.0) return@mapNotNull null
                name to DimensionEvidence(
                    likedMean = pair.liked.takeIf { it.weight > 0.0 }?.let { it.sum / it.weight },
                    likedWeight = pair.liked.weight,
                    dislikedMean = pair.disliked.takeIf { it.weight > 0.0 }?.let { it.sum / it.weight },
                    dislikedWeight = pair.disliked.weight,
                )
            }.toMap()
            return SonicTasteProfile(dimensions, totalSampleWeight)
        }

        fun empty(): SonicTasteProfile = SonicTasteProfile(emptyMap(), 0.0)
    }
}
