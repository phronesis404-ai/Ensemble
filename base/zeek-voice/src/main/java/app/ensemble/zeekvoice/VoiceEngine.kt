/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

/** Result of synthesizing one conversational utterance locally. */
sealed interface SynthesisResult {
    data class Pcm(val samples: FloatArray, val sampleRate: Int) : SynthesisResult
    data object SpokenDirectly : SynthesisResult
    data class Error(val message: String) : SynthesisResult
}

/**
 * Abstraction over local offline TTS runtimes (Kokoro/Piper/Pocket via sherpa-onnx,
 * or Android's built-in offline TextToSpeech fallback).
 */
interface VoiceEngine : AutoCloseable {
    val engineType: VoiceEngineType
    val isReady: Boolean
    val loadedModelId: String?

    fun load(
        voice: VoiceDescriptor,
        modelDir: String? = null,
        referenceWavPath: String? = null,
        threads: Int = 2,
    ): Boolean

    fun unload()

    suspend fun synthesize(
        text: String,
        voice: VoiceDescriptor,
        speed: Float = 1.0f,
        pitch: Float = 1.0f,
    ): SynthesisResult

    fun stop()
}
