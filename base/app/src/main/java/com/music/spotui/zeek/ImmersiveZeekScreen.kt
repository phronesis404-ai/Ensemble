/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.ActivityNotFoundException
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.automix.DjVibe
import app.myspoti.engine.R
import com.music.spotui.di.Graph
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.immersive.Immersive
import com.music.spotui.ui.immersive.components.ImmersiveCircleButton
import com.music.spotui.ui.immersive.components.ImmersiveCover
import com.music.spotui.ui.immersive.components.immersiveClickable
import com.music.spotui.ui.immersive.pages.ImmersiveGroupRow
import com.music.spotui.ui.immersive.pages.ImmersivePageFrame
import com.music.spotui.ui.immersive.pages.ImmersiveSegmentedControl
import com.music.spotui.ui.immersive.pages.ImmersiveSwitchRow
import com.music.spotui.ui.immersive.pages.immersiveGroup
import com.music.spotui.ui.immersive.sheets.ImmersiveAlertDialog
import com.music.spotui.ui.immersive.shell.ImmersiveLargeTitle
import com.music.spotui.ui.immersive.shell.ImmersiveTopBar
import com.music.spotui.ui.immersive.shell.immersiveChromeScroll
import com.music.spotui.ui.immersive.shell.immersiveGlassSurface
import com.music.spotui.ui.immersive.shell.immersiveHazeSource
import com.music.spotui.ui.immersive.shell.immersiveTopContentPadding
import com.music.spotui.di.Haptics
import sh.calvin.reorderable.ReorderableItem

/**
 * Zeek in the Immersive look: the Apple Music language (a large title over a glass top bar, a big
 * cover, pill chips, flat rows and inset groups) with the controls that float over the page on
 * glass. Whether that glass is Liquid Glass or the plain frost is not decided here: every glass
 * surface goes through `immersiveGlassSurface`, which follows Settings > Display > Liquid Glass
 * (and "Remove animations", and the Android version), exactly as the tab bar and the mini player do.
 *
 * Behaviour is the Classic screen's: the same view model, the same queue drag (`rememberDjQueueDrag`).
 */
@Composable
fun ImmersiveZeekScreen(navController: NavController) {
    val vm: ZeekViewModel = viewModel()
    val current by vm.current
    val vibe by vm.vibe
    val loading by vm.loading
    val feedback by vm.feedback
    val djActive by ZeekSetStore.active
    val context = LocalContext.current
    val listState = rememberLazyListState()
    // Room under the list for the tab bar, the mini player and the floating DJ control.
    val bottomPadding = Immersive.BottomChrome + FloatingControlRoom
    val drag = rememberDjQueueDrag(listState, bottomPadding, djActive)

    val npTitle by Graph.currentSongState.title
    val npArtist by Graph.currentSongState.singer
    LaunchedEffect(SongPlayer.currentTrackId, npTitle, npArtist) { vm.loadIfNeeded(context) }

    val hasTrack = current.id.isNotBlank()
    val likedCurrent = hasTrack && current.id in feedback.likedTracks
    val dislikedCurrent = hasTrack && current.id in feedback.dislikedTracks
    var showKeyDialog by remember { mutableStateOf(false) }
    var showVoiceDialog by remember { mutableStateOf(false) }
    val selectedVoice by vm.selectedVoice
    val voiceRate by vm.voiceRate

    ImmersivePageFrame {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = immersiveTopContentPadding(), bottom = bottomPadding),
            modifier = Modifier.fillMaxSize().immersiveHazeSource().immersiveChromeScroll(),
        ) {
            item(key = "title", contentType = "title") {
                ImmersiveLargeTitle(
                    title = stringResource(R.string.zeek_title),
                    subtitle = stringResource(R.string.zeek_subtitle),
                )
            }

            item(key = "hero", contentType = "hero") {
                NowPlayingHero(
                    current = current,
                    djActive = djActive,
                    loading = loading,
                    liked = likedCurrent,
                    disliked = dislikedCurrent,
                    onDislike = { vm.rateCurrent(liked = false, context = context) },
                    onMix = { vm.mixItUp(context) },
                    onLike = { vm.rateCurrent(liked = true, context = context) },
                )
            }

            item(key = "vibes", contentType = "vibes") {
                VibeChips(selected = vibe, onSelect = { vm.chooseVibe(it, context) })
            }

            item(key = "status", contentType = "status") {
                StatusLine(loading = loading, hasTrack = hasTrack, djActive = djActive, noSuggestions = vm.suggestions.isEmpty())
            }

            item(key = "up-next-header", contentType = "header") {
                Row(
                    Modifier.fillMaxWidth().padding(start = Immersive.Gutter, end = Immersive.Gutter, top = 20.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Up next", style = Immersive.Title, modifier = Modifier.weight(1f))
                    val count = drag.displayRows.size
                    Text("$count ${if (count == 1) "song" else "songs"}", style = Immersive.Caption)
                }
            }

            if (drag.displayRows.isEmpty()) {
                item(key = "up-next-empty", contentType = "empty") {
                    Text(
                        "Upcoming songs will appear here.",
                        style = Immersive.Subhead,
                        modifier = Modifier.padding(horizontal = Immersive.Gutter, vertical = 10.dp),
                    )
                }
            } else {
                items(drag.displayRows, key = { it.key }) { row ->
                    val pinnable = LocalPinnableContainer.current
                    val heldHere = drag.draggingKey == row.key
                    DisposableEffect(pinnable, heldHere) {
                        val pin = if (heldHere) pinnable?.pin() else null
                        onDispose { pin?.release() }
                    }
                    ReorderableItem(drag.reorderState, key = row.key, enabled = true) { isDragging ->
                        val liftPx = with(LocalDensity.current) { 12.dp.toPx() }
                        UpNextRow(
                            item = row.item,
                            isDragging = isDragging,
                            dimmed = drag.draggingKey != null && !isDragging,
                            modifier = Modifier.graphicsLayer { shadowElevation = if (isDragging) liftPx else 0f },
                            handleModifier = Modifier.draggableHandle(
                                onDragStarted = { drag.onDragStarted(row.key) },
                                onDragStopped = { drag.onDragStopped(row.key) },
                            ),
                            onClick = { SongPlayer.skipTo(row.item) },
                        )
                    }
                }
            }

            immersiveGroup(
                key = "tempo",
                header = "Tempo matching",
                footer = "Zeek looks up each song's BPM on Deezer (and SonoVault when you add a key) and prefers " +
                    "songs that blend with the one playing. A song with no known tempo is never guessed at; " +
                    "it is ranked on genre, artist and your likes instead.",
            ) {
                row {
                    ImmersiveSwitchRow(
                        title = "Match tempo",
                        checked = ZeekTempoPrefs.enabled,
                        onChecked = {
                            ZeekTempoPrefs.setEnabled(it)
                            vm.onTempoSettingsChanged(context)
                        },
                        detail = "Sends song titles and artists to Deezer to read their BPM.",
                    )
                }
                if (ZeekTempoPrefs.enabled) {
                    row {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("BPM range", style = Immersive.Body, modifier = Modifier.weight(1f))
                                Text("±${(ZeekTempoPrefs.tempoRange.tolerance * 100).toInt()}%", style = Immersive.Subhead)
                            }
                            Spacer(Modifier.height(10.dp))
                            ImmersiveSegmentedControl(
                                options = listOf("Tight", "Normal", "Wide"),
                                selectedIndex = ZeekTempoPrefs.range,
                                onSelect = {
                                    ZeekTempoPrefs.setRange(TempoRange.entries[it])
                                    vm.onTempoSettingsChanged(context)
                                },
                                trackColor = Color.Black.copy(alpha = 0.28f),
                            )
                        }
                    }
                    row {
                        ImmersiveSwitchRow(
                            title = "Half and double time",
                            checked = ZeekTempoPrefs.halfDouble,
                            onChecked = {
                                ZeekTempoPrefs.setHalfDouble(it)
                                vm.onTempoSettingsChanged(context)
                            },
                            detail = "Count 70 BPM as a match for 140 BPM.",
                        )
                    }
                    row {
                        ImmersiveGroupRow(
                            title = "SonoVault key",
                            detail = "Optional second source when Deezer has no BPM.",
                            value = if (ZeekTempoPrefs.sonoVaultKey.isBlank()) "Not set" else "Set",
                            chevron = true,
                            onClick = { showKeyDialog = true },
                        )
                    }
                }
            }

            immersiveGroup(key = "voice", header = "Commentary") {
                row {
                    ImmersiveSwitchRow(
                        title = stringResource(R.string.zeek_voice),
                        checked = vm.voiceEnabled.value,
                        onChecked = vm::setVoice,
                        detail = stringResource(R.string.zeek_voice_desc),
                    )
                }
                if (vm.voiceEnabled.value) {
                    row {
                        ImmersiveGroupRow(
                            title = "Voice & pace",
                            detail = "${"%.2f".format(voiceRate)}x speed",
                            chevron = true,
                            onClick = { showVoiceDialog = true },
                        )
                    }
                    row {
                        ImmersiveGroupRow(
                            title = stringResource(R.string.zeek_voice_say),
                            chevron = true,
                            onClick = vm::testVoice,
                        )
                    }
                }
            }
        }

        ImmersiveTopBar(
            title = stringResource(R.string.zeek_title),
            listState = listState,
            onBack = { navController.popBackStack() },
        )

        // The one control that floats over the page. It is drawn outside the recorded list, so it
        // samples it: Liquid Glass when the switch is on, the frosted fill when it is off.
        DjGlassButton(
            djActive = djActive,
            enabled = !loading && (djActive || (hasTrack && vm.suggestions.isNotEmpty())),
            onClick = { if (djActive) vm.stopDjMode() else vm.startDjMode(context) },
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Immersive.BottomChrome),
        )
    }

    if (showKeyDialog) {
        var text by remember { mutableStateOf(ZeekTempoPrefs.sonoVaultKey) }
        val hadKey = ZeekTempoPrefs.sonoVaultKey.isNotBlank()
        ImmersiveAlertDialog(
            onDismissRequest = { showKeyDialog = false },
            title = { Text("SonoVault API key") },
            text = {
                Column {
                    Text("Used only when Deezer reports no BPM for a song. Stored on this device.", style = Immersive.Subhead)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        placeholder = { Text("x-api-key", color = Immersive.TextTertiary) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Immersive.Text,
                            unfocusedTextColor = Immersive.Text,
                            focusedBorderColor = Immersive.Accent,
                            unfocusedBorderColor = Immersive.Separator,
                            cursorColor = Immersive.Accent,
                        ),
                    )
                    if (hadKey) {
                        TextButton(
                            onClick = {
                                ZeekTempoPrefs.setSonoVaultKey("")
                                showKeyDialog = false
                            },
                            modifier = Modifier.padding(top = 4.dp),
                        ) {
                            Text("Clear saved key", color = Immersive.Destructive)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val before = ZeekTempoPrefs.sonoVaultKey
                    ZeekTempoPrefs.setSonoVaultKey(text)
                    if (text.trim() != before && text.trim().isNotEmpty()) {
                        vm.onTempoSettingsChanged(context)
                    }
                    showKeyDialog = false
                }) {
                    Text("Save", color = Immersive.Accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showKeyDialog = false }) { Text("Cancel", color = Immersive.TextSecondary) }
            },
        )
    }

    if (showVoiceDialog) {
        ImmersiveAlertDialog(
            onDismissRequest = { showVoiceDialog = false },
            title = { Text("Zeek’s voice") },
            text = {
                Column {
                    Text(stringResource(R.string.zeek_voice_data_desc), style = Immersive.Subhead)
                    Spacer(Modifier.height(12.dp))
                    vm.voiceNames.take(5).forEach { voice ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { vm.selectVoice(voice.name) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedVoice == voice.name,
                                onClick = { vm.selectVoice(voice.name) },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = Immersive.Accent,
                                    unselectedColor = Immersive.TextTertiary,
                                ),
                            )
                            Column {
                                Text(voice.localeLabel, style = Immersive.BodyStrong)
                                Text("Installed · offline · quality ${voice.quality}", style = Immersive.Caption)
                            }
                        }
                    }
                    Text("Speech pace (${"%.2f".format(voiceRate)}x)", style = Immersive.Caption, modifier = Modifier.padding(top = 10.dp))
                    Slider(
                        value = voiceRate,
                        onValueChange = vm::setVoiceRate,
                        valueRange = 0.75f..1.25f,
                        colors = SliderDefaults.colors(
                            thumbColor = Immersive.Accent,
                            activeTrackColor = Immersive.Accent,
                            inactiveTrackColor = Immersive.Separator,
                        ),
                    )
                    TextButton(onClick = {
                        try { context.startActivity(vm.speaker.installVoiceDataIntent()) }
                        catch (_: ActivityNotFoundException) { /* Device has no system voice-data installer. */ }
                    }) { Text(stringResource(R.string.zeek_voice_data), color = Immersive.Accent) }
                    TextButton(onClick = vm::testVoice) { Text(stringResource(R.string.zeek_voice_say), color = Immersive.Accent) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVoiceDialog = false }) {
                    Text("Done", color = Immersive.Accent, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

/** Space the list keeps clear above the tab bar and mini player for the floating DJ control. */
private val FloatingControlRoom = 84.dp

@Composable
private fun NowPlayingHero(
    current: ZeekViewModel.PlayingTrack,
    djActive: Boolean,
    loading: Boolean,
    liked: Boolean,
    disliked: Boolean,
    onDislike: () -> Unit,
    onMix: () -> Unit,
    onLike: () -> Unit,
) {
    val hasTrack = current.id.isNotBlank()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Immersive.Gutter, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ImmersiveCover(
            url = current.cover,
            modifier = Modifier.fillMaxWidth(0.62f).heightIn(max = 280.dp).aspectRatio(1f),
            shape = Immersive.CoverLarge,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            current.title.ifBlank { "Nothing playing yet" },
            style = Immersive.Title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Text(
            current.artist.ifBlank { "Start a track and let Zeek find the flow" },
            style = Immersive.Subhead,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 2.dp),
        )
        tempoLabel(current)?.let { label ->
            Text(
                label,
                style = Immersive.Caption.copy(color = Immersive.Accent, fontWeight = FontWeight.SemiBold),
                modifier = Modifier
                    .padding(top = 10.dp)
                    .clip(CircleShape)
                    .background(Immersive.Raised)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        val canRate = djActive && hasTrack
        val canMix = canRate && !loading
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
            ImmersiveCircleButton(
                icon = Icons.Rounded.ThumbDown,
                contentDescription = "Dislike",
                onClick = { if (canRate) onDislike() },
                modifier = Modifier.alpha(if (canRate) 1f else 0.4f),
                tint = if (disliked) Immersive.Accent else Immersive.TextSecondary,
            )
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .alpha(if (canMix) 1f else 0.4f)
                    .clip(CircleShape)
                    .background(Immersive.Accent.copy(alpha = 0.18f))
                    .immersiveClickable(onClick = { if (canMix) onMix() }, enabled = canMix),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(R.drawable.zeek_dj_logo),
                    contentDescription = stringResource(R.string.zeek_mix_it_up),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(30.dp).clip(Immersive.CoverSmall),
                )
            }
            ImmersiveCircleButton(
                icon = Icons.Rounded.ThumbUp,
                contentDescription = "Like",
                onClick = { if (canRate) onLike() },
                modifier = Modifier.alpha(if (canRate) 1f else 0.4f),
                tint = if (liked) Immersive.Accent else Immersive.TextSecondary,
            )
        }
    }
}

/** "124 BPM · Deezer", "128 BPM · verified" for audio the app analysed, null when unknown or disabled. */
private fun tempoLabel(current: ZeekViewModel.PlayingTrack): String? {
    val bpm = if (ZeekTempoPrefs.enabled) current.effectiveBpm else current.bpm
    if (bpm == null) return null
    val source = when {
        current.bpm != null -> if (current.bpmVerified) "verified" else "estimated"
        else -> current.tempoSource
    }
    return "${bpm.toInt()} BPM" + (source?.let { " · $it" } ?: "")
}

/** The six modes as Apple Music-style pills; choosing one re-ranks the set straight away. */
@Composable
private fun VibeChips(selected: DjVibe, onSelect: (DjVibe) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Immersive.Gutter, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DjVibe.zeekModes.forEach { option ->
            val chosen = option == selected
            Text(
                option.displayName,
                style = Immersive.Subhead.copy(
                    color = if (chosen) Color.White else Immersive.TextSecondary,
                    fontWeight = FontWeight.SemiBold,
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (chosen) Immersive.Accent else Immersive.Raised)
                    .immersiveClickable(onClick = { onSelect(option) }, role = Role.Tab)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }
}

@Composable
private fun StatusLine(loading: Boolean, hasTrack: Boolean, djActive: Boolean, noSuggestions: Boolean) {
    val message = when {
        loading -> "Zeek is finding tracks for this vibe…"
        !hasTrack -> "Start playing a track, choose a vibe, then let Zeek build the session."
        !djActive && noSuggestions -> stringResource(R.string.zeek_no_recommendations)
        djActive -> "Zeek is selecting the next songs in your queue."
        else -> "Like and dislike gently steer this session."
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = Immersive.Gutter, vertical = 4.dp)) {
        Text(message, style = Immersive.Caption, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (loading) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().clip(CircleShape),
                color = Immersive.Accent,
                trackColor = Immersive.Raised,
            )
        }
    }
}

@Composable
private fun UpNextRow(
    item: SongPlayer.QueueItem,
    isDragging: Boolean,
    dimmed: Boolean,
    modifier: Modifier,
    handleModifier: Modifier,
    onClick: () -> Unit,
) {
    val tempo = if (ZeekTempoPrefs.enabled) ZeekTempo.known[item.song.spotifyTrackId] else null
    val subtitle = item.song.singer + (tempo?.let { " · ${it.bpm.toInt()} BPM" } ?: "")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = Immersive.Gutter - 8.dp)
            .alpha(if (dimmed) 0.55f else 1f)
            .clip(Immersive.Card)
            .background(if (isDragging) Immersive.Raised else Color.Transparent)
            .immersiveClickable(onClick = onClick, pressedScale = 0.99f)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ImmersiveCover(url = item.song.coverUri, modifier = Modifier.size(52.dp), shape = Immersive.CoverSmall)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.song.title, style = Immersive.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = Immersive.Subhead, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(handleModifier.size(width = 44.dp, height = 44.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Rounded.DragHandle,
                contentDescription = "Reorder ${item.song.title}",
                tint = if (isDragging) Immersive.Accent else Immersive.TextTertiary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * Start / Turn off DJ Mode as a capsule of glass floating over the list. `immersiveGlassSurface`
 * picks the look: Liquid Glass (lens, rim, live blur) while the switch in Settings > Display is on
 * and the phone allows it, the frosted fill otherwise. Its press source drives the glass's own
 * squeeze, as on the tab bar.
 */
@Composable
private fun DjGlassButton(djActive: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val press = remember { MutableInteractionSource() }
    val tint = if (djActive) Immersive.Text else Immersive.Accent
    Row(
        modifier = modifier
            .padding(horizontal = Immersive.Gutter + 12.dp)
            .fillMaxWidth()
            .height(54.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .immersiveGlassSurface(CircleShape, interactionSource = press)
            .clickable(
                interactionSource = press,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = { Haptics.click(); onClick() },
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (djActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (djActive) "Turn off DJ Mode" else "Start DJ Mode",
            style = Immersive.BodyStrong.copy(color = tint, fontWeight = FontWeight.SemiBold),
        )
    }
}
