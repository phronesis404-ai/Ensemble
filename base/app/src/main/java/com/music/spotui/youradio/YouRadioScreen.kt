/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.youradio

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material.icons.rounded.TrackChanges
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import kotlin.math.roundToInt

/**
 * YouRadio screen supporting both Classic and Immersive looks.
 * Displays the 4 personalized stations, live Familiarity/Discovery/Energy controls,
 * station-vs-global feedback isolation, and the continuously replenished queue.
 */
@Composable
fun YouRadioScreen(
    navController: NavController,
    immersive: Boolean = false,
) {
    val context = LocalContext.current
    val state by YouRadioController.state.collectAsState()
    var feedbackScope by remember { mutableStateOf(FeedbackScope.STATION) }

    LaunchedEffect(Unit) {
        YouRadioController.init(context)
        if (YouRadioController.state.value.queue.isEmpty()) {
            YouRadioController.previewStationQueue(context, YouRadioController.state.value.activeStationType)
        }
    }

    val activeStation = state.stations.firstOrNull { it.type == state.activeStationType }
        ?: state.stations.first()
    val accent = Color(activeStation.type.accentHex)
    val bg = when {
        immersive -> Immersive.Page
        EnergySettings.oledBlack -> Color.Black
        else -> Color(0xFF070B0E)
    }
    val cardBg = if (immersive) Immersive.Raised else Color(0xFF10171D)
    val cardBorder = if (immersive) Immersive.Separator else Color(0xFF20303B)
    val textPrimary = if (immersive) Immersive.Text else Color(0xFFF3F8FB)
    val textMuted = if (immersive) Immersive.TextSecondary else Color(0xFF8FA3B2)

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

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to accent.copy(alpha = if (immersive) 0.22f else 0.16f),
                    0.30f to bg,
                    1f to bg,
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Header
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = textPrimary)
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF0EA5E9), Color(0xFF10B981)))),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Sensors, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.padding(start = 9.dp)) {
                        Text("YouRadio", color = textPrimary, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, lineHeight = 19.sp)
                        Text(
                            if (state.active) "${activeStation.name} · Live" else "Personal evolving radio",
                            color = if (state.active) accent else textMuted,
                            fontSize = 11.sp,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        Haptics.click()
                        YouRadioController.previewStationQueue(context, activeStation.type)
                    },
                    enabled = !state.loading,
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh recommendations", tint = textPrimary)
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
                contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Active station hero + Start/Stop + Feedback
                item(key = "hero") {
                    Surface(
                        color = cardBg,
                        shape = RoundedCornerShape(22.dp),
                        border = BorderStroke(1.dp, if (state.active) accent.copy(alpha = 0.5f) else cardBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RadioArtwork(npCover, accent, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        activeStation.name,
                                        color = accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.6.sp,
                                    )
                                    Text(
                                        npTitle.ifBlank { activeStation.name },
                                        color = textPrimary,
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        npArtist.ifBlank { activeStation.description },
                                        color = textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (state.currentReason.isNotBlank()) {
                                        Text(
                                            state.currentReason,
                                            color = accent.copy(alpha = 0.9f),
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    Haptics.click()
                                    if (state.active) {
                                        YouRadioController.stopRadio()
                                    } else {
                                        YouRadioController.startStation(context, activeStation.type, playImmediately = true)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(24.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.active) cardBorder else accent,
                                    contentColor = if (state.active) textPrimary else Color(0xFF061015),
                                ),
                            ) {
                                Icon(
                                    if (state.active) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (state.active) "Stop ${activeStation.name}" else "Start ${activeStation.name}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                )
                            }

                            // Feedback isolation controls (This station vs Global)
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(bg.copy(alpha = 0.6f))
                                        .padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    FeedbackScopeChip(
                                        label = "This station",
                                        selected = feedbackScope == FeedbackScope.STATION,
                                        accent = accent,
                                        textMuted = textMuted,
                                    ) { feedbackScope = FeedbackScope.STATION }
                                    FeedbackScopeChip(
                                        label = "Global",
                                        selected = feedbackScope == FeedbackScope.GLOBAL,
                                        accent = accent,
                                        textMuted = textMuted,
                                    ) { feedbackScope = FeedbackScope.GLOBAL }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FeedbackIconBtn(
                                        icon = Icons.Rounded.ThumbDown,
                                        desc = "Dislike",
                                        selected = dislikedHere,
                                        enabled = currentId.isNotBlank(),
                                        accent = Color(0xFFF43F5E),
                                        bg = bg,
                                        muted = textMuted,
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
                                        desc = "Like",
                                        selected = likedHere,
                                        enabled = currentId.isNotBlank(),
                                        accent = accent,
                                        bg = bg,
                                        muted = textMuted,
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

                // 4 Stations (2x2 grid)
                item(key = "stations") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "STATIONS",
                            color = textMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp,
                        )
                        state.stations.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { station ->
                                    val selected = station.type == state.activeStationType
                                    val sAccent = Color(station.type.accentHex)
                                    Surface(
                                        color = if (selected) sAccent.copy(alpha = 0.16f) else cardBg,
                                        shape = RoundedCornerShape(16.dp),
                                        border = BorderStroke(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) sAccent else cardBorder,
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                Haptics.click()
                                                YouRadioController.switchStation(context, station.type)
                                            },
                                    ) {
                                        Column(
                                            Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = stationIcon(station.type),
                                                contentDescription = null,
                                                tint = sAccent,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Text(
                                                station.name,
                                                color = textPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                            )
                                            Text(
                                                station.description,
                                                color = textMuted,
                                                fontSize = 11.sp,
                                                lineHeight = 14.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Station controls (Familiarity / Discovery / Energy)
                item(key = "controls") {
                    Surface(
                        color = cardBg,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, cardBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("TUNE ${activeStation.name.uppercase()}", color = textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
                                    Text("Changes rebuild upcoming tracks without stopping audio.", color = textMuted, fontSize = 11.sp)
                                }
                                TextButton(onClick = {
                                    YouRadioController.resetStationConfig(context, activeStation.type)
                                }) {
                                    Text("Reset", color = accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            TuneSliderRow(
                                label = "Familiarity",
                                value = famSlider,
                                accent = accent,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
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
                                label = "Discovery",
                                value = discSlider,
                                accent = accent,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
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
                                label = "Energy",
                                value = energySlider,
                                accent = accent,
                                textPrimary = textPrimary,
                                textMuted = textMuted,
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
                                "Profile: ${state.profileTracksTracked} tracks · ${state.profileArtistsTracked} artists learned locally",
                                color = textMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }

                // Loading / error feedback
                if (state.loading) {
                    item(key = "loading") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Building ${activeStation.name}…", color = textMuted, fontSize = 12.sp)
                            LinearProgressIndicator(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                color = accent,
                                trackColor = cardBg,
                            )
                        }
                    }
                } else if (!state.error.isNullOrBlank()) {
                    item(key = "error") {
                        Surface(
                            color = Color(0xFF28191D),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Color(0xFFF43F5E).copy(alpha = 0.45f)),
                        ) {
                            Text(
                                state.error!!,
                                color = Color(0xFFFDA4AF),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }

                // Upcoming Radio Queue
                item(key = "queue-header") {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "UP NEXT ON ${activeStation.name.uppercase()}",
                            color = textPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.3.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.replenishing) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = accent)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("${state.queue.size} tracks", color = textMuted, fontSize = 12.sp)
                    }
                }

                if (state.queue.isEmpty() && !state.loading) {
                    item(key = "queue-empty") {
                        Text(
                            "Tap Start ${activeStation.name} or Refresh to build your station queue.",
                            color = textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    }
                } else {
                    items(state.queue, key = { "${it.sessionId}:${it.trackId}" }) { item ->
                        Surface(
                            color = cardBg,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(0.5.dp, cardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    Haptics.click()
                                    YouRadioController.playQueueItem(context, item)
                                },
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioArtwork(item.coverUri, accent, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)))
                                Column(Modifier.weight(1f).padding(start = 11.dp)) {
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
                                        color = textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.reason.isNotBlank()) {
                                        Text(
                                            item.reason,
                                            color = accent.copy(alpha = 0.88f),
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        YouRadioController.rateTrack(
                                            context = context,
                                            trackId = item.trackId,
                                            artistIds = item.artistIds,
                                            albumId = item.albumId,
                                            feedbackType = FeedbackType.DISLIKE,
                                            feedbackScope = feedbackScope,
                                        )
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.ThumbDown,
                                        contentDescription = "Not for this station",
                                        tint = textMuted,
                                        modifier = Modifier.size(16.dp),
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

private fun stationIcon(type: StationType) = when (type) {
    StationType.MY_UNIVERSE -> Icons.Rounded.AutoAwesome
    StationType.FAMILIAR_GROUND -> Icons.Rounded.Favorite
    StationType.RABBIT_HOLE -> Icons.Rounded.TrackChanges
    StationType.NEW_HORIZONS -> Icons.Rounded.Explore
}

@Composable
private fun FeedbackScopeChip(
    label: String,
    selected: Boolean,
    accent: Color,
    textMuted: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            color = if (selected) Color(0xFF061015) else textMuted,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

@Composable
private fun FeedbackIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    selected: Boolean,
    enabled: Boolean,
    accent: Color,
    bg: Color,
    muted: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (selected) accent.copy(alpha = 0.22f) else bg.copy(alpha = 0.6f))
            .border(1.dp, if (selected) accent else Color.Transparent, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = if (selected) accent else muted, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TuneSliderRow(
    label: String,
    value: Float,
    accent: Color,
    textPrimary: Color,
    textMuted: Color,
    onValueChange: (Float) -> Unit,
    onFinish: () -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("${(value * 100).roundToInt()}%", color = textMuted, fontSize = 12.sp)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onFinish,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = textMuted.copy(alpha = 0.25f),
            ),
        )
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun RadioArtwork(url: String, accent: Color, modifier: Modifier) {
    if (url.isBlank()) {
        Box(
            modifier.background(Brush.linearGradient(listOf(accent.copy(alpha = 0.35f), Color(0xFF0E222B)))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Sensors, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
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
