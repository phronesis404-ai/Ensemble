/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single serialized speech playback lane with smooth music ducking/restoration and transient
 * audio focus. Guarantees voice lines never overlap or destabilize main music playback.
 */
class VoiceAudioOutput(
    context: Context,
    private val duckCallback: (Float) -> Unit = {},
    private val shouldRequestAudioFocus: () -> Boolean = { true },
    private val volumeProvider: () -> Float = { 1.0f },
) {
    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val playMutex = Mutex()
    @Volatile private var activeTrack: AudioTrack? = null
    @Volatile private var stopRequested = false
    @Volatile private var liveVolumeOverride: Float? = null
    @Volatile private var currentDuckGain = 1f
    private val focusHeld = AtomicBoolean(false)

    /** The digital gain is read for each decoded buffer, so a slider change affects speech in progress. */
    fun setVolume(volume: Float) {
        liveVolumeOverride = volume.coerceIn(0f, MAX_VOICE_GAIN)
    }

    private fun currentVolume(): Float =
        (liveVolumeOverride ?: runCatching { volumeProvider() }.getOrDefault(1.0f)).coerceIn(0f, MAX_VOICE_GAIN)

    // USAGE_MEDIA keeps device EQ active instead of dropping it like navigation guidance streams can.
    private val speechAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(speechAttributes)
        .setWillPauseWhenDucked(false)
        .setOnAudioFocusChangeListener { /* ducking is transient; music resumes on abandon */ }
        .build()

    /**
     * Plays a cached audio file (`mp3`, `ogg`/`opus`, `wav`, or raw 24 kHz mono 16-bit LE `pcm`)
     * with smooth music ducking. Does not delete [file] — cache lifetime is owned by [TtsAudioCache].
     */
    suspend fun playAudioFile(file: File, format: String): Result<Unit> = playMutex.withLock {
        if (!file.exists() || file.length() <= 0L) {
            return@withLock Result.failure(IllegalArgumentException("Audio file is missing or empty."))
        }
        stopRequested = false
        liveVolumeOverride = null
        val requestedFocus = requestFocusIfNeeded()
        try {
            rampGain(from = currentDuckGain, to = DUCK_LEVEL, durationMs = DUCK_DOWN_MS)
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
            withContext(NonCancellable) {
                try {
                    // Restore the unducked factor smoothly even when playback is cancelled or fails.
                    rampGain(from = currentDuckGain, to = 1.0f, durationMs = DUCK_UP_MS)
                } finally {
                    if (requestedFocus) abandonFocus()
                }
            }
        }
    }

    /** Decodes compressed speech a buffer at a time so gain above 100% is real, not UI-only. */
    private suspend fun playMediaFileLocked(file: File): Result<Unit> = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var track: AudioTrack? = null
        var channels = 1
        var sampleRate = 24_000
        try {
            extractor.setDataSource(file.absolutePath)
            val audioIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalArgumentException("No audio stream in speech file.")
            val inputFormat = extractor.getTrackFormat(audioIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: error("Missing audio MIME type.")
            extractor.selectTrack(audioIndex)
            if (mime == "audio/raw") {
                channels = inputFormat.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceIn(1, 2)
                sampleRate = inputFormat.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, 24_000).coerceIn(8_000, 192_000)
                val encoding = if (android.os.Build.VERSION.SDK_INT >= 24) inputFormat.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) else AudioFormat.ENCODING_PCM_16BIT
                require(encoding == AudioFormat.ENCODING_PCM_16BIT || encoding == AudioFormat.ENCODING_PCM_FLOAT) { "Unsupported WAV PCM format." }
                val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val minBuffer = AudioTrack.getMinBufferSize(sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(sampleRate * channels * 2 / 5)
                track = AudioTrack.Builder().setAudioAttributes(speechAttributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(minBuffer).setTransferMode(AudioTrack.MODE_STREAM).build().also { activeTrack = it; it.play() }
                val encoded = ByteBuffer.allocateDirect(16 * 1024).order(ByteOrder.LITTLE_ENDIAN)
                var frames = 0L
                while (!stopRequested) {
                    currentCoroutineContext().ensureActive()
                    encoded.clear()
                    val size = extractor.readSampleData(encoded, 0)
                    if (size <= 0) break
                    encoded.position(0); encoded.limit(size)
                    val pcm = decodeToPcm16(encoded.slice().order(ByteOrder.LITTLE_ENDIAN), encoding, currentVolume())
                    var offset = 0
                    while (offset < pcm.size && !stopRequested) {
                        val written = track.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) throw IllegalStateException("Speech audio output stopped ($written).")
                        offset += written
                    }
                    frames += pcm.size / (channels * 2)
                    extractor.advance()
                }
                val rawSink = track ?: error("Audio output unavailable.")
                while (!stopRequested && (rawSink.playbackHeadPosition.toLong() and 0xffffffffL) < frames) {
                    currentCoroutineContext().ensureActive(); delay(12L)
                }
                return@withContext Result.success(Unit)
            }
            val codec = MediaCodec.createDecoderByType(mime)
            decoder = codec
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var framesWritten = 0L
            channels = inputFormat.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, 1).coerceIn(1, 2)
            sampleRate = inputFormat.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, 24_000).coerceIn(8_000, 192_000)
            var outputEncoding = AudioFormat.ENCODING_PCM_16BIT

            fun createTrack() {
                if (track != null) return
                val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, outputEncoding)
                    .coerceAtLeast(sampleRate * channels * 2 / 5)
                track = AudioTrack.Builder()
                    .setAudioAttributes(speechAttributes)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(channelMask).setEncoding(outputEncoding).build())
                    .setBufferSizeInBytes(minBuffer)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build().also { activeTrack = it; it.play() }
            }

            while (!outputDone && !stopRequested) {
                currentCoroutineContext().ensureActive()
                if (!inputDone) {
                    val inputIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val input = codec.getInputBuffer(inputIndex) ?: error("Decoder input buffer unavailable.")
                        val size = extractor.readSampleData(input, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inputIndex, 0, size, extractor.sampleTime.coerceAtLeast(0L), 0)
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val format = codec.outputFormat
                        channels = format.getIntegerOr(MediaFormat.KEY_CHANNEL_COUNT, channels).coerceIn(1, 2)
                        sampleRate = format.getIntegerOr(MediaFormat.KEY_SAMPLE_RATE, sampleRate).coerceIn(8_000, 192_000)
                        outputEncoding = if (android.os.Build.VERSION.SDK_INT >= 24) {
                            format.getIntegerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        } else AudioFormat.ENCODING_PCM_16BIT
                        if (outputEncoding != AudioFormat.ENCODING_PCM_16BIT && outputEncoding != AudioFormat.ENCODING_PCM_FLOAT) {
                            throw IllegalArgumentException("Unsupported decoded speech PCM format.")
                        }
                        // Decoder output may announce its format only after the track was lazily created.
                        track?.let { it.pause(); it.flush(); it.release(); activeTrack = null; track = null }
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outputIndex >= 0) {
                        val output = codec.getOutputBuffer(outputIndex) ?: error("Decoder output buffer unavailable.")
                        if (info.size > 0) {
                            output.position(info.offset)
                            output.limit(info.offset + info.size)
                            val pcm = decodeToPcm16(output.slice().order(ByteOrder.LITTLE_ENDIAN), outputEncoding, currentVolume())
                            createTrack()
                            val sink = track ?: error("Audio output unavailable.")
                            var offset = 0
                            while (offset < pcm.size && !stopRequested) {
                                currentCoroutineContext().ensureActive()
                                val count = sink.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                                if (count <= 0) throw IllegalStateException("Speech audio output stopped ($count).")
                                offset += count
                            }
                            framesWritten += pcm.size / (channels * 2)
                        }
                        outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        codec.releaseOutputBuffer(outputIndex, false)
                    }
                }
            }
            if (!stopRequested) {
                createTrack()
                val sink = track ?: error("Audio output unavailable.")
                while (!stopRequested && (sink.playbackHeadPosition.toLong() and 0xffffffffL) < framesWritten) {
                    currentCoroutineContext().ensureActive()
                    delay(12L)
                }
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.failure(failure)
        } finally {
            activeTrack = null
            runCatching { track?.pause(); track?.flush(); track?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun decodeToPcm16(buffer: ByteBuffer, encoding: Int, gain: Float): ByteArray {
        val sampleBytes = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) 4 else 2
        val count = buffer.remaining() / sampleBytes
        val out = ByteArray(count * 2)
        for (i in 0 until count) {
            val sample = if (sampleBytes == 2) buffer.short / 32768f else buffer.float
            val value = (SpeechPcmGain.softClip(sample, gain) * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = value.toByte()
            out[i * 2 + 1] = (value shr 8).toByte()
        }
        return out
    }

    private fun MediaFormat.getIntegerOr(key: String, fallback: Int): Int =
        if (containsKey(key)) getInteger(key) else fallback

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
            // Gain is applied sample-by-sample below; AudioTrack's hardware volume is limited to unity.
            track.setVolume(1f)
            track.play()
            FileInputStream(file).use { input ->
                val buf = ByteArray(8192)
                var carry = -1
                while (!stopRequested) {
                    currentCoroutineContext().ensureActive()
                    val offset = if (carry >= 0) {
                        buf[0] = carry.toByte()
                        carry = -1
                        1
                    } else 0
                    val read = input.read(buf, offset, buf.size - offset)
                    if (read <= 0) break
                    val total = offset + read
                    val evenBytes = total and 1.inv()
                    if (total != evenBytes) {
                        carry = buf[total - 1].toInt() and 0xFF
                    }
                    if (evenBytes <= 0) continue
                    SpeechPcmGain.applyPcm16(buf, 0, evenBytes, currentVolume())
                    var writtenOffset = 0
                    while (writtenOffset < evenBytes && !stopRequested) {
                        val written = track.write(buf, writtenOffset, evenBytes - writtenOffset, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) throw IllegalStateException("Speech audio output stopped ($written).")
                        writtenOffset += written
                    }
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
        // The active playback's NonCancellable finally owns the smooth duck restoration. If stop
        // arrives between requests, this direct reset is harmless and avoids a stale duck factor.
        if (!playMutex.isLocked) runCatching { duckCallback(1.0f); currentDuckGain = 1.0f }
        abandonFocus()
    }

    private suspend fun rampGain(from: Float, to: Float, durationMs: Long) {
        val steps = 6
        val stepDelay = (durationMs / steps).coerceAtLeast(16L)
        for (i in 1..steps) {
            val t0 = i.toFloat() / steps.toFloat()
            val t = t0 * t0 * (3f - 2f * t0)
            val gain = from + (to - from) * t
            runCatching { duckCallback(gain) }
            currentDuckGain = gain
            delay(stepDelay)
        }
    }

    private fun requestFocusIfNeeded(): Boolean {
        if (!runCatching { shouldRequestAudioFocus() }.getOrDefault(true)) return false
        val am = audioManager ?: return false
        val ok = runCatching { am.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
            .getOrDefault(false)
        if (ok) focusHeld.set(true)
        return ok
    }

    private fun abandonFocus() {
        if (!focusHeld.compareAndSet(true, false)) return
        runCatching { audioManager?.abandonAudioFocusRequest(focusRequest) }
    }

    companion object {
        const val MAX_VOICE_GAIN = 1.5f
        const val DUCK_LEVEL = 0.25f
        private const val CODEC_TIMEOUT_US = 10_000L
        private const val DUCK_DOWN_MS = 160L
        private const val DUCK_UP_MS = 280L
    }
}
