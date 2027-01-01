package com.example.data.local

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Durable cleanup ledger (P0-03): an incomplete rollback must remain discoverable and
 * retryable until every artifact is VERIFIED gone.
 *
 * Before a rollback deletes anything, it writes a ledger record for the project. The
 * record is removed only after every artifact — workspace directory, preview database
 * and sidecars, editor drafts, restoration journal entry, database row — is confirmed
 * deleted. A deletion failure leaves the record on disk; startup recovery re-runs the
 * cleanup until it converges. Cleanup is idempotent: deleting already-absent artifacts
 * is a no-op, so repeated restarts always make progress once the underlying failure
 * is removed.
 *
 * Safety invariant: cleanup never touches a project row whose restoreState is
 * "active" — an activated (successfully restored) project is never rollback target.
 */
class RestorationCleanupLedger(private val context: Context) {

    private val dir = File(context.noBackupFilesDir, "cleanup-ledger")

    /** Test-only fault injection: when set, deleting the named artifact kind fails. */
    @Volatile
    var faultInjection: String? = null

    class InjectedCleanupFault(kind: String) : Exception("injected cleanup fault at $kind")

    @Synchronized
    fun record(projectId: Long) {
        dir.mkdirs()
        val f = File(dir, "$projectId.json")
        if (f.isFile) return // already recorded — evidence must not be rewritten concurrently
        val tmp = File(dir, "$projectId.json.part")
        tmp.writeText(JSONObject().apply {
            put("projectId", projectId)
            put("recordedAt", System.currentTimeMillis())
        }.toString())
        if (!tmp.renameTo(f)) {
            if (tmp.isFile) {
                tmp.copyTo(f, overwrite = true)
                tmp.delete()
            }
            // If tmp vanished a concurrent record() already installed the file — the
            // evidence exists either way, which is all the durability contract needs.
        }
    }

    /** Project ids with incomplete cleanup — durable evidence surviving restarts. */
    fun pending(): List<Long> {
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }
    }

    fun hasPending(projectId: Long): Boolean = File(dir, "$projectId.json").isFile

    private fun maybeInject(kind: String) {
        if (faultInjection == kind) throw InjectedCleanupFault(kind)
    }

    /**
     * Delete one artifact and VERIFY it is gone. Returns false when deletion failed or
     * the artifact still exists afterwards — the ledger record must be retained.
     */
    private fun deleteVerified(target: File, kind: String): Boolean {
        maybeInject(kind)
        return try {
            if (target.exists()) {
                if (target.isDirectory) target.deleteRecursively() else target.delete()
            }
            !target.exists()
        } catch (e: InjectedCleanupFault) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Run every cleanup step for [projectId]. Returns true only when ALL artifacts are
     * verified gone and the ledger record has been removed. Idempotent.
     */
    fun runCleanup(
        projectId: Long,
        workspaceDir: File,
        previewDbBaseName: String,
        draftsDir: File?,
        deleteDbRow: () -> Boolean,
        finishJournal: () -> Unit
    ): Boolean {
        if (!hasPending(projectId)) record(projectId)
        var complete = true
        // Filesystem artifacts first; each independently verified.
        try {
            if (!deleteVerified(workspaceDir, "workspace")) complete = false
        } catch (e: InjectedCleanupFault) { complete = false }
        val dbFile = context.getDatabasePath(previewDbBaseName)
        for (sidecar in listOf("", "-wal", "-shm", "-journal")) {
            try {
                if (!deleteVerified(File(dbFile.path + sidecar), "preview_db")) complete = false
            } catch (e: InjectedCleanupFault) { complete = false }
        }
        if (draftsDir != null) {
            try {
                if (!deleteVerified(draftsDir, "drafts")) complete = false
            } catch (e: InjectedCleanupFault) { complete = false }
        }
        // Database row last among data artifacts: only when the row is not activated.
        try {
            maybeInject("db_row")
            val rowGone = try { deleteDbRow() } catch (_: Exception) { false }
            if (!rowGone) complete = false
        } catch (e: InjectedCleanupFault) { complete = false }
        if (!complete) return false
        // Journal entry released only after every artifact is verified gone — the
        // journal plus ledger together are the recovery evidence.
        try {
            finishJournal()
        } catch (_: Exception) {
            return false
        }
        File(dir, "$projectId.json").delete()
        return !hasPending(projectId)
    }
}
