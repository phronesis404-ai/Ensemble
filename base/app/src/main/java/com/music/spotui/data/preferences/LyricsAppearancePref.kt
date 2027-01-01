/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.data.preferences

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontFamily
import java.io.File

/** Small, lyrics-only motion and typography preferences; independent of the app-wide font choice. */
object LyricsAppearancePref {
    private const val FILE = "settings_prefs"
    private const val KEY_SPACING = "lyrics_line_spacing_percent"
    private const val KEY_BOUNCE = "lyrics_bounce_intensity"
    private const val KEY_DURATION = "lyrics_bounce_duration_ms"
    private const val KEY_EASING = "lyrics_bounce_easing"
    private const val KEY_FONT = "lyrics_custom_font_path"

    enum class Easing { SOFT, LINEAR, SPRING }

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val app get() = com.music.spotui.di.Graph.app

    var lineSpacingPercent by mutableStateOf(prefs(app).getInt(KEY_SPACING, 100).coerceIn(85, 135))
        private set
    var bounceIntensity by mutableStateOf(prefs(app).getFloat(KEY_BOUNCE, 0f).coerceIn(0f, 0.18f))
        private set
    var bounceDurationMs by mutableStateOf(prefs(app).getInt(KEY_DURATION, 300).coerceIn(140, 700))
        private set
    var easing by mutableStateOf(runCatching { Easing.valueOf(prefs(app).getString(KEY_EASING, Easing.SOFT.name) ?: Easing.SOFT.name) }.getOrDefault(Easing.SOFT))
        private set
    var customFontPath by mutableStateOf(prefs(app).getString(KEY_FONT, "").orEmpty().takeIf { it.isNotBlank() && File(it).isFile })
        private set
    var fontFamily by mutableStateOf(loadFont(customFontPath))
        private set

    fun setLineSpacing(context: Context, value: Int) {
        lineSpacingPercent = value.coerceIn(85, 135)
        prefs(context).edit().putInt(KEY_SPACING, lineSpacingPercent).apply()
    }

    fun setBounceIntensity(context: Context, value: Float) {
        bounceIntensity = value.coerceIn(0f, 0.18f)
        prefs(context).edit().putFloat(KEY_BOUNCE, bounceIntensity).apply()
    }

    fun setBounceDuration(context: Context, value: Int) {
        bounceDurationMs = value.coerceIn(140, 700)
        prefs(context).edit().putInt(KEY_DURATION, bounceDurationMs).apply()
    }

    fun setEasing(context: Context, value: Easing) {
        easing = value
        prefs(context).edit().putString(KEY_EASING, value.name).apply()
    }

    /** The file has already been copied into private app storage and validated by the importer. */
    fun useFont(context: Context, file: File) {
        val typeface = Typeface.createFromFile(file)
        val previous = customFontPath
        customFontPath = file.absolutePath
        fontFamily = FontFamily(typeface)
        prefs(context).edit().putString(KEY_FONT, customFontPath).apply()
        previous?.takeIf { it != customFontPath }?.let { runCatching { File(it).delete() } }
    }

    fun useDefaultFont(context: Context) {
        val previous = customFontPath
        customFontPath = null
        fontFamily = null
        prefs(context).edit().remove(KEY_FONT).apply()
        previous?.let { runCatching { File(it).delete() } }
    }

    private fun loadFont(path: String?): FontFamily? = path?.let { runCatching { FontFamily(Typeface.createFromFile(it)) }.getOrNull() }
}
