/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Local reference-voice recording, silence trimming, WAV import, and preview playback for
 * custom voice profiles. All audio stays strictly on-device.
 */
class AudioSampleRecorder(
    context: Context,
    private val audioOutput: VoiceAudioOutput,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tempDir = File(appContext.filesDir, "zeek-voice/recordings").apply { mkdirs() }

    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    private val _draftWav = MutableStateFlow<File?>(null)
    val draftWav: StateFlow<File?> = _draftWav.asStateFlow()

    private var recordJob: Job? = null
    @Volatile private var activeRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun startRecording(maxDurationMs: Long = MAX_RECORD_MS): Boolean {
        if (_recording.value) return false
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuf <= 0) return false
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2,
            )
        }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        activeRecord = record
        _recording.value = true
        _durationMs.value = 0L
        recordJob = scope.launch {
            val outPcm = ByteArrayOutputStream()
            val buf = ShortArray(2048)
            val started = System.currentTimeMillis()
            try {
                record.startRecording()
                while (isActive && _recording.value && (System.currentTimeMillis() - started) < maxDurationMs) {
                    val read = record.read(buf, 0, buf.size)
                    if (read > 0) {
                        val bb = ByteBuffer.allocate(read * 2).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until read) bb.putShort(buf[i])
                        outPcm.write(bb.array())
                        _durationMs.value = (outPcm.size().toLong() / 2L) * 1000L / SAMPLE_RATE
                    }
                }
            } finally {
                runCatching { record.stop() }
                runCatching { record.release() }
                activeRecord = null
                _recording.value = false
            }
            val rawBytes = outPcm.toByteArray()
            if (rawBytes.size >= SAMPLE_RATE) { // at least ~0.5 s
                val rawShorts = ShortArray(rawBytes.size / 2)
                ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(rawShorts)
                val trimmed = trimSilence(rawShorts)
                val dest = File(tempDir, "draft_voice_sample.wav")
                writePcm16MonoWav(dest, trimmed, SAMPLE_RATE)
                _draftWav.value = dest
                _durationMs.value = (trimmed.size.toLong() * 1000L) / SAMPLE_RATE
            }
        }
        return true
    }

    fun stopRecording() {
        _recording.value = false
        runCatching { activeRecord?.stop() }
    }

    suspend fun importAudioUri(uri: Uri): Result<Pair<File, Long>> = withContext(Dispatchers.IO) {
        runCatching {
            val dest = File(tempDir, "draft_imported_${System.currentTimeMillis()}.wav")
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Could not open selected audio file")
            input.use { stream ->
                FileOutputStream(dest).use { out ->
                    val copied = stream.copyTo(out)
                    if (copied > MAX_IMPORT_BYTES) {
                        dest.delete()
                        throw IllegalStateException("Audio sample is larger than 20 MB")
                    }
                }
            }
            val parsed = readPcm16Wav(dest)
            val durationMs = if (parsed != null) {
                val trimmed = trimSilence(parsed.first)
                writePcm16MonoWav(dest, trimmed, parsed.second)
                (trimmed.size.toLong() * 1000L) / parsed.second.coerceAtLeast(1)
            } else {
                // Keep non-WAV audio only if user chooses supported WAV later.
                dest.delete()
                throw IllegalArgumentException("Please select an uncompressed 16-bit PCM WAV sample")
            }
            _draftWav.value = dest
            _durationMs.value = durationMs
            dest to durationMs
        }
    }

    suspend fun previewDraft() {
        val file = _draftWav.value ?: return
        previewWav(file)
    }

    suspend fun previewWav(file: File) {
        val parsed = withContext(Dispatchers.IO) { readPcm16Wav(file) } ?: return
        val floats = FloatArray(parsed.first.size) { i -> (parsed.first[i] / 32768f).coerceIn(-1f, 1f) }
        audioOutput.playPcm(floats, parsed.second)
    }

    fun clearDraft() {
        stopRecording()
        _draftWav.value?.delete()
        _draftWav.value = null
        _durationMs.value = 0L
    }

    companion object {
        const val SAMPLE_RATE = 24_000
        const val MAX_RECORD_MS = 20_000L
        private const val MAX_IMPORT_BYTES = 20L * 1024L * 1024L
        private const val DEFAULT_SILENCE_THRESHOLD = 420

        /**
         * Trims leading and trailing silence from 16-bit mono PCM samples.
         * Keeping a short 60 ms pad prevents clipped consonants while avoiding the Pocket TTS
         * encoder cropping issue caused by leading dead air.
         */
        fun trimSilence(
            samples: ShortArray,
            threshold: Int = DEFAULT_SILENCE_THRESHOLD,
            sampleRate: Int = SAMPLE_RATE,
        ): ShortArray {
            if (samples.isEmpty()) return samples
            var start = 0
            while (start < samples.size && abs(samples[start].toInt()) <= threshold) start++
            if (start >= samples.size) return ShortArray(0)
            var end = samples.lastIndex
            while (end > start && abs(samples[end].toInt()) <= threshold) end--
            val pad = (sampleRate * 60) / 1000
            val safeStart = (start - pad).coerceAtLeast(0)
            val safeEnd = (end + pad).coerceAtMost(samples.lastIndex)
            return samples.copyOfRange(safeStart, safeEnd + 1)
        }

        fun writePcm16MonoWav(file: File, samples: ShortArray, sampleRate: Int) {
            val dataBytes = samples.size * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put("RIFF".toByteArray())
                putInt(36 + dataBytes)
                put("WAVE".toByteArray())
                put("fmt ".toByteArray())
                putInt(16) // PCM chunk size
                putShort(1) // PCM format
                putShort(1) // mono
                putInt(sampleRate)
                putInt(sampleRate * 2) // byte rate
                putShort(2) // block align
                putShort(16) // bits per sample
                put("data".toByteArray())
                putInt(dataBytes)
            }.array()
            FileOutputStream(file).use { out ->
                out.write(header)
                val bb = ByteBuffer.allocate(dataBytes).order(ByteOrder.LITTLE_ENDIAN)
                samples.forEach(bb::putShort)
                out.write(bb.array())
            }
        }

        fun readPcm16Wav(file: File): Pair<ShortArray, Int>? = runCatching {
            val bytes = FileInputStream(file).use { it.readBytes() }
            if (bytes.size < 44) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (String(bytes, 0, 4) != "RIFF" || String(bytes, 8, 4) != "WAVE") return null
            var offset = 12
            var channels = 1
            var sampleRate = SAMPLE_RATE
            var bits = 16
            var dataOffset = -1
            var dataSize = 0
            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4)
                val chunkSize = bb.getInt(offset + 4)
                if (chunkId == "fmt " && chunkSize >= 16 && offset + 24 <= bytes.size) {
                    val format = bb.getShort(offset + 8).toInt()
                    if (format != 1) return null
                    channels = bb.getShort(offset + 10).toInt().coerceAtLeast(1)
                    sampleRate = bb.getInt(offset + 12)
                    bits = bb.getShort(offset + 22).toInt()
                    if (bits != 16) return null
                } else if (chunkId == "data") {
                    dataOffset = offset + 8
                    dataSize = chunkSize.coerceAtMost(bytes.size - dataOffset).coerceAtLeast(0)
                    break
                }
                offset += 8 + chunkSize + (chunkSize and 1)
            }
            if (dataOffset < 0 || dataSize <= 0 || sampleRate <= 0) return null
            val frameCount = dataSize / (2 * channels)
            val mono = ShortArray(frameCount)
            for (i in 0 until frameCount) {
                var sum = 0
                for (ch in 0 until channels) {
                    sum += bb.getShort(dataOffset + (i * channels + ch) * 2).toInt()
                }
                mono[i] = (sum / channels).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            mono to sampleRate
        }.getOrNull()
    }
}
