/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Graph
import app.myspoti.automix.AlbumReferenceMode
import app.myspoti.automix.DjAlbumReference
import app.myspoti.automix.DjTrackCandidate
import app.myspoti.automix.DjTrackSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
data class SavedZeekAlbumReference(
    val albumId: String,
    val title: String,
    val artist: String,
    val mode: String,
    val tracks: List<SongsModel>,
) {
    val referenceMode: AlbumReferenceMode
        get() = runCatching { AlbumReferenceMode.valueOf(mode) }.getOrDefault(AlbumReferenceMode.DISCOVERY)
}

/** Locally stored ordered album reference. The album remains a guide; it never replaces the queue. */
object ZeekAlbumReference {
    private const val PREFS = "zeek_album_reference"
    private const val KEY = "active_reference_v1"
    private val json = Json { ignoreUnknownKeys = true }
    private val store get() = Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun read(): SavedZeekAlbumReference? = runCatching {
        store.getString(KEY, null)?.let { json.decodeFromString<SavedZeekAlbumReference>(it) }
    }.getOrNull()?.takeIf { it.albumId.isNotBlank() && it.tracks.isNotEmpty() }

    var current by mutableStateOf(read())
        private set

    fun set(context: Context, album: ContextPageModel, mode: AlbumReferenceMode) {
        require(album.type == "album" && album.uri.isNotBlank())
        val tracks = album.tracks.filter { it.playable && it.spotifyTrackId.isNotBlank() }.take(120)
        require(tracks.isNotEmpty()) { "This album has no playable tracks." }
        val id = album.uri.substringAfterLast(':').ifBlank { album.uri }
        val saved = SavedZeekAlbumReference(id, album.name, album.ownerName, mode.name, tracks)
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json.encodeToString(saved)).apply()
        current = saved
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        current = null
    }

    fun plannerReference(): DjAlbumReference? {
        val saved = current ?: return null
        val mode = saved.referenceMode
        val tracks = saved.tracks.mapNotNull { song ->
            val id = song.spotifyTrackId.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val audio = ZeekTempo.cachedFeatures(id)
            DjTrackCandidate(
                id = id,
                title = song.title,
                artist = song.singer,
                source = DjTrackSource.SPOTIFY_STREAM,
                artistIds = song.artistIds.toSet(),
                album = song.album,
                externalBpm = audio?.bpm,
                externalBpmSource = audio?.takeIf { it.bpm != null }?.source,
                externalEnergy = audio?.energy,
                externalKey = audio?.key,
                externalDanceability = audio?.danceability,
                externalValence = audio?.valence,
                externalAcousticness = audio?.acousticness,
                externalInstrumentalness = audio?.instrumentalness,
                externalSpeechiness = audio?.speechiness,
                externalLoudnessDb = audio?.loudness,
                externalFeaturesSource = audio?.source,
            )
        }
        return tracks.takeIf { it.isNotEmpty() }?.let { DjAlbumReference(saved.albumId, saved.title, it, mode) }
    }
}
