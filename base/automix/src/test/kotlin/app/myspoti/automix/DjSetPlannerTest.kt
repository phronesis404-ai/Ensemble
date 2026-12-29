/* SPDX-License-Identifier: GPL-3.0-only */
package app.myspoti.automix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DjSetPlannerTest {
    @Test fun zeekExposesTheSixRequestedModes() {
        assertEquals(listOf("Chill", "Workout", "Ascend", "Descend", "Night drive", "Party"), DjVibe.zeekModes.map { it.displayName })
    }

    @Test fun ascendAndDescendMoveTheirTargetsGraduallyAcrossTheSet() {
        assertTrue(DjVibe.ASCEND.energyAt(0.2) < DjVibe.ASCEND.energyAt(0.8))
        assertTrue(DjVibe.DESCEND.energyAt(0.2) > DjVibe.DESCEND.energyAt(0.8))
        assertTrue(DjVibe.ASCEND.bpmAt(0.2) < DjVibe.ASCEND.bpmAt(0.8))
        assertTrue(DjVibe.DESCEND.bpmAt(0.2) > DjVibe.DESCEND.bpmAt(0.8))
    }

    @Test fun gradualModesDeclareTheirSettledSteadyMode() {
        assertEquals(DjVibe.WORKOUT, DjVibe.ASCEND.settledVibe)
        assertEquals(DjVibe.CHILL, DjVibe.DESCEND.settledVibe)
        assertEquals(null, DjVibe.CHILL.settledVibe)
        assertEquals(null, DjVibe.WORKOUT.settledVibe)
        assertEquals(null, DjVibe.NIGHT_DRIVE.settledVibe)
        assertEquals(null, DjVibe.PARTY.settledVibe)
    }

    @Test fun ascendAndDescendUseGenreHintsWhenSpotifyAudioFeaturesAreUnavailable() {
        val calm = DjTrackCandidate("calm", "Calm", "Artist", DjTrackSource.SPOTIFY_STREAM, genres = setOf("ambient"))
        val vibrant = DjTrackCandidate("vibrant", "Vibrant", "Artist", DjTrackSource.SPOTIFY_STREAM, genres = setOf("edm"))

        val risingStart = DjSetPlanner.rankNext(null, listOf(vibrant, calm), DjVibe.ASCEND, modeProgress = 0.1)
        val risingEnd = DjSetPlanner.rankNext(null, listOf(vibrant, calm), DjVibe.ASCEND, modeProgress = 0.9)
        val fallingStart = DjSetPlanner.rankNext(null, listOf(vibrant, calm), DjVibe.DESCEND, modeProgress = 0.1)
        val fallingEnd = DjSetPlanner.rankNext(null, listOf(vibrant, calm), DjVibe.DESCEND, modeProgress = 0.9)

        assertEquals("calm", risingStart.first().track.id)
        assertEquals("vibrant", risingEnd.first().track.id)
        assertEquals("vibrant", fallingStart.first().track.id)
        assertEquals("calm", fallingEnd.first().track.id)
    }

    @Test fun peakVibePrefersAnEnergeticCandidate() {
        val current = local("now", energy = 0.45, bpm = 120.0, key = 0)
        val mellow = local("mellow", energy = 0.18, bpm = 120.0, key = 0)
        val peak = local("peak", energy = 0.88, bpm = 120.0, key = 0)

        val ranked = DjSetPlanner.rankNext(current, listOf(mellow, peak), DjVibe.PEAK)

        assertEquals("peak", ranked.first().track.id)
        assertTrue(ranked.first().reasons.any { it.contains("energy") })
    }

    @Test fun candidateCanNudgeSetTowardVibeWithoutJumpingToIt() {
        val current = local("now", energy = 0.20, bpm = 110.0, key = 0)
        val abrupt = local("abrupt", energy = 0.95, bpm = 110.0, key = 0)
        val gradual = local("gradual", energy = 0.48, bpm = 110.0, key = 0)

        val ranked = DjSetPlanner.rankNext(current, listOf(abrupt, gradual), DjVibe.PEAK)

        assertEquals("gradual", ranked.first().track.id)
        assertTrue(ranked.first().reasons.any { it.contains("moves toward") })
    }

    @Test fun tempoContinuityBreaksAnOtherwiseEqualTie() {
        val current = local("now", energy = 0.8, bpm = 120.0, key = 0)
        val distant = local("distant", energy = 0.8, bpm = 170.0, key = 0)
        val aligned = local("aligned", energy = 0.8, bpm = 123.0, key = 0)

        val ranked = DjSetPlanner.rankNext(current, listOf(distant, aligned), DjVibe.PEAK)

        assertEquals("aligned", ranked.first().track.id)
        assertTrue(ranked.first().reasons.any { it.contains("tempo") })
    }

    @Test fun compatibleKeyWinsWhenOtherFeaturesMatch() {
        val current = local("now", energy = 0.8, bpm = 120.0, key = 0)
        val distant = local("distant", energy = 0.8, bpm = 120.0, key = 11)
        val compatible = local("compatible", energy = 0.8, bpm = 120.0, key = 7)

        val ranked = DjSetPlanner.rankNext(current, listOf(distant, compatible), DjVibe.PEAK)

        assertEquals("compatible", ranked.first().track.id)
        assertTrue(ranked.first().reasons.contains("harmonically compatible"))
    }

    @Test fun listenerFeedbackCanPromoteOrSuppressTracks() {
        val current = local("now", energy = 0.7, bpm = 120.0, key = 0)
        val liked = local("liked", energy = 0.7, bpm = 120.0, key = 0)
        val disliked = local("disliked", energy = 0.7, bpm = 120.0, key = 0)

        val ranked = DjSetPlanner.rankNext(
            current, listOf(disliked, liked), DjVibe.GROOVE,
            feedback = ZeekFeedback(likedTracks = setOf("liked"), dislikedTracks = setOf("disliked")),
        )

        assertEquals("liked", ranked.first().track.id)
        assertTrue(ranked.last().score < ranked.first().score)
    }

    @Test fun dislikedTracksAreExcludedFromRanking() {
        val current = local("now", energy = 0.7, bpm = 120.0, key = 0)
        val good = local("good", energy = 0.7, bpm = 120.0, key = 0)
        val hated = local("hated", energy = 0.7, bpm = 120.0, key = 0)

        val ranked = DjSetPlanner.rankNext(
            current, listOf(hated, good), DjVibe.GROOVE,
            feedback = ZeekFeedback(dislikedTracks = setOf("hated")),
        )

        assertEquals(listOf("good"), ranked.map { it.track.id })
    }

    @Test fun sameAlbumAndRecentArtistPenaltiesFavorVariety() {
        val current = local("now", energy = 0.6, bpm = 118.0, key = 0).copy(album = "Starboy")
        val sameAlbum = local("same-album", energy = 0.6, bpm = 118.0, key = 0).copy(album = "Starboy")
        val freshAlbum = local("fresh-album", energy = 0.6, bpm = 118.0, key = 0).copy(album = "After Hours")

        val rankedAlbum = DjSetPlanner.rankNext(current, listOf(sameAlbum, freshAlbum), DjVibe.NIGHT_DRIVE)
        assertEquals("fresh-album", rankedAlbum.first().track.id)

        val oldArtist = local("old-artist", energy = 0.6, bpm = 118.0, key = 0, artistIds = setOf("a1"))
        val sessionArtist = local("session-artist", energy = 0.6, bpm = 118.0, key = 0, artistIds = setOf("a2"))
        val rankedArtist = DjSetPlanner.rankNext(
            current, listOf(sessionArtist, oldArtist), DjVibe.NIGHT_DRIVE,
            recentArtistIds = setOf("a2"), olderArtistIds = setOf("a1"),
        )
        assertEquals("old-artist", rankedArtist.first().track.id)
    }

    @Test fun ascendPenalizesLargeSingleStepBpmJumps() {
        val current = local("now", energy = 0.3, bpm = 92.0, key = 0)
        val smoothStep = local("smooth", energy = 0.5, bpm = 104.0, key = 0)
        val hugeJump = local("jump", energy = 0.5, bpm = 132.0, key = 0)

        val ranked = DjSetPlanner.rankNext(current, listOf(hugeJump, smoothStep), DjVibe.ASCEND, modeProgress = 0.75)

        assertEquals("smooth", ranked.first().track.id)
    }

    @Test fun genreFitAndMixItUpFavorVariety() {
        val current = local("now", energy = 0.55, bpm = 116.0, key = 0, genres = setOf("soul"))
        val similarArtist = local("same", energy = 0.55, bpm = 116.0, key = 0, genres = setOf("soul"), artistIds = setOf("artist-a"))
        val freshArtist = local("fresh", energy = 0.55, bpm = 116.0, key = 0, genres = setOf("soul"), artistIds = setOf("artist-b"))

        val ranked = DjSetPlanner.rankNext(
            current, listOf(similarArtist, freshArtist), DjVibe.GROOVE,
            recentArtistIds = setOf("artist-a"), mixItUp = true,
        )

        assertEquals("fresh", ranked.first().track.id)
    }

    @Test fun halfTimeTempoCountsAsCompatibleAndEvidenceIsLabeled() {
        val current = local("now", energy = 0.55, bpm = 120.0, key = 0)
        val halfTime = local("half", energy = 0.55, bpm = 60.0, key = 0, bpmVerified = true)

        val recommendation = DjSetPlanner.rankNext(current, listOf(halfTime), DjVibe.GROOVE).single()

        assertTrue(recommendation.reasons.any { it.contains("60 BPM, verified") })
    }

    @Test fun spotifyCandidateIsExplicitlyAStandardHandoff() {
        val now = local("now", energy = 0.8, bpm = 124.0, key = 0)
        val stream = DjTrackCandidate("stream", "Spotify song", "Artist", DjTrackSource.SPOTIFY_STREAM, energy = 0.82)

        val recommendation = DjSetPlanner.rankNext(now, listOf(stream), DjVibe.PEAK).single()

        assertEquals(DjTransitionCapability.SPOTIFY_HANDOFF, recommendation.capability)
        assertTrue(recommendation.reasons.any { it.contains("not locally analyzed") })
    }

    @Test fun skipsPlayedAndDuplicateCandidatesAndKeepsStableOrdering() {
        val first = local("b", energy = 0.55, bpm = 116.0, key = 0)
        val duplicate = local("b", energy = 0.9, bpm = 130.0, key = 7)
        val second = local("a", energy = 0.55, bpm = 116.0, key = 0)

        val played = local("played", energy = 0.55, bpm = 116.0, key = 0)
        val ranked = DjSetPlanner.rankNext(null, listOf(first, duplicate, played, second), DjVibe.GROOVE, alreadyPlayed = setOf("played"))

        assertEquals(listOf("a", "b"), ranked.map { it.track.id })
        assertFalse(ranked.any { it.track.id == "played" })
    }

    @Test fun unknownFeaturesAreNeutralRatherThanFabricated() {
        val unknown = DjTrackCandidate("unknown", "Unknown", "Artist", DjTrackSource.LOCAL_AUDIO)

        val recommendation = DjSetPlanner.rankNext(null, listOf(unknown), DjVibe.CHILL).single()

        assertEquals(0.5, recommendation.score, 0.0)
        assertTrue(recommendation.reasons.single().contains("unscored"))
        assertEquals(DjTransitionCapability.LOCAL_AUTOMIX_ELIGIBLE, recommendation.capability)
    }

    @Test(expected = IllegalArgumentException::class)
    fun spotifyTrackCannotClaimAnalyzedBpm() {
        DjTrackCandidate("stream", "Spotify song", "Artist", DjTrackSource.SPOTIFY_STREAM, bpm = 120.0)
    }

    @Test fun catalogueTempoLetsSpotifyTracksFollowTheCurrentTrackAndNamesItsSource() {
        val now = stream("now", externalBpm = 124.0)
        val close = stream("close", externalBpm = 126.0)
        val far = stream("far", externalBpm = 84.0)

        val ranked = DjSetPlanner.rankNext(now, listOf(far, close), DjVibe.PARTY)

        assertEquals("close", ranked.first().track.id)
        assertTrue(ranked.first().reasons.any { it.contains("126 BPM, Deezer") })
    }

    @Test fun halfTimeFoldsForContinuityButNotForTheSetsFeel() {
        val now = stream("now", externalBpm = 128.0)
        val halfTime = stream("half", externalBpm = 64.0)
        val sameFeel = stream("same", externalBpm = 130.0)

        val ranked = DjSetPlanner.rankNext(now, listOf(halfTime, sameFeel), DjVibe.WORKOUT)

        assertEquals("same", ranked.first().track.id)
    }

    @Test fun missingCatalogueTempoStaysNeutralInsteadOfBeingGuessed() {
        val unknown = stream("unknown")
        val recommendation = DjSetPlanner.rankNext(null, listOf(unknown), DjVibe.CHILL).single()

        assertTrue(recommendation.reasons.none { it.contains("BPM") })
    }

    @Test fun halfTimeFoldsForContinuityOnlyWhenAllowed() {
        val now = stream("now", externalBpm = 128.0)
        val halfTime = stream("half", externalBpm = 64.0)
        val midTempo = stream("mid", externalBpm = 100.0)

        val folded = DjSetPlanner.rankNext(now, listOf(halfTime, midTempo), DjVibe.CHILL, allowHalfDouble = true)
        val strict = DjSetPlanner.rankNext(now, listOf(halfTime, midTempo), DjVibe.CHILL, allowHalfDouble = false)

        // With folding on, 64 BPM is treated as matching 128 BPM (distance 0) for continuity.
        assertEquals("half", folded.first().track.id)
        // With folding off, 100 BPM sits much closer to 128 BPM than 64 BPM does.
        assertEquals("mid", strict.first().track.id)
    }

    @Test(expected = IllegalArgumentException::class)
    fun catalogueTempoNeedsItsSource() {
        DjTrackCandidate("s", "S", "A", DjTrackSource.SPOTIFY_STREAM, externalBpm = 120.0)
    }

    @Test fun bayesianSmoothingPreventsSingleTagBlindTrackFromBeatingEvidencedMatch() {
        val now = DjTrackCandidate(
            "now", "Now", "A", DjTrackSource.SPOTIFY_STREAM,
            externalBpm = 126.0, externalBpmSource = "ReccoBeats",
            externalEnergy = 0.80, externalKey = 0, externalFeaturesSource = "ReccoBeats",
        )
        val evidenced = DjTrackCandidate(
            "evidenced", "Evidenced", "B", DjTrackSource.SPOTIFY_STREAM,
            externalBpm = 126.0, externalBpmSource = "ReccoBeats",
            externalEnergy = 0.82, externalKey = 7, externalDanceability = 0.80,
            externalValence = 0.75, externalAcousticness = 0.10, externalFeaturesSource = "ReccoBeats",
            genres = setOf("electronic"), artistAffinity = 0.72,
        )
        val blindTag = DjTrackCandidate(
            "blind", "Blind", "C", DjTrackSource.SPOTIFY_STREAM,
            genres = setOf("party"),
        )
        val ranked = DjSetPlanner.rankNext(now, listOf(blindTag, evidenced), DjVibe.PARTY)
        assertEquals("evidenced", ranked.first().track.id)
        assertTrue(ranked.first().reasons.any { it.contains("harmonically compatible") })
        assertTrue(ranked.first().reasons.any { it.contains("ReccoBeats") })
    }

    @Test fun steadyModeStepsDownGraduallyFromHighBpmInChill() {
        val now = stream("now", externalBpm = 128.0)
        val abruptDrop = stream("drop88", externalBpm = 88.0)
        val smoothStep = stream("step114", externalBpm = 114.0)

        val ranked = DjSetPlanner.rankNext(now, listOf(abruptDrop, smoothStep), DjVibe.CHILL)
        assertEquals("step114", ranked.first().track.id)
    }

    @Test fun customVibeIsolatesScoringFromPreviousBuiltInVibe() {
        val custom = DjVibeSpec(
            id = "quiet-night", displayName = "Quiet Night",
            startEnergy = 0.20, targetEnergy = 0.20,
            startBpm = 85.0, targetBpm = 85.0,
        )
        val edmTrack = DjTrackCandidate("edm", "EDM", "A", DjTrackSource.SPOTIFY_STREAM, genres = setOf("workout", "edm"))
        val folkTrack = DjTrackCandidate("folk", "Folk", "B", DjTrackSource.SPOTIFY_STREAM, genres = setOf("acoustic", "folk"))

        val ranked = DjSetPlanner.rankNext(null, listOf(edmTrack, folkTrack), DjVibe.WORKOUT, customVibe = custom)
        assertEquals("folk", ranked.first().track.id)
    }

    @Test fun sameArtistDoesNotGetOverlapBonusAgainstVarietyPenalty() {
        val current = local("now", energy = 0.6, bpm = 118.0, key = 0, artistIds = setOf("a1"))
        val sameArtist = local("same", energy = 0.6, bpm = 118.0, key = 0, artistIds = setOf("a1"))
        val freshArtist = local("fresh", energy = 0.6, bpm = 118.0, key = 0, artistIds = setOf("a2"))

        val ranked = DjSetPlanner.rankNext(
            current = current,
            candidates = listOf(sameArtist, freshArtist),
            vibe = DjVibe.GROOVE,
            recentArtistIds = setOf("a1"),
        )
        assertEquals("fresh", ranked.first().track.id)
        assertTrue(ranked.first().score > ranked.last().score)
    }

    @Test fun discoveryBiasSteersDeeperCutsWithoutCollapsingWeight() {
        val popular = stream("popular").copy(artistAffinity = 0.90)
        val deepCut = stream("deep").copy(artistAffinity = 0.20)
        val ranked = DjSetPlanner.rankNext(
            current = null,
            candidates = listOf(popular, deepCut),
            vibe = DjVibe.CHILL,
            discoveryBias = 0.5,
        )
        assertEquals("deep", ranked.first().track.id)
    }

    @Test fun songLevelSonicFeedbackLearnsTraitsWithoutNeedingArtistOrGenreMatches() {
        val now = 1_700_000_000_000L
        val examples = buildList {
            repeat(5) { i -> add(SonicFeedbackExample("liked-$i", true, SonicFeatures(instrumentalness = 0.92, speechiness = 0.08), now)) }
            repeat(3) { i -> add(SonicFeedbackExample("disliked-$i", false, SonicFeatures(instrumentalness = 0.12, speechiness = 0.84), now)) }
        }
        val taste = SonicTasteProfile.fromExamples(examples, now)
        val sameArtistSameGenreLikedSonic = DjTrackCandidate(
            id = "match", title = "Different song A", artist = "Same Artist", source = DjTrackSource.SPOTIFY_STREAM,
            genres = setOf("alternative r&b"), externalEnergy = 0.5,
            externalInstrumentalness = 0.90, externalSpeechiness = 0.10,
        )
        val sameArtistSameGenreRejectedSonic = DjTrackCandidate(
            id = "contrast", title = "Different song B", artist = "Same Artist", source = DjTrackSource.SPOTIFY_STREAM,
            genres = setOf("alternative r&b"), externalEnergy = 0.5,
            externalInstrumentalness = 0.10, externalSpeechiness = 0.82,
        )

        val ranked = DjSetPlanner.rankNext(
            current = null,
            candidates = listOf(sameArtistSameGenreRejectedSonic, sameArtistSameGenreLikedSonic),
            vibe = DjVibe.CHILL,
            feedback = ZeekFeedback(sonicTaste = taste),
        )

        assertEquals("match", ranked.first().track.id)
        assertTrue(ranked.first().reasons.contains("matches learned sonic preferences"))
    }

    @Test fun oneSonicVoteIsLowConfidenceAndUnknownFeaturesStayNeutral() {
        val now = 1_700_000_000_000L
        val taste = SonicTasteProfile.fromExamples(
            listOf(SonicFeedbackExample("one-vote", true, SonicFeatures(valence = 0.9), now)),
            now,
        )
        val oneVote = taste.match(SonicFeatures(valence = 0.9))!!

        assertTrue("one example must remain a soft signal", oneVote.confidence < 0.1)
        assertEquals(null, SonicTasteProfile.empty().match(SonicFeatures(valence = 0.9)))
        assertEquals(null, taste.match(SonicFeatures(energy = 0.8)))
    }

    @Test fun compoundGenreHintsOverrideCoarseParentKeywords() {
        assertEquals(0.28, genreEnergyHint("deep house")!!, 0.001)
        assertEquals(0.28, genreEnergyHint("lo-fi hip hop")!!, 0.001)
        assertEquals(0.28, genreEnergyHint("bedroom pop")!!, 0.001)
        assertEquals(0.84, genreEnergyHint("house")!!, 0.001)
        assertEquals(0.84, genreEnergyHint("amapiano")!!, 0.001)
        assertEquals(0.84, genreEnergyHint("trap")!!, 0.001)
        assertEquals(0.50, genreEnergyHint("post-rock")!!, 0.001)
        assertEquals(0.20, genreEnergyHint("classical")!!, 0.001)
    }

    @Test fun albumReferenceUsesOrderedMultiDimensionalTrackTraitsAndKeepsMissingMetadataNeutral() {
        val reference = DjAlbumReference(
            albumId = "release-id",
            title = "Reference album",
            mode = AlbumReferenceMode.DISCOVERY,
            tracks = listOf(
                stream("ref-1").copy(externalBpm = 92.0, externalBpmSource = "ReccoBeats", externalEnergy = 0.28, externalKey = 8,
                    externalDanceability = 0.42, externalValence = 0.35, externalAcousticness = 0.72, genres = setOf("dream pop"), artistIds = setOf("artist-a")),
                stream("ref-2").copy(externalBpm = 118.0, externalBpmSource = "ReccoBeats", externalEnergy = 0.64, externalKey = 9,
                    externalDanceability = 0.70, externalValence = 0.62, externalAcousticness = 0.25, genres = setOf("indie pop"), artistIds = setOf("artist-b")),
            ),
        )
        val firstArcMatch = stream("match-first").copy(externalBpm = 93.0, externalBpmSource = "Deezer", externalEnergy = 0.30, externalKey = 8,
            externalDanceability = 0.43, externalValence = 0.36, externalAcousticness = 0.70, genres = setOf("dream pop"), artistIds = setOf("artist-a"))
        val laterArcMatch = stream("match-later").copy(externalBpm = 119.0, externalBpmSource = "Deezer", externalEnergy = 0.65, externalKey = 9,
            externalDanceability = 0.69, externalValence = 0.61, externalAcousticness = 0.26, genres = setOf("indie pop"), artistIds = setOf("artist-b"))
        val offProfile = stream("off-profile").copy(externalBpm = 153.0, externalBpmSource = "Deezer", externalEnergy = 0.96, externalKey = 21,
            externalDanceability = 0.95, externalValence = 0.92, externalAcousticness = 0.03, genres = setOf("hard techno"), artistIds = setOf("artist-z"))
        val first = DjSetPlanner.rankNext(null, listOf(offProfile, laterArcMatch, firstArcMatch), DjVibe.NIGHT_DRIVE,
            albumReference = reference, albumProgress = 0.0)
        val later = DjSetPlanner.rankNext(null, listOf(firstArcMatch, offProfile, laterArcMatch), DjVibe.NIGHT_DRIVE,
            albumReference = reference, albumProgress = 1.0)

        assertEquals("match-first", first.first().track.id)
        assertTrue(first.first().reasons.any { it.contains("album's musical identity") })
        assertEquals("match-later", later.first().track.id)

        val sparse = stream("sparse-only-tempo").copy(externalBpm = 92.0, externalBpmSource = "Deezer")
        val sparseRank = DjSetPlanner.rankNext(null, listOf(sparse, offProfile), DjVibe.NIGHT_DRIVE,
            albumReference = reference, albumProgress = 0.0)
        assertTrue("single available trait is only a soft reference nudge", sparseRank.first().score < first.first().score)
    }

    @Test fun longPlaylistSamplingSpansTheWholeOrderAndKeepsAnExactEndingWindow() {
        val indices = DjPlaylistReference.sampleIndices(trackCount = 6_000, limit = 96, tailCount = 12)
        assertEquals(96, indices.size)
        assertEquals((5_988 until 6_000).toList(), indices.takeLast(12))
        assertTrue(indices.first() == 0)
        assertTrue(indices[40] > 2_000)
        assertTrue(indices[80] > 4_500)
        assertEquals((0 until 4).toList(), DjPlaylistReference.sampleIndices(4, 96, 12))
    }

    @Test fun playlistContinuationWeightsTheEndingWhileRetainingWiderIdentity() {
        val early = (0 until 5).map { i ->
            stream("early-$i").copy(externalEnergy = 0.22, externalKey = 1, externalDanceability = 0.3, genres = setOf("ambient"))
        }
        val closing = (0 until 3).map { i ->
            stream("closing-$i").copy(externalEnergy = 0.78, externalKey = 8, externalDanceability = 0.72, genres = setOf("indie dance"))
        }
        val reference = DjPlaylistReference("playlist-id", "Long mixed playlist", early + closing, closingTrackCount = 3)
        val followsEnding = stream("ending-fit").copy(externalEnergy = 0.77, externalKey = 8, externalDanceability = 0.70, genres = setOf("indie dance"))
        val matchesOpening = stream("opening-fit").copy(externalEnergy = 0.23, externalKey = 1, externalDanceability = 0.31, genres = setOf("ambient"))

        val ranked = DjSetPlanner.rankNext(
            current = closing.last(),
            candidates = listOf(matchesOpening, followsEnding),
            vibe = DjVibe.NIGHT_DRIVE,
            playlistReference = reference,
        )

        assertEquals("ending-fit", ranked.first().track.id)
        assertTrue(ranked.first().reasons.any { it.contains("playlist") })
    }

    private fun stream(id: String, externalBpm: Double? = null) = DjTrackCandidate(
        id, id, "Artist", DjTrackSource.SPOTIFY_STREAM,
        externalBpm = externalBpm, externalBpmSource = externalBpm?.let { "Deezer" },
    )

    private fun local(
        id: String,
        energy: Double,
        bpm: Double,
        key: Int,
        bpmVerified: Boolean = false,
        genres: Set<String> = emptySet(),
        artistIds: Set<String> = emptySet(),
    ) = DjTrackCandidate(
        id, id, "Artist", DjTrackSource.LOCAL_AUDIO, energy, bpm, key,
        bpmVerified = bpmVerified, genres = genres, artistIds = artistIds,
    )
}
