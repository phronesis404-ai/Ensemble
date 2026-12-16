/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight, engine-agnostic speech controller for Zeek DJ, YouRadio, and player commentary.
 *
 * Separates three independent TTS providers:
 * 1. [TtsProvider.OFFLINE_SYSTEM] — built-in Android offline voices (no internet required).
 * 2. [TtsProvider.EDGE_TTS] — Microsoft Edge neural TTS via WebSocket (primary online, no API key).
 * 3. [TtsProvider.EIST_TTS] — Éist OpenAI-compatible API (`eist-1`, secondary online, BYO free key).
 *
 * No neural models are downloaded or executed locally. Remote audio streams directly to a bounded
 * disk LRU cache (`16 MB`, `64` entries) with in-flight deduplication and non-blocking playback.
 * Music is only ducked while audio is actively playing and is never interrupted on TTS failure.
 */
class ZeekSpeechController private constructor(
    context: Context,
    private val duckCallback: (Float) -> Unit,
) {
    private val appContext = context.applicationContext
    val repository = VoiceRepository(appContext)
    val policy = ZeekCommentaryPolicy()

    private val workerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "zeek-voice-worker").apply { isDaemon = true }
    }
    private val workerDispatcher = workerExecutor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + workerDispatcher)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val audioCache = TtsAudioCache(File(appContext.cacheDir, "zeek-tts-cache"))
    private val audioOutput = VoiceAudioOutput(appContext) { gain ->
        duckHandler(gain)
    }

    @Volatile
    private var duckHandler: (Float) -> Unit = duckCallback

    private val systemEngine = SystemFallbackVoiceEngine(appContext) {
        repository.selectedSystemVoiceName.value
    }
    private val edgeProvider = EdgeTtsProvider(settingsProvider = { repository.edgeSettings.value })
    private val eistProvider = EistTtsProvider(settingsProvider = { repository.eistSettings.value })

    private val remoteProviders: Map<TtsProvider, RemoteTtsProvider> = mapOf(
        TtsProvider.EDGE_TTS to edgeProvider,
        TtsProvider.EIST_TTS to eistProvider,
    )

    private val _systemVoices = MutableStateFlow<List<VoiceDescriptor>>(emptyList())
    val systemVoices: StateFlow<List<VoiceDescriptor>> = _systemVoices.asStateFlow()

    private val _edgeVoices = MutableStateFlow<List<EdgeTtsVoice>>(EdgeTtsProvider.FALLBACK_VOICES)
    val edgeVoices: StateFlow<List<EdgeTtsVoice>> = _edgeVoices.asStateFlow()

    private val _edgeVoicesLoading = MutableStateFlow(false)
    val edgeVoicesLoading: StateFlow<Boolean> = _edgeVoicesLoading.asStateFlow()

    private val _eistVoices = MutableStateFlow<List<EistTtsVoice>>(EistTtsProvider.FALLBACK_VOICES)
    val eistVoices: StateFlow<List<EistTtsVoice>> = _eistVoices.asStateFlow()

    private val _eistVoicesLoading = MutableStateFlow(false)
    val eistVoicesLoading: StateFlow<Boolean> = _eistVoicesLoading.asStateFlow()

    private val _eistUsage = MutableStateFlow<EistUsageInfo?>(null)
    val eistUsage: StateFlow<EistUsageInfo?> = _eistUsage.asStateFlow()

    private val _eistUsageLoading = MutableStateFlow(false)
    val eistUsageLoading: StateFlow<Boolean> = _eistUsageLoading.asStateFlow()

    private val _cacheBytes = MutableStateFlow(audioCache.sizeBytes())
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    private val _status = MutableStateFlow(
        SpeechStatus(
            runtimeReady = true,
            sherpaRuntimeBundled = false,
            activeVoiceName = resolveActiveVoiceLabel(),
            activeEngine = engineTypeFor(repository.provider.value),
            activeProvider = repository.provider.value,
        ),
    )
    val status: StateFlow<SpeechStatus> = _status.asStateFlow()

    private val requestSeq = AtomicLong(0L)
    @Volatile private var currentJob: Job? = null
    @Volatile private var lastUserInteractionAtMs: Long = 0L

    init {
        refreshSystemVoices()
        scope.launch {
            repository.provider.collect { refreshStatusHeader() }
        }
        scope.launch {
            repository.selectedSystemVoiceName.collect { refreshStatusHeader() }
        }
        scope.launch {
            repository.edgeSettings.collect { refreshStatusHeader() }
        }
        scope.launch {
            repository.eistSettings.collect { refreshStatusHeader() }
        }
    }

    /** Updates the music-duck callback without rebuilding the singleton controller. */
    fun setDuckCallback(callback: (Float) -> Unit) {
        duckHandler = callback
    }

    /** Returns the user-friendly name of the currently active voice inside the active provider. */
    fun resolveActiveVoiceLabel(): String = when (repository.provider.value) {
        TtsProvider.OFFLINE_SYSTEM -> {
            val sysName = repository.selectedSystemVoiceName.value
            if (sysName.isNotBlank()) {
                _systemVoices.value.firstOrNull { it.systemVoiceName == sysName }?.name ?: sysName
            } else {
                "Device default"
            }
        }
        TtsProvider.EDGE_TTS -> {
            val id = repository.edgeSettings.value.voice
            _edgeVoices.value.firstOrNull { it.shortName == id }?.displayName ?: id
        }
        TtsProvider.EIST_TTS -> {
            val id = repository.eistSettings.value.voice
            _eistVoices.value.firstOrNull { it.id == id }?.displayName ?: id
        }
    }

    private fun refreshStatusHeader() {
        val provider = repository.provider.value
        _status.value = _status.value.copy(
            runtimeReady = true,
            sherpaRuntimeBundled = false,
            activeVoiceName = resolveActiveVoiceLabel(),
            activeEngine = engineTypeFor(provider),
            activeProvider = provider,
        )
    }

    private fun engineTypeFor(provider: TtsProvider): VoiceEngineType = when (provider) {
        TtsProvider.OFFLINE_SYSTEM -> VoiceEngineType.SYSTEM_FALLBACK
        TtsProvider.EDGE_TTS -> VoiceEngineType.EDGE_TTS
        TtsProvider.EIST_TTS -> VoiceEngineType.EIST_TTS
    }

    fun setEnabled(value: Boolean) {
        repository.setEnabled(value)
        if (!value) stop()
    }

    fun setProvider(provider: TtsProvider) {
        stop()
        repository.setProvider(provider)
        _status.value = _status.value.copy(
            activeProvider = provider,
            activeEngine = engineTypeFor(provider),
            activeVoiceName = resolveActiveVoiceLabel(),
            fallbackFrom = null,
            lastError = null,
        )
        if (provider == TtsProvider.EDGE_TTS && _edgeVoices.value === EdgeTtsProvider.FALLBACK_VOICES) {
            refreshEdgeVoices(force = false)
        } else if (provider == TtsProvider.EIST_TTS && _eistVoices.value === EistTtsProvider.FALLBACK_VOICES) {
            refreshEistVoices(force = false)
        }
    }

    fun setAutoFallbackOnline(enabled: Boolean) {
        repository.setAutoFallbackOnline(enabled)
    }

    fun notifyUserControlInteraction() {
        lastUserInteractionAtMs = System.currentTimeMillis()
    }

    fun installSystemVoiceDataIntent(): android.content.Intent = systemEngine.installVoiceDataIntent()

    fun selectVoice(voice: VoiceDescriptor) = selectSystemVoice(voice)

    fun selectSystemVoice(voice: VoiceDescriptor) {
        stop()
        val sysName = voice.systemVoiceName.orEmpty()
        repository.selectSystemVoice(voice.id, sysName)
        refreshStatusHeader()
    }

    fun updateEdgeSettings(settings: EdgeTtsSettings, activateProvider: Boolean = false) {
        repository.updateEdgeSettings(settings, activateProvider = activateProvider)
        refreshStatusHeader()
    }

    fun updateEistSettings(settings: EistTtsSettings, activateProvider: Boolean = false) {
        repository.updateEistSettings(settings, activateProvider = activateProvider)
        refreshStatusHeader()
    }

    fun setRate(value: Float) = repository.setRate(value)
    fun setPitch(value: Float) = repository.setPitch(value)
    fun setFrequency(value: CommentaryFrequency) = repository.setFrequency(value)
    fun setStyle(value: VoiceStyle) = repository.setStyle(value)

    fun openSystemTtsSettings() {
        runCatching {
            val intent = android.content.Intent("com.android.settings.TTS_SETTINGS").apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
    }

    fun refreshSystemVoices() {
        scope.launch {
            _systemVoices.value = systemEngine.listOfflineVoices()
            refreshStatusHeader()
        }
    }

    fun refreshEdgeVoices(force: Boolean = false) {
        if (_edgeVoicesLoading.value) return
        _edgeVoicesLoading.value = true
        ioScope.launch {
            try {
                edgeProvider.fetchVoices(forceRefresh = force).fold(
                    onSuccess = { list ->
                        _edgeVoices.value = list
                        refreshStatusHeader()
                    },
                    onFailure = { err ->
                        _status.value = _status.value.copy(lastError = err.message)
                    },
                )
            } finally {
                _edgeVoicesLoading.value = false
            }
        }
    }

    fun refreshEistVoices(force: Boolean = false) {
        if (_eistVoicesLoading.value) return
        _eistVoicesLoading.value = true
        ioScope.launch {
            try {
                eistProvider.fetchVoices(forceRefresh = force).fold(
                    onSuccess = { list ->
                        _eistVoices.value = list
                        refreshStatusHeader()
                    },
                    onFailure = { err ->
                        _status.value = _status.value.copy(lastError = err.message)
                    },
                )
            } finally {
                _eistVoicesLoading.value = false
            }
        }
    }

    fun refreshEistUsage() {
        if (_eistUsageLoading.value) return
        _eistUsageLoading.value = true
        ioScope.launch {
            try {
                eistProvider.fetchUsage().fold(
                    onSuccess = { info -> _eistUsage.value = info },
                    onFailure = { err ->
                        _status.value = _status.value.copy(lastError = err.message)
                    },
                )
            } finally {
                _eistUsageLoading.value = false
            }
        }
    }

    fun clearAudioCache() {
        ioScope.launch {
            audioCache.clear()
            _cacheBytes.value = audioCache.sizeBytes()
        }
    }

    /** Policy-gated DJ, YouRadio, or playback commentary. Non-blocking; never throws. */
    fun speakEvent(context: CommentaryContext) {
        if (!repository.enabled.value && context.trigger != CommentaryTrigger.TEST_PREVIEW) return
        val effectiveContext = context.copy(
            isUserInteracting = context.isUserInteracting ||
                policy.shouldSuppressForInteraction(lastUserInteractionAtMs, context.nowMs),
        )
        val frequency = repository.frequency.value
        val style = repository.style.value
        val line = policy.decide(effectiveContext, frequency, style) ?: return
        enqueueSpeech(
            text = line,
            provider = repository.provider.value,
            style = style,
            allowFallback = repository.autoFallbackOnline.value,
            systemVoiceOverride = null,
        )
    }

    /** Speaks a short preview using the currently active provider and voice. */
    fun testActiveVoice(trackTitle: String = "Midnight Drive") {
        val style = repository.style.value
        val line = policy.decide(
            CommentaryContext(trigger = CommentaryTrigger.TEST_PREVIEW, trackTitle = trackTitle),
            CommentaryFrequency.HIGH,
            style,
        ) ?: "Hey, this is Zeek — ready for your next mix."
        enqueueSpeech(
            text = line,
            provider = repository.provider.value,
            style = style,
            allowFallback = repository.autoFallbackOnline.value,
            systemVoiceOverride = null,
        )
    }

    /** Previews an Android offline system voice without mutating other providers. */
    fun previewSystemVoice(voice: VoiceDescriptor, customLine: String? = null) {
        val style = repository.style.value
        val line = customLine ?: "Hey, this is ${voice.name} on offline device speech."
        enqueueSpeech(
            text = line,
            provider = TtsProvider.OFFLINE_SYSTEM,
            style = style,
            allowFallback = false,
            systemVoiceOverride = voice.systemVoiceName.orEmpty(),
        )
    }

    /** Previews a Microsoft Edge neural voice using current Edge settings. */
    fun previewEdgeVoice(voice: EdgeTtsVoice, customLine: String? = null) {
        val style = repository.style.value
        val line = customLine ?: "Hey, this is ${voice.displayName} speaking through Microsoft Edge."
        val previous = repository.edgeSettings.value
        if (previous.voice != voice.shortName) {
            repository.updateEdgeSettings(
                previous.copy(voice = voice.shortName, language = voice.locale),
                activateProvider = true,
            )
        }
        enqueueSpeech(
            text = line,
            provider = TtsProvider.EDGE_TTS,
            style = style,
            allowFallback = false,
            systemVoiceOverride = null,
        )
    }

    /** Previews an Éist voice using the user's configured Éist API key and format. */
    fun previewEistVoice(voice: EistTtsVoice, customLine: String? = null) {
        val style = repository.style.value
        val line = customLine ?: "Hey, this is ${voice.name} speaking through Éist."
        val previous = repository.eistSettings.value
        if (previous.voice != voice.id) {
            repository.updateEistSettings(
                previous.copy(voice = voice.id),
                activateProvider = true,
            )
        }
        enqueueSpeech(
            text = line,
            provider = TtsProvider.EIST_TTS,
            style = style,
            allowFallback = false,
            systemVoiceOverride = null,
        )
    }

    private fun enqueueSpeech(
        text: String,
        provider: TtsProvider,
        style: VoiceStyle,
        allowFallback: Boolean,
        systemVoiceOverride: String?,
    ) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return

        val seq = requestSeq.incrementAndGet()
        cancelCurrentWork()

        val rate = (repository.rate.value * style.rateMultiplier)
            .coerceIn(VoiceRepository.MIN_RATE, VoiceRepository.MAX_RATE)
        val pitch = (repository.pitch.value * style.pitchMultiplier)
            .coerceIn(VoiceRepository.MIN_PITCH, VoiceRepository.MAX_PITCH)

        currentJob = scope.launch {
            val startedMs = SystemClock.elapsedRealtime()
            _status.value = _status.value.copy(
                runtimeReady = true,
                activeProvider = provider,
                activeEngine = engineTypeFor(provider),
                activeVoiceName = resolveActiveVoiceLabel(),
                synthesizing = provider.isOnline,
                speaking = !provider.isOnline,
                fromCache = false,
                fallbackFrom = null,
                lastError = null,
                lastLine = cleanText,
            )

            try {
                if (!provider.isOnline) {
                    val descriptor = systemVoiceDescriptor(
                        systemVoiceOverride ?: repository.selectedSystemVoiceName.value,
                    )
                    audioOutput.withDucking {
                        val res = systemEngine.synthesize(
                            text = cleanText,
                            voice = descriptor,
                            rate = rate,
                            pitch = pitch,
                            onAudioChunk = {},
                        )
                        if (res is SynthesisResult.Error && seq == requestSeq.get()) {
                            _status.value = _status.value.copy(lastError = res.message)
                        }
                    }
                    if (seq == requestSeq.get()) {
                        _status.value = _status.value.copy(
                            synthesizing = false,
                            speaking = false,
                            lastLatencyMs = SystemClock.elapsedRealtime() - startedMs,
                        )
                    }
                    return@launch
                }

                // Online providers synthesize BEFORE ducking so music is never muted on slow/failed requests.
                val outcome = TtsProviderRouter.synthesizeOnline(
                    selected = provider,
                    autoFallbackOnline = allowFallback,
                    providers = remoteProviders,
                    request = TtsSynthesisRequest(
                        text = cleanText,
                        rateMultiplier = rate,
                        pitchMultiplier = pitch,
                    ),
                    cache = audioCache,
                )
                if (seq != requestSeq.get()) return@launch

                val artifact = outcome.artifact
                val usedProvider = outcome.usedProvider
                if (artifact == null || usedProvider == null) {
                    _status.value = _status.value.copy(
                        synthesizing = false,
                        speaking = false,
                        fallbackFrom = null,
                        lastError = outcome.error?.message ?: "${provider.displayName} failed to generate speech.",
                    )
                    return@launch
                }

                _cacheBytes.value = audioCache.sizeBytes()
                _status.value = _status.value.copy(
                    synthesizing = false,
                    speaking = true,
                    activeProvider = usedProvider,
                    activeEngine = engineTypeFor(usedProvider),
                    fromCache = artifact.fromCache,
                    fallbackFrom = outcome.fallbackFrom,
                    lastLatencyMs = SystemClock.elapsedRealtime() - startedMs,
                    lastError = null,
                )

                val playback = audioOutput.playAudioFile(artifact.file, artifact.format)
                if (seq == requestSeq.get()) {
                    _status.value = _status.value.copy(
                        synthesizing = false,
                        speaking = false,
                        lastError = playback.exceptionOrNull()?.message,
                    )
                }
            } catch (_: CancellationException) {
                if (seq == requestSeq.get()) {
                    _status.value = _status.value.copy(synthesizing = false, speaking = false)
                }
            } catch (t: Throwable) {
                if (seq == requestSeq.get()) {
                    _status.value = _status.value.copy(
                        synthesizing = false,
                        speaking = false,
                        lastError = t.message?.take(160) ?: "Speech playback error.",
                    )
                }
            }
        }
    }

    private fun systemVoiceDescriptor(systemVoiceName: String): VoiceDescriptor {
        if (systemVoiceName.isNotBlank()) {
            _systemVoices.value.firstOrNull { it.systemVoiceName == systemVoiceName }?.let { return it }
        }
        return VoiceCatalog.systemVoiceDescriptor(
            name = systemVoiceName,
            displayName = systemVoiceName.ifBlank { "Device default" },
            languageTag = java.util.Locale.getDefault().toLanguageTag(),
            languageLabel = java.util.Locale.getDefault().displayName,
            qualityHint = "Built-in offline device voice",
        )
    }

    private fun cancelCurrentWork() {
        currentJob?.cancel()
        currentJob = null
        edgeProvider.cancelActive()
        eistProvider.cancelActive()
        systemEngine.stop()
        audioOutput.stop()
    }

    fun stop() {
        requestSeq.incrementAndGet()
        cancelCurrentWork()
        _status.value = _status.value.copy(synthesizing = false, speaking = false)
    }

    /** Trims disk cache on memory pressure; no audio buffers are retained in RAM. */
    fun onTrimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            stop()
            ioScope.launch {
                audioCache.evictIfNeeded()
                _cacheBytes.value = audioCache.sizeBytes()
            }
        }
    }

    companion object {
        @Volatile private var instance: ZeekSpeechController? = null

        fun get(context: Context, duckCallback: (Float) -> Unit = NO_OP_DUCK): ZeekSpeechController =
            instance ?: synchronized(this) {
                instance ?: ZeekSpeechController(context.applicationContext, duckCallback).also {
                    instance = it
                }
            }.also { existing ->
                if (duckCallback !== NO_OP_DUCK) existing.setDuckCallback(duckCallback)
            }

        fun peek(): ZeekSpeechController? = instance

        private val NO_OP_DUCK: (Float) -> Unit = {}
    }
}
