/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.bumptech.glide.integration.compose.ExperimentalGlideComposeApi
import com.bumptech.glide.integration.compose.GlideImage
import com.bumptech.glide.integration.compose.placeholder
import com.music.spotui.data.local.EnsemblePlaylistPlayback
import com.music.spotui.data.local.ListenHistory
import com.music.spotui.data.local.LocalPlaylists
import com.music.spotui.data.local.LocalMusic
import com.music.spotui.data.offline.OfflineStore
import com.music.spotui.di.LocalPlayer
import com.music.spotui.di.SongPlayer
import com.music.spotui.ui.navigation.localPlaylistRoute
import com.music.spotui.zeek.MonthlyMixGenerator
import com.music.spotui.zeek.monthlyMixMonth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal enum class RecapPeriod(val label: String, val calendar: ListenHistory.CalendarPeriod) {
    WEEK("Weekly", ListenHistory.CalendarPeriod.WEEK),
    MONTH("Monthly", ListenHistory.CalendarPeriod.MONTH),
    YEAR("Yearly", ListenHistory.CalendarPeriod.YEAR),
}

internal data class RecapSelection(
    val period: RecapPeriod,
    val offset: Int,
    val choose: (RecapPeriod) -> Unit,
    val shift: (Int) -> Unit,
)

@Composable
internal fun rememberRecapSelection(): RecapSelection {
    var periodName by rememberSaveable { mutableStateOf(RecapPeriod.MONTH.name) }
    var offset by rememberSaveable { mutableIntStateOf(0) }
    val period = RecapPeriod.entries.firstOrNull { it.name == periodName } ?: RecapPeriod.MONTH
    return remember(periodName, offset) {
        RecapSelection(
            period = period,
            offset = offset,
            choose = { next ->
                periodName = next.name
                offset = if (next == RecapPeriod.YEAR) -1 else 0
            },
            shift = { amount -> if (offset + amount <= 0) offset += amount },
        )
    }
}

internal data class RecapSnapshot(
    val interval: ListenHistory.Interval,
    val current: ListenHistory.Recap,
    val previous: ListenHistory.Recap,
    val monthly: List<ListenHistory.MonthPulse>,
    val comparisonIsToDate: Boolean = false,
)

@Composable
internal fun rememberRecapSnapshot(selection: RecapSelection): RecapSnapshot? {
    val interval = remember(selection.period, selection.offset) {
        ListenHistory.calendarInterval(selection.period.calendar, selection.offset)
    }
    val previousInterval = remember(selection.period, selection.offset) {
        ListenHistory.calendarInterval(selection.period.calendar, selection.offset - 1)
    }
    val zone = remember { TimeZone.getDefault() }
    val nowMs = remember(interval) { System.currentTimeMillis() }
    val comparisonIsToDate = selection.offset == 0 && interval.untilMs > nowMs
    val previousComparable = remember(interval, previousInterval, nowMs, comparisonIsToDate) {
        comparablePreviousInterval(interval, previousInterval, nowMs, comparisonIsToDate)
    }
    val loaded by produceState<RecapSnapshot?>(null, interval, previousComparable, zone, comparisonIsToDate) {
        value = withContext(Dispatchers.IO) {
            val history = ListenHistory.all()
            RecapSnapshot(
                interval = interval,
                current = ListenHistory.recap(history, interval, zone),
                previous = ListenHistory.recap(history, previousComparable, zone),
                monthly = if (selection.period == RecapPeriod.YEAR) ListenHistory.monthlyPulse(history, interval, zone) else emptyList(),
                comparisonIsToDate = comparisonIsToDate,
            )
        }
    }
    return loaded
}

/** Shared data-driven story list used inside Classic and Immersive page scaffolds. */
internal fun LazyListScope.phoneRecapItems(
    navController: NavController,
    selection: RecapSelection,
    snapshot: RecapSnapshot?,
) {
    item(key = "recap-periods") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RecapPeriod.entries.forEach { period ->
                FilterChip(
                    selected = selection.period == period,
                    onClick = { selection.choose(period) },
                    label = { Text(period.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = RecapAccent,
                        selectedLabelColor = Color.Black,
                        labelColor = Color.White,
                        containerColor = Color(0xFF25232C),
                    ),
                )
            }
        }
    }
    item(key = "recap-date") {
        val label = snapshot?.let { intervalLabel(selection.period, it.interval) } ?: selection.period.label
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            IconButton(onClick = { selection.shift(-1) }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous ${selection.period.label.lowercase()}", tint = Color.White)
            }
            Text(label, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 8.dp))
            IconButton(onClick = { selection.shift(1) }, enabled = selection.offset < 0) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Next ${selection.period.label.lowercase()}", tint = if (selection.offset < 0) Color.White else Color.DarkGray)
            }
        }
    }
    if (snapshot == null) {
        item(key = "recap-loading") {
            Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = RecapAccent)
            }
        }
        return
    }
    val recap = snapshot.current
    val interval = snapshot.interval
    val range = intervalLabel(selection.period, interval)
    item(key = "recap-hero:${selection.period}:${selection.offset}") {
        val reduceMotion = com.music.spotui.ui.look.rememberReduceMotion()
        AnimatedContent(
            targetState = selection.period to selection.offset,
            transitionSpec = {
                if (reduceMotion) fadeIn() togetherWith fadeOut()
                else (fadeIn() + slideInVertically { it / 8 }) togetherWith (fadeOut() + slideOutVertically { -it / 8 })
            },
            label = "recapStoryChange",
        ) {
            RecapHero(selection.period, range, recap)
        }
    }
    if (recap.listens == 0) {
        item(key = "recap-empty:${selection.period}:${selection.offset}") {
            RecapEmpty(selection.period)
        }
        return
    }
    item(key = "recap-compare:${selection.period}:${selection.offset}") {
        ComparisonStory(recap, snapshot.previous, selection.period, snapshot.comparisonIsToDate)
    }
    if (selection.period == RecapPeriod.YEAR) {
        val year = Calendar.getInstance().apply { timeInMillis = interval.fromMs }.get(Calendar.YEAR)
        item(key = "wrapped-opening:$year") { WrappedChapter("YOUR YEAR, IN SOUND", "A personal replay of $year", "Built from what Ensemble recorded on this phone") }
        item(key = "wrapped-listening:$year") { MetricsStory(recap, "THE LISTENING YEAR") }
        if (recap.topArtists.isNotEmpty()) {
            item(key = "wrapped-artists-title:$year") { StoryHeading("THE ARTISTS WHO STAYED WITH YOU", "Your most-played artists from this year's qualifying plays") }
            item(key = "wrapped-artists:$year") { ArtistShelf(recap.topArtists.take(5), wide = true) }
            item(key = "wrapped-artist-share:$year") {
                ShareRecap(range, recap.copy(topArtists = listOf(recap.topArtists.first()), topTracks = emptyList()), "Your top artist · Ensemble Wrapped")
            }
            itemsIndexed(recap.topArtists.take(5), key = { _, artist -> "artist-story:${artist.name}" }) { index, artist ->
                ArtistChapter(index + 1, artist)
            }
        }
        if (recap.topTracks.isNotEmpty()) {
            item(key = "wrapped-soundtrack:$year") { TrackStory(recap.topTracks.take(5), "YOUR SOUNDTRACK", year, range, recap) }
        }
        if (recap.topAlbums.isNotEmpty()) item(key = "wrapped-albums:$year") { AlbumStory(recap.topAlbums.take(5)) }
        if (snapshot.monthly.isNotEmpty()) item(key = "wrapped-evolution:$year") { MonthlyEvolution(snapshot.monthly, interval, recap) }
        item(key = "wrapped-final:$year") { WrappedFinal(recap, range, year) }
        return
    }

    item(key = "recap-daily:${selection.period}:${selection.offset}") {
        ListeningPattern(selection.period, interval, recap)
    }
    recap.mostActiveDay?.let { day ->
        item(key = "recap-active-day:${selection.period}:${selection.offset}") {
            FactStory("YOUR MOST ACTIVE DAY", formatDay(day.startMs), "${day.minutes} minutes across ${day.listens} qualifying plays")
        }
    }
    if (recap.topArtists.isNotEmpty()) {
        item(key = "recap-artists-title:${selection.period}:${selection.offset}") {
            StoryHeading("THE ARTISTS IN YOUR ROTATION", "Ranked from this phone's qualifying listens")
        }
        item(key = "recap-artists:${selection.period}:${selection.offset}") { ArtistShelf(recap.topArtists.take(5)) }
        item(key = "recap-artist-share:${selection.period}:${selection.offset}") {
            ShareRecap(range, recap.copy(topArtists = listOf(recap.topArtists.first()), topTracks = emptyList()), "Your top artist highlight")
        }
    }
    if (recap.topTracks.isNotEmpty()) item(key = "recap-tracks:${selection.period}:${selection.offset}") {
        TrackStory(recap.topTracks.take(5), if (selection.period == RecapPeriod.WEEK) "THIS WEEK'S SOUNDTRACK" else "THIS MONTH'S SOUNDTRACK", null, range, recap)
    }
    if (recap.topAlbums.isNotEmpty()) item(key = "recap-albums:${selection.period}:${selection.offset}") { AlbumStory(recap.topAlbums.take(5)) }
    if (selection.period == RecapPeriod.MONTH) {
        item(key = "monthly-mix:${selection.offset}") { MonthlyMixEntry(navController, interval, range, recap) }
    }
    item(key = "recap-share:${selection.period}:${selection.offset}") { ShareRecap(range, recap, if (selection.period == RecapPeriod.YEAR) "Ensemble Wrapped" else "${selection.period.label} Recap") }
    item(key = "recap-privacy:${selection.period}:${selection.offset}") {
        Text("Your recap uses qualifying listening history stored on this phone. Spotify's separate rankings are not play counts or listening minutes.",
            color = Color(0xFF8C8795), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
    }
}

private val RecapAccent = Color(0xFFC29AFF)

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun RecapHero(period: RecapPeriod, range: String, recap: ListenHistory.Recap) {
    val eyebrow = when (period) { RecapPeriod.WEEK -> "YOUR WEEK"; RecapPeriod.MONTH -> "YOUR MONTH"; RecapPeriod.YEAR -> "ENSEMBLE WRAPPED" }
    val artistCover = recap.topTracks.firstOrNull()?.cover?.takeIf(String::isNotBlank)
        ?: recap.topArtists.firstOrNull()?.cover.orEmpty()
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(30.dp))) {
        if (artistCover.isNotBlank()) {
            GlideImage(model = artistCover, contentDescription = "${recap.topArtists.firstOrNull()?.name ?: "Top track"} artwork",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                loading = placeholder(app.myspoti.engine.R.drawable.placeholder), failure = placeholder(app.myspoti.engine.R.drawable.placeholder),
                modifier = Modifier.fillMaxWidth().height(360.dp))
        } else {
            Box(Modifier.fillMaxWidth().height(360.dp).background(Brush.linearGradient(listOf(Color(0xFF7D3BC4), Color(0xFF261B3B), Color(0xFF17151D)))))
        }
        Column(Modifier.fillMaxWidth().height(360.dp)
            .background(Brush.verticalGradient(listOf(Color(0xFF120C1B).copy(alpha = 0.22f), Color(0xFF17121F).copy(alpha = 0.68f), Color(0xFF17151D))))
            .padding(22.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Column {
                Text(eyebrow, color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text(range, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
            }
            Column {
                recap.topArtists.firstOrNull()?.name?.let { artist ->
                    Text("YOUR SOUND, YOUR STORY", color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
                    Text(artist, color = Color.White, fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.ExtraBold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
                }
                Text(if (recap.minutes >= 60) "${recap.minutes / 60}h ${recap.minutes % 60}m" else "${recap.minutes} min",
                    color = Color.White, fontSize = 35.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 8.dp))
                Text("listening on this phone", color = Color(0xFFE0D6EA), fontSize = 13.sp)
                Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricPill("${recap.listens}", "plays", Modifier.weight(1f))
                    MetricPill("${recap.uniqueTracks}", "tracks", Modifier.weight(1f))
                    MetricPill("${recap.uniqueArtists}", "artists", Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun MetricPill(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.08f)).padding(12.dp)) {
        Text(value, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Text(label, color = Color(0xFFBDB4C8), fontSize = 11.sp)
    }
}

@Composable
private fun RecapEmpty(period: RecapPeriod) {
    Column(Modifier.fillMaxWidth().padding(24.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1B1A21)).padding(22.dp)) {
        Text("Your ${period.label.lowercase()} story is still unfolding", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Text("No qualifying plays were recorded in this calendar period. Ensemble counts listening from this phone after 30 seconds; it doesn't fill gaps with Spotify ranking data.",
            color = Color(0xFFB4AFBB), fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun ComparisonStory(
    current: ListenHistory.Recap,
    previous: ListenHistory.Recap,
    period: RecapPeriod,
    isToDate: Boolean,
) {
    if (previous.listens == 0) return
    val delta = current.minutes - previous.minutes
    val percent = ((delta.toDouble() / previous.minutes.coerceAtLeast(1)) * 100).toInt()
    val periodName = when (period) { RecapPeriod.WEEK -> "week"; RecapPeriod.MONTH -> "month"; RecapPeriod.YEAR -> "year" }
    val comparison = if (isToDate) "by this point last $periodName" else "last $periodName"
    val phrase = when {
        delta > 0 -> "${percent}% more listening time ${if (isToDate) "so far " else ""}than $comparison"
        delta < 0 -> "${-percent}% less listening time ${if (isToDate) "so far " else ""}than $comparison"
        else -> if (isToDate) "About the same listening time as through this date last $periodName"
            else "About the same listening time as last $periodName"
    }
    val detail = if (isToDate) "${previous.minutes} minutes by this point then · ${current.minutes} minutes so far"
        else "${previous.minutes} minutes then · ${current.minutes} minutes now"
    FactStory("A CHANGE IN YOUR LISTENING", phrase, detail)
}

@Composable
private fun MetricsStory(recap: ListenHistory.Recap, label: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp))
        .background(Color(0xFF1D1A25)).padding(20.dp)) {
        Text(label, color = RecapAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
        Text("${recap.listens} qualifying plays", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
        Text("${recap.uniqueTracks} different tracks · ${recap.uniqueArtists} artists heard · ${recap.minutes / 60} hours ${recap.minutes % 60} minutes",
            color = Color(0xFFBDB4C8), fontSize = 14.sp, modifier = Modifier.padding(top = 5.dp))
        val sources = recap.bySource.entries.sortedByDescending { it.value }
        if (sources.isNotEmpty()) Text(sources.joinToString("   ·   ") { "${it.key.name.lowercase().replaceFirstChar { c -> c.uppercase() }} ${it.value}m" },
            color = Color(0xFF91899B), fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun WrappedChapter(title: String, subtitle: String, note: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).clip(RoundedCornerShape(26.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF352344), Color(0xFF17151D)))).padding(22.dp)) {
        Text(title, color = RecapAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
        Text(subtitle, color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 10.dp))
        Text(note, color = Color(0xFFBDB4C8), fontSize = 13.sp, modifier = Modifier.padding(top = 7.dp))
    }
}

@Composable
private fun StoryHeading(title: String, subtitle: String) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp)) {
        Text(title, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        Text(subtitle, color = Color(0xFF9B95A3), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ArtistShelf(artists: List<ListenHistory.Ranked>, wide: Boolean = false) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        artists.forEachIndexed { index, artist ->
            Column(Modifier.width(if (wide) 168.dp else 142.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF1D1B22)).padding(12.dp)) {
                GlideImage(model = artist.cover, contentDescription = "${artist.name} artwork", contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    loading = placeholder(app.myspoti.engine.R.drawable.placeholder), failure = placeholder(app.myspoti.engine.R.drawable.placeholder),
                    modifier = Modifier.fillMaxWidth().height(if (wide) 150.dp else 118.dp).clip(RoundedCornerShape(15.dp)))
                Text("${index + 1}. ${artist.name}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                Text("${artist.count} plays · ${artist.minutes} min", color = Color(0xFFA8A1AF), fontSize = 11.sp, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun ArtistChapter(rank: Int, artist: ListenHistory.Ranked) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF1D1B22)).padding(15.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("%02d".format(rank), color = RecapAccent, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.width(42.dp))
        GlideImage(model = artist.cover, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            loading = placeholder(app.myspoti.engine.R.drawable.placeholder), failure = placeholder(app.myspoti.engine.R.drawable.placeholder),
            modifier = Modifier.size(54.dp).clip(CircleShape))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(artist.name, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text("${artist.count} qualifying plays · ${artist.minutes} minutes", color = Color(0xFFA8A1AF), fontSize = 12.sp)
        }
    }
}

@OptIn(ExperimentalGlideComposeApi::class)
@Composable
private fun TrackStory(tracks: List<ListenHistory.Ranked>, title: String, year: Int?, range: String, recap: ListenHistory.Recap) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1B1A21)).padding(vertical = 8.dp)) {
        StoryHeading(title, if (year == null) "Repeated listens, not Spotify's remote rankings" else "Your most replayed tracks of $year")
        tracks.forEachIndexed { index, track ->
            Row(Modifier.fillMaxWidth().clickable(enabled = track.playKey.isNotBlank()) { playHistoryTrack(track.playKey, track.name, track.subtitle) }
                .padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}", color = RecapAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
                GlideImage(model = track.cover, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    loading = placeholder(app.myspoti.engine.R.drawable.placeholder), failure = placeholder(app.myspoti.engine.R.drawable.placeholder),
                    modifier = Modifier.size(54.dp).clip(RoundedCornerShape(9.dp)))
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    Text(track.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${track.subtitle.ifBlank { "Artist not listed" }} · ${track.count} plays · ${track.minutes} min",
                        color = Color(0xFFA8A1AF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (track.playKey.startsWith("spotify:track:")) Icon(Icons.Rounded.PlayArrow, "Play ${track.name}", tint = RecapAccent)
            }
        }
        tracks.firstOrNull()?.let { highlight ->
            ShareRecap(range, recap.copy(topTracks = listOf(highlight), topArtists = emptyList()), "${highlight.name} · Ensemble highlight")
        }
    }
}

@Composable
private fun AlbumStory(albums: List<ListenHistory.Ranked>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1D1B22)).padding(17.dp)) {
        Text("ALBUMS THAT KEPT COMING BACK", color = RecapAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        albums.forEachIndexed { index, album ->
            Row(Modifier.fillMaxWidth().padding(top = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}", color = Color(0xFF9992A1), fontSize = 14.sp, modifier = Modifier.width(24.dp))
                Column(Modifier.weight(1f)) {
                    Text(album.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(album.subtitle.ifBlank { "Artist not listed" }, color = Color(0xFFA8A1AF), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("${album.count}×", color = RecapAccent, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ListeningPattern(period: RecapPeriod, interval: ListenHistory.Interval, recap: ListenHistory.Recap) {
    val zone = remember { TimeZone.getDefault() }
    val nowMs = remember(interval) { System.currentTimeMillis() }
    val series = remember(period, interval, recap.dayBreakdown, nowMs, zone) {
        recapDaySeries(interval, recap.dayBreakdown, nowMs, zone)
    }
    val values = remember(period, interval, recap.dayBreakdown, nowMs, zone) {
        val calendar = Calendar.getInstance(zone).apply { timeInMillis = interval.fromMs }
        series.minutes.map { minutes ->
            val start = calendar.timeInMillis
            calendar.add(Calendar.DAY_OF_MONTH, 1)
            start to minutes
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1D1B22)).padding(17.dp)) {
        Text(if (period == RecapPeriod.WEEK) "THE SHAPE OF YOUR WEEK" else "YOUR MONTH, DAY BY DAY", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text("Minutes from qualifying plays", color = Color(0xFF9B95A3), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        val daysLabel = if (series.activeDays == 1) "1 active day" else "${series.activeDays} active days"
        val timeLabel = if (interval.untilMs > nowMs) {
            val elapsed = if (series.elapsedDays == 1) "1 day so far" else "${series.elapsedDays} days so far"
            "${recap.minutes} min across $daysLabel · $elapsed"
        } else "${recap.minutes} min across $daysLabel"
        Text(timeLabel, color = Color(0xFFB5AFBD), fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
        RecapBarChart(values.map { it.second }, Modifier.fillMaxWidth().height(104.dp).padding(top = 12.dp), slotCount = series.slotCount)
        if (values.isNotEmpty()) {
            val pattern = if (period == RecapPeriod.WEEK) "EEE d" else "d MMM"
            val formatter = remember(pattern, zone) { SimpleDateFormat(pattern, Locale.getDefault()).apply { timeZone = zone } }
            val endLabel = if (interval.untilMs > nowMs) {
                if (series.elapsedDays == 1) "1 day so far" else "${series.elapsedDays} days so far"
            } else formatter.format(Date(values.last().first))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatter.format(Date(values.first().first)), color = Color(0xFF8E8796), fontSize = 10.sp)
                Text(endLabel, color = Color(0xFF8E8796), fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun MonthlyEvolution(months: List<ListenHistory.MonthPulse>, interval: ListenHistory.Interval, recap: ListenHistory.Recap) {
    val year = Calendar.getInstance().apply { timeInMillis = interval.fromMs }.get(Calendar.YEAR)
    val zone = TimeZone.getDefault()
    val existing = months.associateBy { it.startMs }
    val values = (0..11).map { i ->
        val start = Calendar.getInstance(zone).apply { timeInMillis = interval.fromMs; set(Calendar.MONTH, i); set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        existing[start] ?: ListenHistory.MonthPulse(start, 0, 0)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF1D1B22)).padding(18.dp)) {
        Text("HOW YOUR YEAR MOVED", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("Monthly listening time · $year", color = Color(0xFF9B95A3), fontSize = 12.sp, modifier = Modifier.padding(top = 3.dp))
        RecapBarChart(values.map { it.minutes.toFloat() }, Modifier.fillMaxWidth().height(112.dp).padding(top = 12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("Jan", "Mar", "May", "Jul", "Sep", "Nov").forEach { Text(it, color = Color(0xFF8E8796), fontSize = 10.sp) }
        }
        val artistMonths = values.filter { it.topArtist.isNotBlank() }
        if (artistMonths.isNotEmpty()) {
            Text("WHO LED EACH MONTH", color = RecapAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp, modifier = Modifier.padding(top = 13.dp, bottom = 7.dp))
            val monthFormat = remember { SimpleDateFormat("MMM", Locale.getDefault()).apply { timeZone = zone } }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                artistMonths.forEach { month ->
                    Column(Modifier.width(112.dp).clip(RoundedCornerShape(13.dp)).background(Color.White.copy(alpha = 0.05f)).padding(10.dp)) {
                        Text(monthFormat.format(Date(month.startMs)), color = Color(0xFFAAA2B4), fontSize = 10.sp)
                        Text(month.topArtist, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RecapBarChart(values: List<Float>, modifier: Modifier = Modifier, slotCount: Int = values.size) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val max = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        val slots = slotCount.coerceAtLeast(values.size).coerceAtLeast(1)
        val slotWidth = size.width / slots
        val barWidth = minOf(slotWidth * 0.58f, 12.dp.toPx()).coerceAtLeast(2.dp.toPx())
        values.forEachIndexed { index, value ->
            val height = (size.height * (value.coerceAtLeast(0f) / max)).coerceAtLeast(2.dp.toPx())
            val left = index * slotWidth + (slotWidth - barWidth) / 2f
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(RecapAccent, Color(0xFF7955B5))),
                topLeft = androidx.compose.ui.geometry.Offset(left, size.height - height),
                size = androidx.compose.ui.geometry.Size(barWidth, height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
            )
        }
        val base = Path().apply { moveTo(0f, size.height); lineTo(size.width, size.height) }
        drawPath(base, Color.White.copy(alpha = 0.12f), style = Stroke(width = 1.dp.toPx()))
    }
}

@Composable
private fun FactStory(title: String, message: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp).clip(RoundedCornerShape(22.dp))
        .background(Brush.horizontalGradient(listOf(Color(0xFF292138), Color(0xFF1A1920)))).padding(18.dp)) {
        Text(title, color = RecapAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
        Text(message, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
        Text(detail, color = Color(0xFFA8A1AF), fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun WrappedFinal(recap: ListenHistory.Recap, range: String, year: Int) {
    val duration = if (recap.minutes >= 60) "${recap.minutes / 60} hours and ${recap.minutes % 60} minutes" else "${recap.minutes} minutes"
    Column(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(28.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF6A438B), Color(0xFF241C31)))).padding(22.dp)) {
        Text("THAT WAS YOUR $year", color = Color(0xFFE2D0FF), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Text("$duration of your year, in your own soundtrack.", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 8.dp))
        Text("Recorded on this phone · ${recap.listens} qualifying plays · ${recap.uniqueTracks} tracks", color = Color(0xFFD2C7E2), fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        ShareRecap(range, recap, "Ensemble Wrapped $year")
    }
}

@Composable
private fun MonthlyMixEntry(navController: NavController, interval: ListenHistory.Interval, range: String, recap: ListenHistory.Recap) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (monthKey, monthTitle) = remember(interval) { monthlyMixMonth(interval) }
    val saved = LocalPlaylists.playlists[LocalPlaylists.monthlyMixId(monthKey)]
    var busy by remember(monthKey) { mutableStateOf(false) }
    var message by remember(monthKey) { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().padding(16.dp).clip(RoundedCornerShape(24.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF30243F), Color(0xFF1A1920)))).padding(18.dp)) {
        Text("ZEEK MONTHLY MIX", color = RecapAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
        Text("A journey composed from your ${monthTitle} listens", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 7.dp))
        Text("Your most-played tracks, sequenced from higher BPM to lower BPM. Zeek's available energy and key data help keep neighboring tracks feeling connected; unknown tempo never excludes a track.",
            color = Color(0xFFB3AABF), fontSize = 12.sp, modifier = Modifier.padding(top = 5.dp))
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !busy && (saved != null || recap.uniqueTracks >= MonthlyMixGeneratorMinTracks),
                onClick = {
                    if (saved != null) navController.navigate(localPlaylistRoute(saved.id)) else {
                        busy = true
                        message = ""
                        scope.launch {
                            val result = generateMonthlyMixSafely(context, interval, monthKey, monthTitle)
                            busy = false
                            if (result?.playlist != null) navController.navigate(localPlaylistRoute(result.playlist.id))
                            else message = "At least five distinct qualifying tracks are needed for a monthly mix."
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = RecapAccent, contentColor = Color.Black),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.Black, strokeWidth = 2.dp)
                else Icon(Icons.Rounded.PlayArrow, null)
                Text(if (saved == null) "Create Monthly Mix" else "Open Monthly Mix", modifier = Modifier.padding(start = 5.dp))
            }
            if (saved != null) IconButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val result = generateMonthlyMixSafely(context, interval, monthKey, monthTitle, forceRefresh = true)
                    busy = false
                    if (result?.playlist != null) message = "Monthly Mix refreshed from the listening history."
                    else message = "This month needs at least five distinct qualifying tracks."
                }
            }) { Icon(Icons.Rounded.Refresh, "Regenerate monthly mix", tint = Color.White) }
        }
        if (message.isNotBlank()) Text(message, color = Color(0xFFBDB4C8), fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        if (saved != null) Text("${saved.items.size} tracks · saved in your Ensemble Library", color = Color(0xFF91899B), fontSize = 11.sp, modifier = Modifier.padding(top = 7.dp))
    }
}

private const val MonthlyMixGeneratorMinTracks = 5

private suspend fun generateMonthlyMixSafely(
    context: android.content.Context,
    interval: ListenHistory.Interval,
    monthKey: String,
    monthTitle: String,
    forceRefresh: Boolean = false,
): MonthlyMixGenerator.Result? = try {
    MonthlyMixGenerator.generate(context, interval, monthKey, monthTitle, forceRefresh)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Throwable) {
    null
}

@Composable
private fun ShareRecap(range: String, recap: ListenHistory.Recap, title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    OutlinedButton(
        enabled = !busy,
        onClick = {
            busy = true
            scope.launch {
                runCatching { RecapShareCard.share(context, title, range, recap) }
                busy = false
            }
        },
        border = androidx.compose.foundation.BorderStroke(1.dp, RecapAccent.copy(alpha = 0.55f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        modifier = Modifier.padding(top = 10.dp),
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(17.dp), color = RecapAccent, strokeWidth = 2.dp)
        else Icon(Icons.Rounded.IosShare, "Share recap")
        Text("Share recap", modifier = Modifier.padding(start = 7.dp))
    }
}

private fun intervalLabel(period: RecapPeriod, interval: ListenHistory.Interval): String {
    val locale = Locale.getDefault()
    val zone = TimeZone.getDefault()
    val pattern = when (period) {
        RecapPeriod.WEEK -> "MMM d"
        RecapPeriod.MONTH -> "MMMM yyyy"
        RecapPeriod.YEAR -> "yyyy"
    }
    val format = SimpleDateFormat(pattern, locale).apply { timeZone = zone }
    return when (period) {
        RecapPeriod.WEEK -> "${format.format(Date(interval.fromMs))} – ${format.format(Date(interval.untilMs - 1))}"
        else -> format.format(Date(interval.fromMs))
    }
}

private fun formatDay(ms: Long): String = SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).apply {
    timeZone = TimeZone.getDefault()
}.format(Date(ms))

private fun playHistoryTrack(key: String, title: String, artist: String) {
    when {
        key.startsWith("spotify:track:") -> SongPlayer.playSong(key)
        key.startsWith("local:") -> {
            val id = key.substringAfter("local:").toLongOrNull() ?: return
            app.myspoti.host.android.MyspotiRuntime.scope.launch {
                val files = runCatching { LocalMusic.tracks(com.music.spotui.di.Graph.app) }.getOrDefault(emptyList())
                val index = files.indexOfFirst { it.id == id || (it.title.equals(title, true) && (artist.isBlank() || it.artist.equals(artist, true))) }
                if (index >= 0) withContext(Dispatchers.Main) { LocalPlayer.play(files, index, context = "Ensemble Recap", continues = true) }
            }
        }
    }
}
