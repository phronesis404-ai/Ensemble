/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/** Sample-domain volume control for speech decoders, including a smooth soft knee above unity. */
internal object SpeechPcmGain {
    fun softClip(sample: Float, gain: Float): Float {
        if (!sample.isFinite() || !gain.isFinite() || gain <= 0f) return 0f
        val driven = sample * gain
        if (gain <= 1f || abs(driven) <= KNEE_START) return driven.coerceIn(-1f, 1f)
        val magnitude = KNEE_START + KNEE_WIDTH * (1f - exp(-((abs(driven) - KNEE_START) / KNEE_WIDTH)))
        return (sign(driven) * magnitude).coerceIn(-1f, 1f)
    }

    /** Mutates little-endian PCM16 in place; an incomplete final sample is left untouched. */
    fun applyPcm16(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset, gain: Float) {
        require(offset >= 0 && length >= 0 && offset + length <= bytes.size)
        if (gain == 1f) return
        var i = offset
        val end = offset + (length and -2)
        while (i < end) {
            val raw = (bytes[i].toInt() and 0xff) or (bytes[i + 1].toInt() shl 8)
            val signed = raw.toShort().toInt()
            val normalized = (signed / 32768f).coerceIn(-1f, 1f)
            val out = (softClip(normalized, gain) * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            bytes[i] = out.toByte()
            bytes[i + 1] = (out shr 8).toByte()
            i += 2
        }
    }

    private const val KNEE_START = 0.80f
    private const val KNEE_WIDTH = 0.20f
}
