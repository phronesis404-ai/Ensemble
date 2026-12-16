/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.di

/**
 * Pure rule for keeping a paused track paused across queue mutations (e.g. starting DJ Mode or
 * YouRadio): re-pause only if the engine unexpectedly flips to playing before the guard window
 * expires and the user has not explicitly asked to play.
 */
internal object QueuePauseGuard {
    const val WINDOW_MS = 4_000L

    fun shouldRepause(
        guardUntilMs: Long,
        nowMs: Long,
        userIntendedPlay: Boolean,
        engineIsPaused: Boolean,
        localActive: Boolean,
    ): Boolean = !localActive && !engineIsPaused && !userIntendedPlay && nowMs < guardUntilMs
}
