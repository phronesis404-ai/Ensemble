/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.MixedPlaylistQueue
import com.music.spotui.di.SongPlayer

/** Routes generated monthly playlists through the established mixed-source queue. */
object EnsemblePlaylistPlayback {
    fun play(playlist: LocalPlaylist, index: Int = 0, shuffle: Boolean = false) {
        if (!playlist.isMonthlyMix) {
            val tracks = playlist.items.map { it.toTrack() }
            if (tracks.isNotEmpty()) {
                SongPlayer.stopAutoModes()
                LocalPlayer.play(tracks, index.coerceIn(0, tracks.lastIndex), shuffle, context = playlist.name, continues = true)
            }
            return
        }
        val songs = playlist.items.mapNotNull { it.toSongModel() }
        if (songs.isEmpty()) return
        val safeIndex = index.coerceIn(0, songs.lastIndex)
        SongPlayer.stopAutoModes()
        MixedPlaylistQueue.start(
            tracks = songs,
            picked = songs[safeIndex],
            shuffle = shuffle,
            contextName = playlist.name,
            contextUri = "ensemble:monthly-mix:${playlist.generatedMonth}",
        )
    }
}
