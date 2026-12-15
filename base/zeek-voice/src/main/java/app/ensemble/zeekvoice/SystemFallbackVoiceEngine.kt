/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight offline-only fallback engine backed by Android's built-in `TextToSpeech`.
 * Strictly filters out any voice requiring network access.
 */
class SystemFallbackVoiceEngine(context: Context) : VoiceEngine {
    override val engineType: VoiceEngineType = VoiceEngineType.SYSTEM_FALLBACK

    private val appContext = context.applicationContext
    @Volatile private var engine: TextToSpeech? = null
    @Volatile private var ready = false
    @Volatile private var selectedName: String = ""
    @Volatile private var currentRate: Float = 1.0f
    @Volatile private var currentPitch: Float = 1.0f
    private val pendingUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    override val isReady: Boolean get() = ready
    override val loadedModelId: String? get() = null

    init {
        engine = TextToSpeech(appContext) { status ->
            val tts = engine ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS) return@TextToSpeech
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { pendingUtterances.remove(it)?.complete(true) }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { pendingUtterances.remove(it)?.complete(false) }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    utteranceId?.let { pendingUtterances.remove(it)?.complete(false) }
                }
            })
            tts.setSpeechRate(currentRate)
            tts.setPitch(currentPitch)
            ready = true
            if (selectedName.isNotBlank()) applySystemVoice(selectedName)
        }
    }

    @Synchronized
    fun availableLocalVoices(): List<VoiceDescriptor> = engine?.voices.orEmpty()
        .filterNot { it.isNetworkConnectionRequired }
        .map {
            VoiceCatalog.systemVoiceDescriptor(
                name = it.name,
                localeLabel = it.locale.getDisplayName(it.locale),
                quality = it.quality,
            )
        }
        .distinctBy { it.systemVoiceName }
        .sortedWith(compareByDescending<VoiceDescriptor> { it.description }.thenBy { it.name })

    @Synchronized
    override fun load(
        voice: VoiceDescriptor,
        modelDir: String?,
        referenceWavPath: String?,
        threads: Int,
    ): Boolean {
        val targetName = voice.systemVoiceName.orEmpty()
        selectedName = targetName
        return if (!ready) false else applySystemVoice(targetName)
    }

    @Synchronized
    private fun applySystemVoice(name: String): Boolean {
        val tts = engine ?: return false
        val voices = tts.voices.orEmpty().filterNot { it.isNetworkConnectionRequired }
        val desiredLocale = Locale.getDefault()
        val chosen = voices.firstOrNull { it.name == name }
            ?: voices.filter { it.locale.language == desiredLocale.language }.maxByOrNull { it.quality }
            ?: voices.firstOrNull { it.locale.language == Locale.US.language }
            ?: voices.firstOrNull()
            ?: return false
        val ok = tts.setVoice(chosen) == TextToSpeech.SUCCESS
        if (ok) selectedName = chosen.name
        return ok
    }

    override fun unload() {
        stop()
    }

    override suspend fun synthesize(
        text: String,
        voice: VoiceDescriptor,
        speed: Float,
        pitch: Float,
    ): SynthesisResult {
        val tts = engine ?: return SynthesisResult.Error("System speech engine unavailable")
        if (!ready) return SynthesisResult.Error("System speech engine is starting up")
        val targetName = voice.systemVoiceName.orEmpty()
        if (targetName.isNotBlank() && targetName != selectedName) {
            applySystemVoice(targetName)
        }
        if (tts.voice?.isNetworkConnectionRequired != false && !applySystemVoice(selectedName)) {
            return SynthesisResult.Error("No offline device voice is installed")
        }
        currentRate = speed.coerceIn(0.75f, 1.25f)
        currentPitch = pitch.coerceIn(0.85f, 1.15f)
        tts.setSpeechRate(currentRate)
        tts.setPitch(currentPitch)

        val id = UUID.randomUUID().toString()
        val done = CompletableDeferred<Boolean>()
        pendingUtterances[id] = done
        val queued = tts.speak(text.take(MAX_UTTERANCE_CHARS), TextToSpeech.QUEUE_FLUSH, null, id)
        if (queued != TextToSpeech.SUCCESS) {
            pendingUtterances.remove(id)
            return SynthesisResult.Error("Device speech refused utterance")
        }
        return try {
            val ok = withTimeoutOrNull(UTTERANCE_TIMEOUT_MS) { done.await() } ?: false
            if (ok) SynthesisResult.SpokenDirectly else SynthesisResult.Error("Speech stopped or timed out")
        } finally {
            pendingUtterances.remove(id)
        }
    }

    override fun stop() {
        engine?.stop()
        pendingUtterances.values.forEach { it.complete(false) }
        pendingUtterances.clear()
    }

    fun installVoiceDataIntent(): Intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)

    @Synchronized
    override fun close() {
        ready = false
        stop()
        engine?.shutdown()
        engine = null
    }

    companion object {
        private const val MAX_UTTERANCE_CHARS = 240
        private const val UTTERANCE_TIMEOUT_MS = 18_000L
    }
}
