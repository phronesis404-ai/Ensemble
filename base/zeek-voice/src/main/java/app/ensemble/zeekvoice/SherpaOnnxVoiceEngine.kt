/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.util.Log
import java.io.File

/**
 * Runtime-safe bridge to `com.k2fsa.sherpa.onnx.OfflineTts`.
 *
 * Ensemble already bundles `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` for AutoMix
 * Beat This analysis. Packaging a mismatched `libonnxruntime.so` from a third-party AAR breaks
 * `OrtGetApiBase` symbol resolution at runtime, so this bridge dynamically checks for a compatible
 * sherpa-onnx runtime on the classpath and fails cleanly back to [SystemFallbackVoiceEngine] when
 * it is absent — keeping AutoMix and playback 100% stable.
 */
class SherpaOnnxVoiceEngine(
    override val engineType: VoiceEngineType,
) : VoiceEngine {
    @Volatile private var ttsInstance: Any? = null
    @Volatile private var activeModelId: String? = null
    @Volatile private var sampleRate: Int = 24_000
    @Volatile private var cancelled = false

    override val isReady: Boolean get() = ttsInstance != null
    override val loadedModelId: String? get() = activeModelId

    @Synchronized
    override fun load(
        voice: VoiceDescriptor,
        modelDir: String?,
        referenceWavPath: String?,
        threads: Int,
    ): Boolean {
        if (!isRuntimeBundled()) return false
        val spec = VoiceCatalog.modelById(voice.modelId) ?: return false
        val dir = modelDir?.let(::File)?.takeIf { it.isDirectory } ?: return false
        if (activeModelId == spec.id && ttsInstance != null) return true
        unload()
        return runCatching {
            val modelCfg = buildModelConfig(spec, dir, threads.coerceIn(1, 4))
            val configCls = Class.forName("$PKG.OfflineTtsConfig")
            val modelCfgCls = Class.forName("$PKG.OfflineTtsModelConfig")
            val config = runCatching {
                configCls.getDeclaredConstructor().newInstance().also { cfg ->
                    configCls.getMethod("setModel", modelCfgCls).invoke(cfg, modelCfg)
                }
            }.getOrElse {
                configCls.getDeclaredConstructor(modelCfgCls).newInstance(modelCfg)
            }
            val ttsCls = Class.forName("$PKG.OfflineTts")
            val ctor = ttsCls.constructors.firstOrNull { c ->
                c.parameterTypes.size == 2 && c.parameterTypes[1].name == configCls.name
            } ?: ttsCls.constructors.firstOrNull { c ->
                c.parameterTypes.size == 1 && c.parameterTypes[0].name == configCls.name
            } ?: error("Unsupported sherpa-onnx OfflineTts constructor layout")
            val instance = if (ctor.parameterTypes.size == 1) ctor.newInstance(config) else ctor.newInstance(null, config)
            ttsInstance = instance
            activeModelId = spec.id
            sampleRate = runCatching {
                ttsCls.getMethod("sampleRate").invoke(instance) as? Int ?: 24_000
            }.getOrDefault(24_000)
            true
        }.onFailure { err ->
            Log.w(TAG, "sherpa-onnx load failed for ${spec.id}: ${err.message}")
            unload()
        }.getOrDefault(false)
    }

    @Synchronized
    override fun unload() {
        val instance = ttsInstance
        ttsInstance = null
        activeModelId = null
        if (instance != null) {
            runCatching { instance.javaClass.getMethod("release").invoke(instance) }
        }
    }

    override suspend fun synthesize(
        text: String,
        voice: VoiceDescriptor,
        speed: Float,
        pitch: Float,
    ): SynthesisResult {
        val instance = ttsInstance ?: return SynthesisResult.Error("Offline AI runtime is not loaded")
        cancelled = false
        return runCatching {
            val method = instance.javaClass.getMethod("generate", String::class.java, Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
            val audio = method.invoke(instance, text, voice.speakerId, speed.coerceIn(0.50f, 1.80f))
                ?: return@runCatching SynthesisResult.Error("Empty synthesis result")
            if (cancelled) return@runCatching SynthesisResult.Error("Cancelled")
            val samples = audio.javaClass.getMethod("getSamples").invoke(audio) as? FloatArray
                ?: return@runCatching SynthesisResult.Error("Missing audio samples")
            val sr = (audio.javaClass.getMethod("getSampleRate").invoke(audio) as? Int) ?: sampleRate
            if (samples.isEmpty()) SynthesisResult.Error("Synthesized empty clip")
            else SynthesisResult.Pcm(samples, sr)
        }.getOrElse { err ->
            SynthesisResult.Error(err.message ?: "Offline neural synthesis failed")
        }
    }

    override fun stop() {
        cancelled = true
    }

    override fun close() = unload()

    private fun buildModelConfig(spec: VoiceModelSpec, dir: File, threads: Int): Any {
        val modelCfgCls = Class.forName("$PKG.OfflineTtsModelConfig")
        val modelCfg = modelCfgCls.getDeclaredConstructor().newInstance()
        val espeakDir = File(dir, "espeak-ng-data")
        val dataDir = if (spec.requiresEspeakData && espeakDir.isDirectory) espeakDir.absolutePath else ""
        val tokensPath = File(dir, spec.tokensFileName).absolutePath
        val modelPath = File(dir, spec.modelFileName).absolutePath

        when (spec.engine) {
            VoiceEngineType.KOKORO -> {
                val kokoroCls = Class.forName("$PKG.OfflineTtsKokoroModelConfig")
                val kokoro = kokoroCls.getDeclaredConstructor().newInstance()
                setProp(kokoro, "setModel", modelPath)
                setProp(kokoro, "setVoices", File(dir, spec.voicesFileName).absolutePath)
                setProp(kokoro, "setTokens", tokensPath)
                setProp(kokoro, "setDataDir", dataDir)
                if (spec.lexiconFileName.isNotBlank()) setProp(kokoro, "setLexicon", File(dir, spec.lexiconFileName).absolutePath)
                modelCfgCls.getMethod("setKokoro", kokoroCls).invoke(modelCfg, kokoro)
            }
            VoiceEngineType.PIPER -> {
                val vitsCls = Class.forName("$PKG.OfflineTtsVitsModelConfig")
                val vits = vitsCls.getDeclaredConstructor().newInstance()
                setProp(vits, "setModel", modelPath)
                setProp(vits, "setTokens", tokensPath)
                setProp(vits, "setDataDir", dataDir)
                modelCfgCls.getMethod("setVits", vitsCls).invoke(modelCfg, vits)
            }
            else -> error("Unsupported sherpa engine ${spec.engine}")
        }
        runCatching { modelCfgCls.getMethod("setNumThreads", Int::class.javaPrimitiveType).invoke(modelCfg, threads) }
        return modelCfg
    }

    private fun setProp(target: Any, setter: String, value: String) {
        runCatching { target.javaClass.getMethod(setter, String::class.java).invoke(target, value) }
    }

    companion object {
        private const val TAG = "SherpaOnnxVoice"
        private const val PKG = "com.k2fsa.sherpa.onnx"

        fun isRuntimeBundled(): Boolean = runCatching {
            Class.forName("$PKG.OfflineTts", false, SherpaOnnxVoiceEngine::class.java.classLoader)
            true
        }.getOrDefault(false)
    }
}
