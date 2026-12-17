/* SPDX-License-Identifier: GPL-3.0-only */
package app.ensemble.zeekvoice

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/**
 * Manages on-demand neural voice models in app-private storage (`filesDir/zeek-voice/models`).
 * Models live outside `cacheDir`, so clearing app cache or installing APK updates preserves them.
 */
class VoiceModelManager(
    context: Context,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val modelsRoot = File(context.applicationContext.filesDir, "zeek-voice/models")
    private val stagingRoot = File(context.applicationContext.filesDir, "zeek-voice/staging")
    private val activeJobs = ConcurrentHashMap<String, Job>()

    private val _progress = MutableStateFlow<Map<String, ModelProgress>>(emptyMap())
    val progress: StateFlow<Map<String, ModelProgress>> = _progress.asStateFlow()

    init {
        modelsRoot.mkdirs()
        stagingRoot.mkdirs()
        refreshInstalledStates()
    }

    fun modelDir(modelId: String): File = File(modelsRoot, safeId(modelId))

    fun isInstalled(spec: VoiceModelSpec): Boolean {
        val dir = modelDir(spec.id)
        if (!dir.isDirectory) return false
        return spec.requiredFiles.all { rel -> File(dir, rel).exists() }
    }

    fun installedModelIds(): Set<String> =
        VoiceCatalog.models.filter(::isInstalled).mapTo(linkedSetOf()) { it.id }

    fun refreshInstalledStates() {
        val next = LinkedHashMap<String, ModelProgress>()
        VoiceCatalog.models.forEach { spec ->
            val current = _progress.value[spec.id]
            if (current != null && current.status in ACTIVE_STATUSES) {
                next[spec.id] = current
            } else if (isInstalled(spec)) {
                next[spec.id] = ModelProgress(
                    modelId = spec.id,
                    status = ModelInstallStatus.INSTALLED,
                    bytesDownloaded = spec.archiveBytes,
                    totalBytes = spec.archiveBytes,
                )
            } else {
                val partialBytes = partFile(spec.id).takeIf { it.isFile }?.length() ?: 0L
                next[spec.id] = ModelProgress(
                    modelId = spec.id,
                    status = ModelInstallStatus.NOT_INSTALLED,
                    bytesDownloaded = partialBytes,
                    totalBytes = spec.archiveBytes,
                )
            }
        }
        _progress.value = next
    }

    @Synchronized
    fun download(spec: VoiceModelSpec) {
        if (isInstalled(spec)) {
            refreshInstalledStates()
            return
        }
        if (activeJobs[spec.id]?.isActive == true) return
        val job = scope.launch {
            try {
                downloadAndInstall(spec)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                val partial = partFile(spec.id).takeIf { it.isFile }?.length() ?: 0L
                update(spec.id, ModelInstallStatus.NOT_INSTALLED, partial, spec.archiveBytes, null)
                throw cancelled
            } catch (error: Throwable) {
                val partial = partFile(spec.id).takeIf { it.isFile }?.length() ?: 0L
                update(
                    spec.id,
                    ModelInstallStatus.ERROR,
                    partial,
                    spec.archiveBytes,
                    error.message?.take(160) ?: "Download failed",
                )
            } finally {
                activeJobs.remove(spec.id)
            }
        }
        activeJobs[spec.id] = job
    }

    fun cancel(modelId: String) {
        activeJobs.remove(modelId)?.cancel()
    }

    suspend fun remove(modelId: String): Boolean = withContext(Dispatchers.IO) {
        cancel(modelId)
        val ok = runCatching {
            val part = partFile(modelId)
            if (part.exists()) part.delete()
            val dir = modelDir(modelId)
            if (dir.exists()) dir.deleteRecursively() else true
        }.getOrDefault(false)
        refreshInstalledStates()
        ok
    }

    suspend fun removeUnused(keepModelIds: Set<String>): Int = withContext(Dispatchers.IO) {
        var removed = 0
        VoiceCatalog.models.forEach { spec ->
            if (spec.id !in keepModelIds && (isInstalled(spec) || partFile(spec.id).exists())) {
                if (remove(spec.id)) removed++
            }
        }
        removed
    }

    suspend fun totalStorageBytes(): Long = withContext(Dispatchers.IO) {
        dirSize(modelsRoot) + dirSize(stagingRoot)
    }

    private suspend fun downloadAndInstall(spec: VoiceModelSpec) {
        stagingRoot.mkdirs()
        modelsRoot.mkdirs()
        val part = partFile(spec.id)
        var existingBytes = part.takeIf { it.isFile }?.length() ?: 0L
        if (existingBytes >= spec.archiveBytes) {
            part.delete()
            existingBytes = 0L
        }

        val reqBuilder = Request.Builder().url(spec.archiveUrl)
        if (existingBytes in 1L until spec.archiveBytes) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val expectedTotal: Long
        var response = client.newCall(reqBuilder.build()).execute()
        if (response.code == 416 && existingBytes > 0L) {
            response.close()
            part.delete()
            response = client.newCall(Request.Builder().url(spec.archiveUrl).build()).execute()
        }
        response.use { res ->
            if (!res.isSuccessful && res.code != 206) {
                throw IllegalStateException("Server returned HTTP ${res.code}")
            }
            val resumed = res.code == 206 && existingBytes > 0L && part.exists()
            var downloaded = if (resumed) existingBytes else 0L
            val contentLength = res.body.contentLength()
            expectedTotal = when {
                resumed && contentLength > 0L -> existingBytes + contentLength
                contentLength > 0L -> contentLength
                else -> spec.archiveBytes
            }
            if (downloaded > MAX_ARCHIVE_BYTES || expectedTotal > MAX_ARCHIVE_BYTES) {
                throw IllegalStateException("Voice model exceeds maximum allowed size")
            }
            update(spec.id, ModelInstallStatus.DOWNLOADING, downloaded, expectedTotal, null)

            FileOutputStream(part, resumed).use { out ->
                res.body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var lastEmit = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        downloaded += read
                        if (downloaded > MAX_ARCHIVE_BYTES) {
                            throw IllegalStateException("Voice model exceeded safety size limit")
                        }
                        out.write(buffer, 0, read)
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            update(spec.id, ModelInstallStatus.DOWNLOADING, downloaded, expectedTotal, null)
                        }
                    }
                    out.flush()
                }
            }
        }

        val expectedHash = spec.sha256?.trim()?.lowercase()?.takeIf(String::isNotBlank)
        if (expectedHash != null) {
            update(spec.id, ModelInstallStatus.VERIFYING, part.length(), expectedTotal, null)
            val actualHash = sha256(part)
            if (actualHash != expectedHash) {
                part.delete()
                throw IllegalStateException("Checksum mismatch — download discarded")
            }
        }

        update(spec.id, ModelInstallStatus.EXTRACTING, part.length(), expectedTotal, null)
        val tmpDir = File(stagingRoot, "${safeId(spec.id)}.extract")
        if (tmpDir.exists()) tmpDir.deleteRecursively()
        tmpDir.mkdirs()

        try {
            extractArchive(part, tmpDir, spec.fileFormat)
            currentCoroutineContext().ensureActive()
            val missing = spec.requiredFiles.filterNot { File(tmpDir, it).exists() }
            if (missing.isNotEmpty()) {
                throw IllegalStateException("Model archive missing: ${missing.joinToString()}")
            }
            val finalDir = modelDir(spec.id)
            if (finalDir.exists()) finalDir.deleteRecursively()
            if (!tmpDir.renameTo(finalDir)) {
                tmpDir.copyRecursively(finalDir, overwrite = true)
                tmpDir.deleteRecursively()
            }
            part.delete()
            update(spec.id, ModelInstallStatus.INSTALLED, spec.archiveBytes, spec.archiveBytes, null)
        } catch (t: Throwable) {
            tmpDir.deleteRecursively()
            throw t
        }
    }

    private suspend fun extractArchive(archive: File, destDir: File, format: String) {
        val canonicalDest = destDir.canonicalFile
        when (format.lowercase()) {
            "zip" -> ZipInputStream(BufferedInputStream(FileInputStream(archive))).use { zip ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val rel = normalizeArchiveEntryPath(entry.name) ?: continue
                    val target = resolveSafeTarget(canonicalDest, rel)
                        ?: throw SecurityException("Unsafe archive entry: ${entry.name}")
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { zip.copyTo(it) }
                    }
                    zip.closeEntry()
                }
            }
            "tar.bz2", "tbz2", "tar.gz", "tgz", "tar" -> {
                val baseStream: InputStream = BufferedInputStream(FileInputStream(archive), 64 * 1024)
                val unpacked: InputStream = when (format.lowercase()) {
                    "tar.bz2", "tbz2" -> BZip2CompressorInputStream(baseStream, true)
                    "tar.gz", "tgz" -> GZIPInputStream(baseStream)
                    else -> baseStream
                }
                TarArchiveInputStream(unpacked).use { tar ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = tar.nextEntry ?: break
                        if (entry.isSymbolicLink || entry.isLink) continue
                        val rel = normalizeArchiveEntryPath(entry.name) ?: continue
                        val target = resolveSafeTarget(canonicalDest, rel)
                            ?: throw SecurityException("Unsafe archive entry: ${entry.name}")
                        if (entry.isDirectory) {
                            target.mkdirs()
                        } else {
                            target.parentFile?.mkdirs()
                            FileOutputStream(target).use { tar.copyTo(it) }
                        }
                    }
                }
            }
            else -> throw IllegalArgumentException("Unsupported model archive format: $format")
        }
    }

    private suspend fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun partFile(modelId: String): File = File(stagingRoot, "${safeId(modelId)}.part")

    private fun update(modelId: String, status: ModelInstallStatus, bytes: Long, total: Long, error: String?) {
        _progress.update { prev ->
            prev + (modelId to ModelProgress(modelId, status, bytes, total, error))
        }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun safeId(id: String): String = id.replace(Regex("[^A-Za-z0-9._-]"), "_")

    companion object {
        private const val MAX_ARCHIVE_BYTES = 1024L * 1024L * 1024L // 1 GB safety cap
        private val ACTIVE_STATUSES = setOf(
            ModelInstallStatus.DOWNLOADING,
            ModelInstallStatus.VERIFYING,
            ModelInstallStatus.EXTRACTING,
        )

        /**
         * Strips the single wrapper directory common to sherpa-onnx release tarballs
         * (e.g. `kokoro-multi-lang-v1_0/model.onnx` -> `model.onnx`) and rejects traversal paths.
         */
        fun normalizeArchiveEntryPath(raw: String): String? {
            val cleaned = raw.replace('\\', '/').trimStart('/').removePrefix("./")
            if (cleaned.isBlank() || cleaned.contains('\u0000')) return null
            val parts = cleaned.split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts.any { it == ".." || it == "." }) return null
            val stripped = if (parts.size > 1) parts.drop(1) else parts
            return stripped.joinToString("/").takeIf(String::isNotBlank)
        }

        fun resolveSafeTarget(canonicalDest: File, relativePath: String): File? {
            val target = File(canonicalDest, relativePath).canonicalFile
            val rootPath = canonicalDest.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
            return target.takeIf { it.path.startsWith(rootPath) }
        }
    }
}
