/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import java.util.ArrayDeque

/**
 * Decides *when* Zeek speaks and *what* conversational radio-host line to deliver.
 * Kept strictly independent from TTS audio generation and DJ queue ranking.
 */
class ZeekCommentaryPolicy(
    private val recentHistorySize: Int = 12,
    private val interactionSuppressMs: Long = 8_000L,
) {
    private val recentLines = ArrayDeque<String>(recentHistorySize)
    private var lastSpokeAtMs: Long = 0L
    private var tracksSinceLastIntro: Int = 0
    private var seedCounter: Int = 0

    @Synchronized
    fun decide(context: CommentaryContext, frequency: CommentaryFrequency): String? {
        if (context.trigger == CommentaryTrigger.TEST_PREVIEW) {
            return pickLine(context)?.let(::formatForSpeech)
        }
        if (frequency == CommentaryFrequency.OFF) return null
        if (context.isPaused || context.isSeeking || context.isUserInteracting) return null

        if (context.trigger == CommentaryTrigger.TRACK_START) {
            tracksSinceLastIntro++
            if (!frequency.allowTrackIntro) return null
            if (tracksSinceLastIntro < frequency.trackIntroEveryN) return null
        }
        if (context.trigger == CommentaryTrigger.QUEUE_CHANGE && !frequency.allowQueueChange) return null
        if ((context.trigger == CommentaryTrigger.TRACK_LIKED || context.trigger == CommentaryTrigger.TRACK_DISLIKED) &&
            !frequency.allowLikeReaction
        ) return null

        val bypassGap = context.trigger == CommentaryTrigger.SLEEP_WIND_DOWN
        if (!bypassGap && lastSpokeAtMs > 0L && (context.nowMs - lastSpokeAtMs) < frequency.minGapMs) {
            return null
        }

        val raw = pickLine(context) ?: return null
        val line = formatForSpeech(raw)
        if (line.isBlank()) return null

        lastSpokeAtMs = context.nowMs
        if (context.trigger == CommentaryTrigger.TRACK_START) {
            tracksSinceLastIntro = 0
        }
        rememberLine(line)
        return line
    }

    fun shouldSuppressForInteraction(lastInteractionAtMs: Long, nowMs: Long): Boolean =
        lastInteractionAtMs > 0L && (nowMs - lastInteractionAtMs) < interactionSuppressMs

    @Synchronized
    fun reset() {
        recentLines.clear()
        lastSpokeAtMs = 0L
        tracksSinceLastIntro = 0
    }

    private fun pickLine(ctx: CommentaryContext): String? {
        val title = cleanTrackTitle(ctx.trackTitle)
        val artist = cleanArtist(ctx.artistName)
        val vibe = ctx.vibeName.ifBlank { "this vibe" }
        val prevVibe = ctx.previousVibeName
        val bpm = ctx.bpm
        val prevBpm = ctx.previousBpm

        val candidates = when (ctx.trigger) {
            CommentaryTrigger.TEST_PREVIEW -> listOf(
                if (title.isNotBlank()) "Hey, I'm Zeek. You're locked into $title. Let's keep the room moving."
                else "Hey, I'm Zeek. Put something on and I'll build the flow from here.",
                "Sounds good on my end. Ready when you want to switch the vibe.",
                "Okay, we're switching things up. This next one has a little more energy.",
            )
            CommentaryTrigger.TRACK_START -> buildList {
                if (title.isNotBlank() && artist.isNotBlank()) {
                    add("Dropping into $title by $artist. Let this one breathe.")
                    add("Here's $title from $artist. Feels right in the pocket.")
                    add("Letting $title by $artist carry the room for a bit.")
                    if (bpm != null && prevBpm != null && bpm - prevBpm >= 8) {
                        add("Stepping it up into $title by $artist, right around $bpm beats a minute.")
                    } else if (bpm != null && prevBpm != null && prevBpm - bpm >= 8) {
                        add("Pulling the tempo back a notch for $title by $artist.")
                    } else if (bpm != null) {
                        add("Holding the groove around $bpm beats a minute with $title.")
                    }
                } else {
                    add("Let's ride with this next one.")
                }
            }
            CommentaryTrigger.VIBE_SHIFT -> buildList {
                if (prevVibe.isNotBlank() && prevVibe != vibe) {
                    add("Okay, shifting from $prevVibe into $vibe. Watch how this feels.")
                    add("Let's pivot out of $prevVibe. Heading toward $vibe next.")
                }
                add("Alright, dialing into $vibe now. I've refreshed the next lane for you.")
                add("Switching the mood to $vibe. Let's see where this takes us.")
                add("Fresh direction loaded: $vibe.")
            }
            CommentaryTrigger.QUEUE_CHANGE -> buildList {
                if (ctx.queueCount > 0) {
                    add("Just lined up the next ${ctx.queueCount} picks to match where we're headed.")
                }
                add("Mixed up the run a little. There are a few fresh turns coming up.")
                add("Queue's reset with a new angle. Let's keep it moving.")
            }
            CommentaryTrigger.TRACK_LIKED -> listOf(
                "Noted. I'll pull more tracks with this energy.",
                "Good pick. Keeping this lane open for the rest of the set.",
                "Got it — leaning into that feel.",
            )
            CommentaryTrigger.TRACK_DISLIKED -> listOf(
                "Fair enough. Steering away from that one.",
                "Heard you. I'll keep the next picks fresh and out of that lane.",
                "Got it, skipping that direction going forward.",
            )
            CommentaryTrigger.DISCOVERY -> buildList {
                if (artist.isNotBlank()) {
                    add("Digging a little deeper here — $artist fits this run nicely.")
                    add("Here's something off the usual path from $artist.")
                } else {
                    add("Throwing a fresh cut into the mix to keep things interesting.")
                }
            }
            CommentaryTrigger.STYLE_SHIFT -> buildList {
                val style = ctx.styleLabel.ifBlank { "a new groove" }
                add("Okay, we're switching things up toward $style.")
                add("Opening up a slightly different lane now: $style.")
            }
            CommentaryTrigger.SLEEP_WIND_DOWN -> buildList {
                if (ctx.sleepMinutes > 0) {
                    add("Starting a gentle wind-down for the next ${ctx.sleepMinutes} minutes. I'll ease the tempo down with you.")
                } else {
                    add("Easing the set down from here. Rest easy.")
                }
            }
        }
        if (candidates.isEmpty()) return null
        val fresh = candidates.filterNot { it in recentLines }.ifEmpty { candidates }
        val index = Math.floorMod(seedCounter++, fresh.size)
        return fresh[index]
    }

    private fun rememberLine(line: String) {
        if (recentLines.size >= recentHistorySize) recentLines.removeFirst()
        recentLines.addLast(line)
    }

    companion object {
        private const val MAX_CHARS = 210
        private val clutterRegex = Regex("""\s*[\(\[][^\)\]]*(remaster|deluxe|bonus|radio edit|explicit|clean|version|feat\.?|ft\.?)[^\)\]]*[\)\]]""", RegexOption.IGNORE_CASE)
        private val featRegex = Regex("""\b(feat\.?|ft\.?)\s+""", RegexOption.IGNORE_CASE)

        fun cleanTrackTitle(title: String): String =
            clutterRegex.replace(title, "")
                .replace(featRegex, "featuring ")
                .replace(Regex("""\s+-\s+(remaster|single|radio|live).*$""", RegexOption.IGNORE_CASE), "")
                .trim()
                .take(64)

        fun cleanArtist(artist: String): String =
            artist.substringBefore(",").substringBefore(";").trim().take(48)

        fun formatForSpeech(raw: String): String =
            raw.replace(Regex("""\s+"""), " ")
                .replace(" — ", ", ")
                .replace(" - ", ", ")
                .trim()
                .let { if (it.isNotEmpty() && it.last() !in setOf('.', '!', '?')) "$it." else it }
                .take(MAX_CHARS)
    }
}
