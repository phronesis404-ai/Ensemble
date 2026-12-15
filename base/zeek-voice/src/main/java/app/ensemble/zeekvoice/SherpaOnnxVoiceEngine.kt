/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.util.Log
import java.io.File

/**
 * Runtime-safe reflection bridge to `com.k2fsa.sherpa.onnx.OfflineTts`.
 *
 * Ensemble statically links `sherpa-onnx` (`sherpa-onnx-static-link-onnxruntime-1.13.8.aar`) on
 * shipped ABIs so Kokoro-82M and Piper run offline alongside AutoMix's
 * `com.microsoft.onnxruntime:onnxruntime-android:1.32.0` without colliding `libonnxruntime.so`
 * symbols. Required files and Kokoro `lang` are validated before entering JNI because
 * `sherpa-onnx` calls `exit(-1)` in native code on missing Kokoro v1.0 `lexicon`/`lang` or files.
 */
class SherpaOnnxVoiceEngine(
    override val engineType: VoiceEngineType,
) : VoiceEngine {
    @Volatile private var ttsInstance: Any? = null
    @Volatile private var activeModelId: String? = null
    @Volatile private var sampleRate: Int = 24_000
    @Volatile private var cancelled = false
    @Volatile private var lastLoadError: String? = null

    override val isReady: Boolean get() = ttsInstance != null
    override val loadedModelId: String? get() = activeModelId

    @Synchronized
    override fun load(
        voice: VoiceDescriptor,
        modelDir: String?,
        referenceWavPath: String?,
        threads: Int,
    ): Boolean {
        if (!isRuntimeBundled()) {
            lastLoadError = "Offline AI runtime is not bundled"
            return false
        }
        val spec = VoiceCatalog.modelById(voice.modelId) ?: run {
            lastLoadError = "Unknown voice model"
            return false
        }
        val dir = modelDir?.let(::File)?.takeIf { it.isDirectory } ?: run {
            lastLoadError = "Voice model folder is missing — re-download ${spec.displayName}"
            return false
        }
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
            lastLoadError = null
            sampleRate = runCatching {
                ttsCls.getMethod("sampleRate").invoke(instance) as? Int ?: 24_000
            }.getOrDefault(24_000)
            true
        }.onFailure { err ->
            val msg = err.cause?.message ?: err.message ?: "Unknown load error"
            lastLoadError = "Could not load ${spec.displayName}: $msg"
            Log.w(TAG, "sherpa-onnx load failed for ${spec.id}: $msg")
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
        val instance = ttsInstance ?: return SynthesisResult.Error(lastLoadError ?: "Offline AI runtime is not loaded")
        cancelled = false
        val clampedSpeed = speed.coerceIn(0.50f, 1.80f)
        return runCatching {
            val audio = invokeGenerate(instance, text, voice, clampedSpeed)
                ?: return@runCatching SynthesisResult.Error("Empty synthesis result")
            if (cancelled) return@runCatching SynthesisResult.Error("Cancelled")
            val samples = audio.javaClass.getMethod("getSamples").invoke(audio) as? FloatArray
                ?: return@runCatching SynthesisResult.Error("Missing audio samples")
            val sr = (audio.javaClass.getMethod("getSampleRate").invoke(audio) as? Int) ?: sampleRate
            if (samples.isEmpty()) SynthesisResult.Error("Synthesized empty clip")
            else SynthesisResult.Pcm(samples, sr)
        }.getOrElse { err ->
            SynthesisResult.Error(err.cause?.message ?: err.message ?: "Offline neural synthesis failed")
        }
    }

    override fun stop() {
        cancelled = true
    }

    override fun close() = unload()

    private fun invokeGenerate(
        instance: Any,
        text: String,
        voice: VoiceDescriptor,
        speed: Float,
    ): Any? {
        if (voice.engine == VoiceEngineType.KOKORO) {
            val lang = kokoroLangFor(voice.languageTag)
            val withCfg = runCatching {
                val genCfgCls = Class.forName("$PKG.GenerationConfig")
                val genCfg = genCfgCls.getDeclaredConstructor().newInstance()
                genCfgCls.getMethod("setSid", Int::class.javaPrimitiveType).invoke(genCfg, voice.speakerId)
                genCfgCls.getMethod("setSpeed", Float::class.javaPrimitiveType).invoke(genCfg, speed)
                genCfgCls.getMethod("setExtra", Map::class.java).invoke(genCfg, mapOf("lang" to lang))
                instance.javaClass.getMethod("generateWithConfig", String::class.java, genCfgCls)
                    .invoke(instance, text, genCfg)
            }
            if (withCfg.isSuccess) return withCfg.getOrNull()
            Log.w(TAG, "generateWithConfig unavailable, falling back to generate: ${withCfg.exceptionOrNull()?.message}")
        }
        val method = instance.javaClass.getMethod(
            "generate",
            String::class.java,
            Int::class.javaPrimitiveType,
            Float::class.javaPrimitiveType,
        )
        return method.invoke(instance, text, voice.speakerId, speed)
    }

    private fun buildModelConfig(spec: VoiceModelSpec, dir: File, threads: Int): Any {
        val modelCfgCls = Class.forName("$PKG.OfflineTtsModelConfig")
        val modelCfg = modelCfgCls.getDeclaredConstructor().newInstance()
        val modelFile = File(dir, spec.modelFileName).takeIf(File::isFile)
            ?: error("Missing ${spec.modelFileName}")
        val tokensFile = File(dir, spec.tokensFileName).takeIf(File::isFile)
            ?: error("Missing ${spec.tokensFileName}")
        val espeakDir = File(dir, "espeak-ng-data")
        if (spec.requiresEspeakData && !espeakDir.isDirectory) {
            error("Missing espeak-ng-data")
        }
        val dataDir = if (spec.requiresEspeakData) espeakDir.absolutePath else ""

        when (spec.engine) {
            VoiceEngineType.KOKORO -> {
                val voicesFile = File(dir, spec.voicesFileName).takeIf(File::isFile)
                    ?: error("Missing ${spec.voicesFileName}")
                val kokoroCls = Class.forName("$PKG.OfflineTtsKokoroModelConfig")
                val kokoro = kokoroCls.getDeclaredConstructor().newInstance()
                kokoroCls.getMethod("setModel", String::class.java).invoke(kokoro, modelFile.absolutePath)
                kokoroCls.getMethod("setVoices", String::class.java).invoke(kokoro, voicesFile.absolutePath)
                kokoroCls.getMethod("setTokens", String::class.java).invoke(kokoro, tokensFile.absolutePath)
                kokoroCls.getMethod("setDataDir", String::class.java).invoke(kokoro, dataDir)
                // Kokoro >= v1.0 (meta_data.version >= 2) calls exit(-1) in native InitFrontend()
                // if both `lexicon` and `lang` are empty. Always set `lang` so synthesis runs
                // through eSpeak NG without spending extra RAM loading an unused lexicon map.
                kokoroCls.getMethod("setLang", String::class.java).invoke(kokoro, DEFAULT_KOKORO_LANG)
                val lexiconFile = spec.lexiconFileName.takeIf(String::isNotBlank)
                    ?.let { File(dir, it) }
                    ?.takeIf(File::isFile)
                if (lexiconFile != null) {
                    setProp(kokoro, "setLexicon", lexiconFile.absolutePath)
                }
                modelCfgCls.getMethod("setKokoro", kokoroCls).invoke(modelCfg, kokoro)
            }
            VoiceEngineType.PIPER -> {
                val vitsCls = Class.forName("$PKG.OfflineTtsVitsModelConfig")
                val vits = vitsCls.getDeclaredConstructor().newInstance()
                vitsCls.getMethod("setModel", String::class.java).invoke(vits, modelFile.absolutePath)
                vitsCls.getMethod("setTokens", String::class.java).invoke(vits, tokensFile.absolutePath)
                vitsCls.getMethod("setDataDir", String::class.java).invoke(vits, dataDir)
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
        const val DEFAULT_KOKORO_LANG = "en-us"

        /**
         * Selects the eSpeak NG voice passed to Kokoro >= v1.0 per utterance.
         * Zeek's commentary lines are English, so British presets use `en-gb` and others default
         * to `en-us` (avoiding unsupported eSpeak voice codes and garbled English phonemization).
         */
        fun kokoroLangFor(languageTag: String): String {
            val normalized = languageTag.trim().lowercase().replace('_', '-')
            return if (normalized.startsWith("en-gb")) "en-gb" else DEFAULT_KOKORO_LANG
        }

        fun isRuntimeBundled(): Boolean = runCatching {
            Class.forName("$PKG.OfflineTts", false, SherpaOnnxVoiceEngine::class.java.classLoader)
            true
        }.getOrDefault(false)
    }
}
