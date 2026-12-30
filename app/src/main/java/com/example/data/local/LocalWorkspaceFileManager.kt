package com.example.data.local

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

data class WorkspaceFileNode(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val language: String
)

data class ImportedModelArtifact(
    val localPath: String,
    val sizeMb: Int,
    val displayName: String,
    val sha256Hex: String,
    val detectedFormat: String
)

/**
 * Sandboxed local filesystem manager for full-stack on-device projects.
 * Operates strictly within app-private storage (filesDir/workspaces) and uses Android's
 * zero-permission Storage Access Framework (SAF) ContentResolver for user-initiated imports/exports.
 */
class LocalWorkspaceFileManager(private val context: Context) {

    private val workspacesRoot: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    private val modelsRoot: File
        get() = File(context.filesDir, "litert_models").apply { mkdirs() }

    private val adaptersRoot: File
        get() = File(context.filesDir, "lora_adapters").apply { mkdirs() }

    fun getProjectDir(projectId: Long): File =
        File(workspacesRoot, "project_$projectId").apply { mkdirs() }

    private val writes = Mutex()

    // The last generated digest is outside the editable and exportable workspace.
    // A pre-upgrade file with no digest must be treated as user owned.
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun atomicWrite(target: File, text: String) {
        val parent = requireNotNull(target.parentFile)
        parent.mkdirs()
        val tmp = File.createTempFile(".forge-", ".part", parent)
        try {
            tmp.outputStream().use { stream ->
                stream.write(text.toByteArray())
                stream.fd.sync()
            }
            if (!tmp.renameTo(target)) throw java.io.IOException("Could not commit file")
        } finally {
            tmp.delete()
        }
    }

    private fun archive(id: Long, path: String, old: String) {
        val root = File(context.noBackupFilesDir, "history/$id/$path")
        val entries = root.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }
        val last = entries.maxOfOrNull { it.name.substringBefore('-').toLongOrNull() ?: 0L } ?: 0L
        val revision = maxOf(System.currentTimeMillis(), last + 1)
        atomicWrite(File(root, "$revision-${digest(old)}"), old)
        entries.sortedByDescending { it.name }.drop(19).forEach { it.delete() }
    }

    suspend fun writeProjectFiles(projectId: Long, files: Map<String, String>) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val dir = getProjectDir(projectId)
                val state = File(context.noBackupFilesDir, "generated/$projectId")
                files.forEach { (path, content) ->
                    val target = File(dir, sanitizeRelativePath(path))
                    val stamp = File(state, digest(path))
                    val old = target.takeIf { it.isFile }?.readText()
                    val candidate = File(dir, "proposals/$path")
                    if (old != null && old != content &&
                        (!stamp.isFile || stamp.readText() != digest(old))) {
                        if (candidate.isFile && candidate.readText() != content) {
                            archive(projectId, "proposals/$path", candidate.readText())
                        }
                        atomicWrite(candidate, content)
                    } else {
                        if (old != content) atomicWrite(target, content)
                        atomicWrite(stamp, digest(content))
                        candidate.delete()
                    }
                }
            }
        }

    suspend fun writeSingleFile(projectId: Long, relativePath: String, content: String) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                if (path.startsWith("proposals/") || path.split('/').any { it.startsWith(".forge-") }) {
                    throw java.io.IOException("Generated proposals are read only")
                }
                val target = File(getProjectDir(projectId), path)
                if (target.isFile) archive(projectId, path, target.readText())
                atomicWrite(target, content)
            }
        }

    suspend fun readSingleFile(projectId: Long, relativePath: String): String =
        withContext(Dispatchers.IO) {
            val target = File(getProjectDir(projectId), sanitizeRelativePath(relativePath))
            if (target.isFile) target.readText() else ""
        }

    suspend fun restorePrevious(projectId: Long, relativePath: String, redo: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                val fromPath = if (redo) "redo/$path" else path
                val history = File(context.noBackupFilesDir, "history/$projectId/$fromPath")
                val previous = history.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }
                    ?.maxByOrNull { it.name } ?: return@withLock false
                val target = File(getProjectDir(projectId), path)
                val restored = previous.readText()
                if (target.isFile) archive(projectId, if (redo) path else "redo/$path", target.readText())
                atomicWrite(target, restored)
                previous.delete()
                true
            }
        }

    suspend fun deleteSingleFile(projectId: Long, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                val target = File(getProjectDir(projectId), path)
                if (target.isFile) archive(projectId, path, target.readText())
                target.isFile && target.delete()
            }
        }

    suspend fun deleteProjectDir(projectId: Long): Boolean =
        withContext(Dispatchers.IO) {
            val dir = File(workspacesRoot, "project_$projectId")
            File(context.noBackupFilesDir, "history/$projectId").deleteRecursively()
            File(context.noBackupFilesDir, "generated/$projectId").deleteRecursively()
            dir.exists() && dir.deleteRecursively()
        }

    suspend fun snapshotForExport(id: Long): LinkedHashMap<String, String> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val root = getProjectDir(id)
                val result = linkedMapOf<String, String>()
                root.walkTopDown().onEnter { it != File(root, "proposals") }
                    .filter { it.isFile && !it.name.startsWith(".forge-") }
                    .forEach { file -> result[file.relativeTo(root).invariantSeparatorsPath] = file.readText() }
                result
            }
        }

    suspend fun listProjectFiles(projectId: Long): List<WorkspaceFileNode> =
        withContext(Dispatchers.IO) {
            val dir = getProjectDir(projectId)
            if (!dir.exists()) return@withContext emptyList()
            dir.walkTopDown()
                .filter { it.isFile && !it.name.startsWith(".forge-") }
                .map { file ->
                    val rel = file.relativeTo(dir).path.replace("\\", "/")
                    WorkspaceFileNode(
                        relativePath = rel,
                        name = file.name,
                        sizeBytes = file.length(),
                        lastModified = file.lastModified(),
                        language = inferLanguage(file.name)
                    )
                }
                .sortedBy { it.relativePath }
                .toList()
        }

    suspend fun saveAdapterArtifact(adapterName: String, payloadJson: String): String =
        withContext(Dispatchers.IO) {
            val safe = adapterName.replace(Regex("[^a-zA-Z0-9_-]"), "_").lowercase()
            val file = File(adaptersRoot, "${safe}.fladapter.json")
            file.writeText(payloadJson, Charsets.UTF_8)
            file.absolutePath
        }

    suspend fun readAdapterArtifact(localPath: String): String? =
        withContext(Dispatchers.IO) {
            if (localPath.isBlank()) return@withContext null
            val file = File(localPath)
            if (file.exists() && file.isFile) file.readText(Charsets.UTF_8) else null
        }

    /**
     * Copies a user-selected model file via zero-permission SAF URI into app-private model storage,
     * computing a real streaming SHA-256 digest and inspecting binary magic bytes (GGUF / TFL3 / ONNX).
     */
    suspend fun importModelFromSafUri(uri: Uri, fallbackName: String): ImportedModelArtifact =
        withContext(Dispatchers.IO) {
            val safeName = fallbackName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "local_model_${System.currentTimeMillis()}.litertlm" }
            require(safeName.endsWith(".litertlm", ignoreCase = true)) { "Choose a .litertlm file" }
            val dest = File(modelsRoot, "${java.util.UUID.randomUUID()}_$safeName")
            val stagingDest = File(modelsRoot, "${dest.name}.part")
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val headerBytes = ByteArray(16)
            var headerFilled = 0

            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    stagingDest.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (headerFilled < headerBytes.size) {
                                val toCopy = minOf(read, headerBytes.size - headerFilled)
                                System.arraycopy(buffer, 0, headerBytes, headerFilled, toCopy)
                                headerFilled += toCopy
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            totalBytes += read
                        }
                    }
                } ?: throw IllegalStateException("Could not open the selected file")
                if (totalBytes <= 0L) {
                    throw IllegalStateException("The selected file is empty")
                }
                require(totalBytes > 1024) { "Model is incomplete" }
                require(detectBinaryModelFormat(headerBytes, headerFilled, safeName) == "LITERTLM") {
                    "Choose a LiteRT-LM model"
                }
                check(stagingDest.renameTo(dest)) { "Cannot install model file" }
            } catch (e: Exception) {
                stagingDest.delete()
                throw e
            }

            val sizeMb = ((totalBytes / (1024 * 1024)).toInt()).coerceAtLeast(1)
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val detectedFormat = detectBinaryModelFormat(headerBytes, headerFilled, safeName)
            ImportedModelArtifact(
                localPath = dest.absolutePath,
                sizeMb = sizeMb,
                displayName = safeName,
                sha256Hex = sha256,
                detectedFormat = detectedFormat
            )
        }

    fun detectBinaryModelFormat(header: ByteArray, length: Int, fileName: String): String {
        if (length >= 4 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() &&
            header[3] == 'F'.code.toByte()
        ) {
            return "GGUF"
        }
        if (length >= 8 &&
            header[4] == 'T'.code.toByte() &&
            header[5] == 'F'.code.toByte() &&
            header[6] == 'L'.code.toByte() &&
            header[7] == '3'.code.toByte()
        ) {
            return "LITERT"
        }
        val ext = fileName.substringAfterLast('.', "").uppercase()
        return when (ext) {
            "TFLITE", "TASK", "LITERT" -> "LITERT"
            "LITERTLM" -> "LITERTLM"
            "ONNX" -> "ONNX"
            else -> "GGUF"
        }
    }

    suspend fun readTextFromSafUri(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            val buffer = CharArray(65_537)
            var length = 0
            while (length < buffer.size) {
                val n = it.read(buffer, length, buffer.size - length)
                if (n < 0) break
                length += n
            }
            require(length <= 65_536) { "Document exceeds 65,536 characters. Split it before importing." }
            String(buffer, 0, length)
        } ?: ""
    }

    suspend fun writeBundleToSafUri(uri: Uri, content: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                (context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false).use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                true
            } catch (_: Exception) {
                false
            }
        }

    fun buildZipBytes(files: Map<String, String>): ByteArray {
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            files.forEach { (relPath, content) ->
                val cleanPath = sanitizeRelativePath(relPath)
                zos.putNextEntry(java.util.zip.ZipEntry(cleanPath))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    suspend fun writeZipToSafUri(uri: Uri, files: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false
                java.util.zip.ZipOutputStream(stream.buffered()).use { zip ->
                    files.forEach { (path, text) ->
                        zip.putNextEntry(java.util.zip.ZipEntry(sanitizeRelativePath(path)))
                        zip.write(text.toByteArray())
                        zip.closeEntry()
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }

    private fun sanitizeRelativePath(path: String): String {
        return path.replace("\\", "/")
            .split("/")
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
            .ifBlank { "untitled.txt" }
    }

    private fun inferLanguage(fileName: String): String = when {
        fileName.endsWith(".dart") -> "Dart / Flutter"
        fileName.endsWith(".html") -> "HTML5 App"
        fileName.endsWith(".css") -> "CSS"
        fileName.endsWith(".js") -> "JavaScript"
        fileName.endsWith(".yaml") || fileName.endsWith(".yml") -> "YAML"
        fileName.endsWith(".sql") -> "SQL"
        fileName.endsWith(".json") -> "JSON"
        fileName.endsWith(".kt") -> "Kotlin"
        fileName.endsWith(".md") -> "Markdown"
        else -> "Text"
    }
}
