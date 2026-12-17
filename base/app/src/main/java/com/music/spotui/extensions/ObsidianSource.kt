/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.extensions

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import app.myspoti.extensions.Action
import app.myspoti.extensions.Setting
import com.music.spotui.di.Graph
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * First-class in-app audio source controller for Obsidian (`audio.hd.obsidian`).
 *
 * Obsidian ships bundled inside Ensemble and acts as the default Hi-Res audio & download source
 * (NetEase, Tidal, Qobuz, Deezer, JioSaavn, QQ Music, Amazon proxy, YouTube Music).
 * Exposing it here lets users adjust all of Obsidian's settings directly from Settings → Sources
 * and Zeek without digging into Extensions, and keeps Obsidian as the primary source for DJ Mode.
 */
object ObsidianSource {
    const val ID = "audio.hd.obsidian"
    private const val PREFS = "obsidian_source_prefs"
    private const val KEY_PREFER_DJ = "prefer_for_dj_mode"

    @Volatile private var loaded = false
    @Volatile private var appliedDjSessionOverride = false
    private val preferForDjState = mutableStateOf(true)

    val preferForDjMode: Boolean
        get() {
            ensureLoaded()
            return preferForDjState.value
        }

    fun setPreferForDjMode(enabled: Boolean) {
        ensureLoaded()
        preferForDjState.value = enabled
        prefs().edit().putBoolean(KEY_PREFER_DJ, enabled).apply()
        if (!enabled) {
            deactivateForDjMode()
        }
    }

    fun entry(): InstalledExtension? = Extensions.registry.value.find(ID)

    fun isAvailable(): Boolean = entry() != null && Extensions.manifest(ID) != null

    fun isEnabled(): Boolean = entry()?.enabled == true

    fun isPrimary(action: Action = Action.AUDIO_SOURCE): Boolean =
        Extensions.savedSourceLine(action).firstOrNull() == ID

    fun isActiveForSession(): Boolean =
        Extensions.sourceLine(Action.AUDIO_SOURCE).firstOrNull() == ID && isEnabled()

    fun setEnabled(enabled: Boolean) {
        if (!isAvailable()) return
        Extensions.setEnabled(ID, enabled)
    }

    fun makePrimary() {
        if (!isAvailable()) return
        if (!isEnabled()) Extensions.setEnabled(ID, true)
        Extensions.prioritizeSource(Action.AUDIO_SOURCE, ID)
        Extensions.prioritizeSource(Action.DOWNLOAD_SOURCE, ID)
    }

    /**
     * Ensures Obsidian leads audio resolution during a DJ Mode session when [preferForDjMode] is on.
     * Uses `Extensions.setSessionSource` so the user's saved Settings source order is preserved
     * and restored cleanly when DJ Mode ends.
     */
    fun activateForDjMode() {
        if (!preferForDjMode || !isAvailable()) return
        val currentSession = Extensions.sessionSource.value
        if (currentSession != null && currentSession != ID) return
        if (!isEnabled()) {
            Extensions.setEnabled(ID, true)
        }
        val savedLeader = Extensions.savedSourceLine(Action.AUDIO_SOURCE).firstOrNull()
        if (savedLeader != ID) {
            appliedDjSessionOverride = true
            Extensions.setSessionSource(ID)
        }
    }

    /** Clears our temporary session override when DJ Mode stops without overriding manual picks. */
    fun deactivateForDjMode() {
        if (!appliedDjSessionOverride) return
        appliedDjSessionOverride = false
        if (Extensions.sessionSource.value == ID) {
            Extensions.setSessionSource(null)
        }
    }

    fun settings(): List<Setting> = Extensions.manifest(ID)?.settings.orEmpty()

    fun qualityLabel(): String {
        val manifest = Extensions.manifest(ID) ?: return "Hi-Res FLAC"
        val setting = manifest.settings.firstOrNull { it.key == "preferred_quality" } ?: return "Hi-Res FLAC"
        val raw = Extensions.settingValues(ID)[setting.key]
            ?.let { runCatching { Json.parseToJsonElement(it).jsonPrimitive.contentOrNull }.getOrNull() }
            ?: setting.default?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            ?: return "Hi-Res FLAC"
        return setting.optionLabel(raw).ifBlank { raw }
    }

    fun enabledProviders(): List<String> {
        val values = Extensions.settingValues(ID)
        val manifest = Extensions.manifest(ID)
        val toggles = listOf(
            "netease_enabled" to "NetEase",
            "tidal_enabled" to "Tidal",
            "qobuz_enabled" to "Qobuz",
            "deezer_enabled" to "Deezer",
            "jiosaavn_enabled" to "JioSaavn",
            "qqmusic_enabled" to "QQ",
            "amazon_enabled" to "Amazon",
            "youtube_enabled" to "YouTube",
        )
        return toggles.mapNotNull { (key, label) ->
            val setting = manifest?.settings?.firstOrNull { it.key == key }
            val defaultOn = setting?.default?.let {
                runCatching { it.jsonPrimitive.contentOrNull == "true" }.getOrDefault(true)
            } ?: true
            val isOn = values[key]?.let {
                runCatching { Json.parseToJsonElement(it).jsonPrimitive.contentOrNull == "true" }.getOrDefault(defaultOn)
            } ?: defaultOn
            label.takeIf { isOn }
        }
    }

    fun summaryLine(): String {
        if (!isAvailable()) return "Not loaded"
        if (!isEnabled()) return "Turned off · Tap to enable"
        val providers = enabledProviders()
        val providerText = if (providers.isEmpty()) "No providers enabled" else providers.take(4).joinToString(" · ") +
            if (providers.size > 4) " +${providers.size - 4}" else ""
        val role = when {
            isPrimary() -> "Primary"
            isActiveForSession() -> "Primary (DJ)"
            preferForDjMode -> "DJ primary"
            else -> "Standby"
        }
        return "$role · ${qualityLabel()} · $providerText"
    }

    /** Pure helper for unit tests: categorizes Obsidian manifest setting keys cleanly. */
    internal fun groupKey(settingKey: String): String = when {
        settingKey.startsWith("btn_") -> "Actions"
        settingKey.endsWith("_enabled") || settingKey.endsWith("_instances") || settingKey.endsWith("_url") ||
            settingKey.endsWith("_token") || settingKey.endsWith("_secret") || settingKey.endsWith("_app_id") ||
            settingKey.endsWith("_uin") || settingKey.endsWith("_key") || settingKey.endsWith("_country") ->
            if (settingKey.startsWith("pool_") || settingKey.startsWith("songlink_")) "Cloud Pool & APIs"
            else "Providers & Keys"
        else -> "Playback & Matching"
    }

    private fun ensureLoaded() {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                preferForDjState.value = prefs().getBoolean(KEY_PREFER_DJ, true)
            }
            loaded = true
        }
    }

    private fun prefs() = Graph.app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
