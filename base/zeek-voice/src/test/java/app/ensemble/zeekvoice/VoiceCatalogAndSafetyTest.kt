/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class VoiceCatalogAndSafetyTest {
    @Test fun catalogVoicesReferenceValidModelsAndHaveUserFriendlyNames() {
        assertTrue(VoiceCatalog.voices.isNotEmpty())
        VoiceCatalog.voices.forEach { voice ->
            assertTrue(voice.name.isNotBlank())
            assertTrue(voice.description.isNotBlank())
            assertTrue(voice.license.isNotBlank())
            if (voice.modelId != null) {
                assertNotNull("Missing model ${voice.modelId} for ${voice.id}", VoiceCatalog.modelById(voice.modelId))
            }
        }
        VoiceCatalog.models.forEach { model ->
            assertEquals("Expected 64-char SHA-256 for ${model.id}", 64, model.sha256?.length)
            assertTrue(model.archiveUrl.startsWith("https://"))
            assertTrue(model.archiveBytes > 10_000_000L)
            assertTrue("Expected recommendedPhoneRam for ${model.id}", model.recommendedPhoneRam.isNotBlank())
        }
    }

    @Test fun systemVoiceDeduplicationCollapsesAliasesAndCaseVariants() {
        assertEquals("en-au-x-aua", SystemFallbackVoiceEngine.canonicalVoiceKey("en-AU-x-aua-local"))
        assertEquals("en-au-x-aua", SystemFallbackVoiceEngine.canonicalVoiceKey("en-au-x-aua-embedded"))
        assertTrue(SystemFallbackVoiceEngine.isGenericLocaleAlias("en-AU-language"))
        assertTrue(SystemFallbackVoiceEngine.isGenericLocaleAlias("en-au-default"))
        assertTrue(SystemFallbackVoiceEngine.isGenericLocaleAlias("en-AU"))
        assertEquals(false, SystemFallbackVoiceEngine.isGenericLocaleAlias("en-au-x-aua-local"))
    }

    @Test fun archiveNormalizationStripsRootAndBlocksTraversal() {
        assertEquals("model.onnx", VoiceModelManager.normalizeArchiveEntryPath("kokoro-multi-lang-v1_0/model.onnx"))
        assertEquals("espeak-ng-data/en_dict", VoiceModelManager.normalizeArchiveEntryPath("./kokoro-multi-lang-v1_0/espeak-ng-data/en_dict"))
        assertNull(VoiceModelManager.normalizeArchiveEntryPath("../../evil.sh"))
        assertNull(VoiceModelManager.normalizeArchiveEntryPath("pkg/../escape.onnx"))
        val dest = Files.createTempDirectory("zv-safe").toFile().canonicalFile
        assertNotNull(VoiceModelManager.resolveSafeTarget(dest, "espeak-ng-data/phontab"))
        assertNull(VoiceModelManager.resolveSafeTarget(dest, "../outside.txt"))
        dest.deleteRecursively()
    }

    @Test fun audioSilenceTrimmerAndWavRoundTrip() {
        val sr = 24_000
        val leadSilence = ShortArray(sr / 2)
        val tone = ShortArray(sr / 4) { i -> if (i % 2 == 0) 6000 else -6000 }
        val tailSilence = ShortArray(sr / 2)
        val combined = leadSilence + tone + tailSilence
        val trimmed = AudioSampleRecorder.trimSilence(combined, sampleRate = sr)
        assertTrue("Trimmed length ${trimmed.size} should be smaller than ${combined.size}", trimmed.size < combined.size)
        assertTrue(trimmed.size >= tone.size)

        val tmp = File.createTempFile("zv-test", ".wav")
        try {
            AudioSampleRecorder.writePcm16MonoWav(tmp, trimmed, sr)
            val parsed = AudioSampleRecorder.readPcm16Wav(tmp)
            assertNotNull(parsed)
            assertEquals(sr, parsed!!.second)
            assertEquals(trimmed.size, parsed.first.size)
        } finally {
            tmp.delete()
        }
    }

    @Test fun kokoroLangMappingAndSpeakerIdsMatchUpstreamV10() {
        assertEquals("en-us", SherpaOnnxVoiceEngine.DEFAULT_KOKORO_LANG)
        assertEquals("en-gb", SherpaOnnxVoiceEngine.kokoroLangFor("en-GB"))
        assertEquals("en-gb", SherpaOnnxVoiceEngine.kokoroLangFor("en_gb"))
        assertEquals("en-us", SherpaOnnxVoiceEngine.kokoroLangFor("en-US"))
        assertEquals("en-us", SherpaOnnxVoiceEngine.kokoroLangFor("es"))
        assertEquals("en-us", SherpaOnnxVoiceEngine.kokoroLangFor("pt-BR"))

        assertEquals(3, VoiceCatalog.voiceById("kokoro:maya")?.speakerId)
        assertEquals(16, VoiceCatalog.voiceById("kokoro:noah")?.speakerId)
        assertEquals(21, VoiceCatalog.voiceById("kokoro:clara")?.speakerId)
        assertEquals(26, VoiceCatalog.voiceById("kokoro:liam")?.speakerId)
        assertEquals(28, VoiceCatalog.voiceById("kokoro:sofia")?.speakerId)
        assertEquals(30, VoiceCatalog.voiceById("kokoro:elena")?.speakerId)
        assertEquals(36, VoiceCatalog.voiceById("kokoro:marco")?.speakerId)
        assertEquals(42, VoiceCatalog.voiceById("kokoro:ana")?.speakerId)
        assertEquals(2, VoiceCatalog.voiceById("kokoro-int8:bella")?.speakerId)
        assertEquals(11, VoiceCatalog.voiceById("kokoro-int8:adam")?.speakerId)
        assertEquals(VoiceCatalog.MODEL_PIPER_EN_US_RYAN, VoiceCatalog.voiceById("piper:ryan")?.modelId)
        assertEquals("3–4 GB+ phone RAM", VoiceCatalog.modelById(VoiceCatalog.MODEL_PIPER_EN_US_RYAN)?.recommendedPhoneRam)

        val kokoroVoices = VoiceCatalog.voices.filter { it.engine == VoiceEngineType.KOKORO }
        kokoroVoices.groupBy { it.modelId }.values.forEach { group ->
            assertEquals(group.size, group.map { it.speakerId }.toSet().size)
            assertTrue(group.all { it.speakerId in 0..53 })
        }
    }

    @Test fun onlineTtsEndpointNormalizationAndConfigValidation() {
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            OnlineAiVoiceEngine.speechEndpoint("https://api.openai.com/v1"),
        )
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            OnlineAiVoiceEngine.speechEndpoint("https://api.openai.com/v1/"),
        )
        assertEquals(
            "https://api.openai.com/v1/audio/speech",
            OnlineAiVoiceEngine.speechEndpoint("https://api.openai.com/v1/audio/speech"),
        )
        assertEquals(
            "http://192.168.1.20:8880/v1/audio/speech",
            OnlineAiVoiceEngine.speechEndpoint("http://192.168.1.20:8880/v1"),
        )
        assertNull(OnlineAiVoiceEngine.speechEndpoint(""))
        assertNull(OnlineAiVoiceEngine.speechEndpoint("ftp://example.com/v1"))
        assertNull(OnlineAiVoiceEngine.speechEndpoint("https://"))

        assertEquals(false, OnlineTtsConfig().isConfigured)
        assertEquals(true, OnlineTtsConfig(apiKey = "sk-test").isConfigured)
        assertEquals(
            true,
            OnlineTtsConfig(baseUrl = "http://192.168.1.20:8880/v1", apiKey = "", model = "kokoro", voice = "af_heart").isConfigured,
        )
        assertEquals(false, OnlineTtsConfig(baseUrl = "http://192.168.1.20:8880/v1", model = "").isConfigured)
        assertEquals(false, OnlineTtsConfig(baseUrl = "http://", voice = "nova").isConfigured)
        assertEquals(false, OnlineTtsConfig(baseUrl = "https://", voice = "nova").isConfigured)
        assertEquals(false, OnlineTtsConfig(baseUrl = "ftp://bad.local/v1", voice = "nova").isConfigured)

        val descriptor = OnlineAiVoiceEngine.voiceDescriptor(OnlineTtsConfig(apiKey = "sk-test", voice = "nova"))
        assertEquals("online:nova", descriptor.id)
        assertEquals(VoiceEngineType.ONLINE_OPENAI, descriptor.engine)
    }
}
