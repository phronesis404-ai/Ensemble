/* SPDX-License-Identifier: GPL-3.0-only */
package com.music.spotui.extensions

import app.myspoti.extensions.Action
import app.myspoti.extensions.ExtensionPackage
import app.myspoti.extensions.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BundledExtensionsTest {
    private fun bundledRoot(): File {
        val candidates = listOf(
            File("src/main/assets/extensions"),
            File("base/app/src/main/assets/extensions"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate assets/extensions from ${File(".").absolutePath}")
    }

    @Test
    fun bundledExtensionsPackReadAndExposeAudioAndDownloadSources() {
        val root = bundledRoot()
        for (id in BundledExtensions.BUNDLED_IDS) {
            val dir = File(root, id)
            assertTrue("Missing bundled extension folder: $dir", dir.isDirectory)
            val files = dir.listFiles().orEmpty()
                .filter { it.isFile }
                .associate { it.name to it.readBytes() }
            assertTrue("Missing manifest.json for $id", "manifest.json" in files)
            assertTrue("Missing main.js for $id", "main.js" in files)
            assertTrue("Missing icon.png for $id", "icon.png" in files)

            val manifest = Manifest.parse(files.getValue("manifest.json").decodeToString())
            assertEquals("Folder name must match manifest id", id, manifest.id)
            assertEquals("Manifest problems for $id: ${manifest.problems()}", emptyList<String>(), manifest.problems())

            val zip = ExtensionPackage.packFiles(files)
            val pkg = ExtensionPackage.read(zip)
            assertEquals(id, pkg.manifest.id)
            assertTrue("Expected icon bytes for $id", pkg.icon != null && pkg.icon!!.isNotEmpty())
            val actions = pkg.manifest.actionSet()
            assertTrue("$id should declare audio.source", Action.AUDIO_SOURCE in actions)
            assertTrue("$id should declare download.source", Action.DOWNLOAD_SOURCE in actions)
            val grants = Grants.keys(pkg.manifest)
            assertTrue("$id grants should cover audio.source", Action.AUDIO_SOURCE.key in grants)
            assertTrue("$id grants should cover download.source", Action.DOWNLOAD_SOURCE.key in grants)
        }
    }

    @Test
    fun seedingOrderPlacesObsidianFirstAndQuartzSecond() {
        val root = bundledRoot()
        var registry = Registry()
        for (id in BundledExtensions.BUNDLED_IDS) {
            val manifest = Manifest.parse(File(root, "$id/manifest.json").readText())
            val entry = InstalledExtension(
                id = id,
                name = manifest.name,
                version = manifest.version,
                versionCode = manifest.versionCode,
                author = manifest.author,
                sha256 = "0".repeat(64),
                granted = Grants.keys(manifest),
                source = BundledExtensions.BUNDLED_SOURCE,
            )
            registry = registry.put(entry).firstOnInstall(id, manifest)
        }
        assertEquals(
            listOf("audio.hd.obsidian", "io.github.prakha194.melzo.stream"),
            registry.priority[Action.AUDIO_SOURCE.key],
        )
        assertEquals(
            listOf("audio.hd.obsidian", "io.github.prakha194.melzo.stream"),
            registry.priority[Action.DOWNLOAD_SOURCE.key],
        )
    }

    @Test
    fun obsidianSettingsAllCategorizeCleanlyForInAppSourceUi() {
        val manifest = Manifest.parse(File(bundledRoot(), "${ObsidianSource.ID}/manifest.json").readText())
        assertTrue("Expected Obsidian manifest settings", manifest.settings.isNotEmpty())
        val allowed = setOf("Playback & Matching", "Providers & Keys", "Cloud Pool & APIs", "Actions")
        for (setting in manifest.settings) {
            val group = ObsidianSource.groupKey(setting.key)
            assertTrue("Unexpected group '$group' for ${setting.key}", group in allowed)
        }
    }
}
