/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.ui.screens

import com.music.spotui.data.local.ListenHistory
import java.util.Calendar
import java.util.TimeZone

/** Calendar-aligned values for the daily recap chart, including its full-period horizontal scale. */
internal data class RecapDaySeries(
    val minutes: List<Float>,
    val slotCount: Int,
    val elapsedDays: Int,
    val activeDays: Int,
)

internal fun recapDaySeries(
    interval: ListenHistory.Interval,
    breakdown: List<ListenHistory.Day>,
    nowMs: Long,
    zone: TimeZone,
): RecapDaySeries {
    val byDay = breakdown.associateBy { it.startMs }
    val calendar = Calendar.getInstance(zone).apply { timeInMillis = interval.fromMs }
    val values = mutableListOf<Float>()
    val activeStarts = breakdown.filter { it.listens > 0 }.mapTo(mutableSetOf()) { it.startMs }
    var slots = 0
    var elapsed = 0
    var active = 0
    while (calendar.timeInMillis < interval.untilMs) {
        val start = calendar.timeInMillis
        slots++
        if (start <= nowMs) {
            values += (byDay[start]?.minutes ?: 0L).toFloat()
            if (start in activeStarts) active++
            elapsed++
        }
        calendar.add(Calendar.DAY_OF_MONTH, 1)
    }
    return RecapDaySeries(values, slots.coerceAtLeast(1), elapsed, active)
}

/** Compare an unfinished current period to the same elapsed portion of its previous period. */
internal fun comparablePreviousInterval(
    current: ListenHistory.Interval,
    previous: ListenHistory.Interval,
    nowMs: Long,
    currentPeriodIsUnfinished: Boolean,
): ListenHistory.Interval {
    if (!currentPeriodIsUnfinished) return previous
    val elapsedMs = (nowMs - current.fromMs).coerceAtLeast(0L)
    val until = minOf(previous.untilMs, previous.fromMs + elapsedMs + 1L)
    return ListenHistory.Interval(previous.fromMs, maxOf(previous.fromMs, until))
}
