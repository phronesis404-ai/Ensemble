/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import app.myspoti.automix.DjTrackCandidate

internal const val MAX_PER_ARTIST = 2
internal const val MIN_TEMPO_MATCHES = 2

/**
 * What the planner may choose from at one step of a set. Two refinements, each relaxed rather than
 * allowed to empty the pool:
 *  1. an artist already used [MAX_PER_ARTIST] times is left out, so one artist's radio cannot fill
 *     the queue;
 *  2. with tempo matching on and a known tempo for [previous], tracks outside the chosen BPM range
 *     (half and double time counted) are left out, as the DJ Mode extension did. Tracks with no
 *     known tempo stay in and are ranked on their other signals.
 *
 * Shared by the Zeek screen's set builder and the background queue refiller, so both behave alike.
 */
internal fun djPool(
    candidates: List<DjTrackCandidate>,
    previous: DjTrackCandidate,
    artistUse: Map<String, Int>,
): List<DjTrackCandidate> = djPool(
    candidates = candidates,
    previous = previous,
    artistUse = artistUse,
    tempoEnabled = ZeekTempoPrefs.enabled,
    range = ZeekTempoPrefs.tempoRange,
    halfDouble = ZeekTempoPrefs.halfDouble,
)

/** Pure, testable variant of [djPool] with explicit tempo settings. */
internal fun djPool(
    candidates: List<DjTrackCandidate>,
    previous: DjTrackCandidate,
    artistUse: Map<String, Int>,
    tempoEnabled: Boolean,
    range: TempoRange,
    halfDouble: Boolean,
): List<DjTrackCandidate> {
    val varied = candidates.filter { c -> c.artistIds.none { (artistUse[it] ?: 0) >= MAX_PER_ARTIST } }
        .takeIf { it.isNotEmpty() } ?: candidates
    val from = previous.tempo
    if (!tempoEnabled || from == null) return varied
    val inRange = varied.filter { c -> c.tempo?.let { range.accepts(from, it, halfDouble) } == true }
    if (inRange.size < MIN_TEMPO_MATCHES) return varied
    return varied.filter { c ->
        val tempo = c.tempo
        tempo == null || range.accepts(from, tempo, halfDouble)
    }
}

/**
 * Pure helper for consistent Mix It Up freshness:
 *  1. prefer tracks neither suggested before nor shown in the immediately preceding mix(es);
 *  2. if fewer than [targetSize] remain, relax older suggestion history while still avoiding [previousMixIds];
 *  3. only backfill from [previousMixIds] when the pool would otherwise fall short of [targetSize].
 */
internal fun <T> chooseMixPool(
    basePool: List<T>,
    idOf: (T) -> String,
    softExclude: Set<String>,
    previousMixIds: Set<String>,
    targetSize: Int,
): List<T> {
    val wanted = targetSize.coerceAtLeast(1)
    val tier1 = basePool.filter { val id = idOf(it); id !in softExclude && id !in previousMixIds }
    if (tier1.size >= wanted) return tier1
    val result = tier1.toMutableList()
    val seen = result.mapTo(HashSet(), idOf)
    for (item in basePool) {
        val id = idOf(item)
        if (id !in previousMixIds && seen.add(id)) result += item
    }
    if (result.size >= wanted) return result
    for (item in basePool) {
        val id = idOf(item)
        if (seen.add(id)) result += item
    }
    return result
}

/**
 * Pure helper: on Mix It Up taps ([mixRound] > 0), rotate the opening pick among the top 3
 * highest-scoring matches so consecutive mixes feel fresh even when the radio pool is small.
 */
internal fun pickMixRankIndex(size: Int, position: Int, mixRound: Int): Int {
    if (mixRound <= 0 || size <= 1 || position > 0) return 0
    return Math.floorMod(mixRound, minOf(3, size))
}
