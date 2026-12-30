package com.example.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Durable per-project, per-file editor drafts.
 *
 * Drafts are plain files under filesDir/editor_drafts/<projectId>/<encoded-path>.draft
 * written atomically (tmp + rename). The first line is metadata; everything after it is
 * the exact draft text. Drafts survive process death, rotation and navigation, and are
 * pruned after [RETENTION_MS] or when more than [MAX_DRAFTS_PER_PROJECT] accumulate.
 */
class EditorDraftStore(context: Context) {

    data class Draft(
        val projectId: Long,
        val relativePath: String,
        val baseSha256: String,
        val updatedAt: Long,
        val content: String
    )

    private val root = File(context.filesDir, "editor_drafts")

    private fun projectDir(projectId: Long) = File(root, projectId.toString())

    private fun draftFile(projectId: Long, relativePath: String): File {
        // Collision-resistant: a SHA-256 prefix of the full canonical path, so
        // "lib/main.dart" and "lib_main.dart" can never share a draft file.
        val hash = sha256(relativePath).take(16)
        return File(projectDir(projectId), "$hash.draft")
    }

    private fun legacyDraftFile(projectId: Long, relativePath: String): File {
        val encoded = relativePath.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(projectDir(projectId), "$encoded.draft")
    }

    /** Adopt a pre-existing legacy-encoded draft into the collision-resistant name once. */
    private fun migrateLegacy(projectId: Long, relativePath: String) {
        val legacy = legacyDraftFile(projectId, relativePath)
        val target = draftFile(projectId, relativePath)
        if (legacy.isFile && !target.exists()) {
            legacy.renameTo(target)
        }
    }

    suspend fun saveDraft(
        projectId: Long,
        relativePath: String,
        baseSha256: String,
        content: String
    ) = withContext(Dispatchers.IO) {
        writeDraft(projectId, relativePath, baseSha256, content)
    }

    /** Synchronous core — process-teardown flushing only, never from the UI thread. */
    fun writeDraft(
        projectId: Long,
        relativePath: String,
        baseSha256: String,
        content: String
    ) {
        val target = draftFile(projectId, relativePath)
        target.parentFile?.mkdirs()
        val header = "v1|$baseSha256|${System.currentTimeMillis()}|$relativePath"
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(header + "\n" + content)
        if (!tmp.renameTo(target)) {
            // Same-filesystem rename failed; fall back to copy + delete, never a partial file.
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        if (!target.isFile || target.length() == 0L) {
            throw java.io.IOException("Draft write could not be verified")
        }
        prune(projectId)
    }

    suspend fun loadDraft(projectId: Long, relativePath: String): Draft? =
        withContext(Dispatchers.IO) {
            migrateLegacy(projectId, relativePath)
            val file = draftFile(projectId, relativePath)
            if (!file.isFile) return@withContext null
            runCatching {
                val raw = file.readText()
                val nl = raw.indexOf('\n')
                if (nl <= 0) return@runCatching null
                val parts = raw.substring(0, nl).split('|')
                if (parts.size < 4 || parts[0] != "v1") return@runCatching null
                val storedPath = parts.drop(3).joinToString("|")
                if (storedPath != relativePath) return@runCatching null // ownership mismatch: never load
                Draft(
                    projectId = projectId,
                    relativePath = storedPath,
                    baseSha256 = parts[1],
                    updatedAt = parts[2].toLongOrNull() ?: 0L,
                    content = raw.substring(nl + 1)
                )
            }.getOrNull()
        }

    suspend fun listDrafts(projectId: Long): List<Draft> = withContext(Dispatchers.IO) {
        val dir = projectDir(projectId)
        if (!dir.isDirectory) return@withContext emptyList()
        dir.listFiles { f -> f.name.endsWith(".draft") }
            ?.mapNotNull { f ->
                runCatching {
                    val raw = f.readText()
                    val nl = raw.indexOf('\n')
                    if (nl <= 0) return@runCatching null
                    val parts = raw.substring(0, nl).split('|')
                    if (parts.size < 4 || parts[0] != "v1") return@runCatching null
                    Draft(
                        projectId = projectId,
                        relativePath = parts.drop(3).joinToString("|"),
                        baseSha256 = parts[1],
                        updatedAt = parts[2].toLongOrNull() ?: 0L,
                        content = raw.substring(nl + 1)
                    )
                }.getOrNull()
            }
            ?.sortedBy { it.relativePath }
            ?: emptyList()
    }

    suspend fun clearDraft(projectId: Long, relativePath: String) = withContext(Dispatchers.IO) {
        draftFile(projectId, relativePath).delete()
        legacyDraftFile(projectId, relativePath).delete()
        draftFile(projectId, relativePath).let { File(it.parentFile, it.name + ".tmp") }.delete()
    }

    suspend fun clearProject(projectId: Long) = withContext(Dispatchers.IO) {
        projectDir(projectId).deleteRecursively()
    }

    private fun prune(projectId: Long) {
        val dir = projectDir(projectId)
        val files = dir.listFiles { f -> f.name.endsWith(".draft") }?.toList() ?: return
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        files.filter { it.lastModified() < cutoff }.forEach { it.delete() }
        val remaining = files.filter { it.isFile }.sortedByDescending { it.lastModified() }
        remaining.drop(MAX_DRAFTS_PER_PROJECT).forEach { it.delete() }
    }

    companion object {
        const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
        const val MAX_DRAFTS_PER_PROJECT = 40

        fun sha256(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            return digest.digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }
}
