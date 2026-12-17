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

        assertEquals(16, VoiceCatalog.voiceById("kokoro:noah")?.speakerId)
        assertEquals(26, VoiceCatalog.voiceById("kokoro:liam")?.speakerId)
        assertEquals(36, VoiceCatalog.voiceById("kokoro:marco")?.speakerId)
        assertEquals(11, VoiceCatalog.voiceById("kokoro-int8:adam")?.speakerId)
        assertEquals(VoiceCatalog.MODEL_PIPER_EN_US_RYAN, VoiceCatalog.voiceById("piper:ryan")?.modelId)
        assertEquals("3–4 GB+ phone RAM", VoiceCatalog.modelById(VoiceCatalog.MODEL_PIPER_EN_US_RYAN)?.recommendedPhoneRam)
        assertEquals(VoiceCatalog.MODEL_PIPER_EN_GB_ALAN, VoiceCatalog.voiceById("piper:alan")?.modelId)
        assertEquals("3–4 GB+ phone RAM", VoiceCatalog.modelById(VoiceCatalog.MODEL_PIPER_EN_GB_ALAN)?.recommendedPhoneRam)

        // Zeek is male: ensure removed female voices stay out of the catalog and OS filter works.
        listOf(
            "kokoro:maya", "kokoro:clara", "kokoro:sofia", "kokoro:elena", "kokoro:ana",
            "kokoro-int8:bella", "piper:amy", "piper:lessac",
        ).forEach { removed ->
            assertNull("Female voice $removed should be removed", VoiceCatalog.voiceById(removed))
        }
        assertEquals(true, SystemFallbackVoiceEngine.isLikelyFemaleVoice("en-US-female-local"))
        assertEquals(true, SystemFallbackVoiceEngine.isLikelyFemaleVoice("en-us-x-sff-local"))
        assertEquals(false, SystemFallbackVoiceEngine.isLikelyFemaleVoice("en-us-x-iom-local"))
        assertEquals(false, SystemFallbackVoiceEngine.isLikelyFemaleVoice("en-GB-male-local"))

        val kokoroVoices = VoiceCatalog.voices.filter { it.engine == VoiceEngineType.KOKORO }
        kokoroVoices.groupBy { it.modelId }.values.forEach { group ->
            assertEquals(group.size, group.map { it.speakerId }.toSet().size)
            assertTrue(group.all { it.speakerId in 0..53 })
        }
    }
}
