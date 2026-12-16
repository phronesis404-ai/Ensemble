/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.ensemble.zeekvoice.CommentaryFrequency
import app.ensemble.zeekvoice.ModelInstallStatus
import app.ensemble.zeekvoice.ModelProgress
import app.ensemble.zeekvoice.OnlineAiVoiceEngine
import app.ensemble.zeekvoice.OnlineTtsConfig
import app.ensemble.zeekvoice.VoiceCatalog
import app.ensemble.zeekvoice.VoiceDescriptor
import app.ensemble.zeekvoice.VoiceEngineType
import app.ensemble.zeekvoice.VoiceProfile
import app.ensemble.zeekvoice.ZeekSpeechController
import com.music.spotui.ui.components.LookSheet
import kotlinx.coroutines.launch

private val VsBg = Color(0xFF100D18)
private val VsCard = Color(0xFF181424)
private val VsRaised = Color(0xFF221C33)
private val VsBorder = Color(0xFF31284A)
private val VsText = Color(0xFFF5F3F9)
private val VsMuted = Color(0xFFA7A0B8)
private val VsAccent = Color(0xFF9B6BFF)
private val VsAccentLight = Color(0xFFC8AEFF)
private val VsOk = Color(0xFF4ADE80)
private val VsWarn = Color(0xFFFBBF24)

/**
 * Zeek Voice Studio: browse/preview/select offline AI and device voices, download/manage voice
 * models in app-private storage, tune commentary frequency, and record/import local custom voices.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZeekVoiceStudioSheet(
    currentTrackTitle: String = "",
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember {
        ZeekSpeechController.get(context) { gain ->
            com.music.spotui.di.LocalPlayer.setVoiceDuckGain(gain)
        }
    }

    val enabled by controller.repository.enabled.collectAsState()
    val selectedVoiceId by controller.repository.selectedVoiceId.collectAsState()
    val selectedProfileId by controller.repository.selectedProfileId.collectAsState()
    val rate by controller.repository.rate.collectAsState()
    val pitch by controller.repository.pitch.collectAsState()
    val voiceStyle by controller.repository.style.collectAsState()
    val frequency by controller.repository.frequency.collectAsState()
    val status by controller.status.collectAsState()
    val onlineConfig by controller.repository.onlineConfig.collectAsState()
    val modelProgress by controller.modelManager.progress.collectAsState()
    val systemVoices by controller.systemVoices.collectAsState()
    val profiles by controller.profileStore.profiles.collectAsState()
    val recording by controller.recorder.recording.collectAsState()
    val recordDurationMs by controller.recorder.durationMs.collectAsState()
    val draftWav by controller.recorder.draftWav.collectAsState()

    var storageBytes by remember { mutableLongStateOf(0L) }
    var customName by remember { mutableStateOf("") }
    var recordError by remember { mutableStateOf<String?>(null) }
    var showAllSystemVoices by remember { mutableStateOf(false) }
    var systemVoiceFilter by remember { mutableStateOf("All") }
    var expandSystemCategory by remember { mutableStateOf(false) }
    var expandKokoroCategory by remember { mutableStateOf(false) }
    var expandPiperCategory by remember { mutableStateOf(false) }
    var expandOnlineCategory by remember { mutableStateOf(false) }
    var expandCustomCategory by remember { mutableStateOf(false) }

    var onlineBaseUrl by remember(onlineConfig) { mutableStateOf(onlineConfig.baseUrl) }
    var onlineApiKey by remember(onlineConfig) { mutableStateOf(onlineConfig.apiKey) }
    var onlineModel by remember(onlineConfig) { mutableStateOf(onlineConfig.model) }
    var onlineVoice by remember(onlineConfig) { mutableStateOf(onlineConfig.voice) }

    LaunchedEffect(modelProgress, profiles) {
        storageBytes = controller.modelManager.totalStorageBytes() + controller.profileStore.storageBytes()
    }
    LaunchedEffect(Unit) {
        controller.refreshSystemVoices()
        controller.modelManager.refreshInstalledStates()
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            recordError = null
            if (!controller.recorder.startRecording()) recordError = "Microphone unavailable right now."
        } else {
            recordError = "Microphone permission is needed only to record a voice sample."
        }
    }

    val wavPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val res = controller.recorder.importAudioUri(uri)
                recordError = res.exceptionOrNull()?.message
                if (res.isSuccess) {
                    Toast.makeText(context, "Voice sample imported & trimmed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val activeVoice = remember(selectedVoiceId, selectedProfileId, systemVoices, profiles, onlineConfig) {
        controller.resolveActiveVoiceDescriptor()
    }
    val kokoroPacks = remember {
        VoiceCatalog.models.filter { it.engine == VoiceEngineType.KOKORO }.map { spec ->
            spec to VoiceCatalog.voices.filter { it.modelId == spec.id }
        }
    }
    val piperPacks = remember {
        VoiceCatalog.models.filter { it.engine == VoiceEngineType.PIPER }.map { spec ->
            spec to VoiceCatalog.voices.filter { it.modelId == spec.id }
        }
    }
    val pocketModel = remember { VoiceCatalog.modelById(VoiceCatalog.MODEL_POCKET_CLONE) }

    LookSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = VsBg,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 760.dp)
                .imePadding()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Zeek Voice Studio", color = VsText, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.OfflinePin, contentDescription = null, tint = if (activeVoice.engine == VoiceEngineType.ONLINE_OPENAI) VsAccentLight else VsOk, modifier = Modifier.size(14.dp))
                            Text(
                                if (activeVoice.engine == VoiceEngineType.ONLINE_OPENAI) {
                                    "Online AI active · ${Formatter.formatShortFileSize(context, storageBytes)} models"
                                } else {
                                    "Offline-first · ${Formatter.formatShortFileSize(context, storageBytes)} stored"
                                },
                                color = VsMuted,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close", tint = VsText)
                    }
                }
            }

            item(key = "runtime-notice") {
                if (!status.sherpaRuntimeBundled) {
                    Surface(
                        color = Color(0xFF282012),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, VsWarn.copy(alpha = 0.4f)),
                    ) {
                        Text(
                            "Device offline voices are active right now. The optional sherpa-onnx native runtime " +
                                "is kept decoupled in this build to avoid conflicting with AutoMix's ONNX Runtime " +
                                "library — downloaded neural models stay saved safely in app storage until an aligned " +
                                "native runtime build is enabled.",
                            color = Color(0xFFFDE68A),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }

            item(key = "selected-card") {
                Surface(
                    color = VsCard,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, VsBorder),
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(44.dp).clip(CircleShape).background(VsAccent.copy(alpha = 0.22f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = VsAccentLight)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(activeVoice.name, color = VsText, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(
                                    "${activeVoice.engine.displayLabel} · ${activeVoice.languageLabel}",
                                    color = VsAccentLight,
                                    fontSize = 12.sp,
                                )
                            }
                            Switch(
                                checked = enabled,
                                onCheckedChange = controller::setEnabled,
                                colors = SwitchDefaults.colors(checkedTrackColor = VsAccent),
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { controller.testActiveVoice(currentTrackTitle) },
                                colors = ButtonDefaults.buttonColors(containerColor = VsAccent),
                                shape = CircleShape,
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (status.speaking) "Speaking…" else "Hear Zeek", fontWeight = FontWeight.Bold)
                            }
                            if (status.speaking || status.synthesizing) {
                                OutlinedButton(onClick = controller::stop, shape = CircleShape) {
                                    Icon(Icons.Rounded.Stop, contentDescription = null, tint = VsText, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Stop", color = VsText)
                                }
                            }
                        }

                        status.lastError?.takeIf(String::isNotBlank)?.let { err ->
                            Text(err, color = VsWarn, fontSize = 11.sp)
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Voice style", color = VsMuted, fontSize = 12.sp)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                app.ensemble.zeekvoice.VoiceStyle.entries.forEach { preset ->
                                    val selected = preset == voiceStyle
                                    Surface(
                                        color = if (selected) VsAccent else VsRaised,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, if (selected) VsAccentLight.copy(alpha = 0.55f) else VsBorder),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(CircleShape)
                                            .clickable { controller.setStyle(preset) },
                                    ) {
                                        Text(
                                            preset.displayName,
                                            color = if (selected) Color.White else VsText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            modifier = Modifier.padding(vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                            Text(voiceStyle.description, color = VsMuted, fontSize = 11.sp)
                        }

                        Column {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Pace", color = VsMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                if (kotlin.math.abs(rate - 1.0f) > 0.01f) {
                                    Text(
                                        "Reset",
                                        color = VsAccentLight,
                                        fontSize = 11.sp,
                                        modifier = Modifier.clickable { controller.setRate(1.0f) }.padding(end = 8.dp),
                                    )
                                }
                                Text("${"%.2f".format(rate)}x", color = VsText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Slider(
                                value = rate,
                                onValueChange = controller::setRate,
                                valueRange = app.ensemble.zeekvoice.VoiceRepository.MIN_RATE..app.ensemble.zeekvoice.VoiceRepository.MAX_RATE,
                                colors = SliderDefaults.colors(thumbColor = VsAccent, activeTrackColor = VsAccent),
                            )
                        }
                        Column {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Pitch (device voice)", color = VsMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                if (kotlin.math.abs(pitch - 1.0f) > 0.01f) {
                                    Text(
                                        "Reset",
                                        color = VsAccentLight,
                                        fontSize = 11.sp,
                                        modifier = Modifier.clickable { controller.setPitch(1.0f) }.padding(end = 8.dp),
                                    )
                                }
                                Text("${"%.2f".format(pitch)}x", color = VsText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Slider(
                                value = pitch,
                                onValueChange = controller::setPitch,
                                valueRange = app.ensemble.zeekvoice.VoiceRepository.MIN_PITCH..app.ensemble.zeekvoice.VoiceRepository.MAX_PITCH,
                                colors = SliderDefaults.colors(thumbColor = VsAccent, activeTrackColor = VsAccent),
                            )
                        }
                    }
                }
            }

            item(key = "frequency") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("HOW OFTEN ZEEK SPEAKS", color = VsMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CommentaryFrequency.entries.forEach { freq ->
                            val selected = freq == frequency
                            Surface(
                                color = if (selected) VsAccent else VsRaised,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, if (selected) VsAccentLight.copy(alpha = 0.5f) else VsBorder),
                                modifier = Modifier.clip(CircleShape).clickable { controller.setFrequency(freq) },
                            ) {
                                Text(
                                    freq.displayName,
                                    color = if (selected) Color.White else VsText,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                    Text(frequency.description, color = VsMuted, fontSize = 12.sp)
                }
            }

            item(key = "category-system") {
                val filteredSysVoices = systemVoices.filter { v ->
                    when (systemVoiceFilter) {
                        "English" -> v.languageTag.startsWith("en", ignoreCase = true)
                        "High quality" -> v.accentTag in setOf("High", "Studio")
                        "Other" -> !v.languageTag.startsWith("en", ignoreCase = true)
                        else -> true
                    }
                }
                val visibleSysVoices = if (showAllSystemVoices) filteredSysVoices else filteredSysVoices.take(12)
                val sysActive = activeVoice.engine == VoiceEngineType.SYSTEM_FALLBACK
                CollapsibleCategoryCard(
                    title = "Device Offline Voices",
                    ramBadge = "Any phone (3 GB+ RAM)",
                    summary = if (systemVoices.isEmpty()) {
                        "Loading offline OS voices…"
                    } else {
                        "${systemVoices.size} built-in voices · Instant, no download"
                    },
                    statusBadge = if (sysActive) "Active" else null,
                    statusColor = VsOk,
                    highlighted = sysActive,
                    expanded = expandSystemCategory,
                    onToggle = { expandSystemCategory = !expandSystemCategory },
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Uses voices already installed on Android.",
                            color = VsMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            try { context.startActivity(controller.installSystemVoiceDataIntent()) }
                            catch (_: ActivityNotFoundException) {
                                Toast.makeText(context, "No device voice installer found", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Text("Install OS voices", color = VsAccentLight, fontSize = 12.sp)
                        }
                    }
                    if (systemVoices.isEmpty()) {
                        Text(
                            "Loading offline voices from Android… If none appear, tap 'Install OS voices'.",
                            color = VsMuted,
                            fontSize = 12.sp,
                        )
                    } else {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("All", "English", "High quality", "Other").forEach { chip ->
                                val picked = systemVoiceFilter == chip
                                Surface(
                                    color = if (picked) VsAccent else VsRaised,
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, if (picked) VsAccentLight.copy(alpha = 0.5f) else VsBorder),
                                    modifier = Modifier.clip(CircleShape).clickable { systemVoiceFilter = chip },
                                ) {
                                    Text(
                                        chip,
                                        color = if (picked) Color.White else VsText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                        if (visibleSysVoices.isEmpty()) {
                            Text("No offline voices match \"$systemVoiceFilter\".", color = VsMuted, fontSize = 12.sp)
                        } else {
                            visibleSysVoices.forEach { voice ->
                                VoiceRowCard(
                                    voice = voice,
                                    selected = activeVoice.id == voice.id,
                                    modelSizeLabel = voice.accentTag ?: "Built-in",
                                    progress = ModelProgress(voice.id, ModelInstallStatus.INSTALLED),
                                    runtimeAvailable = true,
                                    onSelect = {
                                        if (controller.selectVoice(voice)) {
                                            Toast.makeText(context, "Zeek voice set to ${voice.name}", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onPreview = { controller.previewVoice(voice) },
                                    onDownload = {},
                                    onCancel = {},
                                    onDelete = {},
                                )
                            }
                        }
                        if (filteredSysVoices.size > 12) {
                            TextButton(onClick = { showAllSystemVoices = !showAllSystemVoices }) {
                                Text(
                                    if (showAllSystemVoices) "Show fewer device voices" else "Show all ${filteredSysVoices.size} device voices",
                                    color = VsAccentLight,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "category-kokoro") {
                val kokoroActive = activeVoice.engine == VoiceEngineType.KOKORO
                val kokoroInstalled = kokoroPacks.count { modelProgress[it.first.id]?.status == ModelInstallStatus.INSTALLED }
                CollapsibleCategoryCard(
                    title = "Natural AI Voices (Kokoro-82M)",
                    ramBadge = "6 GB+ (INT8) · 8 GB+ (FP32)",
                    summary = categoryPackSummary(kokoroPacks, modelProgress),
                    statusBadge = when {
                        kokoroActive -> "Active"
                        kokoroInstalled > 0 -> "$kokoroInstalled installed"
                        else -> null
                    },
                    statusColor = VsOk,
                    highlighted = kokoroActive,
                    expanded = expandKokoroCategory,
                    onToggle = { expandKokoroCategory = !expandKokoroCategory },
                ) {
                    Text(
                        if (!status.sherpaRuntimeBundled) {
                            "Each pack is a single download that unlocks all voices inside it. Requires the sherpa-onnx native runtime build to select/preview."
                        } else {
                            "Each pack is a single download that unlocks all voices inside it."
                        },
                        color = if (!status.sherpaRuntimeBundled) VsWarn else VsMuted,
                        fontSize = 11.sp,
                    )
                    kokoroPacks.forEach { (spec, packVoices) ->
                        VoicePackCard(
                            spec = spec,
                            voices = packVoices,
                            activeVoiceId = activeVoice.id,
                            progress = modelProgress[spec.id],
                            runtimeAvailable = status.sherpaRuntimeBundled,
                            onSelectVoice = { voice ->
                                if (!controller.selectVoice(voice)) {
                                    Toast.makeText(
                                        context,
                                        controller.status.value.lastError ?: "Download ${voice.name}'s offline model first.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onPreviewVoice = { voice ->
                                if (!controller.previewVoice(voice)) {
                                    Toast.makeText(
                                        context,
                                        controller.status.value.lastError ?: "Download ${voice.name}'s model first to preview it.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onDownload = { controller.modelManager.download(spec) },
                            onCancel = { controller.modelManager.cancel(spec.id) },
                            onDelete = { scope.launch { controller.modelManager.remove(spec.id) } },
                        )
                    }
                }
            }

            item(key = "category-piper") {
                val piperActive = activeVoice.engine == VoiceEngineType.PIPER
                val piperInstalled = piperPacks.count { modelProgress[it.first.id]?.status == ModelInstallStatus.INSTALLED }
                CollapsibleCategoryCard(
                    title = "Lightweight Fallback (Piper)",
                    ramBadge = "3–4 GB+ phone RAM",
                    summary = categoryPackSummary(piperPacks, modelProgress),
                    statusBadge = when {
                        piperActive -> "Active"
                        piperInstalled > 0 -> "$piperInstalled installed"
                        else -> null
                    },
                    statusColor = VsOk,
                    highlighted = piperActive,
                    expanded = expandPiperCategory,
                    onToggle = { expandPiperCategory = !expandPiperCategory },
                ) {
                    Text(
                        "Compact offline voices tuned for lower-RAM and ARMv7 devices.",
                        color = VsMuted,
                        fontSize = 11.sp,
                    )
                    piperPacks.forEach { (spec, packVoices) ->
                        VoicePackCard(
                            spec = spec,
                            voices = packVoices,
                            activeVoiceId = activeVoice.id,
                            progress = modelProgress[spec.id],
                            runtimeAvailable = status.sherpaRuntimeBundled,
                            onSelectVoice = { voice ->
                                if (!controller.selectVoice(voice)) {
                                    Toast.makeText(
                                        context,
                                        controller.status.value.lastError ?: "Download ${voice.name}'s offline model first.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onPreviewVoice = { voice ->
                                if (!controller.previewVoice(voice)) {
                                    Toast.makeText(
                                        context,
                                        controller.status.value.lastError ?: "Download ${voice.name}'s model first to preview it.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            onDownload = { controller.modelManager.download(spec) },
                            onCancel = { controller.modelManager.cancel(spec.id) },
                            onDelete = { scope.launch { controller.modelManager.remove(spec.id) } },
                        )
                    }
                }
            }

            item(key = "category-online") {
                val onlineActive = activeVoice.engine == VoiceEngineType.ONLINE_OPENAI
                val draftConfig = OnlineTtsConfig(
                    baseUrl = onlineBaseUrl,
                    apiKey = onlineApiKey,
                    model = onlineModel,
                    voice = onlineVoice,
                )
                CollapsibleCategoryCard(
                    title = "Online AI Voices (Cloud · Natural)",
                    ramBadge = "Minimal RAM (streams audio)",
                    summary = when {
                        onlineActive -> "${onlineConfig.voice} · ${onlineConfig.model} (${OnlineAiVoiceEngine.hostLabel(onlineConfig.baseUrl)})"
                        onlineConfig.isConfigured -> "Ready · ${onlineConfig.voice} · ${onlineConfig.model}"
                        else -> "Optional · OpenAI-compatible /v1/audio/speech (BYO key or self-hosted)"
                    },
                    statusBadge = when {
                        onlineActive -> "Active"
                        onlineConfig.isConfigured -> "Ready"
                        else -> "Optional"
                    },
                    statusColor = if (onlineActive || onlineConfig.isConfigured) VsOk else VsAccentLight,
                    highlighted = onlineActive,
                    expanded = expandOnlineCategory,
                    onToggle = { expandOnlineCategory = !expandOnlineCategory },
                ) {
                    Text(
                        "Off by default. Only sends the short DJ line to your endpoint when active. Use HTTPS for remote servers (HTTP works on localhost/127.0.0.1). Keys stay on this device and are excluded from backups.",
                        color = VsMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            onClick = {
                                onlineBaseUrl = OnlineTtsConfig.DEFAULT_BASE_URL
                                onlineModel = OnlineTtsConfig.DEFAULT_MODEL
                                if (onlineVoice.isBlank()) onlineVoice = OnlineTtsConfig.DEFAULT_VOICE
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (onlineBaseUrl.contains("api.openai.com")) VsAccent.copy(alpha = 0.28f) else VsRaised,
                            border = BorderStroke(1.dp, if (onlineBaseUrl.contains("api.openai.com")) VsAccent else VsBorder),
                        ) {
                            Text(
                                "OpenAI",
                                color = if (onlineBaseUrl.contains("api.openai.com")) VsAccentLight else VsMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        Surface(
                            onClick = {
                                if (onlineBaseUrl.contains("api.openai.com")) onlineBaseUrl = "https://"
                                if (onlineModel == OnlineTtsConfig.DEFAULT_MODEL) onlineModel = "kokoro"
                            },
                            shape = RoundedCornerShape(999.dp),
                            color = if (!onlineBaseUrl.contains("api.openai.com")) VsAccent.copy(alpha = 0.28f) else VsRaised,
                            border = BorderStroke(1.dp, if (!onlineBaseUrl.contains("api.openai.com")) VsAccent else VsBorder),
                        ) {
                            Text(
                                "Custom / Self-hosted",
                                color = if (!onlineBaseUrl.contains("api.openai.com")) VsAccentLight else VsMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                    OutlinedTextField(
                        value = onlineBaseUrl,
                        onValueChange = { onlineBaseUrl = it },
                        singleLine = true,
                        label = { Text("Base URL", fontSize = 12.sp) },
                        placeholder = { Text("https://api.openai.com/v1", color = VsMuted, fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = VsText,
                            unfocusedTextColor = VsText,
                            focusedBorderColor = VsAccent,
                            unfocusedBorderColor = VsBorder,
                            focusedLabelColor = VsAccentLight,
                            unfocusedLabelColor = VsMuted,
                        ),
                    )
                    OutlinedTextField(
                        value = onlineApiKey,
                        onValueChange = { onlineApiKey = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text("API key (optional for self-hosted)", fontSize = 12.sp) },
                        placeholder = { Text("sk-...", color = VsMuted, fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = VsText,
                            unfocusedTextColor = VsText,
                            focusedBorderColor = VsAccent,
                            unfocusedBorderColor = VsBorder,
                            focusedLabelColor = VsAccentLight,
                            unfocusedLabelColor = VsMuted,
                        ),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = onlineModel,
                            onValueChange = { onlineModel = it },
                            singleLine = true,
                            label = { Text("Model", fontSize = 12.sp) },
                            placeholder = { Text("gpt-4o-mini-tts", color = VsMuted, fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = VsText,
                                unfocusedTextColor = VsText,
                                focusedBorderColor = VsAccent,
                                unfocusedBorderColor = VsBorder,
                                focusedLabelColor = VsAccentLight,
                                unfocusedLabelColor = VsMuted,
                            ),
                        )
                        OutlinedTextField(
                            value = onlineVoice,
                            onValueChange = { onlineVoice = it },
                            singleLine = true,
                            label = { Text("Voice ID", fontSize = 12.sp) },
                            placeholder = { Text("coral", color = VsMuted, fontSize = 12.sp) },
                            modifier = Modifier.weight(1f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = VsText,
                                unfocusedTextColor = VsText,
                                focusedBorderColor = VsAccent,
                                unfocusedBorderColor = VsBorder,
                                focusedLabelColor = VsAccentLight,
                                unfocusedLabelColor = VsMuted,
                            ),
                        )
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OnlineTtsConfig.PRESET_VOICES.forEach { preset ->
                            val selected = onlineVoice.trim().equals(preset, ignoreCase = true)
                            Surface(
                                onClick = { onlineVoice = preset },
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) VsAccent.copy(alpha = 0.28f) else VsRaised,
                                border = BorderStroke(1.dp, if (selected) VsAccent else VsBorder),
                            ) {
                                Text(
                                    preset.replaceFirstChar { it.uppercaseChar() },
                                    color = if (selected) VsAccentLight else VsMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                controller.updateOnlineConfig(draftConfig)
                                val descriptor = OnlineAiVoiceEngine.voiceDescriptor(draftConfig)
                                if (!controller.previewVoice(descriptor)) {
                                    Toast.makeText(
                                        context,
                                        controller.status.value.lastError ?: "Check your Online AI URL and API key.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            border = BorderStroke(1.dp, VsBorder),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VsText, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Preview", color = VsText, fontSize = 12.sp)
                        }
                        Button(
                            onClick = {
                                controller.updateOnlineConfig(draftConfig)
                                val descriptor = OnlineAiVoiceEngine.voiceDescriptor(draftConfig)
                                if (controller.selectVoice(descriptor)) {
                                    Toast.makeText(context, "Selected ${descriptor.name}", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(
                                        context,
                                        controller.status.value.lastError ?: "Add your Online AI URL and API key first.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = VsAccent, contentColor = Color.White),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Use Online AI", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            item(key = "category-custom") {
                val pocketProgress = pocketModel?.let { modelProgress[it.id] }
                val pocketSummary = when (pocketProgress?.status) {
                    ModelInstallStatus.DOWNLOADING -> "Downloading ${(pocketProgress.fraction * 100).toInt()}%…"
                    ModelInstallStatus.VERIFYING -> "Verifying checksum…"
                    ModelInstallStatus.EXTRACTING -> "Unpacking offline files…"
                    ModelInstallStatus.INSTALLED -> if (profiles.isNotEmpty()) "${profiles.size} saved · Model installed" else "Model installed · Record or import WAV"
                    else -> if (profiles.isNotEmpty()) "${profiles.size} saved · Local voice cloning" else "Record or import a local WAV sample"
                }
                CollapsibleCategoryCard(
                    title = "Custom Voices (Local Only)",
                    ramBadge = pocketModel?.recommendedPhoneRam?.ifBlank { "8 GB+ phone RAM" } ?: "8 GB+ phone RAM",
                    summary = pocketSummary,
                    statusBadge = if (profiles.isNotEmpty()) "${profiles.size} saved" else "Experimental",
                    statusColor = if (profiles.isNotEmpty()) VsOk else VsWarn,
                    highlighted = false,
                    expanded = expandCustomCategory,
                    onToggle = { expandCustomCategory = !expandCustomCategory },
                ) {
                    Text(
                        "Experimental Pocket TTS voice profiles run locally (English only). Only record or import a voice you own or have permission to use.",
                        color = VsMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    pocketModel?.let { spec ->
                        val mp = modelProgress[spec.id]
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${spec.displayName} · ${Formatter.formatShortFileSize(context, spec.archiveBytes)}",
                                    color = VsText,
                                    fontSize = 12.sp,
                                )
                                if (spec.recommendedPhoneRam.isNotBlank()) {
                                    Text(
                                        "Recommended: ${spec.recommendedPhoneRam}",
                                        color = VsAccentLight,
                                        fontSize = 10.sp,
                                    )
                                }
                            }
                            when (mp?.status) {
                                ModelInstallStatus.INSTALLED -> Text("Installed", color = VsOk, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                ModelInstallStatus.DOWNLOADING -> TextButton(onClick = { controller.modelManager.cancel(spec.id) }) { Text("Cancel", color = VsWarn, fontSize = 11.sp) }
                                else -> TextButton(onClick = { controller.modelManager.download(spec) }) { Text("Get model", color = VsAccentLight, fontSize = 11.sp) }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (recording) {
                                    controller.recorder.stopRecording()
                                } else {
                                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        recordError = null
                                        if (!controller.recorder.startRecording()) recordError = "Microphone unavailable right now."
                                    } else {
                                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = if (recording) Color(0xFFDC2626) else VsRaised),
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (recording) "Stop (${recordDurationMs / 1000}s)" else "Record sample", color = Color.White, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { wavPicker.launch(arrayOf("audio/wav", "audio/x-wav", "audio/*")) },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = VsAccentLight, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import WAV", color = VsText, fontSize = 12.sp)
                        }
                    }
                    recordError?.let { Text(it, color = VsWarn, fontSize = 11.sp) }

                    if (draftWav != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { scope.launch { controller.recorder.previewDraft() } }, shape = CircleShape) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VsAccentLight, modifier = Modifier.size(16.dp))
                                Text("Preview (${"%.1f".format(recordDurationMs / 1000f)}s)", color = VsText, fontSize = 12.sp)
                            }
                            TextButton(onClick = controller.recorder::clearDraft) { Text("Discard", color = VsMuted, fontSize = 12.sp) }
                        }
                        OutlinedTextField(
                            value = customName,
                            onValueChange = { customName = it.take(36) },
                            label = { Text("Profile name", color = VsMuted) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = VsText,
                                unfocusedTextColor = VsText,
                                focusedBorderColor = VsAccent,
                                unfocusedBorderColor = VsBorder,
                                cursorColor = VsAccentLight,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                val wav = draftWav ?: return@Button
                                val profile = controller.profileStore.createProfile(
                                    displayName = customName.ifBlank { "My Zeek Voice" },
                                    sourceWav = wav,
                                    durationMs = recordDurationMs,
                                )
                                controller.selectCustomProfile(profile)
                                controller.recorder.clearDraft()
                                customName = ""
                                Toast.makeText(
                                    context,
                                    "Saved '${profile.displayName}' locally (Pocket TTS playback is still gated off)",
                                    Toast.LENGTH_LONG,
                                ).show()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = VsAccent),
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save local voice profile", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (profiles.isNotEmpty()) {
                        profiles.forEach { profile ->
                            CustomProfileRow(
                                profile = profile,
                                selected = status.sherpaRuntimeBundled && selectedProfileId == profile.id,
                                onSelect = {
                                    Toast.makeText(context, "Saved locally — Pocket TTS playback isn't enabled in this build yet.", Toast.LENGTH_SHORT).show()
                                },
                                onPreview = { scope.launch { controller.recorder.previewWav(java.io.File(profile.wavPath)) } },
                                onDelete = {
                                    controller.profileStore.deleteProfile(profile.id)
                                    controller.repository.clearCustomProfileIfSelected(profile.id)
                                },
                            )
                        }
                    }
                }
            }

            item(key = "storage-footer") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Models stay safe across cache clears & updates.",
                        color = VsMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        val activeModel = activeVoice.modelId?.let(::setOf).orEmpty()
                        scope.launch {
                            val removed = controller.modelManager.removeUnused(activeModel)
                            storageBytes = controller.modelManager.totalStorageBytes() + controller.profileStore.storageBytes()
                            Toast.makeText(context, if (removed > 0) "Removed $removed unused model(s)" else "No unused models", Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text("Clear unused", color = VsAccentLight, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun categoryPackSummary(
    packs: List<Pair<app.ensemble.zeekvoice.VoiceModelSpec, List<VoiceDescriptor>>>,
    modelProgress: Map<String, ModelProgress>,
): String {
    val active = packs.firstNotNullOfOrNull { (spec, _) ->
        val p = modelProgress[spec.id]
        when (p?.status) {
            ModelInstallStatus.DOWNLOADING -> "Downloading ${(p.fraction * 100).toInt()}%…"
            ModelInstallStatus.VERIFYING -> "Verifying ${spec.displayName}…"
            ModelInstallStatus.EXTRACTING -> "Unpacking ${spec.displayName}…"
            else -> null
        }
    }
    if (active != null) return active
    val totalVoices = packs.sumOf { it.second.size }
    val installedPacks = packs.count { modelProgress[it.first.id]?.status == ModelInstallStatus.INSTALLED }
    return if (installedPacks > 0) {
        "$installedPacks of ${packs.size} packs installed · $totalVoices voices"
    } else {
        "${packs.size} packs · $totalVoices voices"
    }
}

@Composable
private fun CollapsibleCategoryCard(
    title: String,
    ramBadge: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    highlighted: Boolean = false,
    statusBadge: String? = null,
    statusColor: Color = VsOk,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        color = VsCard,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, if (highlighted) VsAccent.copy(alpha = 0.75f) else VsBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(title, color = VsText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        if (!statusBadge.isNullOrBlank()) {
                            Surface(
                                color = statusColor.copy(alpha = 0.16f),
                                shape = CircleShape,
                            ) {
                                Text(
                                    statusBadge,
                                    color = statusColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(summary, color = VsMuted, fontSize = 11.sp)
                    Surface(
                        color = VsRaised,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, VsBorder),
                    ) {
                        Text(
                            "Recommended: $ramBadge",
                            color = VsAccentLight,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                    tint = VsAccentLight,
                    modifier = Modifier.size(24.dp),
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(color = VsBorder.copy(alpha = 0.65f))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content,
                    )
                }
            }
        }
    }
}

@Composable
private fun VoicePackCard(
    spec: app.ensemble.zeekvoice.VoiceModelSpec,
    voices: List<VoiceDescriptor>,
    activeVoiceId: String,
    progress: ModelProgress?,
    runtimeAvailable: Boolean,
    onSelectVoice: (VoiceDescriptor) -> Unit,
    onPreviewVoice: (VoiceDescriptor) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val installed = progress?.status == ModelInstallStatus.INSTALLED
    val busy = progress?.status in setOf(ModelInstallStatus.DOWNLOADING, ModelInstallStatus.VERIFYING, ModelInstallStatus.EXTRACTING)
    val packSizeLabel = Formatter.formatShortFileSize(context, spec.archiveBytes)
    val hasActive = runtimeAvailable && voices.any { it.id == activeVoiceId }

    Surface(
        color = if (hasActive) VsRaised else VsCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (hasActive) VsAccent else VsBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(spec.displayName, color = VsText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        if (!runtimeAvailable) {
                            Text("Pending runtime", color = VsWarn, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    val unlockText = if (voices.size > 1) "1 download unlocks ${voices.size} voices" else "1 voice"
                    Text("$packSizeLabel · $unlockText", color = VsAccentLight, fontSize = 11.sp)
                    if (spec.recommendedPhoneRam.isNotBlank()) {
                        Text("Recommended: ${spec.recommendedPhoneRam}", color = VsOk, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(spec.license, color = VsMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                when {
                    busy -> TextButton(onClick = onCancel) { Text("Cancel", color = VsWarn, fontSize = 11.sp) }
                    installed -> IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove pack", tint = VsMuted, modifier = Modifier.size(19.dp))
                    }
                    else -> IconButton(onClick = onDownload, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Download, contentDescription = "Download pack", tint = VsAccentLight, modifier = Modifier.size(21.dp))
                    }
                }
            }

            Text(spec.quantizationNote, color = VsMuted, fontSize = 11.sp, lineHeight = 15.sp)
            spec.qualityWarning?.let { warn ->
                Text(warn, color = VsWarn, fontSize = 11.sp, lineHeight = 15.sp)
            }

            if (busy && progress != null) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    color = VsAccent,
                    trackColor = VsBorder,
                )
                val dl = Formatter.formatShortFileSize(context, progress.bytesDownloaded)
                val tot = Formatter.formatShortFileSize(context, progress.totalBytes.coerceAtLeast(spec.archiveBytes))
                Text(
                    when (progress.status) {
                        ModelInstallStatus.DOWNLOADING -> "Downloading ${(progress.fraction * 100).toInt()}% ($dl / $tot)"
                        ModelInstallStatus.VERIFYING -> "Verifying checksum…"
                        ModelInstallStatus.EXTRACTING -> "Unpacking offline files…"
                        else -> ""
                    },
                    color = VsAccentLight,
                    fontSize = 11.sp,
                )
            } else if (progress?.status == ModelInstallStatus.ERROR && !progress.error.isNullOrBlank()) {
                Text(progress.error!!, color = VsWarn, fontSize = 11.sp)
            } else if (installed) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.OfflinePin, contentDescription = null, tint = VsOk, modifier = Modifier.size(13.dp))
                    Text("Pack installed offline", color = VsOk, fontSize = 11.sp)
                }
            }

            // Compact voice chips inside the single shared pack — no duplicate download bars.
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                voices.forEach { voice ->
                    val selected = runtimeAvailable && voice.id == activeVoiceId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) VsAccent.copy(alpha = 0.22f) else VsBg.copy(alpha = 0.45f))
                            .clickable { onSelectVoice(voice) }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    voice.name,
                                    color = if (runtimeAvailable) VsText else VsText.copy(alpha = 0.72f),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(voice.languageLabel, color = VsMuted, fontSize = 10.sp)
                                if (selected) {
                                    Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = VsAccentLight, modifier = Modifier.size(13.dp))
                                }
                            }
                            Text(voice.description, color = VsMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { onPreviewVoice(voice) }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = "Preview ${voice.name}",
                                tint = if (runtimeAvailable) VsAccentLight else VsMuted.copy(alpha = 0.5f),
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceRowCard(
    voice: VoiceDescriptor,
    selected: Boolean,
    modelSizeLabel: String?,
    progress: ModelProgress?,
    runtimeAvailable: Boolean = true,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val isSystem = voice.engine == VoiceEngineType.SYSTEM_FALLBACK
    val installed = isSystem || progress?.status == ModelInstallStatus.INSTALLED
    val busy = progress?.status in setOf(ModelInstallStatus.DOWNLOADING, ModelInstallStatus.VERIFYING, ModelInstallStatus.EXTRACTING)
    val dimCard = !isSystem && !runtimeAvailable

    Surface(
        color = if (selected) VsRaised else VsCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (selected) VsAccent else VsBorder),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onSelect),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            voice.name,
                            color = if (dimCard) VsText.copy(alpha = 0.72f) else VsText,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                        )
                        if (voice.recommended && runtimeAvailable) {
                            Text("Recommended", color = VsOk, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        } else if (dimCard) {
                            Text("Pending runtime", color = VsWarn, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                        if (selected) {
                            Icon(Icons.Rounded.Check, contentDescription = "Selected", tint = VsAccentLight, modifier = Modifier.size(15.dp))
                        }
                    }
                    Text(
                        "${voice.languageLabel} · ${modelSizeLabel ?: ""} · ${voice.license}",
                        color = VsMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onPreview, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = "Preview ${voice.name}",
                        tint = if (dimCard) VsMuted.copy(alpha = 0.5f) else VsAccentLight,
                        modifier = Modifier.size(20.dp),
                    )
                }
                when {
                    isSystem -> {}
                    busy -> TextButton(onClick = onCancel) { Text("Cancel", color = VsWarn, fontSize = 11.sp) }
                    installed -> IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove model", tint = VsMuted, modifier = Modifier.size(18.dp))
                    }
                    else -> IconButton(onClick = onDownload, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Download, contentDescription = "Download model", tint = VsAccentLight, modifier = Modifier.size(20.dp))
                    }
                }
            }
            Text(voice.description, color = VsMuted, fontSize = 12.sp, lineHeight = 16.sp)
            voice.qualityWarning?.let { warn ->
                Text(warn, color = VsWarn, fontSize = 11.sp, lineHeight = 15.sp)
            }
            if (busy && progress != null) {
                LinearProgressIndicator(
                    progress = { progress.fraction },
                    modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    color = VsAccent,
                    trackColor = VsBorder,
                )
                Text(
                    when (progress.status) {
                        ModelInstallStatus.DOWNLOADING -> "Downloading ${(progress.fraction * 100).toInt()}%"
                        ModelInstallStatus.VERIFYING -> "Verifying checksum…"
                        ModelInstallStatus.EXTRACTING -> "Unpacking offline files…"
                        else -> ""
                    },
                    color = VsAccentLight,
                    fontSize = 11.sp,
                )
            } else if (progress?.status == ModelInstallStatus.ERROR && !progress.error.isNullOrBlank()) {
                Text(progress.error!!, color = VsWarn, fontSize = 11.sp)
            } else if (installed && !isSystem) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Rounded.OfflinePin, contentDescription = null, tint = VsOk, modifier = Modifier.size(13.dp))
                    Text("Installed offline", color = VsOk, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun CustomProfileRow(
    profile: VoiceProfile,
    selected: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = if (selected) VsRaised else VsCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, if (selected) VsAccent else VsBorder),
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onSelect),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(profile.displayName, color = VsText, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text("Custom sample · ${"%.1f".format(profile.durationMs / 1000f)}s · On-device", color = VsMuted, fontSize = 11.sp)
            }
            IconButton(onClick = onPreview, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Preview", tint = VsAccentLight)
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete profile", tint = VsMuted)
            }
        }
    }
}
