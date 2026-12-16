/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.math.min

/**
 * Single serialized speech playback lane with smooth music ducking/restoration and transient
 * audio focus. Guarantees voice lines never overlap or destabilize main music playback.
 */
class VoiceAudioOutput(
    context: Context,
    private val duckCallback: (Float) -> Unit = {},
) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val playMutex = Mutex()
    @Volatile private var activeTrack: AudioTrack? = null
    private val activeMediaPlayer = AtomicReference<MediaPlayer?>(null)
    @Volatile private var stopRequested = false

    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener { /* ducking is transient; music resumes on abandon */ }
        .build()

    /** Holds ducking and audio focus around a platform TTS call or custom playback lambda. */
    suspend fun withDucking(block: suspend () -> Unit) = playMutex.withLock {
        stopRequested = false
        requestFocus()
        rampGain(from = 1.0f, to = DUCK_LEVEL, durationMs = DUCK_DOWN_MS)
        try {
            block()
        } finally {
            rampGain(from = DUCK_LEVEL, to = 1.0f, durationMs = DUCK_UP_MS)
            abandonFocus()
        }
    }

    /** Plays floating-point mono PCM through a streaming AudioTrack without blocking the UI thread. */
    suspend fun playPcm(samples: FloatArray, sampleRate: Int) = playMutex.withLock {
        if (samples.isEmpty() || sampleRate <= 0) return@withLock
        stopRequested = false
        requestFocus()
        rampGain(from = 1.0f, to = DUCK_LEVEL, durationMs = DUCK_DOWN_MS)
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
            ).coerceAtLeast(4096)
            track = AudioTrack.Builder()
                .setAudioAttributes(speechAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            activeTrack = track
            track.play()
            val chunkSize = 2048
            var offset = 0
            while (offset < samples.size && !stopRequested) {
                currentCoroutineContext().ensureActive()
                val count = min(chunkSize, samples.size - offset)
                val written = track.write(samples, offset, count, AudioTrack.WRITE_BLOCKING)
                if (written <= 0) break
                offset += written
            }
            if (!stopRequested) {
                delay(120L)
            }
        } finally {
            activeTrack = null
            runCatching {
                track?.pause()
                track?.flush()
                track?.release()
            }
            rampGain(from = DUCK_LEVEL, to = 1.0f, durationMs = DUCK_UP_MS)
            abandonFocus()
        }
    }

    /**
     * Plays a cached audio file (`mp3`, `ogg`/`opus`, `wav`, or raw 24 kHz mono 16-bit LE `pcm`)
     * with smooth music ducking. Does not delete [file] — cache lifetime is owned by [TtsAudioCache].
     */
    suspend fun playAudioFile(file: File, format: String): Result<Unit> = playMutex.withLock {
        if (!file.exists() || file.length() <= 0L) {
            return@withLock Result.failure(IllegalArgumentException("Audio file is missing or empty."))
        }
        stopRequested = false
        requestFocus()
        rampGain(from = 1.0f, to = DUCK_LEVEL, durationMs = DUCK_DOWN_MS)
        try {
            if (format.equals("pcm", ignoreCase = true)) {
                playPcm16FileLocked(file, sampleRate = 24_000)
            } else {
                playMediaFileLocked(file)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            rampGain(from = DUCK_LEVEL, to = 1.0f, durationMs = DUCK_UP_MS)
            abandonFocus()
        }
    }

    private suspend fun playMediaFileLocked(file: File): Result<Unit> =
        withContext(Dispatchers.Main.immediate) {
            suspendCancellableCoroutine { cont ->
                val player = MediaPlayer()
                activeMediaPlayer.set(player)

                fun cleanup() {
                    if (activeMediaPlayer.compareAndSet(player, null)) {
                        runOnMain {
                            runCatching {
                                if (player.isPlaying) player.stop()
                            }
                            runCatching { player.reset() }
                            runCatching { player.release() }
                        }
                    }
                }

                player.setAudioAttributes(speechAttributes)
                player.setOnPreparedListener { mp ->
                    if (stopRequested || !cont.isActive) {
                        cleanup()
                        if (cont.isActive) cont.resume(Result.success(Unit))
                        return@setOnPreparedListener
                    }
                    runCatching { mp.start() }.onFailure { err ->
                        cleanup()
                        if (cont.isActive) cont.resume(Result.failure(err))
                    }
                }
                player.setOnCompletionListener {
                    cleanup()
                    if (cont.isActive) cont.resume(Result.success(Unit))
                }
                player.setOnErrorListener { _, what, extra ->
                    cleanup()
                    if (cont.isActive) {
                        cont.resume(Result.failure(IllegalStateException("Audio playback failed ($what/$extra).")))
                    }
                    true
                }
                cont.invokeOnCancellation {
                    stopRequested = true
                    cleanup()
                }
                try {
                    player.setDataSource(file.absolutePath)
                    player.prepareAsync()
                } catch (t: Throwable) {
                    cleanup()
                    if (cont.isActive) cont.resume(Result.failure(t))
                }
            }
        }

    /** Streams raw 16-bit LE mono PCM from disk in 8 KB chunks without allocating the whole file. */
    private suspend fun playPcm16FileLocked(file: File, sampleRate: Int): Result<Unit> = withContext(Dispatchers.IO) {
        var track: AudioTrack? = null
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)
            track = AudioTrack.Builder()
                .setAudioAttributes(speechAttributes)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            activeTrack = track
            track.play()
            FileInputStream(file).use { input ->
                val buf = ByteArray(8192)
                while (!stopRequested) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buf)
                    if (read <= 0) break
                    val evenBytes = read and 1.inv()
                    if (evenBytes <= 0) break
                    val written = track.write(buf, 0, evenBytes, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                }
            }
            if (!stopRequested) {
                delay(120L)
            }
            Result.success(Unit)
        } finally {
            activeTrack = null
            runCatching {
                track?.pause()
                track?.flush()
                track?.release()
            }
        }
    }

    fun stop() {
        stopRequested = true
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
        }
        val mp = activeMediaPlayer.getAndSet(null)
        if (mp != null) {
            runOnMain {
                runCatching {
                    if (mp.isPlaying) mp.stop()
                }
                runCatching { mp.reset() }
                runCatching { mp.release() }
            }
        }
        runCatching { duckCallback(1.0f) }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private suspend fun rampGain(from: Float, to: Float, durationMs: Long) {
        val steps = 6
        val stepDelay = (durationMs / steps).coerceAtLeast(16L)
        for (i in 1..steps) {
            val t = i.toFloat() / steps.toFloat()
            runCatching { duckCallback(from + (to - from) * t) }
            delay(stepDelay)
        }
    }

    private fun requestFocus() {
        runCatching { audioManager?.requestAudioFocus(focusRequest) }
    }

    private fun abandonFocus() {
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
    }

    companion object {
        const val DUCK_LEVEL = 0.25f
        private const val DUCK_DOWN_MS = 160L
        private const val DUCK_UP_MS = 280L
    }
}
