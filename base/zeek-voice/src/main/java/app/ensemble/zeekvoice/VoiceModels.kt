/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

/** Supported speech synthesis runtimes. Offline engines are the default; online AI is opt-in. */
enum class VoiceEngineType(val displayLabel: String) {
    KOKORO("Kokoro AI"),
    PIPER("Piper Lite"),
    POCKET_TTS("Pocket Clone"),
    ONLINE_OPENAI("Online AI"),
    SYSTEM_FALLBACK("System Offline"),
}

/** User-configured OpenAI-compatible `/v1/audio/speech` endpoint for optional online AI voices. */
data class OnlineTtsConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val apiKey: String = "",
    val model: String = DEFAULT_MODEL,
    val voice: String = DEFAULT_VOICE,
) {
    val isConfigured: Boolean
        get() {
            val clean = baseUrl.trim()
            val lower = clean.lowercase()
            if (!lower.startsWith("https://") && !lower.startsWith("http://")) return false
            val host = runCatching { java.net.URI(clean.trimEnd('/')).host }.getOrNull()
            if (host.isNullOrBlank()) return false
            if (voice.isBlank() || model.isBlank()) return false
            val needsKey = host.lowercase() == "api.openai.com" || host.lowercase().endsWith(".api.openai.com")
            return !needsKey || apiKey.isNotBlank()
        }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.openai.com/v1"
        const val DEFAULT_MODEL = "gpt-4o-mini-tts"
        const val DEFAULT_VOICE = "coral"
        const val VOICE_ID_PREFIX = "online:"
        val PRESET_VOICES = listOf(
            "coral", "nova", "alloy", "ash", "ballad",
            "echo", "fable", "onyx", "sage", "shimmer",
        )
    }
}

/** Delivery tone & energy preset applied to both spoken phrasing and prosody tuning. */
enum class VoiceStyle(
    val displayName: String,
    val description: String,
    val rateMultiplier: Float,
    val pitchMultiplier: Float,
) {
    NEUTRAL(
        displayName = "Neutral",
        description = "Calm, steady, understated delivery.",
        rateMultiplier = 0.88f,
        pitchMultiplier = 0.90f,
    ),
    BALANCED(
        displayName = "Balanced",
        description = "Natural conversational radio-host flow.",
        rateMultiplier = 1.00f,
        pitchMultiplier = 1.00f,
    ),
    ENERGETIC(
        displayName = "Energetic",
        description = "Upbeat, faster, punchier DJ energy.",
        rateMultiplier = 1.18f,
        pitchMultiplier = 1.12f,
    ),
}

/** How often Zeek is allowed to jump in with short commentary. */
enum class CommentaryFrequency(
    val displayName: String,
    val description: String,
    val minGapMs: Long,
    val allowTrackIntro: Boolean,
    val allowQueueChange: Boolean,
    val allowLikeReaction: Boolean,
    val trackIntroEveryN: Int,
) {
    OFF(
        displayName = "Off",
        description = "No spoken commentary.",
        minGapMs = Long.MAX_VALUE,
        allowTrackIntro = false,
        allowQueueChange = false,
        allowLikeReaction = false,
        trackIntroEveryN = Int.MAX_VALUE,
    ),
    LOW(
        displayName = "Light",
        description = "Only major vibe shifts and discoveries.",
        minGapMs = 180_000L,
        allowTrackIntro = false,
        allowQueueChange = false,
        allowLikeReaction = false,
        trackIntroEveryN = 10,
    ),
    MEDIUM(
        displayName = "Balanced",
        description = "Occasional radio-style transitions and mood shifts.",
        minGapMs = 75_000L,
        allowTrackIntro = true,
        allowQueueChange = true,
        allowLikeReaction = true,
        trackIntroEveryN = 4,
    ),
    HIGH(
        displayName = "Talkative",
        description = "More frequent DJ callouts between sets.",
        minGapMs = 35_000L,
        allowTrackIntro = true,
        allowQueueChange = true,
        allowLikeReaction = true,
        trackIntroEveryN = 2,
    ),
}

enum class CommentaryTrigger {
    TRACK_START,
    VIBE_SHIFT,
    QUEUE_CHANGE,
    TRACK_LIKED,
    TRACK_DISLIKED,
    DISCOVERY,
    STYLE_SHIFT,
    SLEEP_WIND_DOWN,
    TEST_PREVIEW,
}

enum class ModelInstallStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING,
    EXTRACTING,
    INSTALLED,
    ERROR,
}

data class ModelProgress(
    val modelId: String,
    val status: ModelInstallStatus,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val error: String? = null,
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Downloadable offline neural voice model bundle stored under app-private filesDir/zeek-voice/models.
 * Models are never bundled inside the APK.
 */
data class VoiceModelSpec(
    val id: String,
    val displayName: String,
    val engine: VoiceEngineType,
    val archiveUrl: String,
    val archiveBytes: Long,
    val sha256: String? = null,
    val requiredFiles: List<String>,
    val license: String,
    val minRamMb: Int,
    val supportedAbis: List<String> = listOf("arm64-v8a"),
    val requiresEspeakData: Boolean = false,
    val fileFormat: String = "tar.bz2",
    val quantizationNote: String = "",
    val modelFileName: String = "model.onnx",
    val voicesFileName: String = "voices.bin",
    val tokensFileName: String = "tokens.txt",
    val lexiconFileName: String = "",
    val qualityWarning: String? = null,
    val recommendedPhoneRam: String = "",
)

/** User-facing voice entry decoupled from underlying model filenames. */
data class VoiceDescriptor(
    val id: String,
    val name: String,
    val description: String,
    val languageTag: String,
    val languageLabel: String,
    val engine: VoiceEngineType,
    val speakerId: Int,
    val modelId: String?,
    val license: String,
    val accentTag: String = "",
    val recommended: Boolean = false,
    val qualityWarning: String? = null,
    val experimental: Boolean = false,
    val systemVoiceName: String? = null,
)

/** Local custom voice profile created from an imported or recorded WAV sample. */
data class VoiceProfile(
    val id: String,
    val displayName: String,
    val wavPath: String,
    val durationMs: Long,
    val createdAtMs: Long,
    val engine: VoiceEngineType = VoiceEngineType.POCKET_TTS,
    val sampleRate: Int = 24_000,
)

/** Live status exposed to Voice Studio and Zeek screens. */
data class SpeechStatus(
    val runtimeReady: Boolean = false,
    val sherpaRuntimeBundled: Boolean = false,
    val activeVoiceName: String = "",
    val activeEngine: VoiceEngineType = VoiceEngineType.SYSTEM_FALLBACK,
    val speaking: Boolean = false,
    val synthesizing: Boolean = false,
    val lastError: String? = null,
    val lastLine: String? = null,
    val lastLatencyMs: Long? = null,
)

/** Context snapshot handed to [ZeekCommentaryPolicy] when deciding what Zeek says. */
data class CommentaryContext(
    val trigger: CommentaryTrigger,
    val trackTitle: String = "",
    val artistName: String = "",
    val previousTrackTitle: String = "",
    val vibeName: String = "",
    val previousVibeName: String = "",
    val bpm: Int? = null,
    val previousBpm: Int? = null,
    val styleLabel: String = "",
    val queueCount: Int = 0,
    val sleepMinutes: Int = 0,
    val trackNumberInSession: Int = 0,
    val isPaused: Boolean = false,
    val isSeeking: Boolean = false,
    val isUserInteracting: Boolean = false,
    val nowMs: Long = System.currentTimeMillis(),
)
