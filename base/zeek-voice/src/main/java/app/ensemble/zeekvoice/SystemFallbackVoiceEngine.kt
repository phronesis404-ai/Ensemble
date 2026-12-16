/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Lightweight offline-only fallback engine backed by Android's built-in `TextToSpeech`.
 * Strictly filters out any voice requiring network access, produces distinct human-readable
 * labels for same-locale voices, and notifies [onReady] as soon as the OS engine finishes startup.
 */
class SystemFallbackVoiceEngine(
    context: Context,
    private val onReady: (() -> Unit)? = null,
) : VoiceEngine {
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
            runCatching {
                tts.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
            }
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
            onReady?.invoke()
        }
    }

    @Synchronized
    fun availableLocalVoices(): List<VoiceDescriptor> {
        if (!ready) return emptyList()
        val tts = engine ?: return emptyList()
        val raw = runCatching { tts.voices }.getOrNull().orEmpty()
            .filterNot { it.isNetworkConnectionRequired }
        if (raw.isEmpty()) return emptyList()

        // Drop alias/duplicate entries (e.g. `en-AU-language` alongside concrete `en-au-x-*-local` voices,
        // or `-local`/`-embedded` casing variants) and keep the highest-quality instance per key.
        val dedupedByKey = raw
            .groupBy { canonicalVoiceKey(it.name) }
            .values
            .map { group -> group.maxBy { it.quality } }
        val byLocale = dedupedByKey.groupBy { it.locale.toLanguageTag().lowercase(Locale.ROOT) }
        val filtered = byLocale.values.flatMap { group ->
            val concrete = group.filterNot { isGenericLocaleAlias(it.name) }
            if (concrete.isNotEmpty()) concrete else group
        }
        // Zeek is male: hide OS voices explicitly tagged female, keeping all male & untagged
        // entries (and falling back to unfiltered only if every voice on the device is female).
        val malePreferred = filtered.filterNot { isLikelyFemaleVoice(it.name) }.ifEmpty { filtered }

        val deviceLocale = Locale.getDefault()
        val sorted = malePreferred.sortedWith(
            compareBy<Voice> { localeSortRank(it.locale, deviceLocale) }
                .thenBy { it.locale.toLanguageTag() }
                .thenByDescending { it.quality }
                .thenBy { it.name },
        )

        val seenPerLocale = HashMap<String, Int>()
        return sorted.map { v ->
            val localeTag = v.locale.toLanguageTag()
            val localeLabel = formatLocaleLabel(v.locale)
            val idx = (seenPerLocale[localeTag] ?: 0) + 1
            seenPerLocale[localeTag] = idx

            val qualityWord = qualityLabel(v.quality)
            val genderHint = parseGenderHint(v.name)
            val shortCode = parseShortVoiceCode(v.name)
            val suffix = listOfNotNull(
                "Voice $idx",
                genderHint,
                shortCode,
            ).joinToString(" · ")

            VoiceCatalog.systemVoiceDescriptor(
                name = v.name,
                localeLabel = localeLabel,
                quality = v.quality,
                displayName = "$localeLabel · $suffix",
                languageTag = localeTag,
                accentTag = qualityWord,
                detailText = "Offline device voice · $qualityWord quality (${v.name}). Ready immediately.",
            )
        }
    }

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
        val voices = runCatching { tts.voices }.getOrNull().orEmpty()
            .filterNot { it.isNetworkConnectionRequired }
        if (voices.isEmpty()) return false
        val desiredLocale = Locale.getDefault()
        val chosen = voices.firstOrNull { name.isNotBlank() && it.name == name }
            ?: voices.filter { it.locale.language == desiredLocale.language && it.locale.country == desiredLocale.country }
                .maxByOrNull { it.quality }
            ?: voices.filter { it.locale.language == desiredLocale.language }.maxByOrNull { it.quality }
            ?: voices.filter { it.locale.language == Locale.US.language }.maxByOrNull { it.quality }
            ?: voices.filter { it.locale.language == Locale.ENGLISH.language }.maxByOrNull { it.quality }
            ?: voices.maxByOrNull { it.quality }
            ?: return false
        val ok = runCatching { tts.setVoice(chosen) == TextToSpeech.SUCCESS }.getOrDefault(false)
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
        if (!ready) return SynthesisResult.Error("System speech engine is starting up — try again in a moment")

        val requestedName = voice.systemVoiceName.orEmpty()
        if (requestedName.isNotBlank()) {
            applySystemVoice(requestedName)
        } else if (selectedName.isNotBlank()) {
            applySystemVoice(selectedName)
        } else {
            applySystemVoice("")
        }

        val activeVoice = runCatching { tts.voice }.getOrNull()
        if (activeVoice == null || activeVoice.isNetworkConnectionRequired) {
            if (!applySystemVoice("")) {
                return SynthesisResult.Error("No offline device voice is installed. Tap 'Install OS voices' to add one.")
            }
        }

        currentRate = speed.coerceIn(VoiceRepository.MIN_RATE, VoiceRepository.MAX_RATE)
        currentPitch = pitch.coerceIn(VoiceRepository.MIN_PITCH, VoiceRepository.MAX_PITCH)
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

    @Synchronized
    fun applyTuning(speed: Float, pitch: Float) {
        currentRate = speed.coerceIn(VoiceRepository.MIN_RATE, VoiceRepository.MAX_RATE)
        currentPitch = pitch.coerceIn(VoiceRepository.MIN_PITCH, VoiceRepository.MAX_PITCH)
        if (ready) {
            runCatching { engine?.setSpeechRate(currentRate) }
            runCatching { engine?.setPitch(currentPitch) }
        }
    }

    override fun stop() {
        runCatching { engine?.stop() }
        pendingUtterances.values.forEach { it.complete(false) }
        pendingUtterances.clear()
    }

    fun installVoiceDataIntent(): Intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)

    @Synchronized
    override fun close() {
        ready = false
        stop()
        runCatching { engine?.shutdown() }
        engine = null
    }

    companion object {
        private const val MAX_UTTERANCE_CHARS = 240
        private const val UTTERANCE_TIMEOUT_MS = 18_000L

        private fun localeSortRank(locale: Locale, device: Locale): Int = when {
            locale.language.equals(device.language, ignoreCase = true) &&
                locale.country.equals(device.country, ignoreCase = true) -> 0
            locale.language.equals(device.language, ignoreCase = true) -> 1
            locale.language.equals("en", ignoreCase = true) -> 2
            else -> 3
        }

        private fun formatLocaleLabel(locale: Locale): String {
            val lang = locale.getDisplayLanguage(Locale.getDefault()).replaceFirstChar { it.uppercase() }
            val country = locale.country.takeIf { it.isNotBlank() }
            return if (country != null) "$lang ($country)" else lang
        }

        private fun qualityLabel(quality: Int): String = when {
            quality >= Voice.QUALITY_VERY_HIGH -> "Studio"
            quality >= Voice.QUALITY_HIGH -> "High"
            quality >= Voice.QUALITY_NORMAL -> "Normal"
            else -> "Lite"
        }

        private fun parseGenderHint(rawName: String): String? {
            val lower = rawName.lowercase(Locale.ROOT)
            return when {
                isLikelyFemaleVoice(rawName) -> "F"
                "male" in lower -> "M"
                else -> null
            }
        }

        /** True when an OS TTS voice identifier explicitly marks a female voice. */
        fun isLikelyFemaleVoice(rawName: String): Boolean {
            val lower = rawName.lowercase(Locale.ROOT)
            return FEMALE_VOICE_PATTERN.containsMatchIn(lower)
        }

        private val FEMALE_VOICE_PATTERN = Regex("(^|[-_])(female|woman|girl)([-_]|$)|f-(local|embedded)$")

        private fun parseShortVoiceCode(rawName: String): String? {
            // Google TTS pattern: en-us-x-sfg-local -> "sfg"
            val match = Regex("-x-([a-z0-9]{2,5})-(?:local|network|embedded)").find(rawName.lowercase(Locale.ROOT))
            return match?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
        }

        /** Normalizes case and strips `-local`/`-embedded`/`-legacy` suffixes so duplicate OS voice entries collapse. */
        fun canonicalVoiceKey(rawName: String): String = rawName
            .trim()
            .lowercase(Locale.ROOT)
            .replace('_', '-')
            .replace(Regex("-(local|embedded|legacy)$"), "")

        /** Detects generic OS default aliases such as `en-AU-language` or `en-AU-default` that duplicate a named voice. */
        fun isGenericLocaleAlias(rawName: String): Boolean {
            val clean = canonicalVoiceKey(rawName)
            return clean.endsWith("-language") ||
                clean.endsWith("-default") ||
                Regex("^[a-z]{2,3}(-[a-z]{2,4})?$").matches(clean)
        }
    }
}
