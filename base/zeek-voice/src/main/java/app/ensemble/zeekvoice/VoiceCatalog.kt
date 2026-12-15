/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

/**
 * Built-in catalog of downloadable offline neural voices and model bundles.
 * Display names are kept independent of upstream technical identifiers.
 */
object VoiceCatalog {
    const val MODEL_KOKORO_FP32 = "kokoro-v1-fp32"
    const val MODEL_KOKORO_INT8 = "kokoro-v1-int8"
    const val MODEL_PIPER_EN_US_AMY = "piper-en-amy"
    const val MODEL_PIPER_EN_US_LESSAC = "piper-en-lessac"
    const val MODEL_POCKET_CLONE = "pocket-tts-en-int8"

    const val SYSTEM_DEFAULT_ID = "system:default"

    val models: List<VoiceModelSpec> = listOf(
        VoiceModelSpec(
            id = MODEL_KOKORO_FP32,
            displayName = "Kokoro Studio (FP32)",
            engine = VoiceEngineType.KOKORO,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-multi-lang-v1_0.tar.bz2",
            archiveBytes = 349_886_476L,
            sha256 = "60703707bc05ccd48d60e1eb723f38b07d6e474795a0b6a588d7220400e0f7a4",
            requiredFiles = listOf("model.onnx", "voices.bin", "tokens.txt", "espeak-ng-data"),
            license = "Apache-2.0 (Kokoro-82M) · GPL-3.0 (eSpeak NG data)",
            minRamMb = 1024,
            supportedAbis = listOf("arm64-v8a"),
            requiresEspeakData = true,
            fileFormat = "tar.bz2",
            quantizationNote = "Full FP32 weights — cleanest tone and fastest ARM inference.",
            modelFileName = "model.onnx",
            voicesFileName = "voices.bin",
            tokensFileName = "tokens.txt",
            recommendedPhoneRam = "8 GB+ phone RAM",
        ),
        VoiceModelSpec(
            id = MODEL_KOKORO_INT8,
            displayName = "Kokoro Compact (INT8)",
            engine = VoiceEngineType.KOKORO,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2",
            archiveBytes = 132_353_410L,
            sha256 = "72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653",
            requiredFiles = listOf("model.int8.onnx", "voices.bin", "tokens.txt", "espeak-ng-data"),
            license = "Apache-2.0 (Kokoro-82M) · GPL-3.0 (eSpeak NG data)",
            minRamMb = 640,
            supportedAbis = listOf("arm64-v8a"),
            requiresEspeakData = true,
            fileFormat = "tar.bz2",
            quantizationNote = "Smaller download footprint than FP32.",
            modelFileName = "model.int8.onnx",
            voicesFileName = "voices.bin",
            tokensFileName = "tokens.txt",
            qualityWarning = "Some ARM devices report INT8 audio pops or high-pitch hiss; FP32 is recommended if you have storage.",
            recommendedPhoneRam = "6 GB+ phone RAM",
        ),
        VoiceModelSpec(
            id = MODEL_PIPER_EN_US_AMY,
            displayName = "Piper Lite · Warm",
            engine = VoiceEngineType.PIPER,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-amy-medium.tar.bz2",
            archiveBytes = 67_223_746L,
            sha256 = "9a5d1fc497f85e8022b785bff5f8105203b1e33099ee6265203efc70b0cb0264",
            requiredFiles = listOf("en_US-amy-medium.onnx", "tokens.txt", "espeak-ng-data"),
            license = "MIT / CC0 (Piper voice) · GPL-3.0 (eSpeak NG data)",
            minRamMb = 256,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            requiresEspeakData = true,
            fileFormat = "tar.bz2",
            quantizationNote = "Lightweight fallback suited for lower-RAM and ARMv7 phones.",
            modelFileName = "en_US-amy-medium.onnx",
            voicesFileName = "",
            tokensFileName = "tokens.txt",
            recommendedPhoneRam = "3–4 GB+ phone RAM",
        ),
        VoiceModelSpec(
            id = MODEL_PIPER_EN_US_LESSAC,
            displayName = "Piper Lite · Clear",
            engine = VoiceEngineType.PIPER,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-en_US-lessac-medium.tar.bz2",
            archiveBytes = 67_230_653L,
            sha256 = "9e3febfacf0abf4270172d2958bcec246032b7e88efc2720840cc80c93de334e",
            requiredFiles = listOf("en_US-lessac-medium.onnx", "tokens.txt", "espeak-ng-data"),
            license = "MIT / CC0 (Piper voice) · GPL-3.0 (eSpeak NG data)",
            minRamMb = 256,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
            requiresEspeakData = true,
            fileFormat = "tar.bz2",
            quantizationNote = "Compact, fast synthesis for older hardware.",
            modelFileName = "en_US-lessac-medium.onnx",
            voicesFileName = "",
            tokensFileName = "tokens.txt",
            recommendedPhoneRam = "3–4 GB+ phone RAM",
        ),
        VoiceModelSpec(
            id = MODEL_POCKET_CLONE,
            displayName = "Pocket Voice Cloning (Experimental)",
            engine = VoiceEngineType.POCKET_TTS,
            archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-pocket-tts-int8-2026-01-26.tar.bz2",
            archiveBytes = 98_337_865L,
            sha256 = "f4da7c7bd465f7b91e89191487fe90504396a51d6f0bcf94d0787633e2657293",
            requiredFiles = listOf("lm_flow.int8.onnx", "lm_main.int8.onnx", "encoder.onnx", "decoder.int8.onnx", "text_conditioner.onnx", "vocab.json", "token_scores.json"),
            license = "Experimental local voice-cloning weights (check upstream license)",
            minRamMb = 1024,
            supportedAbis = listOf("arm64-v8a"),
            requiresEspeakData = false,
            fileFormat = "tar.bz2",
            quantizationNote = "English-only reference-audio cloning. Trim leading silence before creating a profile.",
            qualityWarning = "Experimental: upstream encoder bundles may crop early reference audio until updated exports ship.",
            recommendedPhoneRam = "8 GB+ phone RAM",
        ),
    )

    val voices: List<VoiceDescriptor> = listOf(
        // Kokoro FP32 presets (speaker indices match kokoro-multi-lang-v1_0 voices.bin order)
        VoiceDescriptor(
            id = "kokoro:maya",
            name = "Maya",
            description = "Warm, natural radio host with easy conversational pacing.",
            languageTag = "en-US",
            languageLabel = "English (US)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 3, // af_heart
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Warm",
            recommended = true,
        ),
        VoiceDescriptor(
            id = "kokoro:noah",
            name = "Noah",
            description = "Laid-back, mellow late-night selector tone.",
            languageTag = "en-US",
            languageLabel = "English (US)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 16, // am_michael
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Relaxed",
        ),
        VoiceDescriptor(
            id = "kokoro:clara",
            name = "Clara",
            description = "Crisp British host ideal for focused and ambient sets.",
            languageTag = "en-GB",
            languageLabel = "English (UK)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 21, // bf_emma
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Crisp",
        ),
        VoiceDescriptor(
            id = "kokoro:liam",
            name = "Liam",
            description = "Smooth UK voice that fits night drives and indie queues.",
            languageTag = "en-GB",
            languageLabel = "English (UK)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 26, // bm_george
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Smooth",
        ),
        VoiceDescriptor(
            id = "kokoro:sofia",
            name = "Sofia",
            description = "Bright Spanish-speaking host for Latin and global sets.",
            languageTag = "es",
            languageLabel = "Spanish",
            engine = VoiceEngineType.KOKORO,
            speakerId = 28, // ef_dora
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Bright",
        ),
        VoiceDescriptor(
            id = "kokoro:elena",
            name = "Elena",
            description = "Soft French delivery for chill and acoustic mixes.",
            languageTag = "fr",
            languageLabel = "French",
            engine = VoiceEngineType.KOKORO,
            speakerId = 30, // ff_siwis
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Soft",
        ),
        VoiceDescriptor(
            id = "kokoro:marco",
            name = "Marco",
            description = "Measured Italian host with natural mid-tempo cadence.",
            languageTag = "it",
            languageLabel = "Italian",
            engine = VoiceEngineType.KOKORO,
            speakerId = 36, // im_nicola
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Measured",
        ),
        VoiceDescriptor(
            id = "kokoro:ana",
            name = "Ana",
            description = "Upbeat Brazilian Portuguese voice for groove and party vibes.",
            languageTag = "pt-BR",
            languageLabel = "Portuguese (BR)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 42, // pf_dora
            modelId = MODEL_KOKORO_FP32,
            license = "Apache-2.0",
            accentTag = "Upbeat",
        ),
        // Kokoro INT8 compact variants
        VoiceDescriptor(
            id = "kokoro-int8:bella",
            name = "Bella (Compact)",
            description = "Smaller quantized Kokoro voice for devices low on storage.",
            languageTag = "en-US",
            languageLabel = "English (US)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 2, // af_bella
            modelId = MODEL_KOKORO_INT8,
            license = "Apache-2.0",
            accentTag = "Compact",
            qualityWarning = "Compact INT8 may introduce faint background whine or clipped syllables on some ARM chips.",
        ),
        VoiceDescriptor(
            id = "kokoro-int8:adam",
            name = "Adam (Compact)",
            description = "Steady quantized host with smaller download size.",
            languageTag = "en-US",
            languageLabel = "English (US)",
            engine = VoiceEngineType.KOKORO,
            speakerId = 11, // am_adam
            modelId = MODEL_KOKORO_INT8,
            license = "Apache-2.0",
            accentTag = "Compact",
            qualityWarning = "Compact INT8 may introduce faint background whine or clipped syllables on some ARM chips.",
        ),
        // Piper lightweight fallback
        VoiceDescriptor(
            id = "piper:amy",
            name = "Amy (Lite)",
            description = "Fast, lightweight offline voice built for low-RAM devices.",
            languageTag = "en-US",
            languageLabel = "English (US)",
            engine = VoiceEngineType.PIPER,
            speakerId = 0,
            modelId = MODEL_PIPER_EN_US_AMY,
            license = "MIT / CC0",
            accentTag = "Lightweight",
        ),
        VoiceDescriptor(
            id = "piper:lessac",
            name = "Lessac (Lite)",
            description = "Clean, crisp lightweight voice with minimal memory usage.",
            languageTag = "en-US",
            languageLabel = "English (US)",
            engine = VoiceEngineType.PIPER,
            speakerId = 0,
            modelId = MODEL_PIPER_EN_US_LESSAC,
            license = "MIT / CC0",
            accentTag = "Clear",
        ),
    )

    fun modelById(id: String?): VoiceModelSpec? = if (id == null) null else models.firstOrNull { it.id == id }
    fun voiceById(id: String): VoiceDescriptor? = voices.firstOrNull { it.id == id }

    fun systemVoiceDescriptor(
        name: String,
        localeLabel: String,
        quality: Int,
        displayName: String = localeLabel,
        languageTag: String = localeLabel,
        accentTag: String = "Instant",
        detailText: String? = null,
    ): VoiceDescriptor =
        VoiceDescriptor(
            id = if (name.isBlank()) SYSTEM_DEFAULT_ID else "system:$name",
            name = displayName,
            description = detailText
                ?: "Built-in offline device speech voice (quality $quality). Works immediately with no download.",
            languageTag = languageTag,
            languageLabel = localeLabel,
            engine = VoiceEngineType.SYSTEM_FALLBACK,
            speakerId = 0,
            modelId = null,
            license = "Device OS",
            accentTag = accentTag,
            systemVoiceName = name,
        )
}
