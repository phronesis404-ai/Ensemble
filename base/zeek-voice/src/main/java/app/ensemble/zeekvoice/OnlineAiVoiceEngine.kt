/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Optional, opt-in online AI TTS client compatible with OpenAI's `/v1/audio/speech` API
 * (works with OpenAI `gpt-4o-mini-tts` / `tts-1` and self-hosted OpenAI-compatible servers such
 * as Kokoro-FastAPI, OpenedAI Speech, or proxies).
 *
 * Uses minimal RAM on-device because speech is synthesized remotely and streamed as MP3.
 * Never makes a network request unless the user explicitly selects or previews an online voice.
 */
class OnlineAiVoiceEngine(
    context: Context,
    private val configProvider: () -> OnlineTtsConfig,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build(),
) {
    private val appContext = context.applicationContext
    @Volatile private var activeCall: Call? = null
    @Volatile private var activePlayer: MediaPlayer? = null
    @Volatile private var stopRequested = false

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Fetches speech audio as a temporary MP3 before ducking music so latency stays silent. */
    suspend fun fetchMp3(
        text: String,
        voice: VoiceDescriptor,
        speed: Float,
    ): Result<File> = withContext(Dispatchers.IO) {
        stopRequested = false
        val config = configProvider()
        val endpoint = speechEndpoint(config.baseUrl)
            ?: return@withContext Result.failure(IllegalStateException("Enter a valid http:// or https:// TTS base URL."))
        if (!config.isConfigured) {
            return@withContext Result.failure(IllegalStateException("Add your API key for ${hostLabel(config.baseUrl)} first."))
        }
        val selectedVoice = voice.id.removePrefix(OnlineTtsConfig.VOICE_ID_PREFIX)
            .trim()
            .ifBlank { config.voice.trim() }
            .ifBlank { OnlineTtsConfig.DEFAULT_VOICE }

        val payload = JSONObject().apply {
            put("model", config.model.trim().ifBlank { OnlineTtsConfig.DEFAULT_MODEL })
            put("input", text)
            put("voice", selectedVoice)
            put("response_format", "mp3")
            put("speed", speed.coerceIn(VoiceRepository.MIN_RATE, VoiceRepository.MAX_RATE).toDouble())
        }.toString()

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        if (config.apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
        }

        val call = client.newCall(reqBuilder.build())
        activeCall = call
        val outFile = File(appContext.cacheDir, "zeek-voice-online-${System.nanoTime()}.mp3")
        try {
            currentCoroutineContext().ensureActive()
            call.execute().use { res ->
                if (!res.isSuccessful) {
                    val message = when (res.code) {
                        401, 403 -> "Online AI rejected the API key (HTTP ${res.code})"
                        404 -> "TTS endpoint not found — check base URL (HTTP 404)"
                        429 -> "Online AI rate limit reached (HTTP 429)"
                        else -> "Online AI returned HTTP ${res.code}"
                    }
                    return@withContext Result.failure(IllegalStateException(message))
                }
                val body = res.body
                FileOutputStream(outFile).use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_AUDIO_BYTES) {
                                throw IllegalStateException("Online AI audio response exceeded 4 MB limit")
                            }
                            out.write(buf, 0, n)
                        }
                        out.flush()
                    }
                }
                if (outFile.length() == 0L) {
                    throw IllegalStateException("Online AI returned empty audio")
                }
                Result.success(outFile)
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            outFile.delete()
            throw cancelled
        } catch (t: Throwable) {
            outFile.delete()
            val msg = t.message.orEmpty()
            val friendly = if (msg.contains("CLEARTEXT", ignoreCase = true)) {
                IllegalStateException("HTTP is blocked except on localhost — use https:// for remote servers.", t)
            } else {
                t
            }
            Result.failure(friendly)
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    /** Plays a downloaded MP3 while music ducking is held, then always deletes the temp file. */
    suspend fun playMp3(file: File): SynthesisResult = withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() == 0L) {
            file.delete()
            return@withContext SynthesisResult.Error("Online AI audio file was missing")
        }
        var mp: MediaPlayer? = null
        try {
            if (stopRequested) return@withContext SynthesisResult.SpokenDirectly
            mp = MediaPlayer().apply {
                setAudioAttributes(speechAttributes)
                setDataSource(file.absolutePath)
                prepare()
            }
            activePlayer = mp
            val maxWaitMs = (mp.duration.coerceIn(500, 30_000) + 1_500).toLong()
            val deadline = System.currentTimeMillis() + maxWaitMs
            mp.start()
            while (!stopRequested && currentCoroutineContext().isActive && System.currentTimeMillis() < deadline) {
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                if (!playing) break
                delay(50L)
            }
            SynthesisResult.SpokenDirectly
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            SynthesisResult.Error(t.message?.take(120) ?: "Could not play online AI audio")
        } finally {
            if (activePlayer === mp) activePlayer = null
            runCatching { mp?.stop() }
            runCatching { mp?.release() }
            file.delete()
        }
    }

    fun stop() {
        stopRequested = true
        runCatching { activeCall?.cancel() }
        activeCall = null
        val mp = activePlayer
        activePlayer = null
        runCatching { mp?.stop() }
        runCatching { mp?.release() }
    }

    companion object {
        private const val MAX_AUDIO_BYTES = 4L * 1024L * 1024L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** Normalizes an OpenAI-compatible base URL to its `/audio/speech` endpoint. */
        fun speechEndpoint(rawBaseUrl: String): String? {
            val trimmed = rawBaseUrl.trim().trimEnd('/')
            if (trimmed.isBlank()) return null
            val lower = trimmed.lowercase()
            if (!lower.startsWith("https://") && !lower.startsWith("http://")) return null
            val candidate = if (lower.endsWith("/audio/speech")) trimmed else "$trimmed/audio/speech"
            val host = runCatching { URI(candidate).host }.getOrNull()
            return candidate.takeIf { !host.isNullOrBlank() }
        }

        fun hostLabel(rawBaseUrl: String): String =
            runCatching { URI(rawBaseUrl.trim()).host }.getOrNull()?.takeIf(String::isNotBlank) ?: "online endpoint"

        fun voiceDescriptor(config: OnlineTtsConfig, voiceOverride: String? = null): VoiceDescriptor {
            val chosen = voiceOverride?.trim()?.ifBlank { null }
                ?: config.voice.trim().ifBlank { OnlineTtsConfig.DEFAULT_VOICE }
            return VoiceDescriptor(
                id = "${OnlineTtsConfig.VOICE_ID_PREFIX}$chosen",
                name = "${chosen.replaceFirstChar { it.uppercaseChar() }} (Online AI)",
                description = "Natural cloud voice via ${hostLabel(config.baseUrl)} (${config.model}).",
                languageTag = "en",
                languageLabel = "Online AI",
                engine = VoiceEngineType.ONLINE_OPENAI,
                speakerId = 0,
                modelId = null,
                license = "BYO API / Server",
                accentTag = "Cloud · Low RAM",
            )
        }
    }
}
