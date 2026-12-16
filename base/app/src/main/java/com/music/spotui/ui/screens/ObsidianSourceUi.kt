/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.spotui.extensions.Extensions
import com.music.spotui.extensions.ObsidianSource
import com.music.spotui.ui.theme.AppAccent
import com.music.spotui.ui.theme.AppMuted
import com.music.spotui.ui.theme.AppText
import com.music.spotui.ui.theme.tone

/**
 * First-class in-app source card for Obsidian (bundled Hi-Res audio & download engine).
 * Shown right inside Settings → Sources and accessible directly from Zeek (DJ Mode).
 */
@Composable
internal fun ObsidianInAppSourceCard(
    look: SourceLook,
    modifier: Modifier = Modifier,
) {
    val registry by Extensions.registry.collectAsStateWithLifecycle()
    val session by Extensions.sessionSource.collectAsStateWithLifecycle()
    val available = remember(registry) { ObsidianSource.isAvailable() }
    if (!available) return

    val enabled = remember(registry) { ObsidianSource.isEnabled() }
    val primary = remember(registry, session) { ObsidianSource.isPrimary() }
    val preferDj = ObsidianSource.preferForDjMode
    val summary = remember(registry, session, preferDj) { ObsidianSource.summaryLine() }
    var showSettings by remember { mutableStateOf(false) }

    val cardTint = androidx.compose.ui.graphics.lerp(tone(0xFF202024), Color(0xFF7C4DFF), 0.10f)
    Surface(
        color = cardTint,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(0.75.dp, Color(0xFF9B6BFF).copy(alpha = 0.28f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Obsidian · Built-in Source",
                        color = look.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        summary,
                        color = look.muted,
                        fontSize = 12.sp,
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = { ObsidianSource.setEnabled(it) },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        "Primary source for DJ Mode",
                        color = look.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Uses Obsidian first whenever Zeek DJ Mode is active.",
                        color = look.muted,
                        fontSize = 11.sp,
                    )
                }
                Switch(
                    checked = preferDj,
                    onCheckedChange = { ObsidianSource.setPreferForDjMode(it) },
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                OutlinedButton(
                    onClick = { showSettings = true },
                    border = BorderStroke(1.dp, Color(0xFF9B6BFF).copy(alpha = 0.55f)),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Configure settings", color = look.accent, fontSize = 13.sp)
                }
                if (!primary) {
                    OutlinedButton(
                        onClick = { ObsidianSource.makePrimary() },
                        border = BorderStroke(1.dp, look.muted.copy(alpha = 0.4f)),
                    ) {
                        Text("Make primary", color = look.text, fontSize = 13.sp)
                    }
                } else {
                    Text(
                        "Primary",
                        color = Color(0xFFB794F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF7C4DFF).copy(alpha = 0.18f))
                            .border(0.75.dp, Color(0xFF9B6BFF).copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    if (showSettings) {
        ObsidianSettingsDialog(onDismiss = { showSettings = false })
    }
}

/**
 * Full in-app editor dialog for all Obsidian settings (quality, matching, NetEase/Tidal/Qobuz/
 * Deezer/JioSaavn/QQ/Amazon/YouTube toggles, custom instances, optional credentials, Cloud Pool).
 */
@Composable
fun ObsidianSettingsDialog(onDismiss: () -> Unit) {
    val registry by Extensions.registry.collectAsStateWithLifecycle()
    val settings = remember(registry) { ObsidianSource.settings() }
    val grouped = remember(settings) {
        settings.groupBy { ObsidianSource.groupKey(it.key) }
    }
    val sectionOrder = listOf("Playback & Matching", "Providers & Keys", "Cloud Pool & APIs", "Actions")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = tone(0xFF1F1D27),
        titleContentColor = AppText,
        textContentColor = AppMuted,
        title = {
            Column {
                Text("Obsidian Source Settings", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(
                    ObsidianSource.summaryLine(),
                    color = AppMuted,
                    fontSize = 12.sp,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (settings.isEmpty()) {
                    Text(
                        "Obsidian is initializing. Try again in a moment.",
                        color = AppMuted,
                        fontSize = 13.sp,
                    )
                } else {
                    sectionOrder.forEach { header ->
                        val items = grouped[header].orEmpty()
                        if (items.isEmpty()) return@forEach
                        Spacer(Modifier.height(6.dp))
                        Text(
                            header.uppercase(),
                            color = Color(0xFFB794F6),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                        )
                        HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                        items.forEach { s ->
                            networkEditors(ObsidianSource.ID, s).forEach { editor ->
                                SettingEditor(ObsidianSource.ID, editor)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = AppAccent, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}
