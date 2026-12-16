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
    ) {
        feedback.value = persistedFeedback
        discoveryRound = 0
        seedTrackId = currentTrackId
        externalTrackId = ""
        standaloneContext.value = true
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
    private val spotifyId = Regex("[A-Za-z0-9]{22}")
    private val queueInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val pendingReplaceContext = java.util.concurrent.atomic.AtomicReference<Context?>(null)

    fun clearPendingReplace() {
        pendingReplaceContext.set(null)
    }

    fun replaceQueue(context: Context) {
        val appContext = context.applicationContext
        val wasActive = ZeekSetStore.active.value
        val sessionGeneration = ZeekSetStore.generation()
        val currentId = SongPlayer.currentTrackId.ifBlank {
            LocalPlayer.current()?.let(LocalPlayer::spotifyIdOf).orEmpty()
        }
        val set = ZeekSetStore.tracks.toList()
            .takeIf { ZeekSetStore.contextTrackId == currentId }
            .orEmpty()
            .filter { it.playable && it.spotifyTrackId.matches(spotifyId) && it.spotifyTrackId != currentId }
            .distinctBy { it.spotifyTrackId }
            .take(ZeekSetStore.MAX_SET_SIZE)
        if (set.isEmpty()) {
            Toast.makeText(appContext, R.string.zeek_set_not_ready, Toast.LENGTH_SHORT).show()
            return
        }
        if (!queueInFlight.compareAndSet(false, true)) {
            // Preserve the latest vibe/queue change requested while an earlier write is in flight.
            pendingReplaceContext.set(appContext)
            return
        }

        // Enter standalone DJ context immediately so any prior playlist/album source clears right away,
        // and promote Obsidian as the primary audio source for DJ Mode before queuing tracks.
        com.music.spotui.extensions.ObsidianSource.activateForDjMode()
        ZeekSetStore.standaloneContext.value = true
        SongPlayer.clearPlaybackContext()

        val expectedIds = set.mapTo(linkedSetOf()) { it.spotifyTrackId }
        val localExpectedIds = if (LocalPlayer.active.value) {
            set.filter { com.music.spotui.extensions.ExtensionAudio.queueTrack(it) != null }
                .mapTo(linkedSetOf()) { it.spotifyTrackId }
        } else {
            expectedIds
        }
        SongPlayer.queueSongs(set, next = true, done = { inserted ->
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                try {
                    val confirmed = inserted == expectedIds.size && (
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
