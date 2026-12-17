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
    private val recentTemplateIds = ArrayDeque<String>(recentHistorySize)
    private var lastSpokeAtMs: Long = 0L
    private var tracksSinceLastIntro: Int = 0
    private var seedCounter: Int = 0

    @Synchronized
    fun decide(
        context: CommentaryContext,
        frequency: CommentaryFrequency,
        style: VoiceStyle = VoiceStyle.BALANCED,
    ): String? {
        if (context.trigger == CommentaryTrigger.TEST_PREVIEW) {
            return pickLine(context, style)?.second?.let(::formatForSpeech)
        }
        if (frequency == CommentaryFrequency.OFF) return null
        if (context.isPaused || context.isSeeking || context.isUserInteracting) return null

        // Never narrate likes, dislikes, or UI/queue/vibe clicks — Zeek stays quiet while steering.
        if (context.trigger == CommentaryTrigger.TRACK_LIKED ||
            context.trigger == CommentaryTrigger.TRACK_DISLIKED
        ) return null
        if ((context.trigger == CommentaryTrigger.QUEUE_CHANGE ||
                context.trigger == CommentaryTrigger.VIBE_SHIFT ||
                context.trigger == CommentaryTrigger.DISCOVERY) &&
            !frequency.allowQueueChange
        ) return null

        if (context.trigger == CommentaryTrigger.TRACK_START) {
            tracksSinceLastIntro++
            if (!frequency.allowTrackIntro) return null
            val minSongs = frequency.trackIntroEveryN.coerceIn(MIN_SONGS_BETWEEN_SPEECH, MAX_SONGS_BETWEEN_SPEECH)
            if (tracksSinceLastIntro < minSongs) return null
        }

        val bypassGap = context.trigger == CommentaryTrigger.SLEEP_WIND_DOWN
        if (!bypassGap && lastSpokeAtMs > 0L && (context.nowMs - lastSpokeAtMs) < frequency.minGapMs) {
            return null
        }

        val picked = pickLine(context, style) ?: return null
        val line = formatForSpeech(picked.second)
        if (line.isBlank()) return null

        lastSpokeAtMs = context.nowMs
        if (context.trigger == CommentaryTrigger.TRACK_START) {
            tracksSinceLastIntro = 0
        }
        rememberTemplate(picked.first)
        return line
    }

    fun shouldSuppressForInteraction(lastInteractionAtMs: Long, nowMs: Long): Boolean =
        lastInteractionAtMs > 0L && (nowMs - lastInteractionAtMs) < interactionSuppressMs

    @Synchronized
    fun reset() {
        recentTemplateIds.clear()
        lastSpokeAtMs = 0L
        tracksSinceLastIntro = 0
    }

    private fun pickLine(ctx: CommentaryContext, style: VoiceStyle): Pair<String, String>? {
        val title = cleanTrackTitle(ctx.trackTitle)
        val artist = cleanArtist(ctx.artistName)
        val vibe = ctx.vibeName.ifBlank { "this vibe" }
        val prevVibe = ctx.previousVibeName
        val bpm = ctx.bpm
        val prevBpm = ctx.previousBpm

        val candidates: List<Pair<String, String>> = when (ctx.trigger) {
            CommentaryTrigger.TEST_PREVIEW -> when (style) {
                VoiceStyle.NEUTRAL -> listOf(
                    "neutral_test_0" to if (title.isNotBlank()) "This is Zeek. Currently playing $title. Keeping the session calm and steady."
                    else "This is Zeek. Put something on and I will keep the mix steady.",
                    "neutral_test_1" to "Steady pacing active. Ready whenever you want to adjust the mood.",
                )
                VoiceStyle.ENERGETIC -> listOf(
                    "energetic_test_0" to if (title.isNotBlank()) "Yo, it's Zeek! Locked into $title — let's turn the energy up and keep this set rolling!"
                    else "Yo, it's Zeek! Drop a track and let's turn this session all the way up!",
                    "energetic_test_1" to "Big vibe ahead! Just say the word and we're flipping the energy!",
                )
                VoiceStyle.BALANCED -> listOf(
                    "balanced_test_0" to if (title.isNotBlank()) "Hey, I'm Zeek. You're locked into $title. Let's keep the room moving."
                    else "Hey, I'm Zeek. Put something on and I'll build the flow from here.",
                    "balanced_test_1" to "Sounds good on my end. Ready when you want to switch the vibe.",
                    "balanced_test_2" to "Okay, we're switching things up. This next one has a little more energy.",
                )
            }
            CommentaryTrigger.TRACK_START -> buildList {
                if (title.isNotBlank() && artist.isNotBlank()) {
                    when (style) {
                        VoiceStyle.NEUTRAL -> {
                            add("n_start_0" to "Now playing $title by $artist.")
                            add("n_start_1" to "Up next is $title from $artist.")
                            add("n_start_2" to "Moving into $title by $artist.")
                            add("n_start_3" to "Next in the set: $title, $artist.")
                        }
                        VoiceStyle.ENERGETIC -> {
                            add("e_start_0" to "Here we go! $title by $artist — let this one hit!")
                            add("e_start_1" to "Don't sleep on this one: $title from $artist!")
                            add("e_start_2" to "Turning it over to $artist — $title right now!")
                            add("e_start_3" to "Keep your volume right there for $title by $artist!")
                        }
                        VoiceStyle.BALANCED -> {
                            add("b_start_0" to "Dropping into $title by $artist. Let this one breathe.")
                            add("b_start_1" to "Here's $title from $artist. Feels right in the pocket.")
                            add("b_start_2" to "Letting $title by $artist carry the room for a bit.")
                            add("b_start_3" to "Sliding straight into $title by $artist.")
                            add("b_start_4" to "Up next, $artist with $title — matches this run nicely.")
                        }
                    }
                    if (bpm != null && prevBpm != null && bpm - prevBpm >= 8) {
                        add(
                            "bpm_up" to if (style == VoiceStyle.ENERGETIC) "Bringing the tempo up! $title by $artist at $bpm beats a minute!"
                            else "Stepping it up into $title by $artist, right around $bpm beats a minute.",
                        )
                    } else if (bpm != null && prevBpm != null && prevBpm - bpm >= 8) {
                        add("bpm_down" to "Pulling the tempo back a notch for $title by $artist.")
                    } else if (bpm != null) {
                        add("bpm_hold" to "Holding the groove around $bpm beats a minute with $title.")
                    }
                } else {
                    add("start_generic_0" to if (style == VoiceStyle.ENERGETIC) "Let's roll into this next one!" else "Let's ride with this next one.")
                }
            }
            CommentaryTrigger.VIBE_SHIFT -> buildList {
                if (prevVibe.isNotBlank() && prevVibe != vibe) {
                    add(
                        "vibe_from" to when (style) {
                            VoiceStyle.NEUTRAL -> "Moving from $prevVibe to $vibe."
                            VoiceStyle.ENERGETIC -> "Flipping the switch from $prevVibe straight into $vibe!"
                            VoiceStyle.BALANCED -> "Okay, shifting from $prevVibe into $vibe. Watch how this feels."
                        },
                    )
                }
                add(
                    "vibe_to" to when (style) {
                        VoiceStyle.NEUTRAL -> "Switched to $vibe. Next tracks updated."
                        VoiceStyle.ENERGETIC -> "Yes! Locking into $vibe — fresh heat loaded up next!"
                        VoiceStyle.BALANCED -> "Alright, dialing into $vibe now. I've refreshed the next lane for you."
                    },
                )
            }
            CommentaryTrigger.QUEUE_CHANGE -> buildList {
                if (ctx.queueCount > 0) {
                    add(
                        "q_count" to when (style) {
                            VoiceStyle.NEUTRAL -> "Queued the next ${ctx.queueCount} tracks."
                            VoiceStyle.ENERGETIC -> "Boom! Loaded ${ctx.queueCount} fresh picks right into the queue!"
                            VoiceStyle.BALANCED -> "Just lined up the next ${ctx.queueCount} picks to match where we're headed."
                        },
                    )
                }
                add(
                    "q_mix" to if (style == VoiceStyle.ENERGETIC) "Shook up the mix! Some big turns coming right up!"
                    else "Mixed up the run a little. There are a few fresh turns coming up.",
                )
            }
            CommentaryTrigger.TRACK_LIKED -> when (style) {
                VoiceStyle.NEUTRAL -> listOf("n_like_0" to "Noted. Keeping similar tracks in the queue.")
                VoiceStyle.ENERGETIC -> listOf(
                    "e_like_0" to "Nice! More of that exact energy coming your way!",
                    "e_like_1" to "Love that pick! Keeping this run fired up!",
                )
                VoiceStyle.BALANCED -> listOf(
                    "b_like_0" to "Noted. I'll pull more tracks with this energy.",
                    "b_like_1" to "Good pick. Keeping this lane open for the rest of the set.",
                    "b_like_2" to "Got it — leaning into that feel.",
                )
            }
            CommentaryTrigger.TRACK_DISLIKED -> when (style) {
                VoiceStyle.NEUTRAL -> listOf("n_dis_0" to "Noted. Moving away from that direction.")
                VoiceStyle.ENERGETIC -> listOf(
                    "e_dis_0" to "Say less! Steering right past that one!",
                    "e_dis_1" to "Got you — switching lanes fast!",
                )
                VoiceStyle.BALANCED -> listOf(
                    "b_dis_0" to "Fair enough. Steering away from that one.",
                    "b_dis_1" to "Heard you. I'll keep the next picks fresh and out of that lane.",
                    "b_dis_2" to "Got it, skipping that direction going forward.",
                )
            }
            CommentaryTrigger.DISCOVERY -> buildList {
                if (artist.isNotBlank()) {
                    add(
                        "disc_artist" to if (style == VoiceStyle.ENERGETIC) "Fresh discovery time! Wait till you hear this cut from $artist!"
                        else "Digging a little deeper here — $artist fits this run nicely.",
                    )
                } else {
                    add("disc_generic" to "Throwing a fresh cut into the mix to keep things interesting.")
                }
            }
            CommentaryTrigger.STYLE_SHIFT -> buildList {
                val label = ctx.styleLabel.ifBlank { "a new groove" }
                add("style_0" to "Okay, we're switching things up toward $label.")
                add("style_1" to "Opening up a slightly different lane now: $label.")
            }
            CommentaryTrigger.SLEEP_WIND_DOWN -> buildList {
                if (ctx.sleepMinutes > 0) {
                    add("sleep_min" to "Starting a gentle wind-down for the next ${ctx.sleepMinutes} minutes. I'll ease the tempo down with you.")
                } else {
                    add("sleep_open" to "Easing the set down from here. Rest easy.")
                }
            }
        }
        if (candidates.isEmpty()) return null
        val fresh = candidates.filterNot { it.first in recentTemplateIds }.ifEmpty { candidates }
        val index = Math.floorMod(seedCounter++, fresh.size)
        return fresh[index]
    }

    private fun rememberTemplate(templateId: String) {
        if (recentTemplateIds.size >= recentHistorySize) recentTemplateIds.removeFirst()
        recentTemplateIds.addLast(templateId)
    }

    companion object {
        const val MIN_SONGS_BETWEEN_SPEECH = 3
        const val MAX_SONGS_BETWEEN_SPEECH = 10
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
