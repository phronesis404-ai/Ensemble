/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.local

import com.music.spotui.data.entity.SongsModel
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Pure-JVM metadata matcher connecting streaming catalog tracks with files in the user's
 * existing Local Library (e.g. FLAC/ALAC/WAV/MP3) without copying, moving, or altering files.
 */
data class LocalLibraryMatch(
    val track: LocalTrack,
    val score: Int,
    val durationDeltaMs: Long,
    val albumMatched: Boolean,
    val audioHint: LocalAudioInfo? = null,
)

/** Summary of how much of a streaming album or playlist is already stored locally. */
data class CollectionLocalMatch(
    val matchesByTrackId: Map<String, LocalLibraryMatch>,
    val totalTrackCount: Int,
) {
    val matchedCount: Int get() = matchesByTrackId.size
    val allMatched: Boolean get() = totalTrackCount > 0 && matchedCount >= totalTrackCount
    val anyMatched: Boolean get() = matchedCount > 0
}

/** Pre-bucketed title index so matching large playlists/albums stays O(N). */
class LocalLibraryIndex internal constructor(
    val allTracks: List<LocalTrack>,
    private val byCoreTitle: Map<String, List<IndexedTrack>>,
) {
    internal data class IndexedTrack(
        val track: LocalTrack,
        val coreTitle: String,
        val editions: Set<String>,
        val artists: Set<String>,
        val artistNorm: String,
        val albumNorm: String,
        val qualityRank: Int,
        val audioHint: LocalAudioInfo?,
    )

    val isEmpty: Boolean get() = allTracks.isEmpty()

    companion object {
        /** Max duration difference considered the same recording (Spotify reports whole seconds). */
        const val MAX_DURATION_DELTA_MS = 3_000L
        private const val MIN_MATCH_SCORE = 55

        private val COMBINING_MARKS = Regex("\\p{Mn}+")
        private val FEAT_SUFFIX = Regex("""(?i)\s*[\(\[]\s*(?:feat|ft|featuring)\b[^\)\]]*[\)\]]""")
        private val FEAT_INLINE = Regex("""(?i)\s+(?:feat|ft|featuring)\.?\s+.*$""")
        private val REMASTER_TAG = Regex("""(?i)\s*(?:[\(\[]\s*(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?\s*[\)\]]|[-–—]\s*(?:\d{4}\s+)?remaster(?:ed)?(?:\s+\d{4})?)""")
        private val EDITION_MARKERS = listOf(
            "live", "acoustic", "remix", "instrumental", "demo",
            "karaoke", "acapella", "a cappella", "slowed", "sped up", "nightcore", "radio edit", "extended",
        )
        private val EDITION_PATTERN_STR = EDITION_MARKERS.joinToString("|") { Regex.escape(it) }
        private val EDITION_PAREN = Regex("""(?i)\s*[\(\[][^\)\]]*\b(?:$EDITION_PATTERN_STR)\b[^\)\]]*[\)\]]""")
        private val EDITION_DASH = Regex("""(?i)\s+[-–—]\s+[^-–—]*\b(?:$EDITION_PATTERN_STR)\b.*$""")
        private val ARTIST_SPLIT = Regex("""(?i)\s*(?:,|&|;|/|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bx\b)\s*""")

        /** Builds an in-memory title-bucketed index ignoring radio streams and empty titles. */
        fun build(
            tracks: List<LocalTrack>,
            audioInfoLookup: (LocalTrack) -> LocalAudioInfo? = { null },
        ): LocalLibraryIndex {
            val buckets = HashMap<String, MutableList<IndexedTrack>>()
            val filtered = tracks.filter { !it.isRadio && !it.speech }
            for (t in filtered) {
                val core = coreTitle(t.title)
                if (core.isEmpty()) continue
                val info = audioInfoLookup(t) ?: LocalAudioMetaParser.hintFromMediaStore(
                    t.mimeType, t.displayName, t.sizeBytes, t.durationMs, t.bitrateBps,
                )
                val entry = IndexedTrack(
                    track = t,
                    coreTitle = core,
                    editions = extractEditions(t.title),
                    artists = splitArtists(t.artist),
                    artistNorm = alphaNum(t.artist),
                    albumNorm = alphaNum(cleanRemaster(t.album)),
                    qualityRank = info?.qualityRank() ?: 0,
                    audioHint = info,
                )
                buckets.getOrPut(core) { ArrayList(2) }.add(entry)
            }
            return LocalLibraryIndex(filtered, buckets)
        }

        fun match(song: SongsModel, index: LocalLibraryIndex): LocalLibraryMatch? {
            if (index.isEmpty || song.title.isBlank()) return null
            if (song.url.startsWith("episode:") || song.url.startsWith("chapter:")) return null
            val core = coreTitle(song.title)
            if (core.isEmpty()) return null
            val candidates = index.byCoreTitle[core] ?: return null

            val songEditions = extractEditions(song.title)
            val songArtists = splitArtists(song.singer)
            val songArtistNorm = alphaNum(song.singer)
            val songAlbumNorm = alphaNum(cleanRemaster(song.album))

            var best: LocalLibraryMatch? = null
            var bestQuality = -1

            for (cand in candidates) {
                // Keep edition variants strictly distinct so "Song" never matches "Song (Live)" or "Song (Remix)".
                if (songEditions != cand.editions) continue

                val durDelta = if (song.durationMs > 0 && cand.track.durationMs > 0L) {
                    abs(cand.track.durationMs - song.durationMs)
                } else {
                    0L
                }
                if (song.durationMs > 0 && cand.track.durationMs > 0L && durDelta > MAX_DURATION_DELTA_MS) {
                    continue
                }

                // Title matched accurately; now require artist compatibility when both sides specify one.
                val artistScore = scoreArtists(songArtists, songArtistNorm, cand.artists, cand.artistNorm)
                if (artistScore < 0) continue

                val albumMatched = songAlbumNorm.isNotEmpty() && cand.albumNorm.isNotEmpty() &&
                    (songAlbumNorm == cand.albumNorm || songAlbumNorm in cand.albumNorm || cand.albumNorm in songAlbumNorm)

                val durScore = when {
                    song.durationMs <= 0 || cand.track.durationMs <= 0L -> 10
                    durDelta <= 1_000L -> 20
                    durDelta <= 2_000L -> 12
                    else -> 5
                }
                val totalScore = 40 + artistScore + (if (albumMatched) 20 else 0) + durScore
                if (totalScore < MIN_MATCH_SCORE) continue

                val better = best == null ||
                    totalScore > best.score ||
                    (totalScore == best.score && cand.qualityRank > bestQuality) ||
                    (totalScore == best.score && cand.qualityRank == bestQuality && durDelta < best.durationDeltaMs)
                if (better) {
                    best = LocalLibraryMatch(
                        track = cand.track,
                        score = totalScore,
                        durationDeltaMs = durDelta,
                        albumMatched = albumMatched,
                        audioHint = cand.audioHint,
                    )
                    bestQuality = cand.qualityRank
                }
            }
            return best
        }

        fun matchCollection(tracks: List<SongsModel>, index: LocalLibraryIndex): CollectionLocalMatch {
            val musicTracks = tracks.filter {
                it.spotifyTrackId.isNotBlank() &&
                    !it.url.startsWith("episode:") &&
                    !it.url.startsWith("chapter:")
            }.distinctBy { it.spotifyTrackId }
            if (index.isEmpty || musicTracks.isEmpty()) {
                return CollectionLocalMatch(emptyMap(), musicTracks.size)
            }
            val map = LinkedHashMap<String, LocalLibraryMatch>()
            for (s in musicTracks) {
                match(s, index)?.let { map[s.spotifyTrackId] = it }
            }
            return CollectionLocalMatch(map, musicTracks.size)
        }

        private fun scoreArtists(
            songArtists: Set<String>,
            songNorm: String,
            candArtists: Set<String>,
            candNorm: String,
        ): Int {
            if (songNorm.isEmpty() || candNorm.isEmpty()) return 5
            if (songNorm == candNorm) return 30
            val overlap = songArtists.any { sa ->
                candArtists.any { ca -> sa == ca || (sa.length >= 4 && ca.length >= 4 && (sa in ca || ca in sa)) }
            }
            if (overlap) return 24
            if (minOf(songNorm.length, candNorm.length) >= 4 && (songNorm in candNorm || candNorm in songNorm)) return 20
            // Distinct non-empty artists -> reject false match (e.g. cover song with same title/length).
            return -1
        }

        internal fun foldAccents(raw: String): String =
            Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replace(COMBINING_MARKS, "")
                .lowercase(Locale.ROOT)

        internal fun cleanRemaster(raw: String): String =
            raw.trim().replace(REMASTER_TAG, "").trim()

        internal fun coreTitle(raw: String): String {
            var s = foldAccents(raw).trim()
            s = s.replace(FEAT_SUFFIX, "").replace(FEAT_INLINE, "")
            s = s.replace(EDITION_PAREN, "").replace(EDITION_DASH, "")
            s = s.replace(REMASTER_TAG, "")
            return alphaNum(s)
        }

        internal fun extractEditions(raw: String): Set<String> {
            val lower = foldAccents(raw)
            val found = LinkedHashSet<String>()
            for (marker in EDITION_MARKERS) {
                val pattern = Regex("""(^|[^a-z0-9])${Regex.escape(marker)}([^a-z0-9]|$)""")
                if (pattern.containsMatchIn(lower)) {
                    found += if (marker == "a cappella") "acapella" else marker
                }
            }
            return found
        }

        private fun splitArtists(raw: String): Set<String> =
            foldAccents(raw)
                .split(ARTIST_SPLIT)
                .map(::alphaNum)
                .filter { it.isNotEmpty() }
                .toSet()

        private fun alphaNum(raw: String): String =
            foldAccents(raw).filter { it.isLetterOrDigit() }
    }
}
