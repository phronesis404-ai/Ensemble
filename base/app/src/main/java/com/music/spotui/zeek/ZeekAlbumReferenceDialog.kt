/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.music.spotui.data.api.Response
import com.music.spotui.data.entity.AlbumsModel
import com.music.spotui.data.entity.ContextPageModel
import com.music.spotui.data.entity.SearchResults
import com.music.spotui.di.Graph
import app.myspoti.automix.AlbumReferenceMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect

@Composable
fun ZeekAlbumReferenceDialog(onDismiss: () -> Unit, onSaved: (AlbumReferenceMode) -> Unit, onClear: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var albums by remember { mutableStateOf<List<AlbumsModel>>(emptyList()) }
    var selectedPage by remember { mutableStateOf<ContextPageModel?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(query) {
        val clean = query.trim()
        albums = emptyList()
        selectedPage = null
        error = null
        if (clean.length < 2) { loading = false; return@LaunchedEffect }
        delay(350)
        loading = true
        error = null
        val albumId = Regex("(?:spotify:album:|open\\.spotify\\.com/album/)([A-Za-z0-9]+)", RegexOption.IGNORE_CASE)
            .find(clean)?.groupValues?.getOrNull(1)
        if (albumId != null) {
            Graph.api.getAlbumPage(albumId).collect { result ->
                when (result) {
                    is Response.Success<*> -> {
                        selectedPage = result.data as? ContextPageModel
                        loading = false
                    }
                    is Response.Error<*> -> { error = result.error; loading = false }
                    else -> Unit
                }
            }
        } else {
            Graph.api.searchEverything(clean).collect { result ->
                when (result) {
                    is Response.Success<*> -> {
                        albums = (result.data as? SearchResults)?.albums.orEmpty()
                        loading = false
                    }
                    is Response.Error<*> -> { error = result.error; loading = false }
                    else -> Unit
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Album reference") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Use the release as an ordered musical reference. Zeek still selects a wider session and keeps your queue controls.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(value = query, onValueChange = { query = it; selectedPage = null },
                    modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search album or paste Spotify album link") })
                if (loading) CircularProgressIndicator()
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                selectedPage?.let { page ->
                    Text("${page.name} · ${page.ownerName}", style = MaterialTheme.typography.titleSmall)
                    Text("${page.tracks.size} ordered tracks · available catalogue features are used where found", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            runCatching { ZeekAlbumReference.set(context, page, AlbumReferenceMode.PRIMARY) }
                                .onSuccess { onSaved(AlbumReferenceMode.PRIMARY) }
                                .onFailure { error = it.message ?: "Could not save this album." }
                        }) { Text("Primary reference") }
                        TextButton(onClick = {
                            runCatching { ZeekAlbumReference.set(context, page, AlbumReferenceMode.DISCOVERY) }
                                .onSuccess { onSaved(AlbumReferenceMode.DISCOVERY) }
                                .onFailure { error = it.message ?: "Could not save this album." }
                        }) { Text("Discovery reference") }
                    }
                }
                if (selectedPage == null && albums.isNotEmpty()) {
                    Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                        albums.forEach { album ->
                            Column(Modifier.fillMaxWidth().clickable {
                                selectedPage = null
                                loading = true
                                error = null
                                // Select through a child effect so the network request is cancellable with this dialog.
                                query = "spotify:album:${album.spotifyId}"
                            }.padding(vertical = 8.dp)) {
                                Text(album.name, style = MaterialTheme.typography.titleSmall)
                                Text("${album.artists} · ${album.year}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (selectedPage == null && albums.isEmpty() && !loading && query.length >= 2) {
                    Text("Search by album name, or paste a Spotify album URL or URI.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = { onClear(); onDismiss() }) { Text("Clear reference") } },
    )
}
