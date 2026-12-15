## A community fork of Revera

# Your music. Your flow.

**Ensemble is an independent community fork and mod of Revera, reshaped into a flexible Android player for your Spotify library.** Browse your music, manage playlists, explore lyrics, and shape what plays next. With **Zeek DJ**, guide a live queue using feedback and mood controls.

*Ensemble is not affiliated with or endorsed by Revera or Spotify.*

<p align="center">
  <img src="docs/images/ensemble-hero-banner.jpg" alt="Ensemble frosted glass circle-and-wave emblem on matte obsidian grooves" width="100%">
</p>

## Highlights

### Zeek DJ
<p align="center">
  <img src="docs/images/zeek-dj-visual.jpg" alt="Abstract translucent wave ribbons flowing from deep plum to coral-rose and amber, representing Zeek DJ mood arcs" width="100%">
</p>
Guide a live queue of up to 8 upcoming tracks directly inside Ensemble (`base/app/src/main/java/com/music/spotui/zeek/` and `base/automix/src/main/kotlin/app/myspoti/automix/DjSetPlanner.kt`):
- **Six mood modes** — `Chill`, `Workout`, `Ascend`, `Descend`, `Night drive`, and `Party`, using smoothstep energy and BPM progression curves.
- **On-device feedback** — Like or dislike recommendations to bias tracks, artists, and genres locally in `zeek_local_preferences` (bounded ID sets, never uploaded by the feedback store).
- **Mix it up & live replenishment** — Rotates through related artists while avoiding recently surfaced songs and keeps upcoming tracks stocked.
- **Optional offline voice** — Short DJ commentary via Android's installed device speech voices, configurable by voice and speaking rate.
- **Playback note** — AutoMix transitions apply to supported local and extension audio. Zeek's Spotify picks cannot be AutoMixed and use the normal Spotify handoff.

### Library, lyrics & customization
<p align="center">
  <img src="docs/images/ensemble-audio-visual.jpg" alt="Two smoked-glass vinyl discs lit in coral-rose and emerald green bridged by glowing crossfade threads" width="100%">
</p>
- **Two looks** — Switch between **Immersive** (ported from [BitChord](https://github.com/kushagrasinghx/BitChord)) and **Classic** in Settings.
- **Spotify library & playback** — Home, Search, Browse, New releases, Library folders, artists, albums, playlists, podcasts & audiobooks, Spotify Connect, Jam, and Android Auto. Sign in directly on Spotify's login page.
- **Synced lyrics & meanings** — Word-by-word or line-by-line synced lyrics with translation, adjustable text size and pastel tint, plus song meanings and line annotations from Genius.
- **Dynamic playlists & queue** — Create, edit, sort, and collaborate on playlists; search upcoming tracks, filter by mood/genre, launch Surprise Me mixes, drag to reorder, or save your queue as a Spotify playlist.
- **AutoMix** — Pure Kotlin beat/downbeat analysis (`base/automix`) with Beat This! small0 (int8 ONNX on ONNX Runtime), Camelot harmonic matching, and dual-deck EQ/fader transitions for supported local and extension audio. See [`docs/automix/README.md`](docs/automix/README.md).
- **Sandboxed extensions** — Load third-party scripts in a Rhino sandbox for audio, downloads, lyrics, or Home sections, with upfront permission review and user-ordered sources. See [`docs/extensions/GUIDE.md`](docs/extensions/GUIDE.md) and [`docs/extensions/API.md`](docs/extensions/API.md).
- **Audio & devices** — 10-band equalizer, playback speed, per-output audio profiles (USB DAC, wired, Bluetooth, speaker), Stats for Nerds, optional Live Radio (Radio Browser), plus Android TV and Wear OS modules.

## Screenshots

Screenshots preserved from the project snapshot (`docs/screenshots/`); UI labels may reflect upstream languages.

**Immersive**

| Home | Player |
|:---:|:---:|
| <img src="docs/screenshots/immersive-home.jpg" width="220" alt="Immersive home"> | <img src="docs/screenshots/immersive-player.jpg" width="220" alt="Immersive player"> |

**Classic**

| Home | Player | Artist | Album |
|:---:|:---:|:---:|:---:|
| <img src="docs/screenshots/home.jpg" width="200" alt="Classic home"> | <img src="docs/screenshots/player.jpg" width="200" alt="Classic player"> | <img src="docs/screenshots/artist.jpg" width="200" alt="Classic artist"> | <img src="docs/screenshots/album.jpg" width="200" alt="Classic album"> |

## Landing Page

A static landing page showcasing Ensemble and an interactive Zeek DJ vibe curve preview lives in [`site/`](site/) — including a side-by-side **Now vs. Proposed Zeek DJ UI demo** at [`site/dj-demo.html`](site/dj-demo.html) (pure HTML, CSS, vanilla JS, self-hosted Manrope & Inter variable fonts, zero external CDN dependencies):

```sh
python3 -m http.server -d site 4173
```

## Source Snapshot

Imported from `Ensemble-source-91408e4c.zip` — portable source snapshot of `phronesis404-ai/revera-mod` (branch `arena/68f69b03-revera-mod`, commit `91408e4c8e515da16df3e4feed1a2f1546140c67`, archive SHA-256 `affb145c4f7d78313e4fe2a58131a5d9de15e9f7fc17f12a8999c40263cc5f8c`). Includes the Zeek DJ queue replacement update (`SongPlayer.kt` & `ZeekViewModel.kt`).

- Export notes: [`README.export.md`](README.export.md)
- Upstream Revera README: [`README.upstream.md`](README.upstream.md)
- File inventory & checksums: [`EXPORT_INVENTORY.txt`](EXPORT_INVENTORY.txt), [`SHA256SUMS.txt`](SHA256SUMS.txt)
- Changelog: [`CHANGELOG.md`](CHANGELOG.md) (latest entry `1.0.12-beta.1`; `base/app/build.gradle.kts` default `versionName` is `1.0.14`)

## Build & Test

### Prerequisites
- JDK 17+
- Android SDK with platform/build tools for `compileSdk 37` (`minSdk 29`, `targetSdk 36`)
- Optional to rebuild native Rust transport (`base/audio-transport-rust`): Android NDK (`28.0.13004108` default, override via `ANDROID_NDK_HOME`) and Rust targets `aarch64-linux-android` and `armv7-linux-androideabi`

Prebuilt ARM libraries are checked in under `base/engine-android/src/main/jniLibs/`.

```sh
cd base
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

On Windows, use `gradlew.bat`.

### Key build metadata
- **Application IDs** (`base/app/build.gradle.kts`): `app.ensemble.dev` (standard) and `app.ensemble.automixlab` (`-PautomixLab`)
- **ABIs**: `arm64-v8a` (`ARMv8`), `armeabi-v7a` (`ARMv7`), universal, and TV APK outputs
- **Configuration**: `.env.example` is reference-only; Gradle does not load it automatically. Do not commit real keystores or credentials.
- **CI & Updates**: `.github/workflows/android.yml` builds, runs unit tests, and verifies `app.ensemble.dev` package IDs. `.github/workflows/nightly.yml` builds and publishes pre-release nightly debug APKs (`Ensemble-Nightly-1.0.15-nightly.<N>-*.apk`). In-app updates (`UpdateChecker.kt`, `UPDATE_BASE_URL`, `PROJECT_URL`) now point directly to GitHub Releases on `phronesis404-ai/Ensemble` instead of Revera/Forgejo.

## Project Modules (`base/`)

| Module | Role |
|---|---|
| `:app` | Compose UI (Classic & Immersive), Zeek DJ screens/replenisher, Android TV UI |
| `:automix` | Pure Kotlin song analysis, `DjSetPlanner` / `DjVibe` mood curves, cue planning |
| `:api` | Shared Kotlin contracts and models |
| `:api-spotify` | Spotify Web Player API, GraphQL ops, library/playlist mappers, Jam, listen sync |
| `:api-ytmusic` | YouTube Music provider integration |
| `:api-web` | Web page bridge and listen sync helpers |
| `:host-android` | Hidden WebView host, playback service, media session, Android Auto |
| `:host-cdp` | Desktop Chrome CDP harness for live API testing |
| `:engine` / `:engine-android` | Native audio engine & checked-in ARM Rust transport libraries |
| `:extensions` / `:extensions-cli` | Rhino extension sandbox and desktop test runner |
| `:catalog` | Multi-provider metadata search and signed script updates |
| `:wear` | Wear OS companion module |
| `:pass` | Local-network QR setup transfer |

## Privacy & Disclaimers

- **No built-in download source & no DRM circumvention**: offline audio requires a user-installed download-source extension.
- **External services**: uses Spotify, plus lyrics providers, Genius, translation, YouTube Music, and Radio Browser when enabled.
- **Terms warning**: no ad is ever marked as heard; blocking ads goes against Spotify's Terms of Use and may put accounts at risk.
- **Affiliation**: *Ensemble is not affiliated with or endorsed by Revera or Spotify.* Spotify is a trademark of Spotify AB.

## Credits & License

Licensed under **GPL-3.0** — see [`LICENSE`](LICENSE), [`FORK.md`](FORK.md), and [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

Fork lineage: [Myspoti](https://github.com/kota-zo/myspoti) → [Orpheon](https://github.com/kota-zo/Orpheon) → [Revera](https://github.com/caruno-git/Revera) → **Ensemble**.

Also built with [BitChord](https://github.com/kushagrasinghx/BitChord) (Immersive look & equalizer, GPL-3.0+), [Spotui](https://github.com/Spotui/Spotui) / [Metrolist](https://github.com/MetrolistGroup/Metrolist) (GPL-3.0), [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0), [Reorderable](https://github.com/Calvin-LL/Reorderable) (Apache-2.0), Beat This! (MIT), and the Inter & Manrope fonts (SIL OFL 1.1, `base/licenses/`).
