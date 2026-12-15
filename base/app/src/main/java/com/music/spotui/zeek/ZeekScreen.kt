/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import android.content.ActivityNotFoundException
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import app.myspoti.automix.DjVibe
import app.myspoti.engine.R
import app.myspoti.power.EnergySettings
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.music.spotui.di.Graph
import com.music.spotui.di.Haptics
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.components.bottomBarsSpace
import com.music.spotui.ui.immersive.lyrics.QueueDragMath
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private const val HEADING_SPLIT = "__zeek_split__"

internal data class DjQueueRow(
    val key: String,
    val item: SongPlayer.QueueItem,
    val queued: Boolean,
)

/** Stable keys across drags so Compose and ReorderableItem animate row swaps cleanly. */
internal fun buildUpcomingDjRows(
    queued: List<SongPlayer.QueueItem>,
    nextUp: List<SongPlayer.QueueItem>,
    limit: Int = ZeekSetStore.MAX_SET_SIZE,
): List<DjQueueRow> {
    val seen = HashMap<String, Int>()
    fun makeRow(item: SongPlayer.QueueItem, isQueued: Boolean): DjQueueRow {
        val base = "${item.provider}:${item.uid.ifBlank { item.uri }}"
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        return DjQueueRow(key = "$base#$count", item = item, queued = isQueued)
    }
    return buildList {
        queued.forEach { add(makeRow(it, isQueued = true)) }
        nextUp.forEach { add(makeRow(it, isQueued = false)) }
    }.take(limit)
}

internal fun splitKeysForDrag(rows: List<DjQueueRow>): List<String> = buildList {
    rows.filter { it.queued }.forEach { add(it.key) }
    add(HEADING_SPLIT)
    rows.filterNot { it.queued }.forEach { add(it.key) }
}

@Composable
fun ZeekScreen(navController: NavController) {
    val vm: ZeekViewModel = viewModel()
    val current by vm.current
    val vibe by vm.vibe
    val loading by vm.loading
    val feedback by vm.feedback
    val djActive by ZeekSetStore.active
    val engineQueue by SongPlayer.engineQueue
    val context = LocalContext.current
    val bottomPadding = bottomBarsSpace() + 16.dp
    val backgroundColor = if (EnergySettings.oledBlack) Color.Black else DjBackground

    val baseRows = remember(engineQueue.queued, engineQueue.nextUp) {
        buildUpcomingDjRows(engineQueue.queued, engineQueue.nextUp, ZeekSetStore.MAX_SET_SIZE)
    }
    val overflowQueued = remember(engineQueue.queued, baseRows) {
        val shownCount = baseRows.count { it.queued }
        if (engineQueue.queued.size > shownCount) engineQueue.queued.drop(shownCount) else emptyList()
    }
    val overflowNext = remember(engineQueue.queued, engineQueue.nextUp, baseRows) {
        val shownNext = baseRows.count { !it.queued }
        if (engineQueue.nextUp.size > shownNext) engineQueue.nextUp.drop(shownNext) else emptyList()
    }

    var dragOrder by remember { mutableStateOf<List<String>?>(null) }
    var dragStartOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    var dragRows by remember { mutableStateOf<Map<String, DjQueueRow>>(emptyMap()) }
    var draggingKey by remember { mutableStateOf<String?>(null) }

    val rowMap = remember(baseRows, dragOrder, dragRows) {
        if (dragOrder != null) dragRows else baseRows.associateBy { it.key }
    }
    val displayOrder = remember(baseRows, dragOrder) {
        dragOrder ?: baseRows.map { it.key }
    }
    val displayRows = remember(displayOrder, rowMap) {
        displayOrder.mapNotNull { rowMap[it] }
    }

    val listState = rememberLazyListState()
    val reorderState = rememberReorderableLazyListState(
        listState,
        scrollThresholdPadding = PaddingValues(top = 8.dp, bottom = bottomPadding),
    ) { from, to ->
        val fromKey = from.key as? String ?: return@rememberReorderableLazyListState
        val toKey = to.key as? String ?: return@rememberReorderableLazyListState
        val currentOrder = dragOrder ?: baseRows.map { it.key }
        val known = if (dragOrder != null) dragRows else baseRows.associateBy { it.key }
        val fromRow = known[fromKey] ?: return@rememberReorderableLazyListState
        val toRow = known[toKey] ?: return@rememberReorderableLazyListState
        if (fromKey == toKey) return@rememberReorderableLazyListState
        // Keep Spotify section constraints when non-DJ nextUp items are present; standalone DJ rows stay in queued.
        val flatBefore = buildList {
            currentOrder.filter { known[it]?.queued == true }.forEach(::add)
            add(HEADING_SPLIT)
            currentOrder.filter { known[it]?.queued == false }.forEach(::add)
        }
        val canLeaveQueue = fromRow.item.provider == SongPlayer.LOCAL || known.values.all { it.queued }
        val swapped = QueueDragMath.swap(
            order = flatBefore,
            from = fromKey,
            to = toKey,
            heading = HEADING_SPLIT,
            canLeaveQueue = canLeaveQueue,
        ) ?: return@rememberReorderableLazyListState
        val nextFlat = if (fromRow.queued != toRow.queued && canLeaveQueue) {
            swapped.filter { it != HEADING_SPLIT }
        } else {
            val reordered = currentOrder.toMutableList()
            val fi = reordered.indexOf(fromKey)
            val ti = reordered.indexOf(toKey)
            if (fi < 0 || ti < 0) return@rememberReorderableLazyListState
            reordered.add(ti, reordered.removeAt(fi))
            reordered
        }
        dragRows = known
        dragOrder = nextFlat
        Haptics.tick()
    }

    val onDragStarted: (String) -> Unit = { key ->
        val start = baseRows.map { it.key }
        dragStartOrder = start
        dragRows = baseRows.associateBy { it.key }
        dragOrder = start
        draggingKey = key
        Haptics.click()
    }

    val onDragStopped: (String) -> Unit = stop@{ key ->
        draggingKey = null
        val after = dragOrder ?: return@stop
        val start = dragStartOrder
        val known = dragRows
        dragOrder = null
        if (start == after) return@stop
        val row = known[key] ?: return@stop
        val startSplit = buildList {
            start.filter { known[it]?.queued == true }.forEach(::add)
            add(HEADING_SPLIT)
            start.filter { known[it]?.queued == false }.forEach(::add)
        }
        val afterSplit = buildList {
            after.filter { known[it]?.queued == true }.forEach(::add)
            add(HEADING_SPLIT)
            after.filter { known[it]?.queued == false }.forEach(::add)
        }
        val move = QueueDragMath.moveFor(startSplit, afterSplit, key, HEADING_SPLIT)
        val queuedNew = QueueDragMath.queuedPart(afterSplit, HEADING_SPLIT).mapNotNull { known[it]?.item }
        val nextNew = QueueDragMath.nextPart(afterSplit, HEADING_SPLIT).mapNotNull { known[it]?.item }
        SongPlayer.showQueueOrder(queuedNew + overflowQueued, nextNew + overflowNext)
        if (djActive) {
            ZeekSetStore.reorderTracks((queuedNew + nextNew).map { it.song })
        }
        when (move) {
            QueueDragMath.Move.None -> Unit
            is QueueDragMath.Move.IntoQueue -> {
                val target = move.target?.let { known[it]?.item }
                if (target == null) SongPlayer.moveToQueueFront(row.item)
                else SongPlayer.moveIntoQueue(row.item, target, move.after)
            }
            is QueueDragMath.Move.Beside -> {
                val target = known[move.target]?.item ?: return@stop
                SongPlayer.reorder(row.item, target, move.after)
            }
        }
    }

    val djButtonColor by animateColorAsState(
        targetValue = if (djActive) DjRaised else DjAccent,
        animationSpec = tween(240),
        label = "djModeButton",
    )
    var showVibePicker by remember { mutableStateOf(false) }
    val likedCurrent = current.id.isNotBlank() && current.id in feedback.likedTracks
    val dislikedCurrent = current.id.isNotBlank() && current.id in feedback.dislikedTracks

    val npTitle by Graph.currentSongState.title
    val npArtist by Graph.currentSongState.singer
    LaunchedEffect(SongPlayer.currentTrackId, npTitle, npArtist) { vm.loadIfNeeded(context) }

    if (showVibePicker) {
        AlertDialog(
            onDismissRequest = { showVibePicker = false },
            containerColor = DjSurface,
            titleContentColor = DjText,
            textContentColor = DjMuted,
            title = { Text("Choose your vibe", fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(
                        "Zeek keeps this direction for the session. Mix It Up finds fresh picks within it.",
                        fontSize = 12.sp,
                        color = DjMuted,
                    )
                    Spacer(Modifier.height(10.dp))
                    DjVibe.zeekModes.forEach { option ->
                        val selected = option == vibe
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) DjAccentSoft else Color.Transparent)
                                .clickable {
                                    vm.chooseVibe(option, context)
                                    showVibePicker = false
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = {
                                    vm.chooseVibe(option, context)
                                    showVibePicker = false
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = DjAccent,
                                    unselectedColor = DjMuted,
                                ),
                            )
                            Text(
                                option.displayName,
                                color = if (selected) DjText else DjMuted,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVibePicker = false }) {
                    Text("Done", color = DjAccentLight, fontWeight = FontWeight.Bold)
                }
            },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to DjGlowTop,
                    0.28f to backgroundColor,
                    1f to backgroundColor,
                ),
            ),
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Compact header matching the sleek dark-violet Zeek identity.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.zeek_back),
                        tint = DjText,
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZeekLogo(Modifier.size(28.dp), contentDescription = "Zeek DJ logo")
                        Text(
                            "Zeek",
                            color = DjText,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                Spacer(Modifier.size(48.dp))
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 760.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
                contentPadding = PaddingValues(start = 16.dp, top = 6.dp, end = 16.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                item(key = "now-playing") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            stringResource(R.string.zeek_now_playing),
                            color = DjMuted,
                            fontSize = 10.sp,
                            letterSpacing = 1.6.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 2.dp),
                        )
                        NowPlayingHeroCard(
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
                }

                item(key = "upcoming-heading") {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "UPCOMING SONGS",
                            color = DjText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.4.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${displayRows.size} ${if (displayRows.size == 1) "song" else "songs"}",
                            color = DjMuted,
                            fontSize = 12.sp,
                        )
                    }
                }

                if (displayRows.isEmpty()) {
                    item(key = "upcoming-empty") {
                        Text(
                            "Upcoming songs will appear here.",
                            color = DjMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    items(displayRows, key = { it.key }) { row ->
                        val pinnable = LocalPinnableContainer.current
                        val heldHere = draggingKey == row.key
                        DisposableEffect(pinnable, heldHere) {
                            val pin = if (heldHere) pinnable?.pin() else null
                            onDispose { pin?.release() }
                        }
                        ReorderableItem(reorderState, key = row.key, enabled = true) { isDragging ->
                            val density = LocalDensity.current
                            val elevationPx = with(density) { 10.dp.toPx() }
                            UpcomingTrackRow(
                                item = row.item,
                                isDragging = isDragging,
                                dimmed = draggingKey != null && !isDragging,
                                modifier = Modifier.graphicsLayer {
                                    shadowElevation = if (isDragging) elevationPx else 0f
                                },
                                handleModifier = Modifier.draggableHandle(
                                    onDragStarted = { onDragStarted(row.key) },
                                    onDragStopped = { onDragStopped(row.key) },
                                ),
                                onClick = { SongPlayer.skipTo(row.item) },
                            )
                        }
                    }
                }

                item(key = "vibe") {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                        Surface(
                            color = DjAccentSoft,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, DjAccent.copy(alpha = 0.4f)),
                            modifier = Modifier.clip(RoundedCornerShape(50)).clickable { showVibePicker = true },
                        ) {
                            Row(
                                Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Equalizer,
                                    contentDescription = null,
                                    tint = DjAccentLight,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    "Vibe · ${vibe.displayName}",
                                    color = DjAccentLight,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                item(key = "mode-state") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when {
                            loading -> {
                                Text("Zeek is finding tracks for this vibe…", color = DjMuted, fontSize = 12.sp)
                                LinearProgressIndicator(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                    color = DjAccent,
                                    trackColor = DjRaised,
                                )
                            }
                            current.id.isBlank() -> Text(
                                "Start playing a track, choose a vibe, then let Zeek build the session.",
                                color = DjMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            )
                            !djActive && vm.suggestions.isEmpty() -> Text(
                                stringResource(R.string.zeek_no_recommendations),
                                color = DjMuted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            )
                        }
                        Button(
                            onClick = { if (djActive) vm.stopDjMode() else vm.startDjMode(context) },
                            enabled = !loading && (djActive || (current.id.isNotBlank() && vm.suggestions.isNotEmpty())),
                            modifier = Modifier.fillMaxWidth().height(50.dp),
                            shape = RoundedCornerShape(26.dp),
                            border = if (djActive) BorderStroke(1.dp, DjBorder) else null,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = djButtonColor,
                                contentColor = if (djActive) DjText else Color.White,
                                disabledContainerColor = Color(0xFF1D1A24),
                                disabledContentColor = Color(0xFF6B6478),
                            ),
                        ) {
                            Icon(
                                if (djActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (djActive) "Turn Off DJ Mode" else "Start DJ Mode",
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                            )
                        }
                        Text(
                            if (djActive) "Zeek is selecting the next songs in your queue."
                            else "Like and dislike gently steer this session.",
                            color = DjMuted,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NowPlayingHeroCard(
    current: ZeekViewModel.PlayingTrack,
    djActive: Boolean,
    loading: Boolean,
    liked: Boolean,
    disliked: Boolean,
    onDislike: () -> Unit,
    onMix: () -> Unit,
    onLike: () -> Unit,
) {
    Surface(
        color = DjSurface,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, DjBorder),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Artwork(
                url = current.cover,
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)),
                fallback = true,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                current.title.ifBlank { "Nothing playing yet" },
                color = DjText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                current.artist.ifBlank { "Start a track and let Zeek find the flow" },
                color = DjMuted,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (current.id.isNotBlank()) {
                val bpmText = when {
                    current.bpm != null -> stringResource(
                        if (current.bpmVerified) R.string.zeek_bpm_verified else R.string.zeek_bpm_estimated,
                        current.bpm.toInt(),
                    )
                    else -> "BPM unavailable"
                }
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = DjAccentLight, fontWeight = FontWeight.SemiBold)) {
                            append("Now Playing")
                        }
                        withStyle(SpanStyle(color = DjMuted)) {
                            append("  ·  $bpmText")
                        }
                    },
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FeedbackCircleAction(
                    label = "Dislike",
                    enabled = djActive && current.id.isNotBlank(),
                    selected = disliked,
                    onClick = onDislike,
                ) {
                    Icon(
                        Icons.Rounded.ThumbDown,
                        contentDescription = "Dislike",
                        tint = if (disliked) DjAccentLight else if (djActive && current.id.isNotBlank()) DjAccent else DjMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val mixEnabled = djActive && !loading && current.id.isNotBlank()
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (mixEnabled) DjAccentSoft else DjRaised)
                            .border(
                                width = 1.5.dp,
                                color = if (mixEnabled) DjAccent else DjBorder,
                                shape = CircleShape,
                            )
                            .alpha(if (mixEnabled) 1f else 0.5f)
                            .clickable(enabled = mixEnabled, role = Role.Button, onClick = onMix),
                        contentAlignment = Alignment.Center,
                    ) {
                        ZeekLogo(Modifier.size(26.dp), contentDescription = "Mix It Up")
                    }
                    Text(
                        "Mix It Up",
                        color = if (mixEnabled) DjText else DjMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                FeedbackCircleAction(
                    label = "Like",
                    enabled = djActive && current.id.isNotBlank(),
                    selected = liked,
                    onClick = onLike,
                ) {
                    Icon(
                        Icons.Rounded.ThumbUp,
                        contentDescription = "Like",
                        tint = if (liked) DjAccentLight else if (djActive && current.id.isNotBlank()) DjAccent else DjMuted,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedbackCircleAction(
    label: String,
    enabled: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .background(if (selected) DjAccentSoft else DjRaised)
                .border(
                    width = if (selected) 1.dp else 0.5.dp,
                    color = if (selected) DjAccent else DjBorder,
                    shape = CircleShape,
                )
                .alpha(if (enabled) 1f else 0.45f)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            icon()
        }
        Text(label, color = if (enabled) DjMuted else DjMuted.copy(alpha = 0.6f), fontSize = 10.sp)
    }
}

@Composable
private fun UpcomingTrackRow(
    item: SongPlayer.QueueItem,
    isDragging: Boolean,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    handleModifier: Modifier,
    onClick: () -> Unit,
) {
    Surface(
        color = if (isDragging) DjRaised else DjSurface,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (isDragging) 1.dp else 0.5.dp,
            color = if (isDragging) DjAccent else DjBorder.copy(alpha = 0.7f),
        ),
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (dimmed) 0.58f else 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onClick)
                .padding(start = 2.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = handleModifier
                    .size(width = 36.dp, height = 42.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.DragHandle,
                    contentDescription = "Reorder ${item.song.title}",
                    tint = if (isDragging) DjAccentLight else DjMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
            Artwork(
                url = item.song.coverUri,
                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(7.dp)),
                fallback = true,
            )
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    item.song.title,
                    color = DjText,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.song.singer,
                    color = DjMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// Darker shade of Ensemble's General UI (#121212 / #1F1F1F / #282828) with a violet Zeek accent.
private val DjBackground = Color(0xFF09080C)
private val DjGlowTop = Color(0xFF171028)
private val DjSurface = Color(0xFF121018)
private val DjRaised = Color(0xFF1B1726)
private val DjBorder = Color(0xFF2B253A)
private val DjText = Color(0xFFF5F3F9)
private val DjMuted = Color(0xFF9F99AD)
private val DjAccent = Color(0xFF9B6BFF)
private val DjAccentLight = Color(0xFFC3A6FF)
private val DjAccentSoft = Color(0xFF221838)

@Composable
private fun ZeekLogo(modifier: Modifier = Modifier, contentDescription: String?) {
    Image(
        painter = painterResource(R.drawable.zeek_dj_logo),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier.clip(RoundedCornerShape(7.dp)),
    )
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun Artwork(url: String, modifier: Modifier, fallback: Boolean = false) {
    if (url.isBlank()) {
        Box(
            modifier.background(
                Brush.linearGradient(listOf(Color(0xFF191525), Color(0xFF261C3D), Color(0xFF39235E))),
            ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Equalizer,
                contentDescription = null,
                tint = DjAccentLight,
                modifier = Modifier.size(if (fallback) 26.dp else 22.dp),
            )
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

@Composable
private fun ZeekVoiceDialog(vm: ZeekViewModel, selectedVoice: String, voiceRate: Float, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DjSurface,
        titleContentColor = DjText,
        textContentColor = DjMuted,
        title = { Text("Zeek’s voice") },
        text = {
            Column {
                Text(stringResource(R.string.zeek_voice_data_desc), style = MaterialTheme.typography.bodySmall, color = DjMuted)
                Spacer(Modifier.height(14.dp))
                vm.voiceNames.take(5).forEach { voice ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.selectVoice(voice.name) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedVoice == voice.name,
                            onClick = { vm.selectVoice(voice.name) },
                            colors = RadioButtonDefaults.colors(selectedColor = DjAccent, unselectedColor = DjMuted),
                        )
                        Column {
                            Text(voice.localeLabel, fontWeight = FontWeight.SemiBold, color = DjText)
                            Text("Installed · offline · quality ${voice.quality}", style = MaterialTheme.typography.labelSmall, color = DjMuted)
                        }
                    }
                }
                Text("Speech pace", style = MaterialTheme.typography.labelLarge, color = DjText, modifier = Modifier.padding(top = 10.dp))
                Slider(value = voiceRate, onValueChange = vm::setVoiceRate, valueRange = 0.75f..1.25f)
                TextButton(onClick = {
                    try { context.startActivity(vm.speaker.installVoiceDataIntent()) }
                    catch (_: ActivityNotFoundException) { /* Device has no system voice-data installer. */ }
                }) { Text(stringResource(R.string.zeek_voice_data), color = DjAccentLight) }
                TextButton(onClick = vm::testVoice) { Text(stringResource(R.string.zeek_voice_say), color = DjAccentLight) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done", color = DjAccentLight) } },
    )
}
