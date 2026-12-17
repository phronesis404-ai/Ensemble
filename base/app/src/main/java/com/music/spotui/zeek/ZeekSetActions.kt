/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import app.myspoti.automix.DjVibe
import app.myspoti.automix.ZeekFeedback
import app.myspoti.engine.R
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** App-wide DJ session state, independent of the Zeek page's navigation lifetime. */
object ZeekSetStore {
    val tracks = mutableStateListOf<SongsModel>()
    val active = mutableStateOf(false)
    val standaloneContext = mutableStateOf(false)
    val vibe = mutableStateOf(DjVibe.CHILL)
    val discoveryBias = mutableStateOf(0.0)
    val feedback = mutableStateOf(ZeekFeedback())
    val reasonTags = androidx.compose.runtime.mutableStateMapOf<String, List<String>>()
    var contextTrackId: String = ""
        private set
    var seedTrackId: String = ""
        private set
    var externalTrackId: String = ""
        private set

    private var prefs: android.content.SharedPreferences? = null
    private val seenTrackIds = linkedSetOf<String>()
    private val djQueueTrackIds = linkedSetOf<String>()
    private val arcTrackIds = linkedSetOf<String>()
    private val genreByTrack = linkedMapOf<String, Set<String>>()
    private var arcStartTrackId = ""
    private var discoveryRound = 0
    private var sessionGeneration = 0L

    /** Load persisted session-on/vibe state before the app starts observing the queue. */
    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val savedActive = prefs?.getBoolean(KEY_ACTIVE, false) ?: false
        active.value = savedActive
        standaloneContext.value = savedActive
        vibe.value = prefs?.getString(KEY_VIBE, null)?.let { runCatching { DjVibe.valueOf(it) }.getOrNull() } ?: DjVibe.CHILL
        feedback.value = ZeekFeedbackStore(context).snapshot()
        arcStartTrackId = prefs?.getString(KEY_ARC_START, "").orEmpty()
        arcTrackIds.clear()
        prefs?.getString(KEY_ARC_TRACKS, "").orEmpty()
            .split(',')
            .filter(String::isNotBlank)
            .forEach(arcTrackIds::add)
    }

    @Synchronized
    fun setActive(enabled: Boolean) {
        if (!enabled) {
            sessionGeneration++
            standaloneContext.value = false
            externalTrackId = ""
            djQueueTrackIds.clear()
            clearArcLocked()
            ZeekSetActions.clearPendingReplace()
            com.music.spotui.extensions.ObsidianSource.deactivateForDjMode()
        } else {
            standaloneContext.value = true
            com.music.spotui.youradio.YouRadioController.stopRadio()
            com.music.spotui.extensions.ObsidianSource.activateForDjMode()
        }
        active.value = enabled
        prefs?.edit()?.putBoolean(KEY_ACTIVE, enabled)?.apply()
        if (!enabled) SongPlayer.refreshQueueDisplay()
    }

    @Synchronized
    fun generation(): Long = sessionGeneration

    @Synchronized
    fun setVibe(selected: DjVibe, startTrackId: String = "") {
        vibe.value = selected
        clearArcLocked(startTrackId = if (selected.settledVibe != null) startTrackId else "")
        prefs?.edit()?.putString(KEY_VIBE, selected.name)?.apply()
    }

    @Synchronized
    fun beginSession(
        currentTrackId: String,
        initialTracks: List<SongsModel>,
        persistedFeedback: ZeekFeedback = feedback.value,
        enterStandalone: Boolean = true,
    ) {
        feedback.value = persistedFeedback
        discoveryRound = 0
        seedTrackId = currentTrackId
        externalTrackId = ""
        if (enterStandalone) standaloneContext.value = true
        seenTrackIds.clear()
        djQueueTrackIds.clear()
        genreByTrack.clear()
        clearArcLocked(startTrackId = if (vibe.value.settledVibe != null) currentTrackId else "")
        rememberTrack(currentTrackId)
        initialTracks.forEach {
            rememberTrack(it.spotifyTrackId)
            if (it.spotifyTrackId.isNotBlank()) djQueueTrackIds.add(it.spotifyTrackId)
        }
    }

    private fun clearArcLocked(startTrackId: String = "") {
        arcTrackIds.clear()
        arcStartTrackId = startTrackId
        prefs?.edit()?.remove(KEY_ARC_TRACKS)?.putString(KEY_ARC_START, startTrackId)?.apply()
    }

    /**
     * Tracks playback progression through an Ascend or Descend ramp. Once [MAX_SET_SIZE] tracks
     * after the starting song have played, automatically swaps [vibe] to [DjVibe.settledVibe]
     * (Workout for Ascend, Chill for Descend) and returns it.
     */
    @Synchronized
    fun recordPlayedTrackForArc(currentId: String): DjVibe? {
        if (!active.value || currentId.isBlank()) return null
        if (currentId == seedTrackId || currentId == arcStartTrackId) return null
        if (vibe.value.settledVibe == null) return null
        if (!isInDjQueue(currentId)) return null
        if (arcTrackIds.add(currentId)) {
            prefs?.edit()?.putString(KEY_ARC_TRACKS, arcTrackIds.joinToString(","))?.apply()
        }
        val next = settledVibeIfComplete(vibe.value, arcTrackIds.size, MAX_SET_SIZE) ?: return null
        setVibe(next)
        return next
    }

    /** Progress (0.1..1.0) for the next track appended behind [upcoming] queued songs. */
    @Synchronized
    fun arcProgressForAppend(upcoming: Int): Double {
        if (vibe.value.settledVibe == null) return 1.0
        return arcProgressForAppend(arcTrackIds.size, upcoming, MAX_SET_SIZE)
    }

    @Synchronized
    fun setSeedTrack(id: String) {
        if (id.isNotBlank()) {
            seedTrackId = id
            rememberTrack(id)
        }
        externalTrackId = ""
    }

    @Synchronized
    fun registerQueueTracks(ids: Iterable<String>) {
        ids.forEach { id ->
            if (id.isNotBlank()) {
                djQueueTrackIds.add(id)
                rememberTrack(id)
            }
        }
    }

    @Synchronized
    fun isInDjQueue(id: String): Boolean =
        id.isNotBlank() && (id == seedTrackId || id in djQueueTrackIds)

    @Synchronized
    fun hasSession(): Boolean = seedTrackId.isNotBlank() || djQueueTrackIds.isNotEmpty()

    @Synchronized
    fun markExternalTrack(id: String) {
        if (id.isNotBlank()) externalTrackId = id
    }

    @Synchronized
    fun clearExternalTrack() {
        externalTrackId = ""
    }

    @Synchronized
    fun clearExternalTrackIfReturning(id: String) {
        if (id.isNotBlank() && isInDjQueue(id)) externalTrackId = ""
    }

    /** True when Zeek should auto-refill the queue for [currentId]; paused for out-of-queue user picks. */
    @Synchronized
    fun shouldRefillForTrack(currentId: String): Boolean =
        shouldRefillQueue(
            djActive = active.value,
            currentId = currentId,
            externalId = externalTrackId,
            inDjQueue = isInDjQueue(currentId),
        )

    /** True when the playing track is outside the current DJ queue and should auto-build a new 8-track set. */
    @Synchronized
    fun shouldAutoRebuildForTrack(currentId: String): Boolean =
        shouldAutoRebuildForTrack(
            djActive = active.value,
            currentId = currentId,
            externalId = externalTrackId,
            inDjQueue = isInDjQueue(currentId),
            hasSession = hasSession(),
        )

    @Synchronized
    fun rememberTrack(id: String, genres: Set<String> = emptySet()) {
        if (id.isBlank()) return
        seenTrackIds.remove(id)
        seenTrackIds.add(id)
        while (seenTrackIds.size > MAX_SEEN_TRACKS) seenTrackIds.remove(seenTrackIds.first())
        if (genres.isNotEmpty()) genreByTrack[id] = genres.map { it.lowercase().trim() }.filter(String::isNotBlank).toSet()
    }

    @Synchronized
    fun sessionTrackIds(): Set<String> = seenTrackIds.toSet()

    @Synchronized
    fun genresFor(id: String): Set<String> = genreByTrack[id].orEmpty()

    @Synchronized
    fun nextDiscoveryRound(): Int = ++discoveryRound

    @Synchronized
    fun currentDiscoveryRound(): Int = discoveryRound

    @Synchronized
    fun resetDiscoveryRound() { discoveryRound = 0 }

    @Synchronized
    fun setDiscoveryBias(bias: Double) {
        discoveryBias.value = bias.coerceIn(-0.5, 0.5)
    }

    @Synchronized
    fun setReasonTags(trackId: String, tags: List<String>) {
        if (trackId.isNotBlank() && tags.isNotEmpty()) {
            reasonTags[trackId] = tags.take(2)
        }
    }

    fun reasonTagsFor(trackId: String): List<String> = reasonTags[trackId].orEmpty()

    @Synchronized
    fun clearReasonTags() {
        reasonTags.clear()
    }

    /** Atomically replaces all reason tags in one pass to avoid cascading recompositions. */
    @Synchronized
    fun replaceReasonTags(tags: Map<String, List<String>>) {
        reasonTags.clear()
        tags.forEach { (trackId, list) ->
            if (trackId.isNotBlank() && list.isNotEmpty()) {
                reasonTags[trackId] = list.take(2)
            }
        }
    }

    /** Keep the stored DJ candidate order aligned when the user drags rows in the queue. */
    @Synchronized
    fun reorderTracks(orderedSongs: List<SongsModel>) {
        tracks.clear()
        tracks.addAll(orderedSongs.take(MAX_SET_SIZE))
    }

    /** Replacing the candidate list must never turn DJ Mode off. */
    @Synchronized
    fun replace(songs: List<SongsModel>, forTrackId: String = "") {
        tracks.clear()
        tracks.addAll(songs.take(MAX_SET_SIZE))
        contextTrackId = forTrackId
    }

    /** Pure rule: do not refetch/regenerate the DJ queue automatically on track change while DJ Mode is active. */
    internal fun shouldRefreshOnTrackChange(djActive: Boolean): Boolean = !djActive

    /** Pure rule: steady modes (all modes except Ascend/Descend ramps) always refetch a fresh vibe queue. */
    internal fun shouldRefetchForVibe(next: DjVibe): Boolean =
        next != DjVibe.ASCEND && next != DjVibe.DESCEND

    /** Pure rule: tapping Start DJ Mode resumes a paused loaded track instead of leaving it silent. */
    internal fun shouldResumeOnStart(isPlaying: Boolean, hasLoadedTrack: Boolean): Boolean =
        !isPlaying && hasLoadedTrack

    /** Pure rule: skip background DJ refill while playing an out-of-queue track selected by the user. */
    internal fun shouldRefillQueue(
        djActive: Boolean,
        currentId: String,
        externalId: String,
        inDjQueue: Boolean,
    ): Boolean = djActive && currentId.isNotBlank() && (externalId.isBlank() || inDjQueue)

    /**
     * Pure rule: when DJ Mode is active and the user starts a song outside the current DJ queue,
     * auto-fetch and queue a fresh 8-track set seeded from that new song.
     */
    internal fun shouldAutoRebuildForTrack(
        djActive: Boolean,
        currentId: String,
        externalId: String,
        inDjQueue: Boolean,
        hasSession: Boolean,
    ): Boolean = djActive && currentId.isNotBlank() && !inDjQueue && (externalId == currentId || hasSession)

    /** Pure rule: ramp progress (0.1..1.0) for a track appended behind [upcoming] queued songs. */
    internal fun arcProgressForAppend(playedInArc: Int, upcoming: Int, maxSetSize: Int): Double =
        ((playedInArc.coerceAtLeast(0) + upcoming.coerceAtLeast(0) + 1).toDouble() / maxSetSize.coerceAtLeast(1)).coerceIn(0.1, 1.0)

    /** Pure rule: once [playedInArc] reaches [maxSetSize], return the steady mode to swap to. */
    internal fun settledVibeIfComplete(currentVibe: DjVibe, playedInArc: Int, maxSetSize: Int): DjVibe? =
        if (playedInArc >= maxSetSize.coerceAtLeast(1)) currentVibe.settledVibe else null

    const val MAX_SET_SIZE = 8
    private const val MAX_SEEN_TRACKS = 256
    private const val PREFS = "zeek_dj_session"
    private const val KEY_ACTIVE = "active"
    private const val KEY_VIBE = "vibe"
    private const val KEY_ARC_START = "arc_start"
    private const val KEY_ARC_TRACKS = "arc_tracks"
}

/** Queue the selected set in one confirmed operation; subsequent replenishment only appends tracks. */
object ZeekSetActions {
    private const val CONFIRM_TIMEOUT_MS = 15_000L
    private const val MAX_POOL_SIZE = 60
    private val spotifyId = Regex("[A-Za-z0-9]{22}")
    private val queueInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val buildInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingReplaceContext = java.util.concurrent.atomic.AtomicReference<Context?>(null)
    val building = mutableStateOf(false)
    val queuing = mutableStateOf(false)

    /** Pure rule: when local playback (Quartz/Obsidian/downloads/files) is active, prefer its track ID over any stale engine ID. */
    internal fun resolveCurrentSpotifyId(
        localActive: Boolean,
        localSpotifyId: String?,
        engineTrackId: String?,
    ): String {
        val localId = localSpotifyId?.takeIf { it.matches(spotifyId) }
        val engineId = engineTrackId?.takeIf { it.matches(spotifyId) }
        return if (localActive) (localId ?: engineId).orEmpty() else (engineId ?: localId).orEmpty()
    }

    /** Pure rule: in standalone DJ Mode, ignore hidden leftover playlist items in [nextUpCount]. */
    internal fun upcomingDjCount(standalone: Boolean, queuedCount: Int, nextUpCount: Int): Int =
        if (standalone) queuedCount.coerceAtLeast(0) else (queuedCount + nextUpCount).coerceAtLeast(0)

    /** Pure rule: true when DJ Mode is already active and [expectedIds] already sit at the front of the queue in order. */
    internal fun isSameSetAlreadyQueued(
        wasActive: Boolean,
        expectedIds: List<String>,
        queuedIds: List<String>,
    ): Boolean = wasActive && expectedIds.isNotEmpty() && queuedIds.take(expectedIds.size) == expectedIds

    fun clearPendingReplace() {
        pendingReplaceContext.set(null)
    }

    /**
     * Triggered by the DJ button: immediately queues the ready set when one matches the
     * playing track, otherwise builds a fresh DJ set directly from the current song and queues it
     * without requiring the user to open Zeek first.
     */
    fun buildOrReplaceQueue(context: Context) {
        buildAndQueueSet(
            context = context,
            forceRebuild = false,
            expectedTrackId = null,
            silentOnTrackChange = false,
            onFinished = null,
        )
    }

    /**
     * Triggered automatically when DJ Mode is active and the user starts a song that is not in
     * the current DJ queue: builds a brand-new 8-track set seeded from [expectedTrackId] and
     * replaces the live queue behind it.
     */
    fun rebuildForTrack(
        context: Context,
        expectedTrackId: String,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        buildAndQueueSet(
            context = context,
            forceRebuild = true,
            expectedTrackId = expectedTrackId,
            silentOnTrackChange = true,
            onFinished = onFinished,
        )
    }

    private fun buildAndQueueSet(
        context: Context,
        forceRebuild: Boolean,
        expectedTrackId: String?,
        silentOnTrackChange: Boolean,
        onFinished: ((Boolean) -> Unit)?,
    ) {
        if (building.value || queuing.value) {
            return
        }
        val appContext = context.applicationContext
        val localActive = LocalPlayer.active.value
        val currentLocal = if (localActive) LocalPlayer.current() else null
        val currentId = expectedTrackId?.takeIf { it.matches(spotifyId) } ?: resolveCurrentSpotifyId(
            localActive = localActive && currentLocal != null,
            localSpotifyId = currentLocal?.let(LocalPlayer::spotifyIdOf),
            engineTrackId = SongPlayer.currentTrackId,
        )
        if (!forceRebuild) {
            val ready = ZeekSetStore.tracks.toList()
                .takeIf { ZeekSetStore.contextTrackId == currentId && currentId.matches(spotifyId) }
                .orEmpty()
                .filter { it.playable && it.spotifyTrackId.matches(spotifyId) && it.spotifyTrackId != currentId }
            if (ready.isNotEmpty()) {
                replaceQueue(appContext, expectedTrackId = currentId, onFinished = onFinished)
                return
            }
        }
        if (!buildInFlight.compareAndSet(false, true)) return
        building.value = true
        Toast.makeText(appContext, R.string.zeek_set_building, Toast.LENGTH_SHORT).show()
        app.myspoti.host.android.MyspotiRuntime.scope.launch {
            var handedOffToQueue = false
            try {
                val local = if (LocalPlayer.active.value) LocalPlayer.current()?.takeIf { !it.isRadio && !it.speech } else null
                var seedId = currentId.takeIf { it.matches(spotifyId) }.orEmpty()
                val queueSnapshot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    SongPlayer.engineQueue.value
                }
                val currentSong = queueSnapshot.current
                var seedArtistIds = currentSong?.artistIds.orEmpty()
                var seedTitle = currentSong?.title.orEmpty()
                var seedArtist = currentSong?.singer.orEmpty()
                var seedAlbum = currentSong?.album.orEmpty()
                if (seedId.isBlank() && local != null && local.title.isNotBlank() && local.artist.isNotBlank()) {
                    val resolved = com.music.spotui.data.local.TrackIdentityResolver.resolve(appContext, local)
                    if (resolved != null) {
                        seedId = resolved.spotifyTrackId
                        if (seedArtistIds.isEmpty()) seedArtistIds = resolved.artistIds
                        if (seedTitle.isBlank()) seedTitle = local.title
                        if (seedArtist.isBlank()) seedArtist = local.artist
                        if (seedAlbum.isBlank()) seedAlbum = local.album
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                            if (LocalPlayer.current()?.id == local.id) LocalPlayer.refreshPublishedState()
                        }
                    }
                }
                if (!seedId.matches(spotifyId)) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        Toast.makeText(appContext, R.string.zeek_needs_music, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val built = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ZeekTempo.ensureLoadedAsync()
                    val useExternalTempo = ZeekTempoPrefs.enabled
                    val allowHalfDouble = ZeekTempoPrefs.halfDouble
                    val activeVibe = ZeekSetStore.vibe.value
                    val activeCustom = CustomVibeStore.activeCustomVibe()
                    val discoveryBias = ZeekSetStore.discoveryBias.value
                    val feedbackStore = ZeekFeedbackStore(appContext)
                    val activeFeedback = feedbackStore.snapshot()
                    val extraSeeds = activeFeedback.likedTracks
                        .lastOrNull { it != seedId && it.matches(spotifyId) }
                        ?.let(::listOf)
                        .orEmpty()
                    val round = ZeekSetStore.nextDiscoveryRound()
                    val found = ZeekDiscovery.discover(
                        trackId = seedId,
                        artistIds = seedArtistIds,
                        mixRound = round,
                        extraSeedTrackIds = extraSeeds,
                        fast = true,
                    )
                    val seedTempo = if (useExternalTempo && seedTitle.isNotBlank() && seedArtist.isNotBlank()) {
                        withTimeoutOrNull(1_800L) {
                            ZeekTempo.lookup(seedTitle, ZeekTempo.leadArtist(seedArtist), trackId = seedId)
                        }
                    } else null
                    val recentIds = com.music.spotui.data.local.ListenHistory.all().takeLast(120).mapNotNull { listen ->
                        val key = listen.key
                        when {
                            key.startsWith("spotify:track:") -> key.removePrefix("spotify:track:").substringBefore('|')
                            key.matches(spotifyId) -> key
                            else -> null
                        }
                    }.toSet()
                    val excluded = buildSet {
                        add(seedId)
                        addAll(activeFeedback.dislikedTracks)
                        addAll(recentIds)
                    }
                    val olderArtists = feedbackStore.suggestedArtistIds()
                    val candidates = found.asSequence()
                        .filter { it.song.playable && it.song.spotifyTrackId.matches(spotifyId) && it.song.spotifyTrackId !in excluded }
                        .distinctBy { it.song.spotifyTrackId }
                        .take(MAX_POOL_SIZE)
                        .map { candidate ->
                            val feats = candidate.features.takeIf { useExternalTempo }
                            candidate.song to app.myspoti.automix.DjTrackCandidate(
                                id = candidate.song.spotifyTrackId,
                                title = candidate.song.title,
                                artist = candidate.song.singer,
                                source = app.myspoti.automix.DjTrackSource.SPOTIFY_STREAM,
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
                    if (candidates.isEmpty()) return@withContext emptyList<SongsModel>() to emptyMap<String, List<String>>()
                    val seedFeats = ZeekTempo.cachedFeatures(seedId).takeIf { useExternalTempo }
                    val seedGenres = found.firstOrNull()?.seedGenres.orEmpty()
                    val remaining = candidates.toMutableList()
                    val selected = mutableListOf<SongsModel>()
                    val tagsMap = linkedMapOf<String, List<String>>()
                    val selectedIds = mutableSetOf<String>()
                    val artistUse = mutableMapOf<String, Int>()
                    val recentEnergies = mutableListOf<Double>()
                    var previous = app.myspoti.automix.DjTrackCandidate(
                        id = seedId,
                        title = seedTitle,
                        artist = seedArtist,
                        source = app.myspoti.automix.DjTrackSource.SPOTIFY_STREAM,
                        artistIds = seedArtistIds.toSet(),
                        genres = seedGenres,
                        externalBpm = seedTempo?.bpm?.takeIf { useExternalTempo },
                        externalBpmSource = seedTempo?.source?.takeIf { useExternalTempo },
                        album = seedAlbum,
                        externalEnergy = seedFeats?.energy,
                        externalKey = seedFeats?.key,
                        externalDanceability = seedFeats?.danceability,
                        externalValence = seedFeats?.valence,
                        externalAcousticness = seedFeats?.acousticness,
                        externalFeaturesSource = seedFeats?.source,
                    )
                    repeat(ZeekSetStore.MAX_SET_SIZE) { index ->
                        if (remaining.isEmpty()) return@repeat
                        val progress = (index + 1).toDouble() / ZeekSetStore.MAX_SET_SIZE
                        val ranked = app.myspoti.automix.DjSetPlanner.rankNext(
                            current = previous,
                            candidates = djPool(remaining.map { it.second }, previous, artistUse),
                            vibe = activeVibe,
                            alreadyPlayed = selectedIds,
                            recentArtistIds = artistUse.filterValues { it >= 2 }.keys + previous.artistIds,
                            olderArtistIds = olderArtists,
                            recentEnergy = recentEnergies,
                            feedback = activeFeedback,
                            mixItUp = round > 0,
                            modeProgress = progress,
                            allowHalfDouble = allowHalfDouble,
                            customVibe = activeCustom,
                            discoveryBias = discoveryBias,
                        )
                        val pick = ranked.firstOrNull() ?: return@repeat
                        val pair = remaining.firstOrNull { it.second.id == pick.track.id } ?: return@repeat
                        selected += pair.first
                        tagsMap[pick.track.id] = compactReasonTags(pick.reasons)
                        selectedIds += pick.track.id
                        pick.track.artistIds.forEach { artistUse[it] = (artistUse[it] ?: 0) + 1 }
                        pick.track.effectiveEnergy?.let(recentEnergies::add)
                        previous = pick.track
                        remaining.removeAll { it.second.id == pick.track.id }
                    }
                    if (selected.isNotEmpty()) feedbackStore.recordSuggested(selected)
                    selected to tagsMap
                }
                val (songs, tagsMap) = built
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    if (songs.isEmpty()) {
                        Toast.makeText(appContext, R.string.zeek_set_build_failed, Toast.LENGTH_SHORT).show()
                        return@withContext
                    }
                    val nowLocal = if (LocalPlayer.active.value) LocalPlayer.current()?.takeIf { !it.isRadio && !it.speech } else null
                    val nowId = resolveCurrentSpotifyId(
                        localActive = LocalPlayer.active.value && nowLocal != null,
                        localSpotifyId = nowLocal?.let(LocalPlayer::spotifyIdOf),
                        engineTrackId = SongPlayer.currentTrackId,
                    )
                    val sameTrack = if (local != null) {
                        nowLocal?.id == local.id || nowId == seedId
                    } else {
                        nowId.isBlank() || nowId == seedId
                    }
                    if (!sameTrack) {
                        if (!silentOnTrackChange) {
                            Toast.makeText(appContext, R.string.zeek_track_changed_retry, Toast.LENGTH_SHORT).show()
                        }
                        return@withContext
                    }
                    val savedFeedback = ZeekFeedbackStore(appContext).snapshot()
                    ZeekSetStore.beginSession(seedId, songs, savedFeedback)
                    ZeekSetStore.replaceReasonTags(tagsMap)
                    ZeekSetStore.replace(songs, forTrackId = seedId)
                    handedOffToQueue = true
                    replaceQueue(
                        context = appContext,
                        expectedTrackId = seedId,
                        skipSameCheck = forceRebuild,
                        onFinished = onFinished,
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    Toast.makeText(appContext, R.string.zeek_set_build_failed, Toast.LENGTH_SHORT).show()
                }
            } finally {
                building.value = false
                buildInFlight.set(false)
                if (!handedOffToQueue) onFinished?.invoke(false)
            }
        }
    }

    fun replaceQueue(
        context: Context,
        expectedTrackId: String? = null,
        skipSameCheck: Boolean = false,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        val wasActive = ZeekSetStore.active.value
        val sessionGeneration = ZeekSetStore.generation()
        val localActive = LocalPlayer.active.value
        val currentLocal = if (localActive) LocalPlayer.current() else null
        val currentId = expectedTrackId?.takeIf { it.matches(spotifyId) } ?: resolveCurrentSpotifyId(
            localActive = localActive && currentLocal != null,
            localSpotifyId = currentLocal?.let(LocalPlayer::spotifyIdOf),
            engineTrackId = SongPlayer.currentTrackId,
        )
        val set = ZeekSetStore.tracks.toList()
            .takeIf { ZeekSetStore.contextTrackId == currentId }
            .orEmpty()
            .filter { it.playable && it.spotifyTrackId.matches(spotifyId) && it.spotifyTrackId != currentId }
            .distinctBy { it.spotifyTrackId }
            .take(ZeekSetStore.MAX_SET_SIZE)
        if (set.isEmpty()) {
            Toast.makeText(appContext, R.string.zeek_set_not_ready, Toast.LENGTH_SHORT).show()
            onFinished?.invoke(false)
            return
        }
        val expectedIds = set.mapTo(linkedSetOf()) { it.spotifyTrackId }
        // Skip redundant queue writes when the exact same DJ set is already live and ordered.
        val liveQueuedIds = SongPlayer.engineQueue.value.queued
            .map { it.song.spotifyTrackId }
            .filter { it.matches(spotifyId) }
        if (!skipSameCheck && isSameSetAlreadyQueued(wasActive = wasActive, expectedIds = expectedIds.toList(), queuedIds = liveQueuedIds)) {
            Toast.makeText(appContext, R.string.zeek_set_already_next, Toast.LENGTH_SHORT).show()
            onFinished?.invoke(true)
            return
        }
        if (!queueInFlight.compareAndSet(false, true)) {
            // Preserve the latest vibe/queue change requested while an earlier write is in flight.
            pendingReplaceContext.set(appContext)
            return
        }
        queuing.value = true

        // Enter standalone DJ context immediately so any prior playlist/album source clears right away,
        // and promote Obsidian as the primary audio source for DJ Mode before queuing tracks.
        com.music.spotui.extensions.ObsidianSource.activateForDjMode()
        ZeekSetStore.standaloneContext.value = true
        SongPlayer.clearPlaybackContext()

        val localExpectedIds = if (LocalPlayer.active.value) {
            set.filter { com.music.spotui.extensions.ExtensionAudio.queueTrack(it) != null }
                .mapTo(linkedSetOf()) { it.spotifyTrackId }
        } else {
            expectedIds
        }
        SongPlayer.queueSongs(set, next = true, done = { inserted ->
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                var confirmed = false
                try {
                    confirmed = inserted == expectedIds.size && (
                        localExpectedIds.isEmpty() || withTimeoutOrNull(CONFIRM_TIMEOUT_MS) {
                            snapshotFlow { SongPlayer.engineQueue.value }.first { queue ->
                                val visibleIds = (queue.queued + queue.nextUp).mapTo(HashSet()) { it.song.spotifyTrackId }
                                localExpectedIds.all(visibleIds::contains)
                            }
                        } != null
                    )
                    if (confirmed) {
                        ZeekSetStore.setSeedTrack(currentId)
                        ZeekSetStore.registerQueueTracks(expectedIds)
                        // A Turn Off tapped while the queue request was in flight wins.
                        if (ZeekSetStore.generation() == sessionGeneration) ZeekSetStore.setActive(true)
                    } else if (!wasActive && ZeekSetStore.generation() == sessionGeneration) {
                        ZeekSetStore.setActive(false)
                    }
                    val message = appContext.getString(
                        if (confirmed) R.string.zeek_set_added else R.string.zeek_set_failed,
                        if (confirmed) expectedIds.size else inserted,
                    )
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                    }
                } finally {
                    onFinished?.invoke(confirmed)
                    queuing.value = false
                    queueInFlight.set(false)
                    val pending = pendingReplaceContext.getAndSet(null)
                    if (pending != null && ZeekSetStore.generation() == sessionGeneration) {
                        replaceQueue(pending)
                    }
                }
            }
        }, replaceExisting = true)
    }
}
