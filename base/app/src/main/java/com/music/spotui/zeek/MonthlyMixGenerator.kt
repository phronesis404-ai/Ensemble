/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.Context
import app.myspoti.automix.MonthlyMixOrderMode
import app.myspoti.automix.MonthlyMixSequencer
import app.myspoti.automix.MonthlyMixTrack
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.data.local.ListenHistory
import com.music.spotui.data.local.LocalFileMatch
import com.music.spotui.data.local.LocalMusic
import com.music.spotui.data.local.LocalPlaylists
import com.music.spotui.data.local.LocalTrack
import com.music.spotui.data.offline.OfflineStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** Builds an idempotent, on-device, mixed-source monthly playlist from qualifying personal listens. */
object MonthlyMixGenerator {
    data class Result(val playlist: com.music.spotui.data.local.LocalPlaylist?, val qualifyingTracks: Int)

    private data class HeardTrack(
        val id: String,
        val listens: List<ListenHistory.Listen>,
        val representative: ListenHistory.Listen,
        val spotifyId: String,
        val source: ListenHistory.Source,
    ) {
        val plays: Int get() = listens.size
        val playedMs: Long get() = listens.sumOf { it.playedMs }
    }

    suspend fun generate(
        context: Context,
        interval: ListenHistory.Interval,
        monthKey: String,
        monthTitle: String,
        forceRefresh: Boolean = false,
    ): Result {
        val owner = com.music.spotui.data.preferences.ProfilePrefs.profile()
        return withContext(Dispatchers.IO) {
        val mixId = LocalPlaylists.monthlyMixId(monthKey, owner)
        val existing = withContext(Dispatchers.Main.immediate) { LocalPlaylists.playlists[mixId] }
        if (existing != null && !forceRefresh) return@withContext Result(existing, existing.items.size)

        val plays = ListenHistory.all().asSequence()
            .filter { it.atMs >= interval.fromMs && it.atMs < interval.untilMs && it.playedMs >= ListenHistory.MIN_PLAYED_MS }
            .distinctBy { it.atMs to it.key }
            .toList()
        val grouped = plays.groupBy { listen ->
            val spotifyId = spotifyIdOf(listen.key)
            if (spotifyId.isNotBlank()) "spotify:$spotifyId"
            else "${listen.source}:${listen.key.ifBlank { signature(listen.title, listen.artist) }}"
        }
        val heard = grouped.map { (id, events) ->
            val source = events.groupBy { it.source }.maxByOrNull { (_, values) -> values.sumOf { it.playedMs } }?.key
                ?: events.first().source
            val sourceEvents = events.filter { it.source == source }.ifEmpty { events }
            val representative = sourceEvents.maxByOrNull { (it.cover.isNotBlank().toInt()) * 1_000_000L + it.playedMs } ?: sourceEvents.first()
            HeardTrack(id, events, representative, spotifyIdOf(representative.key).ifBlank { spotifyIdFromGroup(id) }, source)
        }.sortedWith(compareByDescending<HeardTrack> { it.plays }.thenByDescending { it.playedMs })
            .take(MonthlyMixSequencer.MAXIMUM_TRACKS)
        if (heard.size < MonthlyMixSequencer.MINIMUM_TRACKS) return@withContext Result(null, heard.size)

        val localFiles = try {
            LocalMusic.tracks(context.applicationContext)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            emptyList()
        }
        val offline = OfflineStore.list()
        val idsToLookup = heard.mapNotNull { it.spotifyId.takeIf(String::isNotBlank) }.distinct().take(40)
        val gate = Semaphore(4)
        coroutineScope {
            idsToLookup.map { id ->
                async {
                    val track = heard.firstOrNull { it.spotifyId == id }?.representative ?: return@async
                    gate.withPermit {
                        try {
                            ZeekTempo.lookup(track.title, track.artist, id, allowReccoBeats = true)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                    }
                }
            }.awaitAll()
        }

        val metadata = withContext(Dispatchers.Main.immediate) {
            heard.associate { track ->
                track.id to (track.spotifyId.takeIf(String::isNotBlank)?.let(ZeekTempo::cachedFeatures) to
                    track.spotifyId.takeIf(String::isNotBlank)?.let { ZeekTempo.cachedTempo(it, track.representative.title, track.representative.artist) })
            }
        }
        val candidates = heard.map { track ->
            val (feature, tempo) = metadata[track.id] ?: (null to null)
            MonthlyMixTrack(
                id = track.id,
                artist = track.representative.artist,
                energy = feature?.energy,
                bpm = feature?.bpm ?: tempo?.bpm,
                key = feature?.key,
                danceability = feature?.danceability,
                valence = feature?.valence,
                listens = track.plays,
                playedMs = track.playedMs,
            )
        }
        val ordered = MonthlyMixSequencer.sequence(candidates, MonthlyMixOrderMode.BPM_DESCENDING)
        if (ordered.tracks.isEmpty()) return@withContext Result(null, heard.size)

        val byId = heard.associateBy { it.id }
        val items = ordered.tracks.mapNotNull { orderedTrack ->
            val track = byId[orderedTrack.id] ?: return@mapNotNull null
            val local = findLocal(track, localFiles, offline)
            val song = if (local != null && track.source == ListenHistory.Source.LOCAL) {
                SongsModel(
                    id = (LocalFileMatch.key(local).hashCode() and 0x7fffffff),
                    title = local.title, album = local.album, singer = local.artist,
                    coverUri = local.artUri.toString(), url = LocalFileMatch.key(local),
                    durationMs = local.durationMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
                )
            } else if (track.spotifyId.isNotBlank()) {
                val sourceTrack = track.representative
                SongsModel(
                    id = ("track:${track.spotifyId}".hashCode() and 0x7fffffff),
                    title = sourceTrack.title, album = sourceTrack.album, singer = sourceTrack.artist,
                    coverUri = sourceTrack.cover, url = "spotify:track:${track.spotifyId}",
                    spotifyTrackId = track.spotifyId,
                )
            } else if (track.source == ListenHistory.Source.LOCAL) {
                // Keep the actual local-history entry even if its file disappeared or permission
                // was revoked; MixedPlaylistQueue detects and skips the missing device URI safely.
                val sourceTrack = track.representative
                SongsModel(
                    id = track.id.hashCode() and 0x7fffffff,
                    title = sourceTrack.title, album = sourceTrack.album, singer = sourceTrack.artist,
                    coverUri = sourceTrack.cover, url = sourceTrack.key,
                )
            } else return@mapNotNull null
            com.music.spotui.data.local.LocalItem.ofSong(
                song = song,
                source = track.source.name,
                stableKey = "monthly:${monthKey}:${track.id}",
            )
        }
        if (items.size < MonthlyMixSequencer.MINIMUM_TRACKS) return@withContext Result(null, heard.size)
        val playlist = withContext(Dispatchers.Main.immediate) {
            LocalPlaylists.putMonthlyMix(monthKey, "Ensemble Monthly Mix — $monthTitle", items, owner)
        }
        Result(playlist, heard.size)
        }
    }

    private fun findLocal(track: HeardTrack, files: List<LocalTrack>, offline: List<com.music.spotui.data.offline.OfflineTrack>): LocalTrack? {
        val rawLocalId = track.representative.key.substringAfter("local:", "").toLongOrNull()
        if (track.source == ListenHistory.Source.LOCAL) {
            if (rawLocalId != null) files.firstOrNull { it.id == rawLocalId }?.let { return it }
            LocalFileMatch.find(
                SongsModel(
                    id = 0, title = track.representative.title, album = track.representative.album,
                    singer = track.representative.artist, coverUri = track.representative.cover,
                    url = "", durationMs = 0,
                ), files,
            )?.let { return it }
        }
        if (track.spotifyId.isNotBlank()) {
            offline.firstOrNull { it.trackId == track.spotifyId }?.let { return OfflineStore.toLocalTrack(it) }
        }
        return null
    }

    private fun spotifyIdOf(key: String): String {
        val id = key.removePrefix("spotify:track:")
        return id.takeIf { key.startsWith("spotify:track:") && it.matches(Regex("[A-Za-z0-9]{22}")) }.orEmpty()
    }

    private fun spotifyIdFromGroup(key: String): String = key.removePrefix("spotify:").takeIf { key.startsWith("spotify:") }.orEmpty()

    private fun signature(title: String, artist: String) =
        (title.trim() + "\u0000" + artist.trim()).lowercase(Locale.ROOT)

    private fun String.toInt() = toIntOrNull() ?: 0
}

/** Calendar-stable yyyy-MM id and localized month label for the current device timezone. */
fun monthlyMixMonth(interval: ListenHistory.Interval, zone: TimeZone = TimeZone.getDefault(), locale: Locale = Locale.getDefault()): Pair<String, String> {
    val key = SimpleDateFormat("yyyy-MM", Locale.ROOT).apply { timeZone = zone }.format(interval.fromMs)
    val title = SimpleDateFormat("MMMM yyyy", locale).apply { timeZone = zone }.format(interval.fromMs)
    return key to title
}

private fun Boolean.toInt() = if (this) 1 else 0
