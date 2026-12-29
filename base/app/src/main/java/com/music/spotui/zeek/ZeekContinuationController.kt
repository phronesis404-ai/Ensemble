/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import app.myspoti.automix.AlbumReferenceMode
import app.myspoti.automix.DjAlbumReference
import app.myspoti.automix.DjPlaylistReference
import app.myspoti.automix.DjSetPlanner
import app.myspoti.automix.DjTrackCandidate
import app.myspoti.automix.DjTrackSource
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** Analyze the selected collection, select a context-aware continuation, and append it without
 * replacing the source context or the user's current queue. */
object ZeekContinuationController {
    private const val PREFS = "zeek_continuations"
    private const val KEY = "generated_v1"
    private const val MAX_RECOMMENDATIONS = 8
    private const val PROFILE_SAMPLE_SIZE = 96
    private const val FEATURE_BATCH_SIZE = 40
    private const val FEATURE_PREFETCH_BUDGET_MS = 3_000L
    private val generationMutex = Mutex()
    private val operationInFlight = AtomicBoolean(false)
    private val generatedByContext = mutableMapOf<String, List<String>>().apply { putAll(readSaved()) }
    val busyContext = mutableStateOf("")

    fun generatedCount(contextUri: String): Int = synchronized(generatedByContext) { generatedByContext[contextUri]?.size ?: 0 }

    /** Re-running replaces only the prior Zeek-generated queue entries for this same collection. */
    fun generate(context: Context, page: ContextPageModel) {
        val appContext = context.applicationContext
        if (page.type != "album" && page.type != "playlist") return
        if (page.type == "playlist" && !page.complete) {
            Toast.makeText(appContext, "Wait for the full playlist to load before analyzing it.", Toast.LENGTH_LONG).show()
            return
        }
        if (page.tracks.isEmpty()) {
            Toast.makeText(appContext, "This collection has no playable tracks to analyze.", Toast.LENGTH_LONG).show()
            return
        }
        if (!SongPlayer.isPlayingContext(page.uri)) {
            Toast.makeText(appContext, "Start this album or playlist first; Zeek will append its continuation after the original tracks.", Toast.LENGTH_LONG).show()
            return
        }
        if (!operationInFlight.compareAndSet(false, true)) return
        app.myspoti.host.android.MyspotiRuntime.scope.launch {
            generationMutex.withLock {
                busyContext.value = page.uri
                try {
                    generateLocked(appContext, page)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Toast.makeText(appContext, failure.message ?: "Zeek couldn't build a continuation.", Toast.LENGTH_LONG).show()
                } finally {
                    busyContext.value = ""
                    operationInFlight.set(false)
                }
            }
        }
    }

    fun clear(context: Context, contextUri: String) {
        val appContext = context.applicationContext
        if (!operationInFlight.compareAndSet(false, true)) return
        app.myspoti.host.android.MyspotiRuntime.scope.launch {
            generationMutex.withLock {
                busyContext.value = contextUri
                try {
                    val ids = synchronized(generatedByContext) { generatedByContext[contextUri].orEmpty() }
                    if (ids.isEmpty()) {
                        Toast.makeText(appContext, "No Zeek continuation is queued for this collection.", Toast.LENGTH_SHORT).show()
                        return@withLock
                    }
                    SongPlayer.removeQueuedTracks(ids.toSet())
                    synchronized(generatedByContext) { generatedByContext.remove(contextUri) }
                    persistGenerated()
                    Toast.makeText(appContext, "Cleared Zeek's queued continuation tracks.", Toast.LENGTH_SHORT).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Toast.makeText(appContext, failure.message ?: "Could not clear Zeek's continuation.", Toast.LENGTH_LONG).show()
                } finally {
                    busyContext.value = ""
                    operationInFlight.set(false)
                }
            }
        }
    }

    private suspend fun generateLocked(context: Context, page: ContextPageModel) {
        val source = withContext(Dispatchers.Default) {
            page.tracks.filter { it.playable && it.spotifyTrackId.matches(SPOTIFY_ID) }
                .distinctBy { it.spotifyTrackId }
        }
        require(source.isNotEmpty()) { "This collection has no available Spotify tracks." }
        val sourceIds = source.mapTo(linkedSetOf()) { it.spotifyTrackId }
        val previousGenerated = synchronized(generatedByContext) { generatedByContext[page.uri].orEmpty() }

        // The collection's original order is the source of truth. Feature requests are sampled
        // across long playlists and reserve a contiguous ending window for continuation analysis.
        val profileSongs = orderedSample(source, PROFILE_SAMPLE_SIZE, tail = 12)
        val featureSongs = orderedSample(source, FEATURE_BATCH_SIZE, tail = 10)
        if (ZeekTempoPrefs.enabled) {
            try {
                ZeekTempo.prefetchFeatures(featureSongs.map { it.spotifyTrackId }, FEATURE_PREFETCH_BUDGET_MS)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Features are enrichment only; the collection's track order and available metadata remain usable.
            }
        }
        val guideCandidates = withContext(Dispatchers.Default) { profileSongs.map(::candidateOf) }
        val closingSong = source.last()
        val closingCandidate = withContext(Dispatchers.Default) { candidateOf(closingSong) }
        val closingGenres = source.takeLast(12).flatMap { ZeekSetStore.genresFor(it.spotifyTrackId) }.toSet()
        val olderArtists = ZeekFeedbackStore(context).suggestedArtistIds()

        val liveQueue = SongPlayer.engineQueue.value
        val alreadyQueued = (liveQueue.queued + liveQueue.nextUp).mapNotNullTo(linkedSetOf()) {
            it.song.spotifyTrackId.takeIf { id -> id.matches(SPOTIFY_ID) }
        }
        val excluded = sourceIds + alreadyQueued + liveQueue.current?.spotifyTrackId.orEmpty().takeIf { it.matches(SPOTIFY_ID) }.orEmpty()
        val discoveries = ZeekDiscovery.discover(
            trackId = closingSong.spotifyTrackId,
            artistIds = closingSong.artistIds,
            mixRound = 1,
            extraSeedTrackIds = emptyList(),
            excludeIds = excluded,
            discoveryBias = 0.14,
            focusGenres = closingGenres,
        ).distinctBy { it.song.spotifyTrackId }
        require(discoveries.isNotEmpty()) { "Zeek couldn't find playable tracks beyond this collection. Try again when online." }

        // Re-read the queue after network discovery: manual additions made while analysis ran win.
        val queueAfterScan = SongPlayer.engineQueue.value
        val queueNow = (queueAfterScan.queued + queueAfterScan.nextUp).mapNotNullTo(linkedSetOf()) {
            it.song.spotifyTrackId.takeIf { id -> id.matches(SPOTIFY_ID) }
        }
        val blocked = sourceIds + queueNow + queueAfterScan.current?.spotifyTrackId.orEmpty().takeIf { it.matches(SPOTIFY_ID) }.orEmpty()
        val remaining = discoveries.filter { it.song.spotifyTrackId !in blocked }.toMutableList()
        val chosen = mutableListOf<ZeekDiscovery.Candidate>()
        val chosenIds = linkedSetOf<String>()
        val artistUse = closingCandidate.artistIds.toMutableSet()
        val recentEnergy = mutableListOf<Double>()
        closingCandidate.effectiveEnergy?.let(recentEnergy::add)
        var previous = closingCandidate
        val albumGuide = if (page.type == "album") {
            DjAlbumReference(
                albumId = page.uri.substringAfterLast(':'),
                title = page.name,
                tracks = guideCandidates,
                mode = AlbumReferenceMode.PRIMARY,
                anchorIndex = guideCandidates.lastIndex,
            )
        } else null
        val playlistGuide = if (page.type == "playlist") {
            DjPlaylistReference(
                playlistId = page.uri.substringAfterLast(':'),
                title = page.name,
                tracks = guideCandidates,
                closingTrackCount = 12.coerceAtMost(guideCandidates.size),
            )
        } else null

        repeat(MAX_RECOMMENDATIONS) { position ->
            if (remaining.isEmpty()) return@repeat
            val candidateSnapshot = remaining.toList()
            val candidates = withContext(Dispatchers.Default) { candidateSnapshot.map { it.toPlannerCandidate() } }
            val alreadyPlayedNow = blocked + chosenIds
            val recentEnergyNow = recentEnergy.toList()
            val recentArtistsNow = artistUse.toSet()
            val picked = withContext(Dispatchers.Default) {
                DjSetPlanner.rankNext(
                    current = previous,
                    candidates = candidates,
                    vibe = ZeekSetStore.vibe.value,
                    alreadyPlayed = alreadyPlayedNow,
                    recentEnergy = recentEnergyNow,
                    recentArtistIds = recentArtistsNow,
                    olderArtistIds = olderArtists,
                    feedback = ZeekSetStore.feedback.value,
                    mixItUp = true,
                    modeProgress = (position + 1.0) / MAX_RECOMMENDATIONS,
                    allowHalfDouble = ZeekTempoPrefs.halfDouble,
                    discoveryBias = 0.14,
                    jitter = 0.01,
                    random = kotlin.random.Random(page.uri.hashCode().toLong() + position),
                    albumReference = albumGuide,
                    albumProgress = 1.0,
                    playlistReference = playlistGuide,
                ).firstOrNull()
            } ?: return@repeat
            val row = remaining.firstOrNull { it.song.spotifyTrackId == picked.track.id } ?: return@repeat
            chosen += row
            chosenIds += row.song.spotifyTrackId
            row.song.artistIds.forEach(artistUse::add)
            picked.track.effectiveEnergy?.let(recentEnergy::add)
            previous = picked.track
            remaining.removeAll { it.song.spotifyTrackId == picked.track.id }
        }
        require(chosen.isNotEmpty()) { "Zeek found candidates, but none fit the available musical metadata." }

        // One final ID check immediately before the shared append API. Never replace the source
        // context, and never reinsert album/playlist tracks or rows the user queued during analysis.
        val finalQueue = SongPlayer.engineQueue.value
        val finalBlocked = sourceIds + (finalQueue.queued + finalQueue.nextUp).mapNotNull { it.song.spotifyTrackId.takeIf { id -> id.matches(SPOTIFY_ID) } }
        val append = chosen.map { it.song }.filter { it.spotifyTrackId !in finalBlocked }.distinctBy { it.spotifyTrackId }
        require(append.isNotEmpty()) { "The queue changed during analysis; no duplicate tracks were added." }
        val actuallyAddedIds = linkedSetOf<String>()
        val inserted = withTimeoutOrNull(25_000L) {
            kotlinx.coroutines.suspendCancellableCoroutine<Int> { continuation ->
                SongPlayer.queueSongs(
                    append,
                    next = false,
                    excludeTrackIds = finalBlocked,
                    onQueuedTrackIds = { actuallyAddedIds += it },
                ) { count ->
                    if (continuation.isActive) continuation.resume(count) {}
                }
            }
        } ?: 0
        require(inserted > 0) { "The continuation could not be added to the queue." }
        if (previousGenerated.isNotEmpty()) SongPlayer.removeQueuedTracks(previousGenerated.toSet())
        synchronized(generatedByContext) { generatedByContext[page.uri] = actuallyAddedIds.toList() }
        persistGenerated()
        Toast.makeText(context, "Zeek added $inserted tracks after ${page.name}.", Toast.LENGTH_LONG).show()
    }

    private fun candidateOf(song: SongsModel): DjTrackCandidate {
        val id = song.spotifyTrackId
        val audio = ZeekTempo.cachedFeatures(id)
        val tempo = ZeekTempo.cachedTempo(id, song.title, song.singer)
        return DjTrackCandidate(
            id = id,
            title = song.title,
            artist = song.singer,
            source = DjTrackSource.SPOTIFY_STREAM,
            artistIds = song.artistIds.toSet(),
            genres = ZeekSetStore.genresFor(id),
            externalBpm = audio?.bpm ?: tempo?.bpm,
            externalBpmSource = audio?.takeIf { it.bpm != null }?.source ?: tempo?.source,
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

    private fun ZeekDiscovery.Candidate.toPlannerCandidate(): DjTrackCandidate {
        val audio = features ?: ZeekTempo.cachedFeatures(song.spotifyTrackId)
        return DjTrackCandidate(
            id = song.spotifyTrackId,
            title = song.title,
            artist = song.singer,
            source = DjTrackSource.SPOTIFY_STREAM,
            artistIds = song.artistIds.toSet(),
            genres = genres,
            artistAffinity = artistAffinity,
            externalBpm = audio?.bpm ?: tempo?.bpm,
            externalBpmSource = audio?.takeIf { it.bpm != null }?.source ?: tempo?.source,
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

    /** Stratified ordered sample plus an exact contiguous tail; all short lists stay intact. */
    internal fun orderedSample(input: List<SongsModel>, limit: Int, tail: Int): List<SongsModel> =
        DjPlaylistReference.sampleIndices(input.size, limit, tail).map(input::get)

    private fun readSaved(): Map<String, List<String>> = runCatching {
        val raw = Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyMap()
        val json = JSONObject(raw)
        buildMap {
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val array = json.optJSONArray(key) ?: continue
                put(key, List(array.length()) { array.optString(it) }.filter(String::isNotBlank).distinct())
            }
        }
    }.getOrDefault(emptyMap())

    private fun persistGenerated() {
        val json = JSONObject()
        synchronized(generatedByContext) {
            generatedByContext.entries.toList().takeLast(8).forEach { (uri, ids) -> json.put(uri, JSONArray(ids.take(MAX_RECOMMENDATIONS))) }
        }
        Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json.toString()).apply()
    }

    private val SPOTIFY_ID = Regex("[A-Za-z0-9]{22}")
}
