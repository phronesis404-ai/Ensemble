/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import com.music.spotui.data.entity.SongsModel
import com.music.spotui.di.Graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Tempo for Spotify tracks, which the app cannot analyse locally. Ported from the DJ Mode
 * extension (io.github.y1ad.djmode 1.2.7): Deezer first (its track endpoint reports a BPM), then
 * SonoVault when the listener supplied a key and Deezer reports 0.
 *
 * Unlike the extension this never invents a tempo. The extension's last resort hashed the title
 * into a pseudo-BPM so every song had a number; here an unknown tempo stays unknown (the planner
 * treats that as neutral), and every tempo carries the name of the service it came from.
 */
object ZeekTempo {
    data class Tempo(val bpm: Double, val source: String)

    private sealed interface Outcome {
        data class Found(val tempo: Tempo) : Outcome
        /** The services answered and have no tempo for this track: worth remembering for a while. */
        data object Missing : Outcome
        /** Offline, rate limited or timed out: say nothing, try again next time. */
        data object Failed : Outcome
    }

    private data class Entry(val bpm: Double, val source: String, val at: Long)

    private const val DEEZER = "https://api.deezer.com"
    private const val SONOVAULT = "https://api.sonovault.now"
    private const val SOURCE_DEEZER = "Deezer"
    private const val SOURCE_SONOVAULT = "SonoVault"
    private const val POSITIVE_TTL_MS = 30L * 24 * 60 * 60_000
    private const val NEGATIVE_TTL_MS = 12L * 60 * 60_000
    private const val MAX_ENTRIES = 600
    private const val SONOVAULT_BACKOFF_MS = 60_000L
    private const val PARALLEL = 8
    private const val MAX_BATCH_LOOKUPS = 24

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http by lazy {
        OkHttpClient.Builder().callTimeout(2_500, TimeUnit.MILLISECONDS).followRedirects(true).build()
    }

    private val lock = Any()
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?) = size > MAX_ENTRIES
    }
    /** Tempos found this run, by Spotify track id, so a queue row can show its BPM. */
    val known = mutableStateMapOf<String, Tempo>()

    @Volatile private var loaded = false
    @Volatile private var sonoVaultBackoffUntil = 0L

    /** The tempo of one track, or null when unknown, offline or the feature is off. */
    suspend fun lookup(title: String, artist: String, trackId: String? = null): Tempo? {
        if (!ZeekTempoPrefs.enabled || title.isBlank()) return null
        ensureLoaded()
        val key = keyOf(artist, title)
        cached(key)?.let {
            return if (it.bpm > 0.0) Tempo(it.bpm, it.source).also { tempo ->
                if (!trackId.isNullOrBlank()) recordKnown(mapOf(trackId to tempo))
            } else null
        }
        val outcome = withContext(Dispatchers.IO) {
            try {
                fetch(title, artist)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                Outcome.Failed
            }
        }
        return when (outcome) {
            is Outcome.Found -> {
                remember(key, outcome.tempo.bpm, outcome.tempo.source)
                persist()
                if (!trackId.isNullOrBlank()) recordKnown(mapOf(trackId to outcome.tempo))
                outcome.tempo
            }
            Outcome.Missing -> { remember(key, 0.0, ""); persist(); null }
            Outcome.Failed -> null
        }
    }

    /**
     * Tempos for a batch, by Spotify track id, within [budgetMs]. Whatever finished in time is
     * returned; the rest is simply unknown this round and is fetched on the next refill.
     */
    suspend fun lookupAll(songs: List<SongsModel>, budgetMs: Long = 5_500L): Map<String, Tempo> {
        if (!ZeekTempoPrefs.enabled || songs.isEmpty()) return emptyMap()
        val found = ConcurrentHashMap<String, Tempo>()
        val gate = Semaphore(PARALLEL)
        val prioritized = songs.take(MAX_BATCH_LOOKUPS)
        withTimeoutOrNull(budgetMs) {
            coroutineScope {
                prioritized.map { song ->
                    async {
                        val tempo = gate.withPermit {
                            lookup(song.title, leadArtist(song.singer), trackId = song.spotifyTrackId.takeIf(String::isNotBlank))
                        }
                        if (tempo != null && song.spotifyTrackId.isNotBlank()) found[song.spotifyTrackId] = tempo
                    }
                }.awaitAll()
            }
        }
        if (found.isNotEmpty()) recordKnown(found)
        return found
    }

    /** SnapshotStateMap must only be mutated on Main to avoid concurrent composition races. */
    private suspend fun recordKnown(entries: Map<String, Tempo>) {
        if (entries.isEmpty()) return
        withContext(Dispatchers.Main.immediate) {
            if (known.size > 300) known.clear()
            known.putAll(entries)
        }
    }

    /**
     * Drops cached "no BPM found" entries so tracks that previously missed on Deezer are retried
     * immediately after the user supplies or updates a SonoVault API key.
     */
    internal fun clearNegativeCache() {
        val removed = synchronized(lock) {
            val iterator = cache.entries.iterator()
            var changed = false
            while (iterator.hasNext()) {
                if (iterator.next().value.bpm <= 0.0) {
                    iterator.remove()
                    changed = true
                }
            }
            changed
        }
        if (removed) persist()
    }

    fun leadArtist(singer: String): String = singer.split(", ", " & ", " feat. ", " ft. ").first().trim()

    // ---- network ----------------------------------------------------------------------------

    private fun fetch(title: String, artist: String): Outcome {
        val clean = cleanTitle(title)
        var answered = false
        var deezerId: Long? = null
        val queries = listOf("artist:\"${artist.replace('"', ' ')}\" track:\"${clean.replace('"', ' ')}\"", "$artist $clean")
        for (query in queries) {
            val body = get("$DEEZER/search/track?q=${enc(query)}&limit=5") ?: continue
            if (isDeezerError(body)) continue
            answered = true
            deezerId = parseDeezerSearch(body).firstOrNull { matches(it, clean, artist) }?.id
            if (deezerId != null) break
        }
        var bpm = 0.0
        if (deezerId != null) {
            val body = get("$DEEZER/track/$deezerId")
            if (body != null && !isDeezerError(body)) bpm = parseDeezerBpm(body) ?: 0.0
        }
        if (bpm > 0.0) return Outcome.Found(Tempo(bpm, SOURCE_DEEZER))
        sonoVaultBpm(clean, artist)?.let { return Outcome.Found(Tempo(it, SOURCE_SONOVAULT)) }
        return if (answered) Outcome.Missing else Outcome.Failed
    }

    private fun sonoVaultBpm(title: String, artist: String): Double? {
        val key = ZeekTempoPrefs.sonoVaultKey.trim()
        if (key.isEmpty() || System.currentTimeMillis() < sonoVaultBackoffUntil) return null
        val url = "$SONOVAULT/v1/tracks/search?title=${enc(title)}" + if (artist.isNotBlank()) "&artist=${enc(artist)}" else ""
        return try {
            http.newCall(Request.Builder().url(url).header("x-api-key", key).build()).execute().use { response ->
                if (response.code == 429) {
                    sonoVaultBackoffUntil = System.currentTimeMillis() + SONOVAULT_BACKOFF_MS
                    return null
                }
                if (!response.isSuccessful) return null
                parseSonoVaultBpm(response.body.string())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }

    private fun get(url: String): String? = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) it.body.string() else null }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")

    // ---- parsing and matching (pure, unit-tested) --------------------------------------------

    internal data class DeezerHit(val id: Long, val title: String, val artist: String)

    /** Deezer reports errors as a 200 with an "error" object. */
    internal fun isDeezerError(body: String): Boolean =
        runCatching { json.parseToJsonElement(body).jsonObject.containsKey("error") }.getOrDefault(true)

    internal fun parseDeezerSearch(body: String): List<DeezerHit> = runCatching {
        (json.parseToJsonElement(body).jsonObject["data"] as? JsonArray).orEmpty().mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            val title = (o["title"] as? JsonPrimitive)?.content ?: return@mapNotNull null
            val artist = ((o["artist"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content.orEmpty()
            DeezerHit(id, title, artist)
        }
    }.getOrDefault(emptyList())

    /** Deezer's `bpm` is 0 for tracks it has not analysed; that is "unknown", not a tempo. */
    internal fun parseDeezerBpm(body: String): Double? = runCatching {
        val bpm = (json.parseToJsonElement(body).jsonObject["bpm"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        bpm.takeIf { it.isFinite() && it >= MIN_BPM && it <= MAX_BPM }?.let { Math.round(it * 10.0) / 10.0 }
    }.getOrNull()

    /** The extension's reading of SonoVault: `results[0]`, `data[0]`, `track` or the root. */
    internal fun parseSonoVaultBpm(body: String): Double? = runCatching {
        val root = json.parseToJsonElement(body).jsonObject
        val first = ((root["results"] as? JsonArray) ?: (root["data"] as? JsonArray))?.firstOrNull() as? JsonObject
            ?: (root["track"] as? JsonObject) ?: root
        val bpm = (first["bpm"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        bpm.takeIf { it.isFinite() && it >= MIN_BPM && it <= MAX_BPM }?.let { Math.round(it).toDouble() }
    }.getOrNull()

    /** "Song (feat. X)" and "Song - 2011 Remastered Version" are the song for lookup purposes. */
    internal fun cleanTitle(title: String): String = title
        .replace(Regex("""\s*[(\[]\s*(feat|ft|with)\b.*?[)\]]""", RegexOption.IGNORE_CASE), "")
        .replace(Regex("""\s+-\s+(\d{4}\s+)?(remaster(ed)?|remastered version|single version|mono|stereo)\b.*$""", RegexOption.IGNORE_CASE), "")
        .trim()

    internal fun normalize(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()

    internal fun matches(hit: DeezerHit, title: String, artist: String): Boolean {
        val wantedTitle = normalize(cleanTitle(title))
        val gotTitle = normalize(cleanTitle(hit.title))
        val titleOk = wantedTitle.isNotEmpty() && wantedTitle == gotTitle
        // A remix is a different tempo: "Song" must not match "Song (Club Remix)".
        val remixMismatch = (wantedTitle.contains("remix") != gotTitle.contains("remix")) ||
            (wantedTitle.contains("live") != gotTitle.contains("live"))
        val wantedArtist = normalize(artist)
        val gotArtist = normalize(hit.artist)
        val artistOk = wantedArtist.isEmpty() || gotArtist.isEmpty() || wantedArtist == gotArtist ||
            gotArtist.contains(wantedArtist) || wantedArtist.contains(gotArtist)
        return titleOk && !remixMismatch && artistOk
    }

    private fun keyOf(artist: String, title: String) = "${normalize(artist)}|${normalize(cleanTitle(title))}"

    private const val MIN_BPM = 40.0
    private const val MAX_BPM = 240.0

    // ---- cache ----------------------------------------------------------------------------

    private fun cached(key: String): Entry? = synchronized(lock) {
        val entry = cache[key] ?: return null
        val ttl = if (entry.bpm > 0.0) POSITIVE_TTL_MS else NEGATIVE_TTL_MS
        if (System.currentTimeMillis() - entry.at > ttl) { cache.remove(key); null } else entry
    }

    private fun remember(key: String, bpm: Double, source: String) = synchronized(lock) {
        cache[key] = Entry(bpm, source, System.currentTimeMillis())
    }

    private fun prefs() = Graph.app.getSharedPreferences("zeek_tempo_cache", android.content.Context.MODE_PRIVATE)

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val raw = prefs().getString("entries", null) ?: return@runCatching
                (json.parseToJsonElement(raw) as? JsonObject)?.forEach { (key, value) ->
                    val parts = (value as? JsonPrimitive)?.content?.split(';') ?: return@forEach
                    val bpm = parts.getOrNull(0)?.toDoubleOrNull() ?: return@forEach
                    val at = parts.getOrNull(2)?.toLongOrNull() ?: return@forEach
                    cache[key] = Entry(bpm, parts.getOrNull(1).orEmpty(), at)
                }
            }
            loaded = true
        }
    }

    private fun persist() {
        val snapshot = synchronized(lock) { cache.entries.map { it.key to it.value } }
        val text = JsonObject(snapshot.associate { (key, e) -> key to JsonPrimitive("${e.bpm};${e.source};${e.at}") }).toString()
        runCatching { prefs().edit().putString("entries", text).apply() }
    }
}

/** How far a candidate's tempo may sit from the one playing, as in the extension's BPM range. */
enum class TempoRange(val tolerance: Double, val label: String) {
    TIGHT(0.04, "Tight (±4%)"),
    NORMAL(0.08, "Normal (±8%)"),
    WIDE(0.12, "Wide (±12%)");

    /** True when [candidate] is within the range of [current]; half and double time count as a match. */
    fun accepts(current: Double, candidate: Double, halfDouble: Boolean): Boolean {
        if (current <= 0.0 || candidate <= 0.0) return false
        var distance = abs(candidate - current)
        if (halfDouble) distance = minOf(distance, abs(candidate * 2 - current), abs(candidate / 2 - current))
        return distance / current <= tolerance
    }
}

/** DJ tempo settings, kept beside the other Zeek state (the extension's "range", "half" and key). */
object ZeekTempoPrefs {
    private const val FILE = "zeek_tempo_prefs"
    private fun sp() = Graph.app.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)

    private val enabledState = mutableStateOf(sp().getBoolean("enabled", true))
    private val rangeState = mutableIntStateOf(sp().getInt("range", TempoRange.NORMAL.ordinal))
    private val halfDoubleState = mutableStateOf(sp().getBoolean("half_double", true))
    private val sonoVaultKeyState = mutableStateOf(sp().getString("sonovault_key", "").orEmpty())

    val enabled: Boolean get() = enabledState.value
    val range: Int get() = rangeState.intValue
    val halfDouble: Boolean get() = halfDoubleState.value
    val sonoVaultKey: String get() = sonoVaultKeyState.value

    val tempoRange: TempoRange get() = TempoRange.entries.getOrElse(range) { TempoRange.NORMAL }

    fun setEnabled(value: Boolean) { enabledState.value = value; sp().edit().putBoolean("enabled", value).apply() }
    fun setRange(value: TempoRange) { rangeState.intValue = value.ordinal; sp().edit().putInt("range", value.ordinal).apply() }
    fun setHalfDouble(value: Boolean) { halfDoubleState.value = value; sp().edit().putBoolean("half_double", value).apply() }
    fun setSonoVaultKey(value: String) {
        val cleaned = value.trim()
        val changed = cleaned != sonoVaultKeyState.value
        sonoVaultKeyState.value = cleaned
        sp().edit().putString("sonovault_key", cleaned).apply()
        if (changed && cleaned.isNotEmpty()) ZeekTempo.clearNegativeCache()
    }
}
