/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Persists Zeek Voice Studio preferences, selected voice/profile, commentary frequency,
 * and seamlessly migrates legacy `zeek_voice` preferences from earlier Ensemble builds.
 */
class VoiceRepository(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _selectedVoiceId = MutableStateFlow(VoiceCatalog.SYSTEM_DEFAULT_ID)
    val selectedVoiceId: StateFlow<String> = _selectedVoiceId.asStateFlow()

    private val _selectedSystemVoiceName = MutableStateFlow("")
    val selectedSystemVoiceName: StateFlow<String> = _selectedSystemVoiceName.asStateFlow()

    private val _selectedProfileId = MutableStateFlow<String?>(null)
    val selectedProfileId: StateFlow<String?> = _selectedProfileId.asStateFlow()

    private val _rate = MutableStateFlow(DEFAULT_RATE)
    val rate: StateFlow<Float> = _rate.asStateFlow()

    private val _pitch = MutableStateFlow(DEFAULT_PITCH)
    val pitch: StateFlow<Float> = _pitch.asStateFlow()

    private val _frequency = MutableStateFlow(CommentaryFrequency.MEDIUM)
    val frequency: StateFlow<CommentaryFrequency> = _frequency.asStateFlow()

    private val _style = MutableStateFlow(VoiceStyle.BALANCED)
    val style: StateFlow<VoiceStyle> = _style.asStateFlow()

    private val _onlineConfig = MutableStateFlow(OnlineTtsConfig())
    val onlineConfig: StateFlow<OnlineTtsConfig> = _onlineConfig.asStateFlow()

    init {
        migrateLegacyIfNeeded()
        _enabled.value = prefs.getBoolean(KEY_ENABLED, false)
        _selectedVoiceId.value = prefs.getString(KEY_VOICE_ID, VoiceCatalog.SYSTEM_DEFAULT_ID).orEmpty()
            .ifBlank { VoiceCatalog.SYSTEM_DEFAULT_ID }
            .let { saved ->
                // Migrate legacy removed voices (Zeek is male-only).
                val isRemovedCatalog = (saved.startsWith("kokoro") || saved.startsWith("piper:")) &&
                    VoiceCatalog.voiceById(saved) == null
                if (isRemovedCatalog) {
                    prefs.edit().putString(KEY_VOICE_ID, VoiceCatalog.SYSTEM_DEFAULT_ID).apply()
                    VoiceCatalog.SYSTEM_DEFAULT_ID
                } else saved
            }
        _selectedSystemVoiceName.value = prefs.getString(KEY_SYSTEM_VOICE, "").orEmpty()
        _selectedProfileId.value = prefs.getString(KEY_PROFILE_ID, null)?.takeIf(String::isNotBlank)
        _rate.value = prefs.getFloat(KEY_RATE, DEFAULT_RATE).coerceIn(MIN_RATE, MAX_RATE)
        _pitch.value = prefs.getFloat(KEY_PITCH, DEFAULT_PITCH).coerceIn(MIN_PITCH, MAX_PITCH)
        _frequency.value = prefs.getString(KEY_FREQUENCY, CommentaryFrequency.MEDIUM.name)
            ?.let { raw -> runCatching { CommentaryFrequency.valueOf(raw) }.getOrNull() }
            ?: CommentaryFrequency.MEDIUM
        _style.value = prefs.getString(KEY_STYLE, VoiceStyle.BALANCED.name)
            ?.let { raw -> runCatching { VoiceStyle.valueOf(raw) }.getOrNull() }
            ?: VoiceStyle.BALANCED
        val savedBaseUrl = prefs.getString(KEY_ONLINE_BASE_URL, OnlineTtsConfig.DEFAULT_BASE_URL)
            .orEmpty().ifBlank { OnlineTtsConfig.DEFAULT_BASE_URL }
        val savedOnlineVoice = prefs.getString(KEY_ONLINE_VOICE, OnlineTtsConfig.DEFAULT_VOICE)
            .orEmpty().ifBlank { OnlineTtsConfig.DEFAULT_VOICE }
            .let { v ->
                if (savedBaseUrl.startsWith("https://api.openai.com") && v.lowercase() in LEGACY_FEMALE_OPENAI_VOICES) {
                    prefs.edit().putString(KEY_ONLINE_VOICE, OnlineTtsConfig.DEFAULT_VOICE).apply()
                    OnlineTtsConfig.DEFAULT_VOICE
                } else v
            }
        _onlineConfig.value = OnlineTtsConfig(
            baseUrl = savedBaseUrl,
            apiKey = prefs.getString(KEY_ONLINE_API_KEY, "").orEmpty(),
            model = prefs.getString(KEY_ONLINE_MODEL, OnlineTtsConfig.DEFAULT_MODEL)
                .orEmpty().ifBlank { OnlineTtsConfig.DEFAULT_MODEL },
            voice = savedOnlineVoice,
        )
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

    fun setEnabled(value: Boolean) {
        _enabled.value = value
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun selectVoice(voiceId: String, systemVoiceName: String? = null) {
        val cleanId = voiceId.ifBlank { VoiceCatalog.SYSTEM_DEFAULT_ID }
        _selectedVoiceId.value = cleanId
        _selectedProfileId.value = null
        val editor = prefs.edit()
            .putString(KEY_VOICE_ID, cleanId)
            .remove(KEY_PROFILE_ID)
        if (systemVoiceName != null) {
            _selectedSystemVoiceName.value = systemVoiceName
            editor.putString(KEY_SYSTEM_VOICE, systemVoiceName)
        }
        editor.apply()
    }

    fun selectCustomProfile(profileId: String) {
        _selectedProfileId.value = profileId
        _selectedVoiceId.value = "custom:$profileId"
        prefs.edit()
            .putString(KEY_PROFILE_ID, profileId)
            .putString(KEY_VOICE_ID, "custom:$profileId")
            .apply()
    }

    fun clearCustomProfileIfSelected(profileId: String) {
        if (_selectedProfileId.value == profileId) {
            selectVoice(VoiceCatalog.SYSTEM_DEFAULT_ID)
        }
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

    /** Saves opt-in OpenAI-compatible TTS settings locally; API key is never included in backups. */
    fun setOnlineConfig(config: OnlineTtsConfig) {
        val clean = OnlineTtsConfig(
            baseUrl = config.baseUrl.trim(),
            apiKey = config.apiKey.trim(),
            model = config.model.trim().ifBlank { OnlineTtsConfig.DEFAULT_MODEL },
            voice = config.voice.trim().ifBlank { OnlineTtsConfig.DEFAULT_VOICE },
        )
        _onlineConfig.value = clean
        prefs.edit()
            .putString(KEY_ONLINE_BASE_URL, clean.baseUrl)
            .putString(KEY_ONLINE_API_KEY, clean.apiKey)
            .putString(KEY_ONLINE_MODEL, clean.model)
            .putString(KEY_ONLINE_VOICE, clean.voice)
            .apply()
    }

    fun exportJson(): JSONObject = JSONObject().apply {
        put("enabled", _enabled.value)
        put("voiceId", _selectedVoiceId.value)
        put("systemVoice", _selectedSystemVoiceName.value)
        put("rate", _rate.value.toDouble())
        put("pitch", _pitch.value.toDouble())
        put("frequency", _frequency.value.name)
        put("style", _style.value.name)
    }

    fun importJson(json: JSONObject) {
        if (json.has("enabled")) setEnabled(json.optBoolean("enabled", _enabled.value))
        val importedVoice = json.optString("voiceId", "")
        val importedSys = json.optString("systemVoice", "").takeIf { json.has("systemVoice") }
        if (importedVoice.isNotBlank() &&
            !importedVoice.startsWith("custom:") &&
            !importedVoice.startsWith(OnlineTtsConfig.VOICE_ID_PREFIX)
        ) {
            selectVoice(importedVoice, importedSys)
        } else if (importedSys != null && importedSys.isNotBlank()) {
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
    }

    companion object {
        const val PREFS = "zeek_voice_studio"
        private val LEGACY_FEMALE_OPENAI_VOICES = setOf("coral", "nova", "sage", "shimmer", "alloy")
        private const val LEGACY_PREFS = "zeek_voice"
        private const val KEY_MIGRATED = "migrated_legacy_v1"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_VOICE_ID = "selected_voice_id"
        private const val KEY_SYSTEM_VOICE = "selected_system_voice"
        private const val KEY_PROFILE_ID = "selected_profile_id"
        private const val KEY_RATE = "speech_rate"
        private const val KEY_PITCH = "speech_pitch"
        private const val KEY_FREQUENCY = "commentary_frequency"
        private const val KEY_STYLE = "voice_style"
        private const val KEY_ONLINE_BASE_URL = "online_base_url"
        private const val KEY_ONLINE_API_KEY = "online_api_key"
        private const val KEY_ONLINE_MODEL = "online_model"
        private const val KEY_ONLINE_VOICE = "online_voice"
        const val DEFAULT_RATE = 1.0f
        const val DEFAULT_PITCH = 1.0f
        const val MIN_RATE = 0.50f
        const val MAX_RATE = 1.80f
        const val MIN_PITCH = 0.50f
        const val MAX_PITCH = 1.60f
    }
}
