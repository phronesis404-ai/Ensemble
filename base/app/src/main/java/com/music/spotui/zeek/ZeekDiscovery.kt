/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import app.myspoti.api.Artist
import app.myspoti.host.android.MyspotiRuntime
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Native discovery adapter: Spotify track radio plus top tracks from related artists. */
object ZeekDiscovery {
    data class Candidate(
        val song: SongsModel,
        val artistAffinity: Double,
        val genres: Set<String> = emptySet(),
        val seedGenres: Set<String> = emptySet(),
        /** Catalogue tempo (Deezer/ReccoBeats/GetSongBPM/SonoVault) when found in time; null is unknown. */
        val tempo: ZeekTempo.Tempo? = null,
        /** Catalogue audio features (ReccoBeats/GetSongBPM) when available; never fabricated. */
        val features: ZeekTempo.AudioFeatures? = null,
    )

    private data class SeedCache(
        val cachedAtMs: Long,
        val radio: List<SongsModel>,
        val relatedArtists: List<Artist>,
    )

    private val lock = Mutex()
    private val cache = LinkedHashMap<String, SeedCache>(8, 0.75f, true)
    private const val CACHE_TTL_MS = 5 * 60_000L
    private const val MAX_SEEDS = 8
    private const val ARTISTS_PER_MIX = 3

    /**
     * Builds a new candidate pool. Mix It Up rotates to another slice of related artists instead
     * of shuffling the same recommendation cards. Results and related-artist metadata are cached
     * for five minutes; network failures degrade to whatever track radio returned.
     */
    suspend fun discover(
        trackId: String,
        artistIds: List<String>,
        mixRound: Int,
        extraSeedTrackIds: List<String> = emptyList(),
        fast: Boolean = false,
    ): List<Candidate> {
        if (!trackId.matches(Regex("[A-Za-z0-9]{22}"))) return emptyList()
        val artistId = artistIds.firstOrNull { it.matches(Regex("[A-Za-z0-9]{22}")) }.orEmpty()
        val key = "$trackId|$artistId"
        val extraSeedId = extraSeedTrackIds.firstOrNull {
            it != trackId && it.matches(Regex("[A-Za-z0-9]{22}"))
        }
        // Fetch primary seed and optional extra seed concurrently to cut DJ start latency.
        val (seed, extraRadio) = coroutineScope {
            val seedDeferred = async {
                lock.withLock {
                    val now = System.currentTimeMillis()
                    cache[key]?.takeIf { now - it.cachedAtMs < CACHE_TTL_MS }
                } ?: loadSeed(trackId, artistId).also { loaded ->
                    lock.withLock {
                        cache[key] = loaded
                        while (cache.size > MAX_SEEDS) cache.remove(cache.keys.first())
                    }
                }
            }
            val extraDeferred = if (extraSeedId != null) {
                async {
                    val extraKey = "$extraSeedId|"
                    lock.withLock {
                        val now = System.currentTimeMillis()
                        cache[extraKey]?.takeIf { now - it.cachedAtMs < CACHE_TTL_MS }
                    } ?: loadSeed(extraSeedId, "").also { loaded ->
                        lock.withLock {
                            cache[extraKey] = loaded
                            while (cache.size > MAX_SEEDS) cache.remove(cache.keys.first())
                        }
                    }
                }
            } else null
            seedDeferred.await() to extraDeferred?.await()?.radio.orEmpty()
        }
        val related = seed.relatedArtists
        val start = rotateRelatedArtistsStart(related.size, mixRound, ARTISTS_PER_MIX)
        val selected = (0 until minOf(ARTISTS_PER_MIX, related.size)).map { related[(start + it) % related.size] }
        val byArtist = coroutineScope {
            selected.map { artist -> async {
                val tracks = try {
                    MyspotiRuntime.api.catalog.artistTopTracks(artist.uri)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    emptyList()
                }
                artist.uri.substringAfterLast(':') to tracks.map(Graph.api::songOf)
            } }.map { it.await() }
        }
        val relatedSongs = byArtist.flatMap { it.second }.distinctBy { it.spotifyTrackId }
        val combined = (
            relatedSongs.map { Candidate(it, 0.94) } +
                extraRadio.map { Candidate(it, 0.70) } +
                seed.radio.map { Candidate(it, 0.62) }
            )
            .filter { it.song.playable && it.song.spotifyTrackId.isNotBlank() }
            .distinctBy { it.song.spotifyTrackId }
        val tempoBudgetMs = if (fast) FAST_TEMPO_BUDGET_MS else DEFAULT_TEMPO_BUDGET_MS
        // Fetch artist genres and bounded tempo/feature metadata in parallel so Start DJ and
        // mode switches never stall behind two sequential network phases.
        val (allArtistGenres, tempos) = coroutineScope {
            val genresDeferred = async {
                loadGenres((artistIds + combined.flatMap { it.song.artistIds }).distinct().take(50))
            }
            val temposDeferred = async {
                ZeekTempo.lookupAll(combined.map { it.song }, budgetMs = tempoBudgetMs)
            }
            genresDeferred.await() to temposDeferred.await()
        }
        val seedGenres = artistIds.flatMap { allArtistGenres[it].orEmpty() }.toSet()
        return combined.map { candidate ->
            val genres = candidate.song.artistIds.flatMap { allArtistGenres[it].orEmpty() }.toSet()
            val id = candidate.song.spotifyTrackId
            candidate.copy(
                genres = genres,
                seedGenres = seedGenres,
                tempo = tempos[id],
                features = ZeekTempo.cachedFeatures(id),
            )
        }
    }

    /** Spotify artist genres are optional metadata; fetch in one bounded request and cache locally. */
    private val genreCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Set<String>>>()
    private const val GENRE_TTL_MS = 6 * 60 * 60_000L
    private const val MAX_GENRE_CACHE = 500
    private const val FAST_TEMPO_BUDGET_MS = 1_800L
    private const val DEFAULT_TEMPO_BUDGET_MS = 2_800L
    private const val SPOTIFY_API = "https://api.spotify.com/v1"

    private suspend fun loadGenres(artistIds: List<String>): Map<String, Set<String>> {
        val now = System.currentTimeMillis()
        val ids = artistIds.filter { it.matches(Regex("[A-Za-z0-9]{22}")) }.distinct()
        val missing = ids.filter { id -> genreCache[id]?.let { now - it.first < GENRE_TTL_MS } != true }
        if (missing.isNotEmpty()) {
            try {
                val raw = MyspotiRuntime.spotify.raw.get("$SPOTIFY_API/artists?ids=${missing.take(50).joinToString(",")}")
                    as? kotlinx.serialization.json.JsonObject
                val artists = (raw?.get("artists") as? kotlinx.serialization.json.JsonArray).orEmpty()
                val found = artists.mapNotNull { value ->
                    val artist = value as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                    val id = artist["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val genres = (artist["genres"] as? kotlinx.serialization.json.JsonArray).orEmpty()
                        .mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.lowercase()?.takeIf(String::isNotBlank) }.toSet()
                    id to genres
                }.toMap()
                missing.take(50).forEach { id -> genreCache[id] = now to found[id].orEmpty() }
                if (genreCache.size > MAX_GENRE_CACHE) {
                    genreCache.keys.toList().forEach { id ->
                        if (genreCache[id]?.let { now - it.first >= GENRE_TTL_MS } == true) genreCache.remove(id)
                    }
                    while (genreCache.size > MAX_GENRE_CACHE) genreCache.keys.firstOrNull()?.let { genreCache.remove(it) } ?: break
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Missing genres are neutral; don't turn a soft metadata endpoint failure into a DJ failure.
            }
        }
        return ids.mapNotNull { id -> genreCache[id]?.takeIf { now - it.first < GENRE_TTL_MS }?.let { id to it.second } }.toMap()
    }

    private suspend fun loadSeed(trackId: String, artistId: String): SeedCache = coroutineScope {
        val radioDeferred = async {
            try {
                Graph.api.getRecommendations(listOf(trackId))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val relatedDeferred = if (artistId.isBlank()) null else async {
            try {
                MyspotiRuntime.api.catalog.relatedArtists("spotify:artist:$artistId")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                emptyList()
            }
        }
        val radio = radioDeferred.await()
        val related = relatedDeferred?.await().orEmpty()
        SeedCache(System.currentTimeMillis(), radio.filter { it.playable && it.spotifyTrackId.isNotBlank() }, related)
    }
}

/** Pure helper: rotate related-artist selection even when [relatedSize] <= [perMix]. */
internal fun rotateRelatedArtistsStart(relatedSize: Int, mixRound: Int, perMix: Int = 3): Int {
    if (relatedSize <= 0) return 0
    val round = mixRound.coerceAtLeast(0)
    return if (relatedSize <= perMix) Math.floorMod(round, relatedSize)
    else Math.floorMod(round * perMix, relatedSize)
}
