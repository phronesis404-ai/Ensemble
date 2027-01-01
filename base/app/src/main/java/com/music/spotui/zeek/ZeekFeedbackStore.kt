/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.Context
import app.myspoti.automix.SonicFeatures
import app.myspoti.automix.SonicFeedbackExample
import app.myspoti.automix.SonicTasteProfile
import app.myspoti.automix.ZeekFeedback
import com.music.spotui.data.entity.SongsModel
import org.json.JSONArray
import org.json.JSONObject

/**
 * Small, on-device Zeek preference store. No listening history or feedback is uploaded by this class.
 * Ordered JSON arrays preserve recency for cooldown relaxation and seed rotation, replacing
 * unordered SharedPreferences string sets.
 */
class ZeekFeedbackStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    fun snapshot(): ZeekFeedback = ZeekFeedback(
        likedTracks = likedTracksOrdered().toSet(),
        dislikedTracks = read(KEY_DISLIKED_TRACKS),
        likedArtists = read(KEY_LIKED_ARTISTS),
        dislikedArtists = read(KEY_DISLIKED_ARTISTS),
        likedGenres = read(KEY_LIKED_GENRES),
        dislikedGenres = read(KEY_DISLIKED_GENRES),
        sonicTaste = SonicTasteProfile.fromExamples(readSonicFeedback()),
    )

    /** Reversing a vote removes the opposite signal; voting never changes playback or queue state. */
    @Synchronized
    fun rate(song: SongsModel, liked: Boolean, genres: Set<String> = emptySet()) {
        val trackId = song.spotifyTrackId.takeIf(String::isNotBlank) ?: song.url.substringAfterLast(':').takeIf(String::isNotBlank) ?: return
        rateTrackOnly(trackId, liked)
    }

    /**
     * Legacy call shape retained for source compatibility. New votes are track-specific; metadata
     * arguments are deliberately not promoted into artist-wide or genre-wide preferences.
     */
    @Suppress("UNUSED_PARAMETER")
    @Synchronized
    fun rateTrack(trackId: String, artistIds: List<String>, liked: Boolean, genres: Set<String> = emptySet()) {
        rateTrackOnly(trackId, liked)
    }

    /**
     * A thumbs vote on a song stays song-level: it must not automatically become an artist or genre vote.
     * Broader traits are learned gradually from the cached sonic descriptors instead.
     */
    @Synchronized
    fun rateTrackOnly(trackId: String, liked: Boolean) {
        if (trackId.isBlank()) return
        val positiveTracks = readOrderedList(KEY_LIKED_TRACKS_V2, KEY_LIKED_TRACKS).toMutableList()
        val negativeTracks = read(KEY_DISLIKED_TRACKS).toMutableSet()
        if (liked) {
            positiveTracks.remove(trackId)
            positiveTracks.add(trackId)
            negativeTracks.remove(trackId)
        } else {
            negativeTracks.add(trackId)
            positiveTracks.remove(trackId)
        }
        val boundedLikes = positiveTracks.takeLast(MAX_SIGNALS)
        prefs.edit()
            .putString(KEY_LIKED_TRACKS_V2, encodeList(boundedLikes))
            .putStringSet(KEY_LIKED_TRACKS, boundedLikes.toSet())
            .putStringSet(KEY_DISLIKED_TRACKS, bounded(negativeTracks))
            .apply()
    }

    /** Store or replace this track's one explicit feature example; all state remains on-device. */
    @Synchronized
    fun recordSonicFeedback(trackId: String, liked: Boolean, features: SonicFeatures?, nowMs: Long = System.currentTimeMillis()) {
        if (trackId.isBlank()) return
        val existing = readSonicFeedback()
        val priorFeatures = existing.firstOrNull { it.trackId == trackId }?.features
        val updated = existing.filterNot { it.trackId == trackId }.toMutableList()
        val usableFeatures = features?.takeUnless { it.isEmpty } ?: priorFeatures
        if (usableFeatures != null && !usableFeatures.isEmpty) {
            updated += SonicFeedbackExample(trackId, liked, usableFeatures, nowMs)
        }
        val boundedExamples = updated.takeLast(MAX_SONIC_EXAMPLES)
        prefs.edit().putString(KEY_SONIC_FEEDBACK, encodeSonicFeedback(boundedExamples)).apply()
    }

    /** History of what Zeek surfaced (newest first with timestamps), for time-based anti-repeat cooldowns. */
    @Synchronized
    fun recordSuggested(songs: List<SongsModel>, nowMs: Long = System.currentTimeMillis()) {
        val freshIds = songs.mapNotNull { it.spotifyTrackId.takeIf(String::isNotBlank) }
        if (freshIds.isEmpty()) return
        val priorTimed = readTimedEntries(KEY_SUGGESTED_TRACKS_V2, KEY_SUGGESTED_TRACKS, nowMs)
            .filter { nowMs - it.second < SUGGESTED_TTL_MS }
            .filterNot { it.first in freshIds }
        val mergedTimed = (freshIds.distinct().map { it to nowMs } + priorTimed).take(MAX_SUGGESTED)
        val priorArtists = readOrderedList(KEY_SUGGESTED_ARTISTS_V2, KEY_SUGGESTED_ARTISTS)
        val newArtists = songs.flatMap { it.artistIds }.filter(String::isNotBlank)
        val artists = (newArtists + priorArtists).distinct().take(MAX_SUGGESTED_ARTISTS)
        prefs.edit()
            .putString(KEY_SUGGESTED_TRACKS_V2, encodeTimedEntries(mergedTimed))
            .putStringSet(KEY_SUGGESTED_TRACKS, mergedTimed.map { it.first }.toSet())
            .putString(KEY_SUGGESTED_ARTISTS_V2, encodeList(artists))
            .putStringSet(KEY_SUGGESTED_ARTISTS, artists.toSet())
            .apply()
    }

    /** Ordered newest-first so relaxing cooldowns releases the oldest suggestions first. */
    @Synchronized
    fun suggestedTrackIdsOrdered(nowMs: Long = System.currentTimeMillis()): List<String> =
        readTimedEntries(KEY_SUGGESTED_TRACKS_V2, KEY_SUGGESTED_TRACKS, nowMs)
            .filter { nowMs - it.second < SUGGESTED_TTL_MS }
            .map { it.first }

    /** Ordered oldest-first so `lastOrNull()` is always the listener's most recent like. */
    @Synchronized
    fun likedTracksOrdered(): List<String> = readOrderedList(KEY_LIKED_TRACKS_V2, KEY_LIKED_TRACKS)

    @Synchronized
    fun suggestedTrackIds(): Set<String> = suggestedTrackIdsOrdered().toSet()

    @Synchronized
    fun suggestedArtistIds(): Set<String> = readOrderedList(KEY_SUGGESTED_ARTISTS_V2, KEY_SUGGESTED_ARTISTS).toSet()

    /** Single-write bulk import preserving artists and genres even when track lists are empty. */
    @Synchronized
    fun importBulk(
        likedTracks: List<String>,
        dislikedTracks: List<String>,
        likedArtists: List<String>,
        dislikedArtists: List<String>,
        likedGenres: List<String>,
        dislikedGenres: List<String>,
    ) {
        val posTracks = (readOrderedList(KEY_LIKED_TRACKS_V2, KEY_LIKED_TRACKS) + likedTracks.filter(String::isNotBlank))
            .distinct().toMutableList()
        val negTracks = (read(KEY_DISLIKED_TRACKS) + dislikedTracks.filter(String::isNotBlank)).toMutableSet()
        posTracks.removeAll(negTracks)
        val posArtists = (read(KEY_LIKED_ARTISTS) + likedArtists.filter(String::isNotBlank)).toMutableSet()
        val negArtists = (read(KEY_DISLIKED_ARTISTS) + dislikedArtists.filter(String::isNotBlank)).toMutableSet()
        posArtists.removeAll(negArtists)
        val posGenres = (read(KEY_LIKED_GENRES) + likedGenres.map { it.trim().lowercase() }.filter(String::isNotBlank)).toMutableSet()
        val negGenres = (read(KEY_DISLIKED_GENRES) + dislikedGenres.map { it.trim().lowercase() }.filter(String::isNotBlank)).toMutableSet()
        posGenres.removeAll(negGenres)
        val boundedLikes = posTracks.takeLast(MAX_SIGNALS)
        prefs.edit()
            .putString(KEY_LIKED_TRACKS_V2, encodeList(boundedLikes))
            .putStringSet(KEY_LIKED_TRACKS, boundedLikes.toSet())
            .putStringSet(KEY_DISLIKED_TRACKS, bounded(negTracks))
            .putStringSet(KEY_LIKED_ARTISTS, bounded(posArtists))
            .putStringSet(KEY_DISLIKED_ARTISTS, bounded(negArtists))
            .putStringSet(KEY_LIKED_GENRES, bounded(posGenres))
            .putStringSet(KEY_DISLIKED_GENRES, bounded(negGenres))
            .apply()
    }

    @Synchronized
    fun removeTrack(trackId: String, liked: Boolean) {
        if (trackId.isBlank()) return
        val editor = prefs.edit()
        if (liked) {
            val updated = readOrderedList(KEY_LIKED_TRACKS_V2, KEY_LIKED_TRACKS).toMutableList().apply { remove(trackId) }
            editor.putString(KEY_LIKED_TRACKS_V2, encodeList(updated))
                .putStringSet(KEY_LIKED_TRACKS, updated.toSet())
        } else {
            val updated = read(KEY_DISLIKED_TRACKS).toMutableSet().apply { remove(trackId) }
            editor.putStringSet(KEY_DISLIKED_TRACKS, bounded(updated))
        }
        val sonic = readSonicFeedback().filterNot { it.trackId == trackId }
        editor.putString(KEY_SONIC_FEEDBACK, encodeSonicFeedback(sonic)).apply()
    }

    @Synchronized
    fun clear() { prefs.edit().clear().apply() }

    private fun read(key: String): Set<String> = prefs.getStringSet(key, emptySet()).orEmpty().toSet()
    private fun bounded(values: Set<String>): Set<String> = values.toList().takeLast(MAX_SIGNALS).toSet()

    private fun readSonicFeedback(): List<SonicFeedbackExample> = runCatching {
        val raw = prefs.getString(KEY_SONIC_FEEDBACK, null) ?: return emptyList()
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id").takeIf(String::isNotBlank) ?: continue
                val vector = item.optJSONObject("features") ?: continue
                fun value(key: String): Double? = if (!vector.has(key) || vector.isNull(key)) null else {
                    vector.optDouble(key, Double.NaN).takeIf(Double::isFinite)
                }
                val features = runCatching {
                    SonicFeatures.fromValues(SonicFeatures.DIMENSIONS.associateWith(::value))
                }.getOrNull() ?: continue
                val timestamp = item.optLong("at", 0L)
                if (!features.isEmpty && timestamp >= 0L) add(
                    SonicFeedbackExample(
                        trackId = id,
                        liked = item.optBoolean("liked"),
                        features = features,
                        timestampMs = timestamp,
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())

    private fun encodeSonicFeedback(examples: List<SonicFeedbackExample>): String {
        val array = JSONArray()
        examples.takeLast(MAX_SONIC_EXAMPLES).forEach { example ->
            val vector = JSONObject()
            example.features.values().forEach { (key, value) -> vector.put(key, value) }
            array.put(
                JSONObject()
                    .put("id", example.trackId)
                    .put("liked", example.liked)
                    .put("at", example.timestampMs)
                    .put("features", vector),
            )
        }
        return array.toString()
    }

    private fun readOrderedList(jsonKey: String, legacyKey: String): List<String> {
        val raw = prefs.getString(jsonKey, null)
        if (!raw.isNullOrBlank()) {
            return runCatching {
                val arr = JSONArray(raw)
                List(arr.length()) { arr.optString(it) }.filter(String::isNotBlank).distinct()
            }.getOrDefault(emptyList())
        }
        return read(legacyKey).toList()
    }

    private fun readTimedEntries(jsonKey: String, legacyKey: String, fallbackMs: Long): List<Pair<String, Long>> {
        val raw = prefs.getString(jsonKey, null)
        if (!raw.isNullOrBlank()) {
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id")
                        if (id.isNotBlank()) add(id to obj.optLong("at", fallbackMs))
                    }
                }
            }.getOrDefault(emptyList())
        }
        return read(legacyKey).map { it to fallbackMs }
    }

    private fun encodeList(values: List<String>): String = JSONArray(values).toString()

    private fun encodeTimedEntries(entries: List<Pair<String, Long>>): String {
        val arr = JSONArray()
        entries.forEach { (id, at) -> arr.put(JSONObject().put("id", id).put("at", at)) }
        return arr.toString()
    }

    private companion object {
        const val PREFS = "zeek_local_preferences"
        const val MAX_SIGNALS = 500
        const val MAX_SONIC_EXAMPLES = 240
        const val MAX_SUGGESTED = 96
        const val MAX_SUGGESTED_ARTISTS = 40
        const val SUGGESTED_TTL_MS = 72L * 3_600_000L
        const val KEY_LIKED_TRACKS = "liked_tracks"
        const val KEY_LIKED_TRACKS_V2 = "liked_tracks_v2"
        const val KEY_DISLIKED_TRACKS = "disliked_tracks"
        const val KEY_LIKED_ARTISTS = "liked_artists"
        const val KEY_DISLIKED_ARTISTS = "disliked_artists"
        const val KEY_LIKED_GENRES = "liked_genres"
        const val KEY_DISLIKED_GENRES = "disliked_genres"
        const val KEY_SONIC_FEEDBACK = "sonic_feedback_v1"
        const val KEY_SUGGESTED_TRACKS = "suggested_tracks"
        const val KEY_SUGGESTED_TRACKS_V2 = "suggested_tracks_v2"
        const val KEY_SUGGESTED_ARTISTS = "suggested_artists"
        const val KEY_SUGGESTED_ARTISTS_V2 = "suggested_artists_v2"
    }
}
