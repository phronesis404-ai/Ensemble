/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Persists Zeek Voice Studio preferences with strict per-provider separation across:
 * - [TtsProvider.OFFLINE_SYSTEM]
 * - [TtsProvider.EDGE_TTS] (primary online, no API key)
 * - [TtsProvider.EIST_TTS] (secondary online, device-local personal API key)
 *
 * Legacy OpenAI-compatible preferences and `online:` voice IDs are migrated and removed.
 */
class VoiceRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _provider = MutableStateFlow(TtsProvider.OFFLINE_SYSTEM)
    val provider: StateFlow<TtsProvider> = _provider.asStateFlow()

    private val _autoFallbackOnline = MutableStateFlow(false)
    val autoFallbackOnline: StateFlow<Boolean> = _autoFallbackOnline.asStateFlow()

    private val _selectedVoiceId = MutableStateFlow(VoiceCatalog.SYSTEM_DEFAULT_ID)
    val selectedVoiceId: StateFlow<String> = _selectedVoiceId.asStateFlow()

    private val _selectedSystemVoiceName = MutableStateFlow("")
    val selectedSystemVoiceName: StateFlow<String> = _selectedSystemVoiceName.asStateFlow()

    private val _rate = MutableStateFlow(DEFAULT_RATE)
    val rate: StateFlow<Float> = _rate.asStateFlow()

    private val _pitch = MutableStateFlow(DEFAULT_PITCH)
    val pitch: StateFlow<Float> = _pitch.asStateFlow()

    private val _frequency = MutableStateFlow(CommentaryFrequency.MEDIUM)
    val frequency: StateFlow<CommentaryFrequency> = _frequency.asStateFlow()

    private val _style = MutableStateFlow(VoiceStyle.BALANCED)
    val style: StateFlow<VoiceStyle> = _style.asStateFlow()

    private val _edgeSettings = MutableStateFlow(EdgeTtsSettings())
    val edgeSettings: StateFlow<EdgeTtsSettings> = _edgeSettings.asStateFlow()

    private val _eistSettings = MutableStateFlow(EistTtsSettings())
    val eistSettings: StateFlow<EistTtsSettings> = _eistSettings.asStateFlow()

    init {
        migrateLegacyIfNeeded()
        cleanupLegacyOnlinePrefs()

        _enabled.value = prefs.getBoolean(KEY_ENABLED, false)
        _autoFallbackOnline.value = prefs.getBoolean(KEY_AUTO_FALLBACK_ONLINE, false)
        _selectedSystemVoiceName.value = prefs.getString(KEY_SYSTEM_VOICE, "").orEmpty()
        _rate.value = prefs.getFloat(KEY_RATE, DEFAULT_RATE).coerceIn(MIN_RATE, MAX_RATE)
        _pitch.value = prefs.getFloat(KEY_PITCH, DEFAULT_PITCH).coerceIn(MIN_PITCH, MAX_PITCH)
        _frequency.value = prefs.getString(KEY_FREQUENCY, CommentaryFrequency.MEDIUM.name)
            ?.let { raw -> runCatching { CommentaryFrequency.valueOf(raw) }.getOrNull() }
            ?: CommentaryFrequency.MEDIUM
        _style.value = prefs.getString(KEY_STYLE, VoiceStyle.BALANCED.name)
            ?.let { raw -> runCatching { VoiceStyle.valueOf(raw) }.getOrNull() }
            ?: VoiceStyle.BALANCED

        _edgeSettings.value = EdgeTtsSettings(
            voice = prefs.getString(KEY_EDGE_VOICE, EdgeTtsSettings.DEFAULT_VOICE)
                .orEmpty().ifBlank { EdgeTtsSettings.DEFAULT_VOICE },
            language = prefs.getString(KEY_EDGE_LANG, "en-US")
                .orEmpty().ifBlank { "en-US" },
            ratePercent = prefs.getInt(KEY_EDGE_RATE_PERCENT, 0),
            pitchHz = prefs.getInt(KEY_EDGE_PITCH_HZ, 0),
        ).normalized()

        _eistSettings.value = EistTtsSettings(
            apiKey = prefs.getString(KEY_EIST_API_KEY, "").orEmpty(),
            voice = prefs.getString(KEY_EIST_VOICE, EistTtsSettings.DEFAULT_VOICE)
                .orEmpty().ifBlank { EistTtsSettings.DEFAULT_VOICE },
            format = EistAudioFormat.fromApiValue(prefs.getString(KEY_EIST_FORMAT, EistAudioFormat.MP3.apiValue)),
        ).normalized()

        val savedProviderRaw = prefs.getString(KEY_PROVIDER, null)
        _provider.value = TtsProvider.fromId(savedProviderRaw)

        val savedVoiceId = prefs.getString(KEY_VOICE_ID, "").orEmpty()
        val effectiveVoiceId = when {
            savedVoiceId.startsWith("online:") ||
                savedVoiceId.startsWith("kokoro") ||
                savedVoiceId.startsWith("piper:") ||
                savedVoiceId.startsWith("custom:") -> {
                activeVoiceIdFor(_provider.value)
            }
            savedVoiceId.isBlank() -> activeVoiceIdFor(_provider.value)
            else -> savedVoiceId
        }
        _selectedVoiceId.value = effectiveVoiceId
        if (effectiveVoiceId != savedVoiceId) {
            prefs.edit().putString(KEY_VOICE_ID, effectiveVoiceId).apply()
        }
    }

    private fun migrateLegacyIfNeeded() {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return
        val legacy = appContext.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        if (legacy.all.isNotEmpty()) {
            val legacyVoice = legacy.getString("local_voice", "").orEmpty()
            val editor = prefs.edit()
                .putBoolean(KEY_ENABLED, legacy.getBoolean("enabled", false))
                .putString(KEY_SYSTEM_VOICE, legacyVoice)
                .putFloat(KEY_RATE, legacy.getFloat("speech_rate", DEFAULT_RATE).coerceIn(MIN_RATE, MAX_RATE))
                .putFloat(KEY_PITCH, legacy.getFloat("speech_pitch", DEFAULT_PITCH).coerceIn(MIN_PITCH, MAX_PITCH))
            if (legacyVoice.isNotBlank()) {
                editor.putString(KEY_VOICE_ID, "system:$legacyVoice")
            }
            editor.putBoolean(KEY_MIGRATED, true).apply()
        } else {
            prefs.edit().putBoolean(KEY_MIGRATED, true).apply()
        }
    }

    private fun cleanupLegacyOnlinePrefs() {
        val legacyKeys = listOf(
            "online_base_url",
            "online_api_key",
            "online_model",
            "online_voice",
            "selected_profile_id",
        )
        val hasLegacy = legacyKeys.any { prefs.contains(it) }
        if (hasLegacy) {
            prefs.edit().apply {
                legacyKeys.forEach { remove(it) }
            }.apply()
        }
    }

    fun activeVoiceIdFor(provider: TtsProvider): String = when (provider) {
        TtsProvider.OFFLINE_SYSTEM -> _selectedSystemVoiceName.value
            .takeIf(String::isNotBlank)
            ?.let { "system:$it" }
            ?: VoiceCatalog.SYSTEM_DEFAULT_ID
        TtsProvider.EDGE_TTS -> "edge:${_edgeSettings.value.voice}"
        TtsProvider.EIST_TTS -> "eist:${_eistSettings.value.voice}"
    }

    fun setEnabled(value: Boolean) {
        _enabled.value = value
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun setProvider(provider: TtsProvider) {
        _provider.value = provider
        val activeId = activeVoiceIdFor(provider)
        _selectedVoiceId.value = activeId
        prefs.edit()
            .putString(KEY_PROVIDER, provider.id)
            .putString(KEY_VOICE_ID, activeId)
            .apply()
    }

    fun setAutoFallbackOnline(enabled: Boolean) {
        _autoFallbackOnline.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_FALLBACK_ONLINE, enabled).apply()
    }

    fun selectSystemVoice(voiceId: String, systemVoiceName: String) {
        val cleanName = systemVoiceName.trim()
        val cleanId = if (voiceId.isNotBlank()) voiceId else VoiceCatalog.SYSTEM_DEFAULT_ID
        _selectedSystemVoiceName.value = cleanName
        _provider.value = TtsProvider.OFFLINE_SYSTEM
        _selectedVoiceId.value = cleanId
        prefs.edit()
            .putString(KEY_PROVIDER, TtsProvider.OFFLINE_SYSTEM.id)
            .putString(KEY_SYSTEM_VOICE, cleanName)
            .putString(KEY_VOICE_ID, cleanId)
            .apply()
    }

    fun updateEdgeSettings(settings: EdgeTtsSettings, activateProvider: Boolean = false) {
        val clean = settings.normalized()
        _edgeSettings.value = clean
        val editor = prefs.edit()
            .putString(KEY_EDGE_VOICE, clean.voice)
            .putString(KEY_EDGE_LANG, clean.language)
            .putInt(KEY_EDGE_RATE_PERCENT, clean.ratePercent)
            .putInt(KEY_EDGE_PITCH_HZ, clean.pitchHz)
        if (activateProvider || _provider.value == TtsProvider.EDGE_TTS) {
            val activeId = "edge:${clean.voice}"
            _provider.value = TtsProvider.EDGE_TTS
            _selectedVoiceId.value = activeId
            editor.putString(KEY_PROVIDER, TtsProvider.EDGE_TTS.id)
                .putString(KEY_VOICE_ID, activeId)
        }
        editor.apply()
    }

    /** Saves Éist settings locally. The API key is never written into JSON backups. */
    fun updateEistSettings(settings: EistTtsSettings, activateProvider: Boolean = false) {
        val clean = settings.normalized()
        _eistSettings.value = clean
        val editor = prefs.edit()
            .putString(KEY_EIST_API_KEY, clean.apiKey)
            .putString(KEY_EIST_VOICE, clean.voice)
            .putString(KEY_EIST_FORMAT, clean.format.apiValue)
        if (activateProvider || _provider.value == TtsProvider.EIST_TTS) {
            val activeId = "eist:${clean.voice}"
            _provider.value = TtsProvider.EIST_TTS
            _selectedVoiceId.value = activeId
            editor.putString(KEY_PROVIDER, TtsProvider.EIST_TTS.id)
                .putString(KEY_VOICE_ID, activeId)
        }
        editor.apply()
    }

    fun setRate(value: Float) {
        val clamped = value.coerceIn(MIN_RATE, MAX_RATE)
        _rate.value = clamped
        prefs.edit().putFloat(KEY_RATE, clamped).apply()
    }

    fun setPitch(value: Float) {
        val clamped = value.coerceIn(MIN_PITCH, MAX_PITCH)
        _pitch.value = clamped
        prefs.edit().putFloat(KEY_PITCH, clamped).apply()
    }

    fun setFrequency(value: CommentaryFrequency) {
        _frequency.value = value
        prefs.edit().putString(KEY_FREQUENCY, value.name).apply()
    }

    fun setStyle(value: VoiceStyle) {
        _style.value = value
        prefs.edit().putString(KEY_STYLE, value.name).apply()
    }

    /** Exports non-sensitive voice preferences. API keys are deliberately excluded. */
    fun exportJson(): JSONObject = JSONObject().apply {
        put("enabled", _enabled.value)
        put("provider", _provider.value.id)
        put("autoFallbackOnline", _autoFallbackOnline.value)
        put("systemVoice", _selectedSystemVoiceName.value)
        put("rate", _rate.value.toDouble())
        put("pitch", _pitch.value.toDouble())
        put("frequency", _frequency.value.name)
        put("style", _style.value.name)
        put("edgeVoice", _edgeSettings.value.voice)
        put("edgeLanguage", _edgeSettings.value.language)
        put("edgeRatePercent", _edgeSettings.value.ratePercent)
        put("edgePitchHz", _edgeSettings.value.pitchHz)
        put("eistVoice", _eistSettings.value.voice)
        put("eistFormat", _eistSettings.value.format.apiValue)
    }

    fun importJson(json: JSONObject) {
        if (json.has("enabled")) setEnabled(json.optBoolean("enabled", _enabled.value))
        if (json.has("autoFallbackOnline")) {
            setAutoFallbackOnline(json.optBoolean("autoFallbackOnline", false))
        }
        val importedSys = json.optString("systemVoice", "").takeIf { json.has("systemVoice") }
        if (importedSys != null && importedSys.isNotBlank()) {
            _selectedSystemVoiceName.value = importedSys
            prefs.edit().putString(KEY_SYSTEM_VOICE, importedSys).apply()
        }
        if (json.has("rate")) setRate(json.optDouble("rate", DEFAULT_RATE.toDouble()).toFloat())
        if (json.has("pitch")) setPitch(json.optDouble("pitch", DEFAULT_PITCH.toDouble()).toFloat())
        json.optString("frequency", "").takeIf(String::isNotBlank)?.let { raw ->
            runCatching { CommentaryFrequency.valueOf(raw) }.getOrNull()?.let(::setFrequency)
        }
        json.optString("style", "").takeIf(String::isNotBlank)?.let { raw ->
            runCatching { VoiceStyle.valueOf(raw) }.getOrNull()?.let(::setStyle)
        }
        if (json.has("edgeVoice") || json.has("edgeLanguage") || json.has("edgeRatePercent") || json.has("edgePitchHz")) {
            updateEdgeSettings(
                _edgeSettings.value.copy(
                    voice = json.optString("edgeVoice", _edgeSettings.value.voice),
                    language = json.optString("edgeLanguage", _edgeSettings.value.language),
                    ratePercent = json.optInt("edgeRatePercent", _edgeSettings.value.ratePercent),
                    pitchHz = json.optInt("edgePitchHz", _edgeSettings.value.pitchHz),
                ),
            )
        }
        if (json.has("eistVoice") || json.has("eistFormat")) {
            updateEistSettings(
                _eistSettings.value.copy(
                    voice = json.optString("eistVoice", _eistSettings.value.voice),
                    format = EistAudioFormat.fromApiValue(
                        json.optString("eistFormat", _eistSettings.value.format.apiValue),
                    ),
                ),
            )
        }
        json.optString("provider", "").takeIf(String::isNotBlank)?.let { raw ->
            setProvider(TtsProvider.fromId(raw))
        }
    }

    companion object {
        const val PREFS = "zeek_voice_studio"
        private const val LEGACY_PREFS = "zeek_voice"
        private const val KEY_MIGRATED = "migrated_legacy_v1"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PROVIDER = "tts_provider"
        private const val KEY_AUTO_FALLBACK_ONLINE = "auto_fallback_online"
        private const val KEY_VOICE_ID = "selected_voice_id"
        private const val KEY_SYSTEM_VOICE = "selected_system_voice"
        private const val KEY_RATE = "speech_rate"
        private const val KEY_PITCH = "speech_pitch"
        private const val KEY_FREQUENCY = "commentary_frequency"
        private const val KEY_STYLE = "voice_style"
        private const val KEY_EDGE_VOICE = "edge_voice"
        private const val KEY_EDGE_LANG = "edge_language"
        private const val KEY_EDGE_RATE_PERCENT = "edge_rate_percent"
        private const val KEY_EDGE_PITCH_HZ = "edge_pitch_hz"
        private const val KEY_EIST_API_KEY = "eist_api_key"
        private const val KEY_EIST_VOICE = "eist_voice"
        private const val KEY_EIST_FORMAT = "eist_format"

        const val DEFAULT_RATE = 1.0f
        const val DEFAULT_PITCH = 1.0f
        const val MIN_RATE = 0.50f
        const val MAX_RATE = 1.80f
        const val MIN_PITCH = 0.50f
        const val MAX_PITCH = 1.60f
    }
}
