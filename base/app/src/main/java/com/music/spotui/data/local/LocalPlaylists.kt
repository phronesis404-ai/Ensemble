package com.music.spotui.data.local
import app.myspoti.host.android.AppLog

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** One occurrence of a phone file in a list (its own [key]: the same file can be there twice). */
data class LocalItem(
    val key: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artUri: String,
    /** Stored source identity for generated mixed playlists; "LOCAL" remains the legacy default. */
    val source: String = "LOCAL",
    val spotifyTrackId: String = "",
) {
    fun toTrack() = LocalTrack(
        id = key.hashCode().toLong() and 0x7fffffffL,
        uri = Uri.parse(uri), title = title, artist = artist, album = album,
        durationMs = durationMs, artUri = Uri.parse(artUri),
    )

    fun toSongModel(): com.music.spotui.data.entity.SongsModel? {
        val id = spotifyTrackId.ifBlank {
            uri.removePrefix("spotify:track:").takeIf { uri.startsWith("spotify:track:") }.orEmpty()
        }
        val playUri = when {
            uri.startsWith("local:") -> uri
            uri.startsWith("spotify:track:") -> uri
            id.isNotBlank() -> "spotify:track:$id"
            else -> return null
        }
        return com.music.spotui.data.entity.SongsModel(
            id = key.hashCode() and 0x7fffffff,
            title = title, album = album, singer = artist, coverUri = artUri, url = playUri,
            spotifyTrackId = id, durationMs = durationMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(),
        )
    }

    companion object {
        fun of(t: LocalTrack) = LocalItem(
            key = UUID.randomUUID().toString(), uri = t.uri.toString(), title = t.title,
            artist = t.artist, album = t.album, durationMs = t.durationMs, artUri = t.artUri.toString(),
            source = "LOCAL",
        )

        fun ofSong(song: com.music.spotui.data.entity.SongsModel, source: String, stableKey: String = ""): LocalItem =
            LocalItem(
                key = stableKey.ifBlank { UUID.randomUUID().toString() },
                uri = song.url, title = song.title, artist = song.singer, album = song.album,
                durationMs = song.durationMs.toLong().coerceAtLeast(0L), artUri = song.coverUri,
                source = source, spotifyTrackId = song.spotifyTrackId,
            )
    }
}

/** A playlist kept on this phone only (Spotify cannot hold phone files). */
data class LocalPlaylist(
    val id: String,
    val name: String,
    val items: List<LocalItem>,
    val createdAt: Long,
    val generatedMonth: String = "",
    val generatedOwner: String = "",
) {
    val isMonthlyMix: Boolean get() = generatedMonth.isNotBlank()
}

/**
 * Playlists of phone files, and phone files added to Spotify playlists ("Added on this
 * device"). Stored in the app's files; nothing is sent to Spotify, whose API does not
 * accept local files.
 */
object LocalPlaylists {
    private const val VERSION = 1
    private lateinit var file: File
    private val lock = Any()

    val playlists: SnapshotStateMap<String, LocalPlaylist> = mutableStateMapOf()
    /** Spotify playlist id → phone files added to it on this phone. */
    val additions: SnapshotStateMap<String, List<LocalItem>> = mutableStateMapOf()

    @Volatile private var loaded = false

    fun init(context: Context) {
        if (::file.isInitialized) return
        file = File(context.filesDir, "local_playlists.json")
        // Read off the main thread; the screens show the lists as they land, and a change made
        // before then reads the file first ([ensureLoaded]) so it cannot overwrite it.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { ensureLoaded() }
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(lock) {
            if (loaded || !::file.isInitialized) return
            loaded = true
            runCatching { read(file.readText()) }
        }
    }

    /** Stable per calendar month and active account profile. */
    fun monthlyMixId(periodKey: String, owner: String = com.music.spotui.data.preferences.ProfilePrefs.profile()): String =
        "ensemble-monthly-mix-${owner.hashCode().toUInt().toString(16)}-$periodKey"

    /** Newest first; generated personal recaps remain private to the profile that created them. */
    fun list(): List<LocalPlaylist> {
        val owner = com.music.spotui.data.preferences.ProfilePrefs.profile()
        return playlists.values.filter { !it.isMonthlyMix || it.generatedOwner == owner }.sortedByDescending { it.createdAt }
    }

    fun create(name: String): LocalPlaylist {
        val p = LocalPlaylist(UUID.randomUUID().toString(), name.trim(), emptyList(), System.currentTimeMillis())
        update { playlists[p.id] = p }
        return p
    }

    /** Stable per calendar month: regeneration replaces contents instead of creating a duplicate. */
    fun putMonthlyMix(
        periodKey: String,
        name: String,
        items: List<LocalItem>,
        owner: String = com.music.spotui.data.preferences.ProfilePrefs.profile(),
    ): LocalPlaylist {
        require(periodKey.matches(Regex("\\d{4}-\\d{2}"))) { "Expected yyyy-MM month key" }
        val id = monthlyMixId(periodKey, owner)
        val existing = playlists[id]
        val mix = LocalPlaylist(id, name.trim(), items, existing?.createdAt ?: System.currentTimeMillis(), periodKey, owner)
        update { playlists[id] = mix }
        return mix
    }

    fun reorder(id: String, key: String, toIndex: Int) = update {
        playlists[id]?.let { playlist ->
            val from = playlist.items.indexOfFirst { it.key == key }
            if (from >= 0 && playlist.items.isNotEmpty()) {
                val items = playlist.items.toMutableList()
                val item = items.removeAt(from)
                items.add(toIndex.coerceIn(0, items.size), item)
                playlists[id] = playlist.copy(items = items)
            }
        }
    }

    fun rename(id: String, name: String) = update { playlists[id]?.let { playlists[id] = it.copy(name = name.trim()) } }
    fun delete(id: String) = update { playlists.remove(id) }

    fun add(id: String, track: LocalTrack) =
        update { playlists[id]?.let { playlists[id] = it.copy(items = it.items + LocalItem.of(track)) } }

    fun remove(id: String, key: String) =
        update { playlists[id]?.let { playlists[id] = it.copy(items = it.items.filterNot { i -> i.key == key }) } }

    fun addToSpotify(playlistId: String, track: LocalTrack) =
        update { additions[playlistId] = additions[playlistId].orEmpty() + LocalItem.of(track) }

    fun removeFromSpotify(playlistId: String, key: String) = update {
        val left = additions[playlistId].orEmpty().filterNot { it.key == key }
        if (left.isEmpty()) additions.remove(playlistId) else additions[playlistId] = left
    }

    /** Removes every playlist reference to a deleted device file URI (local playlists and Spotify additions). */
    fun removeUris(uris: Set<String>) {
        if (uris.isEmpty()) return
        synchronized(lock) {
            ensureLoaded()
            var changed = false
            for (id in playlists.keys.toList()) {
                val p = playlists[id] ?: continue
                val kept = p.items.filterNot { it.uri in uris || it.uri.removePrefix("local:") in uris }
                if (kept.size != p.items.size) {
                    playlists[id] = p.copy(items = kept)
                    changed = true
                }
            }
            for (id in additions.keys.toList()) {
                val list = additions[id] ?: continue
                val kept = list.filterNot { it.uri in uris || it.uri.removePrefix("local:") in uris }
                if (kept.size != list.size) {
                    if (kept.isEmpty()) additions.remove(id) else additions[id] = kept
                    changed = true
                }
            }
            if (changed && ::file.isInitialized) {
                runCatching { com.music.spotui.data.writeTextSafely(file, write()) }
                    .onFailure { AppLog.d("local playlists not saved: ${it.message}") }
            }
        }
    }

    private fun update(change: () -> Unit) {
        synchronized(lock) {
            ensureLoaded()
            change()
            if (::file.isInitialized) {
                runCatching { com.music.spotui.data.writeTextSafely(file, write()) }
                    .onFailure { AppLog.d("local playlists not saved: ${it.message}") }
            }
        }
    }

    // ── JSON ──

    private fun itemJson(i: LocalItem) = JSONObject().put("key", i.key).put("uri", i.uri).put("title", i.title)
        .put("artist", i.artist).put("album", i.album).put("duration", i.durationMs).put("art", i.artUri)
        .put("source", i.source).put("spotifyTrackId", i.spotifyTrackId)

    private fun itemOf(o: JSONObject) = LocalItem(o.getString("key"), o.getString("uri"), o.optString("title"),
        o.optString("artist"), o.optString("album"), o.optLong("duration"), o.optString("art"),
        o.optString("source", "LOCAL"), o.optString("spotifyTrackId"))

    private fun items(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { runCatching { itemOf(a!!.getJSONObject(it)) }.getOrNull() }

    internal fun write(): String {
        val lists = JSONArray()
        playlists.values.forEach { p ->
            lists.put(JSONObject().put("id", p.id).put("name", p.name).put("created", p.createdAt)
                .put("generatedMonth", p.generatedMonth).put("generatedOwner", p.generatedOwner)
                .put("items", JSONArray().apply { p.items.forEach { put(itemJson(it)) } }))
        }
        val adds = JSONObject()
        additions.forEach { (id, list) -> adds.put(id, JSONArray().apply { list.forEach { put(itemJson(it)) } }) }
        return JSONObject().put("version", VERSION).put("playlists", lists).put("additions", adds).toString()
    }

    internal fun read(text: String) {
        val o = JSONObject(text)
        if (o.optInt("version") != VERSION) return
        val lists = o.optJSONArray("playlists") ?: JSONArray()
        for (i in 0 until lists.length()) {
            val p = lists.getJSONObject(i)
            playlists[p.getString("id")] = LocalPlaylist(
                p.getString("id"), p.optString("name"), items(p.optJSONArray("items")), p.optLong("created"),
                p.optString("generatedMonth"), p.optString("generatedOwner"),
            )
        }
        val adds = o.optJSONObject("additions") ?: JSONObject()
        adds.keys().forEach { id -> items(adds.optJSONArray(id)).takeIf { it.isNotEmpty() }?.let { additions[id] = it } }
    }
}
