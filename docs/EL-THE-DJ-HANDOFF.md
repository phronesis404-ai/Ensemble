# El The DJ — Product & Engineering Handoff

**Purpose:** Read-only handoff for a fresh product/engineering agent exploring a standalone, lightweight radio-first app derived from Ensemble. This document describes verified source behavior and a proposed direction; it does not implement El The DJ.

**Research snapshot:** Ensemble checkout on `arena/ced3b537-ensemble`, based on `332aec0749ba52312017832885e4481a84a1308b`. The worktree was already extensively modified before this handoff was written. Some inspected source files are among those pre-existing modifications, so treat the code paths below as evidence from this checkout, not as a pristine upstream release. No Ensemble implementation files were changed for this task; no tests/build were run.

## 1. Product direction

**El The DJ** is one continuous, personalized radio experience. YouRadio is the product/algorithmic center: it discovers candidates, learns taste, scores and selects tracks, maintains a queue, and adapts the familiar-versus-discovery balance over time. Zeek contributes optional, mostly invisible sequencing help—such as energy, tempo, key, mood, and transition coherence—without taking over candidate selection or rejecting an otherwise suitable discovery solely because it is not a close technical match.

The listener should not be asked to choose between “YouRadio mode” and “Zeek mode.” Do not reproduce Ensemble’s two separate experiences as two El products. One clear control should steer **familiarity ↔ discovery**; other controls should be added only if they serve the radio experience. Familiarity must change candidate ranking/selection, not shuffle or randomize a pre-made queue.

El should feel materially smaller than Ensemble: radio, playback, taste/feedback, and the minimum metadata/source integration that makes those reliable. Full Ensemble remains the place for the broad music-player feature set and the complete Zeek DJ workflow.

## 2. Evidence labels

- **Verified** — directly present in the inspected checkout.
- **Partially implemented** — useful pieces exist, but they do not establish the proposed end-to-end El capability.
- **Proposed** — product/architecture recommendation, not present as an El feature.
- **Open** — needs a product or engineering decision / further verification.

Do not convert “mentioned in README,” test coverage, a type, or an adapter into a claim that a complete product flow is shipped. Verify behavior in the exact files and call paths before porting.

## 3. Origin, licensing, and scope boundary

The repository describes Ensemble as a community fork derived through Revera from Myspoti/Orpheon; see [`README.md`](../README.md), [`FORK.md`](../FORK.md), [`LICENSE`](../LICENSE), and [`AGENTS.md`](../AGENTS.md). The checked-in notice identifies GPL-3.0, requires Myspoti origin credit and retention of notices, and says distributed derivatives must provide complete corresponding source under GPL-3.0. **Legal/release gate:** determine how El will comply before copying or porting code or distributing binaries. “Standalone” does not remove derivative-work obligations. Keep attribution/license notices and review any included model/assets and third-party components as well.

Ensemble is not a small radio shell. Its Android app includes Compose UI, a Spotify Web Player/WebView host and API layer, Media3 playback, local files/downloads, account/provider support, widgets and platform integrations, catalog/extension modules, Zeek, voice, and AutoMix. The root README documents a full consumer music player, not El. Do not inherit its whole application graph just because its radio code is valuable.

## 4. Existing reusable systems

### 4.1 YouRadio — primary intelligence (verified in this checkout)

Relevant package: `base/app/src/main/java/com/music/spotui/youradio/`.

- [`YouRadioModels.kt`](../base/app/src/main/java/com/music/spotui/youradio/YouRadioModels.kt) defines four preset station types—My Universe, Familiar Ground, Rabbit Hole, New Horizons—plus `StationConfig(familiarity, discovery, energy)`, scoring weights, candidate/event/profile/overlay/session models. These presets are Ensemble station concepts, **not** a required El UX.
- [`RecommendationScoringEngine.kt`](../base/app/src/main/java/com/music/spotui/youradio/RecommendationScoringEngine.kt) computes explicit taste, artist affinity, familiarity fit, discovery fit, energy fit, and context components. Familiarity is estimated from track/artist/genre/source/profile signals; discovery is related to novelty. Unavailable/unplayable tracks, dislikes, and repeats are handled; artist diversification and a small bounded jitter are used. This is ranking—not random queue construction. Jitter is a tie-breaking/ranking detail, not the familiarity control.
- **Important design gap for El:** current YouRadio uses two independent targets (`familiarity` and `discovery`) rather than one single user-facing dial. A single El slider should map deliberately to those scoring dimensions (or replace them with one coherent novelty target), with regression tests proving both ends change the selected candidates. Do not wire the slider to queue shuffling.
- [`CandidateGenerator.kt`](../base/app/src/main/java/com/music/spotui/youradio/CandidateGenerator.kt) declares a provider seam and generates/deduplicates source-diverse candidates using liked tracks, top tracks/artists, artist tracks, related artists, track radio, genre searches, and new releases. Endpoint failures are captured per source while cancellation propagates. It is a strong extraction candidate, but review all Ensemble-specific station branching and defaults.
- [`EnsembleProviderAdapter.kt`](../base/app/src/main/java/com/music/spotui/youradio/EnsembleProviderAdapter.kt) implements that seam against Ensemble’s API/Spotify integration, with short-lived caches and bounded lookups. It calls Spotify-backed library/top/catalog/recommendation paths and reads cached energy from Zeek metadata. This is not a provider-neutral, offline-capable adapter. Its name and dependency graph signal the extraction boundary.
- [`TasteProfileManager.kt`](../base/app/src/main/java/com/music/spotui/youradio/TasteProfileManager.kt), [`FeedbackProcessor.kt`](../base/app/src/main/java/com/music/spotui/youradio/FeedbackProcessor.kt), and [`ListeningEventTracker.kt`](../base/app/src/main/java/com/music/spotui/youradio/ListeningEventTracker.kt) implement local taste updates, time decay, bounded profile maps, completion/skip/repeat signals, and feedback reversal/scope logic. Early skips are weaker than explicit dislike; skips are not automatically explicit dislikes. Station-scoped and global feedback have different reach.
- [`YouRadioStore.kt`](../base/app/src/main/java/com/music/spotui/youradio/YouRadioStore.kt) stores profile, configs, overlays, feedback, events, and session JSON under app-private `filesDir/youradio/` using safe writes. This is a strong local-first precedent; review migration, bounds/retention, export/delete semantics, and atomicity before reuse.
- [`RadioQueueManager.kt`](../base/app/src/main/java/com/music/spotui/youradio/RadioQueueManager.kt) uses an initial queue target of 18, replenish threshold 6, recent-play tracking, and failure backoff. [`YouRadioController.kt`](../base/app/src/main/java/com/music/spotui/youradio/YouRadioController.kt) owns long-lived session/queue observation, playback event handling, station start/switch, preview, cached-pool rebuild, and refill. Config changes can rerank cached candidates without interrupting current playback; when the pool is insufficient, the controller/provider must fetch more.
- [`YouRadioScreen.kt`](../base/app/src/main/java/com/music/spotui/youradio/YouRadioScreen.kt) exposes four station choices, global/station feedback scope, thumbs actions, and familiarity/discovery/energy sliders. These are verified as the current **Ensemble** interface, not an El product proposal.

### 4.2 Feedback and event provenance

`SongPlayer.kt` calls `YouRadioController.onTrackTransition(...)` when a listened track changes, carrying played duration, track duration, and skip classification; the same transition path also feeds Zeek’s early-skip state. [`ListenHistory.kt`](../base/app/src/main/java/com/music/spotui/data/local/ListenHistory.kt) stores qualifying listening history locally as JSONL (30-second minimum for recap history), while YouRadio also observes shorter listens to learn from skips. Keep these concepts distinct if porting: recommendation learning may need short listens that recap history intentionally omits.

`ZeekFeedbackStore.kt` is separate feedback persistence. El should choose one canonical feedback/taste authority (recommended: the YouRadio-style profile/event model) and adapt any soft sequencing feedback into it. Avoid parallel “radio likes” and “DJ likes” stores that disagree or require duplicated controls.

### 4.3 Zeek — optional coherence assist, not the El selector

Relevant files under `base/app/src/main/java/com/music/spotui/zeek/` and pure-Kotlin `base/automix/src/main/kotlin/app/myspoti/automix/`.

- [`ZeekDiscovery.kt`](../base/app/src/main/java/com/music/spotui/zeek/ZeekDiscovery.kt) supplies Spotify-oriented radio/related artist/album-cut/optional genre discovery and metadata enrichment. This is discovery/network behavior, not local waveform analysis.
- [`ZeekTempo.kt`](../base/app/src/main/java/com/music/spotui/zeek/ZeekTempo.kt) includes catalogue audio-feature/tempo lookup, bounded caches and persistence, and integrations/lookup paths involving Deezer, ReccoBeats, GetSongBPM, and SonoVault. These sources have network, quota, match-quality, and availability constraints. Do not describe their data as inherently on-device or guaranteed.
- [`ZeekPool.kt`](../base/app/src/main/java/com/music/spotui/zeek/ZeekPool.kt) filters/relaxes the DJ candidate pool: avoid already-used artists when alternatives exist; if tempo is enabled, widen the tempo range and only apply a tempo-filtered pool when there are at least six matches, otherwise keep the broader pool. That relaxation is useful, but the Zeek DJ pool still acts before planner scoring. El should go further: BPM/key/energy/mood should normally be **soft features or tie-breakers**, not gates that can starve the discovery pipeline.
- [`DjSetPlanner.kt`](../base/automix/src/main/kotlin/app/myspoti/automix/DjSetPlanner.kt) is a pure-Kotlin mood/set scoring model and is a reference for sequencing concepts, not a drop-in El recommender. Its strictness and full-set assumptions differ from continuous radio.
- Zeek has its own DJ screen, session/set state, feedback, voice and launch surfaces. Ensemble navigation separates Zeek and YouRadio (`MyNavHost.kt`, `Routes.kt`); starting YouRadio deactivates Zeek. This proves the systems are currently distinct, even though they share playback infrastructure. El must deliberately build one product pipeline rather than present these as an already-unified engine.

### 4.4 Playback and local library

- Ensemble shares a `SongPlayer` / local-player integration rather than giving YouRadio a self-contained player. Local tracks are queried through Android MediaStore (`data/local/LocalMusic.kt`) and played through `LocalPlayer.kt`; Spotify tracks use the app API/player host. A standalone El needs a playback abstraction and must choose supported source types; it cannot assume the full Ensemble player shell is a lightweight dependency.
- [`TrackIdentityResolver.kt`](../base/app/src/main/java/com/music/spotui/data/local/TrackIdentityResolver.kt) can resolve a local file to a verified Spotify identity using strict title/artist/edition/duration matching and caches outcomes. The resolver makes a network lookup and is not a requirement for local playback. Do not make local-first radio dependent on successful identity resolution; retain local-only candidates with local identity when unmatched.
- [`LocalAudioMeta.kt`](../base/app/src/main/java/com/music/spotui/data/local/LocalAudioMeta.kt) describes read-only local technical metadata and caches it. [`AutoMix.kt`](../base/app/src/main/java/com/music/spotui/automix/AutoMix.kt) plus `TrackDecoder.kt` decode/analyze audio for beat/key/phrase transitions. This is relatively heavyweight analysis, distinct from reading tags/MediaStore metadata. On-demand waveform decoding is power/CPU intensive; the implementation itself adapts lookahead and thread count for battery/data saver, and notes measured multi-second analysis. Do not include AutoMix’s 4.5 MB ONNX model or analysis stack by default just to provide lightweight soft sequencing hints.
- Existing local track metadata (title, artist, album, duration, MediaStore URI, optional ISRC/technical metadata) can seed an offline profile. Genres, canonical IDs, and tempo/key may be missing. The robust offline baseline must work with partial metadata and never modify user files.

## 5. Proposed El architecture

The following is a **proposal**, not a verified current implementation.

1. **Radio domain core (plain Kotlin, independently testable):** `TrackRef`/candidate identity; `CandidateSource`; explicit user event model; bounded taste profile; familiarity/discovery setting; queue policy; scoring explanation; session state. Keep Android, Compose, Spotify/WebView, and network clients outside this core.
2. **Local data boundary:** MediaStore/library scanner + local metadata cache; local event/profile store; explicit data retention/reset/export policy. Persist the smallest useful state. Treat local signals as the base profile and learn offline. No cloud account should be required to retain taste.
3. **Optional provider adapters:** Define a narrow interface such as `seedCandidates(profile, seed, limit)`, `relatedCandidates(...)`, and `metadata(ids)`. A Spotify adapter is one optional source; it may require sign-in/network and can fail independently. Add other sources only after terms, authentication, licensing, and reliability are reviewed. Provider errors must degrade gracefully to local candidates and cached results.
4. **One candidate pipeline:** gather candidates → normalize identity and source provenance → hard-filter only invalid/unplayable/blocked/duplicate/explicit user-disliked candidates → enrich available metadata without blocking the queue → calculate taste/familiarity/novelty/energy/context → diversify artists and avoid repeats → soft coherence adjustment → score/rank → select next candidates → enqueue. Maintain a minimum viable queue and replenish asynchronously.
5. **Familiarity control:** normalized user preference `f ∈ [0,1]`, presented in plain language such as “Familiar ↔ Discover.” Map `f` to desired familiarity/novelty in scoring (for example, target familiarity `f`, target novelty `1-f`, tuned and tested). Do not generate a random queue or just change provider source proportions. Candidate source can inform a score/context explanation but should not determine the outcome alone. Consider a stable batch/session seed for reproducible ranking; random tie-breaking must remain bounded and independent of slider semantics.
6. **Zeek assist as a plug-in scoring feature:** when known, derive a small bounded coherence bonus/penalty for adjacent-track energy, BPM (including half/double-time handling), key, and mood trajectory. Missing features are neutral. Apply a weight ceiling and cap the sequence penalty so a strong taste/discovery match is not dropped for imperfect technical alignment. No remote feature lookup should be a prerequisite to selecting a track; fetch/cache only as an enhancement. Keep transition rendering/crossfade separate from radio ranking and out of initial MVP unless playback demands it.
7. **Playback adapter:** a single `PlaybackPort` exposes current item, queue/upcoming, enqueue/replace, play/pause/skip, position and track-transition events. Implement a minimal native/local provider first or select a streaming provider deliberately. Keep the radio controller independent from a specific player implementation. Platform notification/media-session behavior is a separate deliverable.
8. **Small UI:** one radio screen, one clear familiarity slider, current/up-next context, skip/like/dislike, and a lightweight “why this track” affordance. Optional advanced energy setting only if research validates it. No station-mode taxonomy, voice studio, sharing cards, full DJ set editor, or broad library manager in the first build.

## 6. Local-first expectations and boundaries

**Proposed goal:** preference profile, listening events, user feedback, local-library metadata, and cache live on device by default; no listening-history upload. Make network use visible/controllable. Online discovery can improve breadth but should not erase offline continuity. State clearly that a truly offline session is limited to the device’s library and locally known metadata.

**Verified caveat:** current YouRadio starts from Spotify liked/top/catalog/recommendation sources in its Ensemble adapter. Local profile storage does not make those sources local. Spotify access and some artist/genre/audio features depend on the account, network, endpoint behavior, and cache state. Keep a strict distinction between “local learning/storage” and “offline discovery.”

**Proposed offline fallback:** with no provider, rank local tracks using local play/skip/like history, artist/album/genre tags where available, simple recency/repeat avoidance, and optional cached technical analysis. Unknown metadata scores neutrally. Do not pretend local files have Spotify IDs or genre labels when they do not.

## 7. Lightweight product/build boundary

**Verified:** the inspected `base/app` is an Android application (Compose, Media3, account/player host integrations and many app features); `:automix` is a JVM Kotlin module and declares ONNX Runtime compile-only while the Android app has ONNX Runtime. The model asset is `base/app/src/main/assets/automix/beat-this-small0-int8.onnx` (about 4.5 MB in this checkout). App build config shows Android compile SDK 37 / min SDK 29 / target SDK 36 and application IDs controlled by build properties. These are current checkout facts, not El requirements.

**Proposed:** begin El as a new small application/module boundary, not by renaming Ensemble’s app ID or deleting features from the existing app. Extract pure radio models/scoring first; give El its own application ID, manifest, dependency graph, UI and playback integration. Reuse code only after GPL/source and attribution compliance is accepted. Avoid pulling in the complete `Graph`, Spotify WebView, AutoMix, Zeek UI, extensions, voice, offline-download manager, and broad app services by default. Measure APK size, startup time, memory, network, and battery against explicit budgets before adding dependencies.

**Open decisions:** Android-only or multiplatform; streaming provider and authentication model; local playback support; minimum Android version; whether to ship no account sign-in, Spotify sign-in, or multiple adapters; notification/background playback requirements; permitted app name/package/branding; release and source publication plan. Confirm module availability and build plugins rather than assuming a pure Kotlin module is enough for a distributable Android app.

## 8. Recommended implementation sequence (future work; not performed)

1. **Decisions and compliance:** settle licensing, attribution/source publication, platform, provider, playback scope, and explicit local-first promise. Record feature exclusions.
2. **Read-only extraction map:** re-open every cited file on the chosen base commit and compare with the current dirty checkout. Identify which logic is generic, which is Ensemble/Spotify/Zeek-specific, and which was modified locally. Do not transplant blindly.
3. **Pure domain MVP:** move/adapt event, profile, candidate, familiarity scoring, deduplication, diversification, reason strings, and queue policies into isolated plain Kotlin code. Add deterministic tests for slider endpoints, feedback scopes, penalties, missing metadata, provider failure, repeat avoidance, and stable ties.
4. **Local persistence + library:** add a bounded versioned store and MediaStore scanner; test no-permission, empty/partial tags, database/file corruption recovery, accountless use, clear/export, and no writes to music files. Build a local-only radio before relying on network sources.
5. **Playback seam and one provider:** implement one source/player integration. Test interruption, queue edits, process recreation, track transition accounting, and background/media-session behavior. Network failure must not destroy a playing queue.
6. **Continuous generation:** asynchronous candidate generation with timeouts, cache limits, backoff, deduplication, recently-played suppression and a floor on selectable candidates. Test rapid skip/config changes and cancellation races.
7. **One-control UX:** expose the familiarity/discovery slider and verify that changing it re-ranks upcoming candidates without interrupting the current track. Add short rationale and feedback. Gather product feedback before expanding settings.
8. **Soft coherence experiment:** add optional cached metadata and bounded adjacent-track scoring behind a feature flag/config. Compare user acceptance and track availability with/without the assist. Missing features neutral; no hard BPM/key rejection. Keep full Zeek behavior in Ensemble untouched.
9. **Release hardening:** measure startup/APK/resource use, battery/network calls, offline behavior, privacy and accessibility; test upgrade migrations; document provider limitations and licensing; publish complete source/notices as required.

## 9. Risks, gaps, and verification checklist

- **Unification risk:** current Ensemble has two engines, two state models, separate screens and feedback stores. Reusing both end-to-end would preserve the split rather than deliver El.
- **Over-filtering risk:** Zeek’s artist/tempo pool prefilters candidates. Make coherence a soft, bounded influence so discovery stays alive.
- **Familiarity semantics risk:** current scoring has two configuration values and source/context weights. Design and unit-test the one-slider mapping; do not assume setting only one field yields intuitive outcomes.
- **Identity risk:** local file ↔ streaming identity matching is not guaranteed; strict matching deliberately avoids weak title-only matches. Support unresolved local candidates.
- **Metadata/network risk:** Spotify catalog, related artists, genres and third-party tempo services may be unavailable, rate-limited or return mismatched data. Cache with expiry and provenance; neutral-score missing values.
- **Power/size risk:** AutoMix analysis decodes audio and loads an ONNX model; not equivalent to cheap metadata lookup. Keep out of initial lightweight scope unless measured product value justifies it.
- **Persistence/privacy risk:** local JSON/profile state needs versioning, bounded growth, account isolation policy where applicable, corruption handling, user reset/export, and clear disclosure. The current event/history stores have different eligibility thresholds/roles.
- **Standalone build risk:** Ensemble’s source uses many app singletons and Android-specific adapters. A module compile does not prove a clean standalone app. Draw a dependency graph and build a new minimal app shell before migrating more code.
- **Repository-state risk:** this research occurred on a pre-modified worktree. Check status/diff and exact base revisions before attributing behavior to a branch or upstream. Do not reset/stash or otherwise disturb pre-existing work.
- **Open product gaps:** no El code, package, UI, provider policy, playlist/seed experience, cross-device sync, onboarding, release plan, or validated lightweight budget exists in this inspected scope. No evidence reviewed here establishes ranking quality with real-user telemetry or offline discovery quality.

## 10. Source map for the next agent

| Area | Primary source paths |
|---|---|
| Product context, origin, license | `README.md`, `FORK.md`, `LICENSE`, `AGENTS.md` |
| YouRadio models & scoring | `base/app/src/main/java/com/music/spotui/youradio/YouRadioModels.kt`, `base/app/src/main/java/com/music/spotui/youradio/RecommendationScoringEngine.kt`, `base/app/src/main/java/com/music/spotui/youradio/StationManager.kt` |
| Generation and provider coupling | `base/app/src/main/java/com/music/spotui/youradio/CandidateGenerator.kt`, `base/app/src/main/java/com/music/spotui/youradio/EnsembleProviderAdapter.kt` |
| Taste, feedback, persistence | `base/app/src/main/java/com/music/spotui/youradio/TasteProfileManager.kt`, `base/app/src/main/java/com/music/spotui/youradio/FeedbackProcessor.kt`, `base/app/src/main/java/com/music/spotui/youradio/ListeningEventTracker.kt`, `base/app/src/main/java/com/music/spotui/youradio/YouRadioStore.kt` |
| Queue/controller/UI | `base/app/src/main/java/com/music/spotui/youradio/RadioQueueManager.kt`, `base/app/src/main/java/com/music/spotui/youradio/YouRadioController.kt`, `base/app/src/main/java/com/music/spotui/youradio/YouRadioScreen.kt` |
| Event source / shared playback | `base/app/src/main/java/com/music/spotui/di/SongPlayer.kt`, `base/app/src/main/java/com/music/spotui/di/LocalPlayer.kt`, `base/app/src/main/java/com/music/spotui/data/local/ListenHistory.kt` |
| Local library/identity | `base/app/src/main/java/com/music/spotui/data/local/LocalMusic.kt`, `base/app/src/main/java/com/music/spotui/data/local/LocalAudioMeta.kt`, `base/app/src/main/java/com/music/spotui/data/local/TrackIdentityResolver.kt` |
| Zeek discover/metadata/pool | `base/app/src/main/java/com/music/spotui/zeek/ZeekDiscovery.kt`, `base/app/src/main/java/com/music/spotui/zeek/ZeekTempo.kt`, `base/app/src/main/java/com/music/spotui/zeek/ZeekPool.kt`, `base/app/src/main/java/com/music/spotui/zeek/ZeekFeedbackStore.kt`, `base/app/src/main/java/com/music/spotui/zeek/ZeekSetActions.kt` |
| Planner/analysis | `base/automix/src/main/kotlin/app/myspoti/automix/DjSetPlanner.kt`, `base/app/src/main/java/com/music/spotui/automix/AutoMix.kt`, `base/app/src/main/java/com/music/spotui/automix/TrackDecoder.kt` |
| Separation evidence | `base/app/src/main/java/com/music/spotui/ui/navigation/Routes.kt`, `base/app/src/main/java/com/music/spotui/ui/navigation/MyNavHost.kt`, `base/app/src/main/java/app/myspoti/MyspotiApplication.kt`, `base/app/build.gradle.kts`, `base/automix/build.gradle.kts`, `base/settings.gradle.kts` |
| Existing tests to inspect/extend | `base/app/src/test/java/com/music/spotui/youradio/YouRadioEngineTest.kt`, `base/app/src/test/java/com/music/spotui/youradio/YouRadioLocalFeedbackTest.kt`; `base/app/src/test/java/com/music/spotui/zeek/ZeekPoolTest.kt`; `base/automix/src/test/kotlin/app/myspoti/automix/DjSetPlannerTest.kt` |

**Test caveat:** these tests demonstrate selected helper behavior, not full product acceptance, build extraction success, or compatibility with a future El app. Run focused tests only after selecting a clean implementation base and preserving the existing branch/worktree state.
