/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.Context
import androidx.compose.runtime.snapshotFlow
import app.myspoti.automix.DjTrackCandidate
import app.myspoti.automix.DjTrackSource
import app.myspoti.automix.DjSetPlanner
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.local.ListenHistory
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** App-lifetime queue watcher: it continues while the Zeek page is off screen. */
object ZeekDjReplenisher {
    private data class ReplenishTick(
        val queue: SongPlayer.EngineQueue,
        val active: Boolean,
        val localActive: Boolean,
        val busy: Boolean,
    )

    private val refillLock = Mutex()
    @Volatile private var started = false
    @Volatile private var lastAnnouncedTrackId = ""
    @Volatile private var lastAnnouncedUri = ""
    @Volatile private var lastAnnouncedBpm: Int? = null
    @Volatile private var lastUnresolvedUri = ""
    @Volatile private var lastRefillFailTrack = ""
    @Volatile private var lastRefillFailAtMs = 0L
    @Volatile private var lastRebuildFailTrack = ""
    @Volatile private var lastRebuildFailAtMs = 0L

    fun start(context: Context) {
        ZeekSetStore.init(context)
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                snapshotFlow {
                    ReplenishTick(
                        queue = SongPlayer.engineQueue.value,
                        active = ZeekSetStore.active.value,
                        localActive = LocalPlayer.active.value,
                        busy = ZeekSetActions.building.value || ZeekSetActions.queuing.value,
                    )
                }.collect { (queue, active, localActive, busy) ->
                        if (!active) {
                            lastAnnouncedTrackId = ""
                            lastAnnouncedUri = ""
                            lastAnnouncedBpm = null
                            lastUnresolvedUri = ""
                            lastRefillFailTrack = ""
                            lastRefillFailAtMs = 0L
                            lastRebuildFailTrack = ""
                            lastRebuildFailAtMs = 0L
                            return@collect
                        }
                        val local = if (localActive) LocalPlayer.current() else null
                        if (local?.isRadio == true) return@collect
                        val currentSong = queue.current
                        val currentId = ZeekSetActions.resolveCurrentSpotifyId(
                            localActive = localActive && local != null,
                            localSpotifyId = local?.let(LocalPlayer::spotifyIdOf),
                            engineTrackId = currentSong?.spotifyTrackId,
                        )
                        val rawUri = local?.uri?.toString() ?: currentSong?.url.orEmpty()
                        val trackKey = currentId.ifBlank { rawUri }
                        if (currentId.isNotBlank()) {
                            lastUnresolvedUri = ""
                            ZeekSetStore.recordPlayedTrackForArc(currentId)
                        }
                        val sameResolvedPhysicalTrack = rawUri.isNotBlank() && rawUri == lastAnnouncedUri
                        if (trackKey.isNotBlank() && trackKey != lastAnnouncedTrackId && currentSong != null) {
                            val nextBpm = if (currentId.isNotBlank()) {
                                ZeekTempo.cachedTempo(currentId, currentSong.title, currentSong.singer)?.bpm?.toInt()
                            } else null
                            val prevBpm = lastAnnouncedBpm
                            lastAnnouncedTrackId = trackKey
                            lastAnnouncedUri = rawUri
                            lastAnnouncedBpm = nextBpm
                            // Don't double-announce when an Offline file silently upgrades from local URI -> Spotify ID.
                            if (!sameResolvedPhysicalTrack) {
                                app.ensemble.zeekvoice.ZeekSpeechController.peek()?.speakEvent(
                                    app.ensemble.zeekvoice.CommentaryContext(
                                        trigger = app.ensemble.zeekvoice.CommentaryTrigger.TRACK_START,
                                        trackTitle = currentSong.title,
                                        artistName = currentSong.singer,
                                        vibeName = CustomVibeStore.activeCustomVibe()?.displayName ?: ZeekSetStore.vibe.value.displayName,
                                        bpm = nextBpm,
                                        previousBpm = prevBpm,
                                        isPaused = !SongPlayer.isPlaying(),
                                    ),
                                )
                            }
                        }
                        // User picked a song outside the current DJ queue: automatically fetch and queue a fresh 8-track set.
                        if (currentId.isNotBlank() && ZeekSetStore.shouldAutoRebuildForTrack(currentId)) {
                            val rebuildCoolingDown = currentId == lastRebuildFailTrack &&
                                System.currentTimeMillis() - lastRebuildFailAtMs < REFILL_FAIL_COOLDOWN_MS
                            if (!rebuildCoolingDown && !busy) {
                                ZeekSetActions.rebuildForTrack(
                                    context = context.applicationContext,
                                    expectedTrackId = currentId,
                                ) { ok ->
                                    if (ok) {
                                        lastRebuildFailTrack = ""
                                        lastRebuildFailAtMs = 0L
                                        lastRefillFailTrack = ""
                                        lastRefillFailAtMs = 0L
                                    } else {
                                        lastRebuildFailTrack = currentId
                                        lastRebuildFailAtMs = System.currentTimeMillis()
                                    }
                                }
                            }
                            return@collect
                        }
                        val upcoming = ZeekSetActions.upcomingDjCount(
                            standalone = ZeekSetStore.standaloneContext.value,
                            queuedCount = queue.queued.size,
                            nextUpCount = queue.nextUp.size,
                        )
                        val needsSeedResolution = currentId.isBlank() && local != null && !local.speech && local.uri.toString() != lastUnresolvedUri
                        val coolingDown = currentId.isNotBlank() &&
                            currentId == lastRefillFailTrack &&
                            System.currentTimeMillis() - lastRefillFailAtMs < REFILL_FAIL_COOLDOWN_MS
                        if (!coolingDown && upcoming < ZeekSetStore.MAX_SET_SIZE && (needsSeedResolution || (currentId.isNotBlank() && ZeekSetStore.shouldRefillForTrack(currentId)))) {
                            refillLock.withLock { refill(context.applicationContext) }
                        }
                    }
            }
        }
    }

    private suspend fun refill(context: Context) {
        if (!ZeekSetStore.active.value) return
        val localActive = LocalPlayer.active.value
        val local = if (localActive) LocalPlayer.current() else null
        if (local?.isRadio == true) return
        val initial = SongPlayer.engineQueue.value
        val upcoming = ZeekSetActions.upcomingDjCount(
            standalone = ZeekSetStore.standaloneContext.value,
            queuedCount = initial.queued.size,
            nextUpCount = initial.nextUp.size,
        )
        if (upcoming >= ZeekSetStore.MAX_SET_SIZE) return
        val current = initial.current ?: return
        var currentId = ZeekSetActions.resolveCurrentSpotifyId(
            localActive = localActive && local != null,
            localSpotifyId = local?.let(LocalPlayer::spotifyIdOf),
            engineTrackId = current.spotifyTrackId,
        )
        var currentArtistIds = current.artistIds
        if (currentId.isBlank() && local != null && !local.speech) {
            val resolved = com.music.spotui.data.local.TrackIdentityResolver.resolve(context, local)
            if (resolved != null) {
                currentId = resolved.spotifyTrackId
                if (currentArtistIds.isEmpty()) currentArtistIds = resolved.artistIds
                withContext(Dispatchers.Main) {
                    if (LocalPlayer.current()?.id == local.id) LocalPlayer.refreshPublishedState()
                }
            } else {
                lastUnresolvedUri = local.uri.toString()
            }
        }
        if (!currentId.matches(SPOTIFY_ID)) return
        if (!ZeekSetStore.shouldRefillForTrack(currentId)) return
        val queuedIds = (initial.queued + initial.nextUp).mapTo(hashSetOf()) { it.song.spotifyTrackId }
        val recentIds = ListenHistory.all().takeLast(120).mapNotNull { listen ->
            val key = listen.key
            when {
                key.startsWith("spotify:track:") -> key.removePrefix("spotify:track:").substringBefore('|')
                key.matches(SPOTIFY_ID) -> key
                else -> null
            }
        }.toSet()
        val excluded = queuedIds + ZeekSetStore.sessionTrackIds() + recentIds + ZeekSetStore.feedback.value.dislikedTracks + currentId

        // Re-discover from the same Zeek source and score with the active planner/vibe. Appending
        // is deliberately one track at a time and never clears or reorders the queue.
        val picked = try {
            withContext(Dispatchers.IO) {
                val useExternalTempo = ZeekTempoPrefs.enabled
                val allowHalfDouble = ZeekTempoPrefs.halfDouble
                val currentTempo = if (useExternalTempo) {
                    ZeekTempo.lookup(current.title, ZeekTempo.leadArtist(current.singer), trackId = currentId)
                } else null
                val queuedArtistUse = HashMap<String, Int>()
                (initial.queued + initial.nextUp).forEach { item ->
                    item.song.artistIds.forEach { queuedArtistUse[it] = (queuedArtistUse[it] ?: 0) + 1 }
                }
                val olderArtists = ZeekFeedbackStore(context).suggestedArtistIds()
                val extraSeeds = ZeekSetStore.feedback.value.likedTracks
                    .lastOrNull { it != currentId && it.matches(SPOTIFY_ID) }
                    ?.let(::listOf)
                    .orEmpty()
                val baseRound = ZeekSetStore.nextDiscoveryRound()
                repeat(MAX_DISCOVERY_ROUNDS) { offset ->
                    val round = baseRound + offset
                    val found = ZeekDiscovery.discover(currentId, currentArtistIds, round, extraSeedTrackIds = extraSeeds)
                    val candidates = found.asSequence()
                        .filter { it.song.playable && it.song.spotifyTrackId.matches(SPOTIFY_ID) && it.song.spotifyTrackId !in excluded }
                        .distinctBy { it.song.spotifyTrackId }
                        .map { candidate ->
                            val feats = candidate.features.takeIf { useExternalTempo }
                            candidate.song to DjTrackCandidate(
                                id = candidate.song.spotifyTrackId,
                                title = candidate.song.title,
                                artist = candidate.song.singer,
                                source = DjTrackSource.SPOTIFY_STREAM,
                                artistIds = candidate.song.artistIds.toSet(),
                                genres = candidate.genres,
                                artistAffinity = candidate.artistAffinity,
                                externalBpm = candidate.tempo?.bpm?.takeIf { useExternalTempo },
                                externalBpmSource = candidate.tempo?.source?.takeIf { useExternalTempo },
                                album = candidate.song.album,
                                externalEnergy = feats?.energy,
                                externalKey = feats?.key,
                                externalDanceability = feats?.danceability,
                                externalValence = feats?.valence,
                                externalAcousticness = feats?.acousticness,
                                externalFeaturesSource = feats?.source,
                            )
                        }.toList()
                    if (candidates.isNotEmpty()) {
                        val currentFeats = ZeekTempo.cachedFeatures(currentId).takeIf { useExternalTempo }
                        val currentCandidate = DjTrackCandidate(
                            id = currentId,
                            title = current.title,
                            artist = current.singer,
                            source = DjTrackSource.SPOTIFY_STREAM,
                            artistIds = currentArtistIds.toSet(),
                            genres = ZeekSetStore.genresFor(currentId),
                            externalBpm = currentTempo?.bpm?.takeIf { useExternalTempo },
                            externalBpmSource = currentTempo?.source?.takeIf { useExternalTempo },
                            album = current.album,
                            externalEnergy = currentFeats?.energy,
                            externalKey = currentFeats?.key,
                            externalDanceability = currentFeats?.danceability,
                            externalValence = currentFeats?.valence,
                            externalAcousticness = currentFeats?.acousticness,
                            externalFeaturesSource = currentFeats?.source,
                        )
                        val rankedRec = DjSetPlanner.rankNext(
                            current = currentCandidate,
                            candidates = djPool(candidates.map { it.second }, currentCandidate, queuedArtistUse),
                            vibe = ZeekSetStore.vibe.value,
                            alreadyPlayed = emptySet(),
                            // Artists already queued or playing get a strong anti-repeat penalty; older history gets a tiny nudge.
                            recentArtistIds = queuedArtistUse.keys + currentArtistIds,
                            olderArtistIds = olderArtists,
                            feedback = ZeekSetStore.feedback.value,
                            mixItUp = false,
                            modeProgress = ZeekSetStore.arcProgressForAppend(upcoming),
                            allowHalfDouble = allowHalfDouble,
                            customVibe = CustomVibeStore.activeCustomVibe(),
                            discoveryBias = ZeekSetStore.discoveryBias.value,
                        ).firstOrNull()
                        val next = rankedRec?.track?.id
                        val tags = if (rankedRec != null && next != null) next to compactReasonTags(rankedRec.reasons) else null
                        val selected = candidates.firstOrNull { it.second.id == next }?.first
                        if (selected != null) return@withContext selected to tags
                    }
                }
                null
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) { null } ?: run {
            if (currentId.isNotBlank()) {
                lastRefillFailTrack = currentId
                lastRefillFailAtMs = System.currentTimeMillis()
            }
            return
        }

        val suggestions = picked.first
        picked.second?.let { (trackId, tags) ->
            withContext(Dispatchers.Main.immediate) {
                ZeekSetStore.setReasonTags(trackId, tags)
            }
        }

        if (!ZeekSetStore.active.value) return
        val before = (SongPlayer.engineQueue.value.queued + SongPlayer.engineQueue.value.nextUp)
            .mapTo(hashSetOf()) { it.song.spotifyTrackId }
        if (suggestions.spotifyTrackId in before) return
        SongPlayer.queueSongs(listOf(suggestions), next = false, replaceExisting = false) { inserted ->
            if (inserted <= 0) {
                if (currentId.isNotBlank()) {
                    lastRefillFailTrack = currentId
                    lastRefillFailAtMs = System.currentTimeMillis()
                }
                return@queueSongs
            }
            ZeekSetStore.registerQueueTracks(listOf(suggestions.spotifyTrackId))
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                val confirmed = withTimeoutOrNull(12_000L) {
                    snapshotFlow { SongPlayer.engineQueue.value }.first { queue ->
                        (queue.queued + queue.nextUp).any { it.song.spotifyTrackId == suggestions.spotifyTrackId }
                    }
                }
                if (confirmed == null && currentId.isNotBlank()) {
                    lastRefillFailTrack = currentId
                    lastRefillFailAtMs = System.currentTimeMillis()
                } else {
                    lastRefillFailTrack = ""
                    lastRefillFailAtMs = 0L
                }
            }
        }
    }

    private val SPOTIFY_ID = Regex("[A-Za-z0-9]{22}")
    private const val MAX_DISCOVERY_ROUNDS = 3
    private const val REFILL_FAIL_COOLDOWN_MS = 15_000L
}
