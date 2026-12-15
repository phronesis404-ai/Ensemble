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
