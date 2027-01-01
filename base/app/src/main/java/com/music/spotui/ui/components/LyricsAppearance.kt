/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.components

import android.content.SharedPreferences
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.myspoti.engine.R
import com.music.spotui.data.preferences.LyricsAppearancePref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

private const val FONT_MAX_BYTES = 12L * 1024L * 1024L

data class LyricsAppearance(val percent: Int, val argb: Int, val lineSpacing: Float, val bounceIntensity: Float,
    val bounceDurationMs: Int, val easing: LyricsAppearancePref.Easing, val fontFamily: FontFamily?) {
    val scale: Float get() = percent / 100f
    fun color(default: Color): Color = if (argb == 0) default else Color(argb)
}

@Composable
fun rememberLyricsAppearance(): LyricsAppearance {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("settings_prefs", 0) }
    fun read() = LyricsAppearance(
        prefs.getInt("lyrics_text_percent", 100).coerceIn(70, 140),
        prefs.getInt("lyrics_text_color", 0),
        LyricsAppearancePref.lineSpacingPercent / 100f,
        LyricsAppearancePref.bounceIntensity,
        LyricsAppearancePref.bounceDurationMs,
        LyricsAppearancePref.easing,
        LyricsAppearancePref.fontFamily,
    )
    var appearance by remember(prefs) { mutableStateOf(read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "lyrics_text_percent" || key == "lyrics_text_color") appearance = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        appearance = read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    // Read each Compose preference state directly so changes apply to an already-open lyrics view.
    return appearance.copy(
        lineSpacing = LyricsAppearancePref.lineSpacingPercent / 100f,
        bounceIntensity = LyricsAppearancePref.bounceIntensity,
        bounceDurationMs = LyricsAppearancePref.bounceDurationMs,
        easing = LyricsAppearancePref.easing,
        fontFamily = LyricsAppearancePref.fontFamily,
    )
}

@Composable
fun LyricsAppearanceControls() {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("settings_prefs", 0) }
    val appearance = rememberLyricsAppearance()
    val scope = rememberCoroutineScope()
    var fontError by remember { mutableStateOf<String?>(null) }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            fontError = null
            runCatching { withContext(Dispatchers.IO) { importFont(context, uri) } }
                .onSuccess { file ->
                    runCatching { LyricsAppearancePref.useFont(context, file) }
                        .onFailure { fontError = "Could not read this font file." }
                }
                .onFailure { fontError = it.message ?: "Choose a valid TTF or OTF font." }
        }
    }
    val textSizes = listOf(70, 85, 100, 120, 140)
    val spacingOptions = listOf(85, 100, 115, 130)
    val durations = listOf(180, 300, 500)
    val easingOptions = LyricsAppearancePref.Easing.entries
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(context.getString(R.string.extension_detail_size), color = MaterialTheme.colorScheme.onSurface)
        ChoiceRow(textSizes.map { "$it%" to (appearance.percent == it) }) {
            prefs.edit().putInt("lyrics_text_percent", textSizes[it]).apply()
        }
        Text("Line spacing", color = MaterialTheme.colorScheme.onSurface)
        ChoiceRow(spacingOptions.map { "$it%" to (LyricsAppearancePref.lineSpacingPercent == it) }) {
            LyricsAppearancePref.setLineSpacing(context, spacingOptions[it])
        }
        Text("Lyrics font", color = MaterialTheme.colorScheme.onSurface)
        Text("The quick brown fox · 0123456789", fontFamily = appearance.fontFamily, fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (appearance.fontFamily == null) "Default" else "Use default", color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(CircleShape).clickable { LyricsAppearancePref.useDefaultFont(context) }.padding(vertical = 10.dp, horizontal = 8.dp))
            Text(if (appearance.fontFamily == null) "Import TTF / OTF" else "Replace font", color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clip(CircleShape).clickable { fontPicker.launch(arrayOf("*/*")) }.padding(vertical = 10.dp, horizontal = 8.dp))
        }
        fontError?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
        Text("Active-line bounce · ${(appearance.bounceIntensity * 100).toInt()}%", color = MaterialTheme.colorScheme.onSurface)
        Slider(value = appearance.bounceIntensity, onValueChange = { LyricsAppearancePref.setBounceIntensity(context, it) }, valueRange = 0f..0.18f, steps = 5)
        Text("Transition duration · ${appearance.bounceDurationMs} ms", color = MaterialTheme.colorScheme.onSurface)
        ChoiceRow(durations.map { "$it ms" to (appearance.bounceDurationMs == it) }) {
            LyricsAppearancePref.setBounceDuration(context, durations[it])
        }
        Text("Transition easing", color = MaterialTheme.colorScheme.onSurface)
        ChoiceRow(easingOptions.map { it.name.lowercase().replaceFirstChar { char -> char.titlecase() } to (appearance.easing == it) }) {
            LyricsAppearancePref.setEasing(context, easingOptions[it])
        }
        Text("Color", color = MaterialTheme.colorScheme.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Default", color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.clip(CircleShape).clickable { prefs.edit().putInt("lyrics_text_color", 0).apply() }
                    .semantics { selected = appearance.argb == 0 }.padding(vertical = 12.dp, horizontal = 4.dp))
            for ((color, label) in listOf(0xFF80CBC4.toInt() to R.string.color_green, 0xFF90CAF9.toInt() to R.string.color_blue, 0xFFF48FB1.toInt() to R.string.color_pink)) {
                val name = context.getString(label)
                androidx.compose.foundation.layout.Box(Modifier.size(48.dp).clip(CircleShape).background(Color(color))
                    .clickable { prefs.edit().putInt("lyrics_text_color", color).apply() }
                    .semantics { contentDescription = name; selected = appearance.argb == color })
            }
        }
    }
}

@Composable
private fun ChoiceRow(choices: List<Pair<String, Boolean>>, onSelected: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEachIndexed { index, (label, selected) ->
            Text(label, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.clip(CircleShape).clickable { onSelected(index) }
                .semantics { this.selected = selected }.padding(vertical = 10.dp, horizontal = 5.dp))
        }
    }
}

private suspend fun importFont(context: android.content.Context, uri: Uri): File {
    val name = withContext(Dispatchers.IO) {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.orEmpty()
    val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    require(extension == "ttf" || extension == "otf") { "Choose a TTF or OTF file." }
    val folder = File(context.filesDir, "lyrics-fonts").apply { mkdirs() }
    val destination = File(folder, "imported-${System.currentTimeMillis()}.$extension")
    return try {
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Could not open the selected font." }
            FileOutputStream(destination).use { output ->
                val header = ByteArray(4)
                var first = 0
                while (first < header.size) {
                    val read = input.read(header, first, header.size - first)
                    if (read <= 0) break
                    first += read
                }
                require(first == header.size && validSfntHeader(header)) { "The selected file is not a supported OpenType font." }
                output.write(header)
                var total = 4L
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    require(total <= FONT_MAX_BYTES) { "Font file is too large (12 MB maximum)." }
                    output.write(buffer, 0, read)
                }
            }
        }
        withContext(Dispatchers.IO) { Typeface.createFromFile(destination) }
        destination
    } catch (failure: Throwable) {
        destination.delete()
        throw failure
    }
}

private fun validSfntHeader(bytes: ByteArray): Boolean {
    val header = bytes.joinToString("") { "%02X".format(it) }
    return header == "00010000" || header == "4F54544F" || header == "74727565" || header == "74797031"
}
