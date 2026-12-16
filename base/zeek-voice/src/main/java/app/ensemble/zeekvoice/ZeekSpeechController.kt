/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * App-scoped voice orchestrator for Zeek Voice Studio.
 *
 * Lives for the application's lifetime (never destroyed when navigating away from the Zeek page),
 * runs synthesis on a single dedicated background worker, cancels stale utterances on rapid skips,
 * unloads idle neural models after 5 minutes, and falls back smoothly to offline system TTS if the
 * optional sherpa-onnx runtime is unavailable.
 */
class ZeekSpeechController private constructor(
    context: Context,
    duckCallback: (Float) -> Unit,
) {
    private val appContext = context.applicationContext
    val repository = VoiceRepository(appContext)
    val modelManager = VoiceModelManager(appContext)
    val profileStore = CustomVoiceProfileStore(appContext)
    val policy = ZeekCommentaryPolicy()
    val systemEngine = SystemFallbackVoiceEngine(appContext, onReady = { refreshSystemVoices() })
    private val neuralEngine = SherpaOnnxVoiceEngine(VoiceEngineType.KOKORO)
    private val piperEngine = SherpaOnnxVoiceEngine(VoiceEngineType.PIPER)
    private val onlineEngine = OnlineAiVoiceEngine(appContext, configProvider = { repository.onlineConfig.value })
    private val audioOutput = VoiceAudioOutput(appContext, duckCallback)
    val recorder = AudioSampleRecorder(appContext, audioOutput)

    private val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "zeek-voice-worker").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }
    private val synthDispatcher = workerExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _systemVoices = MutableStateFlow<List<VoiceDescriptor>>(emptyList())
    val systemVoices: StateFlow<List<VoiceDescriptor>> = _systemVoices.asStateFlow()

    private val _status = MutableStateFlow(
        SpeechStatus(
            sherpaRuntimeBundled = SherpaOnnxVoiceEngine.isRuntimeBundled(),
        ),
    )
    val status: StateFlow<SpeechStatus> = _status.asStateFlow()

    @Volatile private var lastUserInteractionAtMs = 0L
    @Volatile private var currentSpeechJob: Job? = null
    @Volatile private var idleUnloadJob: Job? = null
    @Volatile private var loadedVoiceEngine: VoiceEngine? = null

    init {
        scope.launch {
            repeat(10) {
                val found = systemEngine.availableLocalVoices()
                if (found.isNotEmpty()) {
                    _systemVoices.value = found
                    _status.update {
                        it.copy(
                            runtimeReady = true,
                            activeVoiceName = resolveActiveVoiceDescriptor().name,
                            activeEngine = resolveActiveEngineType(),
                        )
                    }
                    return@launch
                }
                delay(300L)
            }
        }
    }

    fun refreshSystemVoices() {
        val found = systemEngine.availableLocalVoices()
        _systemVoices.value = found
        _status.update {
            it.copy(
                runtimeReady = found.isNotEmpty() || SherpaOnnxVoiceEngine.isRuntimeBundled(),
                activeVoiceName = resolveActiveVoiceDescriptor().name,
                activeEngine = resolveActiveEngineType(),
            )
        }
    }

    fun notifyUserControlInteraction() {
        lastUserInteractionAtMs = System.currentTimeMillis()
    }

    fun isSherpaRuntimeBundled(): Boolean = SherpaOnnxVoiceEngine.isRuntimeBundled()

    fun installSystemVoiceDataIntent(): Intent = systemEngine.installVoiceDataIntent()

    fun setEnabled(enabled: Boolean) {
        repository.setEnabled(enabled)
        if (!enabled) stop()
    }

    fun selectVoice(voice: VoiceDescriptor): Boolean {
        if (voice.engine == VoiceEngineType.ONLINE_OPENAI) {
            if (!repository.onlineConfig.value.isConfigured) {
                _status.update {
                    it.copy(lastError = "Configure your Online AI base URL and API key first.")
                }
                return false
            }
            repository.selectVoice(voice.id)
            _status.update {
                it.copy(
                    activeVoiceName = voice.name,
                    activeEngine = VoiceEngineType.ONLINE_OPENAI,
                    lastError = null,
                )
            }
            return true
        }
        if (voice.engine != VoiceEngineType.SYSTEM_FALLBACK && !canRunNeuralVoice(voice)) {
            _status.update {
                it.copy(
                    lastError = if (!SherpaOnnxVoiceEngine.isRuntimeBundled()) {
                        "${voice.name} needs the sherpa-onnx native runtime build — pick an offline device voice below to use right now."
                    } else {
                        "Download ${voice.name}'s offline model first to select it."
                    },
                )
            }
            return false
        }
        repository.selectVoice(voice.id, voice.systemVoiceName)
        if (voice.engine == VoiceEngineType.SYSTEM_FALLBACK) {
            systemEngine.load(voice)
        }
        _status.update {
            it.copy(
                activeVoiceName = voice.name,
                activeEngine = effectiveEngineFor(voice),
                lastError = null,
            )
        }
        return true
    }

    fun updateOnlineConfig(config: OnlineTtsConfig) {
        repository.setOnlineConfig(config)
        val active = resolveActiveVoiceDescriptor()
        _status.update {
            it.copy(
                activeVoiceName = active.name,
                activeEngine = effectiveEngineFor(active),
                lastError = null,
            )
        }
    }

    private fun canRunNeuralVoice(voice: VoiceDescriptor): Boolean {
        if (voice.engine == VoiceEngineType.POCKET_TTS) return false
        if (!SherpaOnnxVoiceEngine.isRuntimeBundled()) return false
        val spec = VoiceCatalog.modelById(voice.modelId) ?: return false
        return modelManager.isInstalled(spec)
    }

    fun selectCustomProfile(profile: VoiceProfile) {
        repository.selectCustomProfile(profile.id)
        _status.update {
            it.copy(
                activeVoiceName = profile.displayName,
                activeEngine = VoiceEngineType.POCKET_TTS,
                lastError = null,
            )
        }
    }

    fun setRate(rate: Float) {
        repository.setRate(rate)
        val style = repository.style.value
        systemEngine.applyTuning(
            repository.rate.value * style.rateMultiplier,
            repository.pitch.value * style.pitchMultiplier,
        )
    }

    fun setPitch(pitch: Float) {
        repository.setPitch(pitch)
        val style = repository.style.value
        systemEngine.applyTuning(
            repository.rate.value * style.rateMultiplier,
            repository.pitch.value * style.pitchMultiplier,
        )
    }

    fun setStyle(style: VoiceStyle) {
        repository.setStyle(style)
        systemEngine.applyTuning(
            repository.rate.value * style.rateMultiplier,
            repository.pitch.value * style.pitchMultiplier,
        )
    }

    fun setFrequency(frequency: CommentaryFrequency) = repository.setFrequency(frequency)

    fun speakEvent(context: CommentaryContext) {
        if (!repository.enabled.value && context.trigger != CommentaryTrigger.TEST_PREVIEW) return
        val effectiveCtx = context.copy(
            isUserInteracting = context.isUserInteracting ||
                policy.shouldSuppressForInteraction(lastUserInteractionAtMs, context.nowMs),
        )
        val line = policy.decide(effectiveCtx, repository.frequency.value, repository.style.value) ?: return
        enqueueLine(line, resolveActiveVoiceDescriptor())
    }

    fun previewVoice(voice: VoiceDescriptor, customLine: String? = null): Boolean {
        if (voice.engine == VoiceEngineType.ONLINE_OPENAI) {
            if (!repository.onlineConfig.value.isConfigured) {
                _status.update {
                    it.copy(lastError = "Configure your Online AI base URL and API key first to preview.")
                }
                return false
            }
            val line = customLine ?: "Hey, I'm Zeek speaking with ${voice.name}. I'll keep your set flowing with natural transitions."
            enqueueLine(ZeekCommentaryPolicy.formatForSpeech(line), voice)
            return true
        }
        if (voice.engine != VoiceEngineType.SYSTEM_FALLBACK && !canRunNeuralVoice(voice)) {
            _status.update {
                it.copy(
                    lastError = if (!SherpaOnnxVoiceEngine.isRuntimeBundled()) {
                        "Preview for ${voice.name} requires the sherpa-onnx native runtime build. Tap Play on any offline device voice to hear distinct voices now."
                    } else {
                        "Download ${voice.name}'s model first to preview it."
                    },
                )
            }
            return false
        }
        val line = customLine ?: "Hey, I'm Zeek speaking with ${voice.name}. I'll keep your set flowing with natural transitions."
        enqueueLine(ZeekCommentaryPolicy.formatForSpeech(line), voice)
        return true
    }

    fun testActiveVoice(trackTitle: String = "") {
        speakEvent(
            CommentaryContext(
                trigger = CommentaryTrigger.TEST_PREVIEW,
                trackTitle = trackTitle,
            ),
        )
    }

    fun stop() {
        currentSpeechJob?.cancel()
        currentSpeechJob = null
        systemEngine.stop()
        neuralEngine.stop()
        piperEngine.stop()
        onlineEngine.stop()
        audioOutput.stop()
        _status.update { it.copy(speaking = false, synthesizing = false) }
    }

    fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            unloadNeuralModels()
        }
    }

    fun unloadNeuralModels() {
        neuralEngine.unload()
        piperEngine.unload()
        if (loadedVoiceEngine !== systemEngine) loadedVoiceEngine = null
    }

    fun resolveActiveVoiceDescriptor(): VoiceDescriptor {
        val selectedId = repository.selectedVoiceId.value
        if (selectedId.startsWith(OnlineTtsConfig.VOICE_ID_PREFIX) && repository.onlineConfig.value.isConfigured) {
            val chosen = selectedId.removePrefix(OnlineTtsConfig.VOICE_ID_PREFIX)
            return OnlineAiVoiceEngine.voiceDescriptor(repository.onlineConfig.value, voiceOverride = chosen)
        }
        // Custom Pocket TTS cloning remains disabled until upstream encoder export crops are fixed.
        VoiceCatalog.voiceById(selectedId)?.takeIf(::canRunNeuralVoice)?.let { return it }
        val sysName = repository.selectedSystemVoiceName.value
        _systemVoices.value.firstOrNull {
            (sysName.isNotBlank() && it.systemVoiceName == sysName) || it.id == selectedId
        }?.let { return it }
        _systemVoices.value.firstOrNull()?.let { return it }
        return VoiceCatalog.systemVoiceDescriptor(
            name = sysName,
            localeLabel = "System Offline Voice",
            quality = 300,
        )
    }

    private fun resolveActiveEngineType(): VoiceEngineType = effectiveEngineFor(resolveActiveVoiceDescriptor())

    private fun effectiveEngineFor(voice: VoiceDescriptor): VoiceEngineType {
        if (voice.engine == VoiceEngineType.SYSTEM_FALLBACK) return VoiceEngineType.SYSTEM_FALLBACK
        if (voice.engine == VoiceEngineType.ONLINE_OPENAI) {
            return if (repository.onlineConfig.value.isConfigured) VoiceEngineType.ONLINE_OPENAI else VoiceEngineType.SYSTEM_FALLBACK
        }
        val spec = VoiceCatalog.modelById(voice.modelId)
        val installed = spec != null && modelManager.isInstalled(spec)
        return if (installed && SherpaOnnxVoiceEngine.isRuntimeBundled()) voice.engine else VoiceEngineType.SYSTEM_FALLBACK
    }

    private fun enqueueLine(line: String, voice: VoiceDescriptor) {
        currentSpeechJob?.cancel()
        systemEngine.stop()
        neuralEngine.stop()
        piperEngine.stop()
        onlineEngine.stop()
        audioOutput.stop()

        val style = repository.style.value
        val rate = (repository.rate.value * style.rateMultiplier).coerceIn(VoiceRepository.MIN_RATE, VoiceRepository.MAX_RATE)
        val pitch = (repository.pitch.value * style.pitchMultiplier).coerceIn(VoiceRepository.MIN_PITCH, VoiceRepository.MAX_PITCH)
        currentSpeechJob = scope.launch {
            val startedAt = System.currentTimeMillis()
            _status.update {
                it.copy(
                    synthesizing = true,
                    speaking = false,
                    lastLine = line,
                    lastError = null,
                    activeVoiceName = voice.name,
                )
            }
            try {
                if (voice.engine == VoiceEngineType.ONLINE_OPENAI && repository.onlineConfig.value.isConfigured) {
                    val fetchRes = onlineEngine.fetchMp3(line, voice, rate)
                    val latency = System.currentTimeMillis() - startedAt
                    fetchRes.fold(
                        onSuccess = { mp3 ->
                            _status.update {
                                it.copy(
                                    synthesizing = false,
                                    speaking = true,
                                    activeEngine = VoiceEngineType.ONLINE_OPENAI,
                                    lastLatencyMs = latency,
                                )
                            }
                            var playErr: String? = null
                            audioOutput.withDucking {
                                playErr = (onlineEngine.playMp3(mp3) as? SynthesisResult.Error)?.message
                            }
                            _status.update { it.copy(lastError = playErr) }
                        },
                        onFailure = { err ->
                            val fallbackVoice = _systemVoices.value.firstOrNull() ?: voice
                            _status.update {
                                it.copy(
                                    synthesizing = false,
                                    speaking = true,
                                    activeEngine = VoiceEngineType.SYSTEM_FALLBACK,
                                    lastError = err.message?.take(140) ?: "Online AI failed — using offline voice",
                                    lastLatencyMs = latency,
                                )
                            }
                            audioOutput.withDucking {
                                withContext(synthDispatcher) {
                                    systemEngine.synthesize(line, fallbackVoice, rate, pitch)
                                }
                            }
                        },
                    )
                    return@launch
                }
                val targetEngine = chooseEngine(voice)
                if (targetEngine === systemEngine) {
                    _status.update {
                        it.copy(
                            synthesizing = false,
                            speaking = true,
                            activeEngine = VoiceEngineType.SYSTEM_FALLBACK,
                        )
                    }
                    var sysResult: SynthesisResult = SynthesisResult.SpokenDirectly
                    audioOutput.withDucking {
                        sysResult = withContext(synthDispatcher) {
                            prepareEngine(targetEngine, voice)
                            targetEngine.synthesize(line, voice, rate, pitch)
                        }
                    }
                    val latency = System.currentTimeMillis() - startedAt
                    _status.update {
                        it.copy(
                            lastLatencyMs = latency,
                            lastError = (sysResult as? SynthesisResult.Error)?.message,
                        )
                    }
                    return@launch
                }
                val result = withContext(synthDispatcher) {
                    prepareEngine(targetEngine, voice)
                    targetEngine.synthesize(line, voice, rate, pitch)
                }
                val latency = System.currentTimeMillis() - startedAt
                when (result) {
                    is SynthesisResult.Pcm -> {
                        _status.update {
                            it.copy(
                                synthesizing = false,
                                speaking = true,
                                activeEngine = targetEngine.engineType,
                                lastLatencyMs = latency,
                            )
                        }
                        audioOutput.playPcm(result.samples, result.sampleRate)
                        scheduleIdleUnload()
                    }
                    SynthesisResult.SpokenDirectly -> {
                        _status.update { it.copy(synthesizing = false, speaking = false, lastLatencyMs = latency) }
                    }
                    is SynthesisResult.Error -> {
                        // Try offline system fallback if a neural voice could not run in this build/device.
                        val fallbackVoice = _systemVoices.value.firstOrNull() ?: voice
                        _status.update { it.copy(activeEngine = VoiceEngineType.SYSTEM_FALLBACK, lastError = result.message) }
                        audioOutput.withDucking {
                            withContext(synthDispatcher) {
                                systemEngine.synthesize(line, fallbackVoice, rate, pitch)
                            }
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _status.update { it.copy(lastError = t.message?.take(120) ?: "Speech error") }
            } finally {
                _status.update { it.copy(synthesizing = false, speaking = false) }
            }
        }
    }

    private fun chooseEngine(voice: VoiceDescriptor): VoiceEngine {
        if (voice.engine == VoiceEngineType.SYSTEM_FALLBACK) return systemEngine
        if (!SherpaOnnxVoiceEngine.isRuntimeBundled()) return systemEngine
        val spec = VoiceCatalog.modelById(voice.modelId) ?: return systemEngine
        if (!modelManager.isInstalled(spec)) return systemEngine
        return when (voice.engine) {
            VoiceEngineType.KOKORO -> neuralEngine
            VoiceEngineType.PIPER -> piperEngine
            VoiceEngineType.POCKET_TTS -> systemEngine // Activated once Pocket native export check lands.
            VoiceEngineType.ONLINE_OPENAI -> systemEngine // Handled in enqueueLine before ducking.
            VoiceEngineType.SYSTEM_FALLBACK -> systemEngine
        }
    }

    private fun prepareEngine(engine: VoiceEngine, voice: VoiceDescriptor) {
        if (loadedVoiceEngine !== null && loadedVoiceEngine !== engine && loadedVoiceEngine !== systemEngine) {
            loadedVoiceEngine?.unload()
        }
        val modelDir = voice.modelId?.let { id ->
            modelManager.modelDir(id).takeIf(File::isDirectory)?.absolutePath
        }
        if (engine !== systemEngine) {
            engine.load(voice, modelDir = modelDir, threads = 2)
        }
        loadedVoiceEngine = engine
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            delay(IDLE_UNLOAD_MS)
            if (_status.value.speaking.not() && _status.value.synthesizing.not()) {
                unloadNeuralModels()
            }
        }
    }

    companion object {
        private const val IDLE_UNLOAD_MS = 5 * 60 * 1000L
        @Volatile private var instance: ZeekSpeechController? = null

        fun get(context: Context, duckCallback: (Float) -> Unit = {}): ZeekSpeechController =
            instance ?: synchronized(this) {
                instance ?: ZeekSpeechController(context.applicationContext, duckCallback).also { instance = it }
            }

        fun peek(): ZeekSpeechController? = instance
    }
}
