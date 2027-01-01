/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.di

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteVolumeRestoreStateTest {
    @Test fun normalAndCancelledAnnouncementsRestoreTheCapturedVolumeNotUnity() {
        val state = RemoteVolumeRestoreState()
        val token = state.begin()!!
        assertTrue(state.capture(token, 0.63))
        assertEquals(0.63, state.restoreVolume(state.requestRestore()!!)!!, 0.0)
        state.finishRestore(token)
        assertNull(state.requestRestore())
    }

    @Test fun aNewAnnouncementTakesOverAnUnfinishedRestoreWithoutLosingItsBaseline() {
        val state = RemoteVolumeRestoreState()
        val first = state.begin()!!
        assertTrue(state.capture(first, 0.42))
        assertEquals(0.42, state.restoreVolume(state.requestRestore()!!)!!, 0.0)

        val second = state.begin()!!
        assertFalse(state.isCurrent(first))
        assertEquals(0.42, state.savedVolume(second)!!, 0.0)
        assertTrue(state.capture(second, 0.42))
        assertEquals(0.42, state.restoreVolume(state.requestRestore()!!)!!, 0.0)
        state.finishRestore(second)
    }

    @Test fun endingBeforeTheRemoteVolumeReadCompletesStillRestoresTheCapturedValue() {
        val state = RemoteVolumeRestoreState()
        val token = state.begin()!!
        state.requestRestore()
        assertFalse(state.capture(token, 0.78))
        assertEquals(0.78, state.restoreVolume(token)!!, 0.0)
        state.finishRestore(token)
        assertNull(state.requestRestore())
    }

    @Test fun userVolumeChangeInvalidatesPendingRestore() {
        val state = RemoteVolumeRestoreState()
        val stale = state.begin()!!
        assertTrue(state.capture(stale, 0.72))
        state.requestRestore()
        state.invalidate()
        assertFalse(state.isCurrent(stale))
        assertNull(state.requestRestore())
        val fresh = state.begin()!!
        assertNull(state.savedVolume(fresh))
    }
}
