/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Stores metadata and local WAV paths for user-created custom voice profiles.
 * All audio stays strictly inside app-private storage (`filesDir/zeek-voice/custom_profiles`).
 */
class CustomVoiceProfileStore(context: Context) {
    private val appContext = context.applicationContext
    private val profilesDir = File(appContext.filesDir, "zeek-voice/custom_profiles")
    private val indexFile = File(profilesDir, "profiles.json")

    private val _profiles = MutableStateFlow<List<VoiceProfile>>(emptyList())
    val profiles: StateFlow<List<VoiceProfile>> = _profiles.asStateFlow()

    init {
        profilesDir.mkdirs()
        reload()
    }

    fun profilesDir(): File = profilesDir.apply { mkdirs() }

    @Synchronized
    fun reload() {
        val loaded = runCatching {
            if (!indexFile.isFile) return@runCatching emptyList()
            val arr = JSONArray(indexFile.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val wavPath = obj.optString("wavPath", "")
                    if (wavPath.isBlank() || !File(wavPath).isFile) continue
                    add(
                        VoiceProfile(
                            id = obj.optString("id"),
                            displayName = obj.optString("displayName", "Custom Voice"),
                            wavPath = wavPath,
                            durationMs = obj.optLong("durationMs", 0L),
                            createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                            engine = VoiceEngineType.POCKET_TTS,
                            sampleRate = obj.optInt("sampleRate", 24_000),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
        _profiles.value = loaded
    }

    @Synchronized
    fun createProfile(displayName: String, sourceWav: File, durationMs: Long, sampleRate: Int = 24_000): VoiceProfile {
        profilesDir.mkdirs()
        val id = UUID.randomUUID().toString().take(12)
        val dest = File(profilesDir, "profile_$id.wav")
        if (sourceWav.canonicalFile != dest.canonicalFile) {
            sourceWav.copyTo(dest, overwrite = true)
        }
        val profile = VoiceProfile(
            id = id,
            displayName = displayName.trim().ifBlank { "My Custom Voice" }.take(36),
            wavPath = dest.absolutePath,
            durationMs = durationMs.coerceAtLeast(0L),
            createdAtMs = System.currentTimeMillis(),
            engine = VoiceEngineType.POCKET_TTS,
            sampleRate = sampleRate,
        )
        val updated = _profiles.value + profile
        persist(updated)
        _profiles.value = updated
        return profile
    }

    @Synchronized
    fun deleteProfile(id: String): Boolean {
        val target = _profiles.value.firstOrNull { it.id == id } ?: return false
        runCatching { File(target.wavPath).delete() }
        val updated = _profiles.value.filterNot { it.id == id }
        persist(updated)
        _profiles.value = updated
        return true
    }

    fun storageBytes(): Long = profilesDir.takeIf { it.isDirectory }
        ?.walkTopDown()?.filter { it.isFile && it.extension.lowercase() == "wav" }
        ?.sumOf { it.length() } ?: 0L

    private fun persist(list: List<VoiceProfile>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("displayName", p.displayName)
                    put("wavPath", p.wavPath)
                    put("durationMs", p.durationMs)
                    put("createdAtMs", p.createdAtMs)
                    put("sampleRate", p.sampleRate)
                },
            )
        }
        val tmp = File(profilesDir, "profiles.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(indexFile)
    }
}
