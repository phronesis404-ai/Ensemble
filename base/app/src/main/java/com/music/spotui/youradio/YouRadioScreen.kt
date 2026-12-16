/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.youradio

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.di.Graph
import com.music.spotui.di.Haptics
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.bottomBarsSpace
import com.music.spotui.ui.immersive.Immersive
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Refined YouRadio screen supporting both Classic and Immersive looks.
 * Preserves each station's distinct color identity, keeps Ensemble's teal mini-player
 * and neutral bottom navigation untouched, and leaves Android system UI untinted.
 */
@Composable
fun YouRadioScreen(
    navController: NavController,
    immersive: Boolean = false,
) {
    val context = LocalContext.current
    val state by YouRadioController.state.collectAsState()
    var feedbackScope by remember { mutableStateOf(FeedbackScope.STATION) }
    var showInfoDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        YouRadioController.init(context)
        if (YouRadioController.state.value.queue.isEmpty()) {
            YouRadioController.previewStationQueue(context, YouRadioController.state.value.activeStationType)
        }
    }

    val activeStation = state.stations.firstOrNull { it.type == state.activeStationType }
        ?: state.stations.first()
    val accent by animateColorAsState(
        targetValue = Color(activeStation.type.accentHex),
        animationSpec = tween(durationMillis = 280),
        label = "stationAccent",
    )

    val bg = when {
        immersive -> Immersive.Page
        EnergySettings.oledBlack -> Color.Black
        else -> Color(0xFF080A0F)
    }
    val surface = if (immersive) Immersive.Raised else Color(0xFF11131A)
    val surfaceElevated = if (immersive) Color.White.copy(alpha = 0.08f) else Color(0xFF181B24)
    val border = if (immersive) Immersive.Separator else Color(0xFF232734)
    val textPrimary = if (immersive) Immersive.Text else Color(0xFFF4F6FB)
    val textSecondary = if (immersive) Immersive.TextSecondary else Color(0xFF949CAE)

    val npTitle by Graph.currentSongState.title
    val npArtist by Graph.currentSongState.singer
    val npCover by Graph.currentSongState.coverUri
    val currentId = SongPlayer.currentTrackId.takeIf(EnsembleProviderAdapter::isSpotifyId).orEmpty()
    val currentSong = SongPlayer.engineQueue.value.current
    val likedHere = if (feedbackScope == FeedbackScope.GLOBAL) {
        currentId in state.globalLikedIds
    } else {
        currentId in state.stationLikedIds
    }
    val dislikedHere = if (feedbackScope == FeedbackScope.GLOBAL) {
        currentId in state.globalDislikedIds
    } else {
        currentId in state.stationDislikedIds
    }

    var famSlider by remember(activeStation.type, activeStation.config.familiarity) {
        mutableFloatStateOf(activeStation.config.familiarity.toFloat())
    }
    var discSlider by remember(activeStation.type, activeStation.config.discovery) {
        mutableFloatStateOf(activeStation.config.discovery.toFloat())
    }
    var energySlider by remember(activeStation.type, activeStation.config.energy) {
        mutableFloatStateOf(activeStation.config.energy.toFloat())
    }

    val bottomPadding = if (immersive) Immersive.BottomChrome else bottomBarsSpace() + 18.dp
    val totalQueueMs = remember(state.queue) { state.queue.sumOf { it.durationMs.toLong().coerceAtLeast(0L) } }

    if (showInfoDialog) {
        AlertDialog(
            onDismissRequest = { showInfoDialog = false },
            containerColor = surface,
            titleContentColor = textPrimary,
            textContentColor = textSecondary,
            title = { Text("About YouRadio", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "YouRadio is a personal, continuously evolving radio built locally on your device. " +
                            "Each station keeps its own balance of familiarity, discovery, and energy.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Text(
                        "Feedback set to \"This station\" tunes only ${activeStation.name}. " +
                            "\"Global\" feedback updates your taste across all stations.",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                    )
                    Surface(
                        color = surfaceElevated,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(0.5.dp, border),
                    ) {
                        Text(
                            "Learned locally: ${state.profileTracksTracked} tracks · ${state.profileArtistsTracked} artists",
                            color = textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showInfoDialog = false }) {
                    Text("Done", color = accent, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to accent.copy(alpha = if (immersive) 0.16f else 0.12f),
                    0.26f to bg,
                    1f to bg,
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Refined Header
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = textPrimary)
                }
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(surfaceElevated)
                            .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        MiniWaveGlyph(color = accent, modifier = Modifier.size(18.dp))
                    }
                    Column {
                        Text(
                            "YouRadio",
                            color = textPrimary,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp,
                            lineHeight = 20.sp,
                        )
                        Text(
                            if (state.active) "${activeStation.name} · Live" else "Personal radio, evolved.",
                            color = if (state.active) accent else textSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(onClick = { showInfoDialog = true }) {
                    Icon(Icons.Rounded.Info, contentDescription = "About YouRadio", tint = textSecondary, modifier = Modifier.size(21.dp))
                }
                IconButton(
                    onClick = {
                        Haptics.click()
                        YouRadioController.previewStationQueue(context, activeStation.type)
                    },
                    enabled = !state.loading,
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh recommendations", tint = textPrimary, modifier = Modifier.size(22.dp))
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
                contentPadding = PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Active Station Hero Card
                item(key = "hero") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        accent.copy(alpha = 0.14f),
                                        surface,
                                        surface,
                                    ),
                                    start = Offset(0f, 0f),
                                    end = Offset(900f, 650f),
                                ),
                            )
                            .border(
                                width = 1.dp,
                                color = if (state.active) accent.copy(alpha = 0.42f) else border,
                                shape = RoundedCornerShape(24.dp),
                            ),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(84.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .border(0.75.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(14.dp)),
                                ) {
                                    RadioArtwork(npCover, accent, Modifier.fillMaxSize())
                                }
                                Column(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    // Station identifier pill
                                    Row(
                                        Modifier
                                            .clip(CircleShape)
                                            .background(accent.copy(alpha = 0.16f))
                                            .border(0.75.dp, accent.copy(alpha = 0.4f), CircleShape)
                                            .padding(horizontal = 9.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            stationIcon(activeStation.type),
                                            contentDescription = null,
                                            tint = accent,
                                            modifier = Modifier.size(12.dp),
                                        )
                                        Text(
                                            activeStation.name,
                                            color = accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                        )
                                    }
                                    Text(
                                        npTitle.ifBlank { activeStation.name },
                                        color = textPrimary,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        npArtist.ifBlank { activeStation.description },
                                        color = textSecondary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    // Restrained audio waveform strip
                                    RadioWaveformBar(
                                        active = state.active,
                                        color = accent,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(14.dp)
                                            .padding(top = 2.dp),
                                    )
                                }
                            }

                            if (state.currentReason.isNotBlank()) {
                                Text(
                                    state.currentReason,
                                    color = textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // Primary Start/Stop + Refresh actions
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                val onAccentText = if (isLightColor(accent)) Color(0xFF0A0D12) else Color.White
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(46.dp)
                                        .clip(RoundedCornerShape(23.dp))
                                        .background(if (state.active) surfaceElevated else accent)
                                        .border(
                                            width = if (state.active) 1.dp else 0.dp,
                                            color = if (state.active) border else Color.Transparent,
                                            shape = RoundedCornerShape(23.dp),
                                        )
                                        .clickable(role = Role.Button) {
                                            Haptics.click()
                                            if (state.active) {
                                                YouRadioController.stopRadio()
                                            } else {
                                                YouRadioController.startStation(context, activeStation.type, playImmediately = true)
                                            }
                                        },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Icon(
                                        if (state.active) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = if (state.active) textPrimary else onAccentText,
                                        modifier = Modifier.size(19.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (state.active) "Stop Radio" else "Start ${activeStation.name}",
                                        color = if (state.active) textPrimary else onAccentText,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Row(
                                    modifier = Modifier
                                        .height(46.dp)
                                        .clip(RoundedCornerShape(23.dp))
                                        .background(surfaceElevated.copy(alpha = 0.85f))
                                        .border(1.dp, border, RoundedCornerShape(23.dp))
                                        .clickable(enabled = !state.loading, role = Role.Button) {
                                            Haptics.click()
                                            YouRadioController.previewStationQueue(context, activeStation.type)
                                        }
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Refresh,
                                        contentDescription = "Regenerate queue",
                                        tint = textPrimary,
                                        modifier = Modifier.size(17.dp),
                                    )
                                    Text(
                                        "Refresh",
                                        color = textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            HorizontalDivider(color = border.copy(alpha = 0.65f), thickness = 0.5.dp)

                            // Feedback isolation strip (This station vs Global)
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(bg.copy(alpha = 0.55f))
                                        .border(0.5.dp, border, CircleShape)
                                        .padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    FeedbackScopeChip(
                                        label = "This station",
                                        selected = feedbackScope == FeedbackScope.STATION,
                                        accent = accent,
                                        textMuted = textSecondary,
                                    ) { feedbackScope = FeedbackScope.STATION }
                                    FeedbackScopeChip(
                                        label = "Global",
                                        selected = feedbackScope == FeedbackScope.GLOBAL,
                                        accent = accent,
                                        textMuted = textSecondary,
                                    ) { feedbackScope = FeedbackScope.GLOBAL }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FeedbackIconBtn(
                                        icon = Icons.Rounded.ThumbDown,
                                        desc = "Dislike current track",
                                        selected = dislikedHere,
                                        enabled = currentId.isNotBlank(),
                                        accent = Color(0xFFF43F5E),
                                        bg = bg,
                                        border = border,
                                        muted = textSecondary,
                                    ) {
                                        YouRadioController.rateTrack(
                                            context = context,
                                            trackId = currentId,
                                            artistIds = currentSong?.artistIds.orEmpty(),
                                            albumId = currentSong?.albumId.orEmpty(),
                                            feedbackType = if (dislikedHere) FeedbackType.NEUTRAL else FeedbackType.DISLIKE,
                                            feedbackScope = feedbackScope,
                                        )
                                    }
                                    FeedbackIconBtn(
                                        icon = Icons.Rounded.ThumbUp,
                                        desc = "Like current track",
                                        selected = likedHere,
                                        enabled = currentId.isNotBlank(),
                                        accent = accent,
                                        bg = bg,
                                        border = border,
                                        muted = textSecondary,
                                    ) {
                                        YouRadioController.rateTrack(
                                            context = context,
                                            trackId = currentId,
                                            artistIds = currentSong?.artistIds.orEmpty(),
                                            albumId = currentSong?.albumId.orEmpty(),
                                            feedbackType = if (likedHere) FeedbackType.NEUTRAL else FeedbackType.LIKE,
                                            feedbackScope = feedbackScope,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4 Stations (2x2 grid — each station retains its own distinct color identity)
                item(key = "stations") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(7.dp))
                            Text(
                                "Our Stations",
                                color = textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "Tap to switch",
                                color = textSecondary,
                                fontSize = 11.5.sp,
                            )
                        }
                        state.stations.chunked(2).forEach { pair ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { station ->
                                    val selected = station.type == state.activeStationType
                                    val sAccent = Color(station.type.accentHex)
                                    StationTile(
                                        station = station,
                                        accent = sAccent,
                                        selected = selected,
                                        isLive = selected && state.active,
                                        surface = surface,
                                        border = border,
                                        textPrimary = textPrimary,
                                        textSecondary = textSecondary,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            Haptics.click()
                                            YouRadioController.switchStation(context, station.type)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Fine-Tune Your Radio (Familiarity / Discovery / Energy)
                item(key = "controls") {
                    Surface(
                        color = surface,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, border),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(accent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "Fine-Tune Your Radio",
                                        color = textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        "Rebuilds upcoming tracks without stopping playback.",
                                        color = textSecondary,
                                        fontSize = 11.5.sp,
                                        lineHeight = 14.sp,
                                    )
                                }
                                Row(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(surfaceElevated)
                                        .border(0.75.dp, border, CircleShape)
                                        .clickable(role = Role.Button) {
                                            Haptics.click()
                                            YouRadioController.resetStationConfig(context, activeStation.type)
                                        }
                                        .padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = textPrimary, modifier = Modifier.size(14.dp))
                                    Text("Reset", color = textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }

                            HorizontalDivider(color = border.copy(alpha = 0.65f), thickness = 0.5.dp)

                            TuneSliderRow(
                                icon = Icons.Rounded.Groups,
                                label = "Familiarity",
                                description = "More of what you know",
                                value = famSlider,
                                accent = accent,
                                iconBg = surfaceElevated,
                                textPrimary = textPrimary,
                                textMuted = textSecondary,
                                onValueChange = { famSlider = it },
                                onFinish = {
                                    YouRadioController.updateStationConfig(
                                        context,
                                        activeStation.type,
                                        StationConfig(famSlider.toDouble(), discSlider.toDouble(), energySlider.toDouble()),
                                    )
                                },
                            )
                            TuneSliderRow(
                                icon = Icons.Rounded.Explore,
                                label = "Discovery",
                                description = "Explore new music",
                                value = discSlider,
                                accent = accent,
                                iconBg = surfaceElevated,
                                textPrimary = textPrimary,
                                textMuted = textSecondary,
                                onValueChange = { discSlider = it },
                                onFinish = {
                                    YouRadioController.updateStationConfig(
                                        context,
                                        activeStation.type,
                                        StationConfig(famSlider.toDouble(), discSlider.toDouble(), energySlider.toDouble()),
                                    )
                                },
                            )
                            TuneSliderRow(
                                icon = Icons.Rounded.Bolt,
                                label = "Energy",
                                description = "Calm or energetic vibe",
                                value = energySlider,
                                accent = accent,
                                iconBg = surfaceElevated,
                                textPrimary = textPrimary,
                                textMuted = textSecondary,
                                onValueChange = { energySlider = it },
                                onFinish = {
                                    YouRadioController.updateStationConfig(
                                        context,
                                        activeStation.type,
                                        StationConfig(famSlider.toDouble(), discSlider.toDouble(), energySlider.toDouble()),
                                    )
                                },
                            )

                            Text(
                                "Profile learned locally: ${state.profileTracksTracked} tracks · ${state.profileArtistsTracked} artists",
                                color = textSecondary.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }

                // Loading / error feedback
                if (state.loading) {
                    item(key = "loading") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Building ${activeStation.name}…", color = textSecondary, fontSize = 12.sp)
                            LinearProgressIndicator(
                                Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = accent,
                                trackColor = surfaceElevated,
                            )
                        }
                    }
                } else if (!state.error.isNullOrBlank()) {
                    item(key = "error") {
                        Surface(
                            color = Color(0xFF28191D),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color(0xFFF43F5E).copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                state.error!!,
                                color = Color(0xFFFDA4AF),
                                fontSize = 12.5.sp,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }

                // Up Next Queue (single unified music-player card with clean dividers)
                item(key = "queue-header") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Rounded.Schedule,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "Up Next",
                            color = textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.replenishing) {
                            CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 2.dp, color = accent)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            buildQueueMetaLabel(state.queue.size, totalQueueMs),
                            color = textSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }

                if (state.queue.isEmpty() && !state.loading) {
                    item(key = "queue-empty") {
                        Surface(
                            color = surface,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "Tap Start ${activeStation.name} or Refresh to build your station queue.",
                                color = textSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 22.dp),
                            )
                        }
                    }
                } else if (state.queue.isNotEmpty()) {
                    item(key = "queue-card") {
                        Surface(
                            color = surface,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                state.queue.forEachIndexed { idx, item ->
                                    val itemLiked = if (feedbackScope == FeedbackScope.GLOBAL) {
                                        item.trackId in state.globalLikedIds
                                    } else {
                                        item.trackId in state.stationLikedIds
                                    }
                                    val itemDisliked = if (feedbackScope == FeedbackScope.GLOBAL) {
                                        item.trackId in state.globalDislikedIds
                                    } else {
                                        item.trackId in state.stationDislikedIds
                                    }
                                    QueueRow(
                                        item = item,
                                        accent = accent,
                                        textPrimary = textPrimary,
                                        textSecondary = textSecondary,
                                        liked = itemLiked,
                                        disliked = itemDisliked,
                                        onPlay = {
                                            Haptics.click()
                                            YouRadioController.playQueueItem(context, item)
                                        },
                                        onDislike = {
                                            Haptics.click()
                                            YouRadioController.rateTrack(
                                                context = context,
                                                trackId = item.trackId,
                                                artistIds = item.artistIds,
                                                albumId = item.albumId,
                                                feedbackType = if (itemDisliked) FeedbackType.NEUTRAL else FeedbackType.DISLIKE,
                                                feedbackScope = feedbackScope,
                                            )
                                        },
                                        onLike = {
                                            Haptics.click()
                                            YouRadioController.rateTrack(
                                                context = context,
                                                trackId = item.trackId,
                                                artistIds = item.artistIds,
                                                albumId = item.albumId,
                                                feedbackType = if (itemLiked) FeedbackType.NEUTRAL else FeedbackType.LIKE,
                                                feedbackScope = feedbackScope,
                                            )
                                        },
                                    )
                                    if (idx < state.queue.lastIndex) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 68.dp, end = 12.dp),
                                            color = border.copy(alpha = 0.6f),
                                            thickness = 0.5.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StationTile(
    station: RadioStation,
    accent: Color,
    selected: Boolean,
    isLive: Boolean,
    surface: Color,
    border: Color,
    textPrimary: Color,
    textSecondary: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(106.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        accent.copy(alpha = if (selected) 0.24f else 0.10f),
                        surface,
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(450f, 260f),
                ),
            )
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent.copy(alpha = 0.9f) else border,
                shape = RoundedCornerShape(18.dp),
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(12.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(accent.copy(alpha = if (selected) 0.24f else 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = stationIcon(station.type),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
                if (isLive) {
                    Row(
                        Modifier
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.2f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(accent))
                        Text("Live", color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                    }
                } else if (selected) {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                    }
                } else {
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.06f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = textSecondary, modifier = Modifier.size(13.dp))
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    station.name,
                    color = textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    station.description,
                    color = textSecondary,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun QueueRow(
    item: RadioQueueItem,
    accent: Color,
    textPrimary: Color,
    textSecondary: Color,
    liked: Boolean,
    disliked: Boolean,
    onPlay: () -> Unit,
    onDislike: () -> Unit,
    onLike: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onPlay)
            .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioArtwork(
            url = item.coverUri,
            accent = accent,
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(8.dp)),
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.title,
                color = textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.artist,
                color = textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.reason.isNotBlank()) {
                Text(
                    item.reason,
                    color = accent.copy(alpha = 0.88f),
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(
            onClick = onDislike,
            modifier = Modifier.size(38.dp),
        ) {
            Icon(
                Icons.Rounded.ThumbDown,
                contentDescription = "Dislike ${item.title}",
                tint = if (disliked) Color(0xFFF43F5E) else textSecondary.copy(alpha = 0.85f),
                modifier = Modifier.size(17.dp),
            )
        }
        IconButton(
            onClick = onLike,
            modifier = Modifier.size(38.dp),
        ) {
            Icon(
                Icons.Rounded.ThumbUp,
                contentDescription = "Like ${item.title}",
                tint = if (liked) accent else textSecondary.copy(alpha = 0.85f),
                modifier = Modifier.size(17.dp),
            )
        }
    }
}

private fun stationIcon(type: StationType): ImageVector = when (type) {
    StationType.MY_UNIVERSE -> Icons.Rounded.AutoAwesome
    StationType.FAMILIAR_GROUND -> Icons.Rounded.Favorite
    StationType.RABBIT_HOLE -> Icons.Rounded.TrackChanges
    StationType.NEW_HORIZONS -> Icons.Rounded.Explore
}

private fun buildQueueMetaLabel(count: Int, totalMs: Long): String {
    if (count == 0) return "0 tracks"
    val tracksLabel = "$count ${if (count == 1) "track" else "tracks"}"
    if (totalMs <= 0L) return tracksLabel
    val totalMin = (totalMs / 60_000L).toInt()
    val hours = totalMin / 60
    val mins = totalMin % 60
    val durationLabel = when {
        hours > 0 && mins > 0 -> "~${hours}h ${mins}m"
        hours > 0 -> "~${hours}h"
        else -> "~${mins.coerceAtLeast(1)}m"
    }
    return "$tracksLabel · $durationLabel"
}

private fun isLightColor(c: Color): Boolean =
    (0.299f * c.red + 0.587f * c.green + 0.114f * c.blue) > 0.62f

@Composable
private fun MiniWaveGlyph(color: Color, modifier: Modifier = Modifier) {
    val heights = floatArrayOf(0.38f, 0.72f, 1.0f, 0.62f, 0.35f)
    Canvas(modifier) {
        val barCount = heights.size
        val barWidth = size.width / (barCount * 1.85f)
        val gap = (size.width - barCount * barWidth) / (barCount - 1)
        heights.forEachIndexed { idx, frac ->
            val bh = size.height * frac
            val x = idx * (barWidth + gap)
            val y = (size.height - bh) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, bh),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

@Composable
private fun RadioWaveformBar(active: Boolean, color: Color, modifier: Modifier = Modifier) {
    val phase = if (active) {
        val transition = rememberInfiniteTransition(label = "radioWave")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = (Math.PI * 2.0).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "wavePhase",
        ).value
    } else 0f

    Canvas(modifier) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val bars = 26
        val barWidth = (size.width / (bars * 1.95f)).coerceAtLeast(2f)
        val gap = (size.width - bars * barWidth) / (bars - 1)
        for (i in 0 until bars) {
            val base = 0.25f + 0.65f * abs(sin(i * 0.55f + 0.6f))
            val mod = if (active) 0.55f + 0.45f * abs(sin(phase + i * 0.42f)) else 0.55f
            val bh = (size.height * base * mod).coerceAtLeast(3f)
            val x = i * (barWidth + gap)
            val y = (size.height - bh) / 2f
            drawRoundRect(
                color = color.copy(alpha = if (active) 0.85f else 0.35f),
                topLeft = Offset(x, y),
                size = Size(barWidth, bh),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}

@Composable
private fun FeedbackScopeChip(
    label: String,
    selected: Boolean,
    accent: Color,
    textMuted: Color,
    onClick: () -> Unit,
) {
    val textOnAccent = if (isLightColor(accent)) Color(0xFF0A0D12) else Color.White
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) accent else Color.Transparent)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            color = if (selected) textOnAccent else textMuted,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun FeedbackIconBtn(
    icon: ImageVector,
    desc: String,
    selected: Boolean,
    enabled: Boolean,
    accent: Color,
    bg: Color,
    border: Color,
    muted: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(if (selected) accent.copy(alpha = 0.20f) else bg.copy(alpha = 0.55f))
            .border(1.dp, if (selected) accent else border, CircleShape)
            .alpha(if (enabled) 1f else 0.42f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = if (selected) accent else muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TuneSliderRow(
    icon: ImageVector,
    label: String,
    description: String,
    value: Float,
    accent: Color,
    iconBg: Color,
    textPrimary: Color,
    textMuted: Color,
    onValueChange: (Float) -> Unit,
    onFinish: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(label, color = textPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Text(description, color = textMuted, fontSize = 11.sp)
            }
            Text(
                "${(value * 100).roundToInt()}%",
                color = textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier.width(42.dp),
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onFinish,
            modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = accent,
                inactiveTrackColor = textMuted.copy(alpha = 0.22f),
            ),
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun RadioArtwork(url: String, accent: Color, modifier: Modifier) {
    if (url.isBlank()) {
        Box(
            modifier.background(
                Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.35f), Color(0xFF131722)),
                ),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Sensors, contentDescription = null, tint = Color.White.copy(alpha = 0.9f), modifier = Modifier.size(22.dp))
        }
    } else {
        GlideImage(
            model = url,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier,
        )
    }
}
