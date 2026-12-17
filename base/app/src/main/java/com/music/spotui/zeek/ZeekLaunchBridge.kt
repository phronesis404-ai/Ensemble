/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.zeek

import androidx.navigation.NavController
import com.music.spotui.ui.navigation.Routes
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Coordinates safe external navigation into Zeek, Liked Songs, and Search from launcher shortcuts,
 * widgets, and Quick Settings tiles — always keeping [Routes.Home] at the root of the back stack.
 */
object AppLaunchBridge {
    const val DEST_ZEEK = "zeek"
    const val DEST_LIKED = "liked"
    const val DEST_SEARCH = "search"
    const val EXTRA_DEST = "ensemble_shortcut_dest"
    const val EXTRA_START_DJ = "ensemble_start_dj"

    val pendingDestination = MutableStateFlow<String?>(null)
    val pendingStartDj = MutableStateFlow(false)

    fun request(dest: String?, startDj: Boolean = false) {
        if (startDj) pendingStartDj.value = true
        if (!dest.isNullOrBlank()) pendingDestination.value = dest
    }

    /** Pops back to the previous page, or safely lands on Home when no prior entry exists. */
    fun exitZeekSafely(navController: NavController) {
        if (!navController.popBackStack()) {
            navController.navigate(Routes.Home.route) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
}
