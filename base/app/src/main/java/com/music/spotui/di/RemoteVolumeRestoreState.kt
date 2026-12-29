/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.di

/** Pure state for a temporary remote-volume duck. The saved value is the user's actual remote
 * volume, not a default; generation tokens make stale asynchronous writes harmless. */
internal class RemoteVolumeRestoreState {
    data class Token internal constructor(val generation: Long)

    private var generation = 0L
    private var saved: Double? = null // -1.0 reserves an in-flight read
    private var restoreRequested = false

    @Synchronized
    fun begin(): Token? {
        if (saved != null && !restoreRequested) return null
        generation += 1
        restoreRequested = false
        if (saved == null) saved = READING
        return Token(generation)
    }

    @Synchronized
    fun savedVolume(token: Token): Double? =
        token.takeIf { it.generation == generation }?.let { saved?.takeIf(::validVolume) }

    /** Saves the original value once. False means this event became stale or its lease is ending. */
    @Synchronized
    fun capture(token: Token, volume: Double): Boolean {
        if (token.generation != generation || !validVolume(volume)) return false
        if (restoreRequested) {
            if (saved == READING) saved = volume
            return false
        }
        if (saved == null || saved == READING) saved = volume
        return saved != null
    }

    @Synchronized
    fun requestRestore(): Token? {
        if (saved == null) return null
        restoreRequested = true
        return Token(generation)
    }

    @Synchronized
    fun restoreVolume(token: Token): Double? =
        token.takeIf { it.generation == generation && restoreRequested }
            ?.let { saved?.takeIf(::validVolume) }

    /** A user-directed volume change supersedes any pending duck write or restoration. */
    @Synchronized
    fun invalidate() {
        generation += 1
        saved = null
        restoreRequested = false
    }

    @Synchronized
    fun isCurrent(token: Token): Boolean = token.generation == generation

    @Synchronized
    fun finishRestore(token: Token) {
        if (token.generation == generation && restoreRequested) {
            saved = null
            restoreRequested = false
        }
    }

    private fun validVolume(value: Double): Boolean = value.isFinite() && value in 0.0..1.0

    private companion object { const val READING = -1.0 }
}
