# Zeek voice, lyrics, and album-aware sessions

## Zeek Voice

Voice volume is persisted as a linear 0–150% gain and can be changed while speech is playing. Compressed TTS audio is decoded in bounded buffers and multiplied in PCM; raw PCM follows the same path. Above unity, a soft knee rolls peaks toward full scale instead of hard clipping. This is a peak-safety limiter, not loudness normalization: already-quiet recordings may still sound quiet, and speakers/headphones can distort if their own output is driven too hard. Cancellation and playback failure restore the music-duck multiplier through a non-cancellable smooth return; it composes with the player’s current user gain, sleep fade, and transition gain so those controls remain authoritative.

## Lyrics presentation and sources

The resolver retains the existing provider order and fallback behavior: Spotify color lyrics, word-timed catalogues when requested (AMLL, BetterLyrics, LyricsPlus, lrc.red, Kugou, NetEase), LRCLIB line-synced/plain fallback, optional NetEase/Genius sources, and installed lyric extensions. Users can enable extra sources, choose word- or line-sync priority, and manually try an individual source. Existing timeout, response-health, deduplication, match validation, cache, and rate-limit handling remain in place. Providers that require a user credential continue to use the existing device-local preference flow; no provider credential is bundled.

Lyrics settings now include an optional imported font, independent line spacing, and active-line bounce intensity/duration/easing. Fonts are copied from the system document picker into private app storage, limited to 12 MiB, checked for TTF/OTF signatures and Android Typeface parsing, and replaced/deleted as a single active file. The imported face affects lyrics only; “Default” restores the normal look. Bounce defaults off, respects the system reduce-motion preference, and uses graphics-layer scaling so it does not remeasure the lyric list each frame.

## Album reference and DJ selection

A Spotify album can be searched for or provided as a Spotify album URL/URI. Zeek stores its ordered track metadata locally. In **Primary reference** mode, a few following album cuts are eligible and the ordered track-level sonic arc is weighted strongly; later picks can come from outside the release. In **Discovery reference** mode, release tracks are not inserted as picks and their arc is a softer guide for finding outside tracks. Cached/keyless ReccoBeats descriptors are prefetched in one bounded batch when enabled; known tempo, energy, Camelot key, danceability, valence, acousticness, instrumentalness, speechiness, loudness, artist IDs, and genres are compared only when both sides provide them. A sparse match is shrunk toward neutral rather than treated as a mismatch. Existing feedback, session energy, familiarity/discovery, repetition controls, and queue behavior remain in the ranker.

Album fit is a reproducible heuristic, not a promise of a specific sound: the catalogues can omit features, some album tracks may be unavailable in Spotify discovery, and metadata agreement cannot replace listening. In those cases Zeek uses the descriptors it has and the normal DJ ranker; it does not invent missing audio features.

## Automix audit

The existing local player already models preparation, ready/preroll, mixing, and restoration separately, validates the target queue item before takeover, replans a prepared deck after seeks/queue movement, and has focused preparation, crossfade-ramp, and queue-order tests. This feature change does not replace that playback state machine or alter manual queue semantics. The speech-duck lifecycle was tightened because it had a concrete restoration defect: cancellation/stop could issue an immediate unity callback while the playback coroutine was still unwinding, and restore ramps assumed the duck had reached its nominal level. The coroutine now owns a state-based smooth restore from its actual last requested duck gain. No generic Automix state rewrite was made without a reproduced queue/transition failure.
