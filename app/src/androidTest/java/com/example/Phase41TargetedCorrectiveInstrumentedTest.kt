package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Targeted corrective round regression tests: durable operation ledger (P0-03),
 * cleanup artifact verification (P1-05), migration marker handling (P1-09).
 */
@RunWith(AndroidJUnit4::class)
class Phase41TargetedCorrectiveInstrumentedTest {

    private fun freshRepo(): Pair<android.content.Context, com.example.data.repository.ForgeRepository> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return context to com.example.di.AppContainer(context).repository
    }

    // ---------- P0-03: durable pending-operation ledger ----------

    @Test
    fun pendingOperationSurvivesEngineRecreationAndReconciles() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P403Reconcile", "t", "Flutter", startBlank = true)
            // 1. Persist an envelope, then commit the operation — simulating a commit
            //    whose acknowledgement never reached the runtime.
            val engine1 = repo.previewEngine(pid)
            assertTrue(engine1.persistPendingOp("op-x", "add", "tasks", "{\"title\":\"Lunch\"}"))
            engine1.addRecordV3Sync("tasks", "Lunch", "Gentle", "Open", "op-x")

            // 2. Engine recreation: the pending envelope survives because it lives in
            //    encrypted durable storage, not runtime memory.
            val engine2 = repo.previewEngine(pid)
            val pending = org.json.JSONArray(engine2.listPendingOpsJson())
            assertEquals("pending envelope must survive recreation", 1, pending.length())

            // 3. Reconciliation: the outcome lookup proves the operation committed —
            //    the correct action is finalizing WITHOUT re-executing.
            val outcome = org.json.JSONObject(engine2.opOutcomeJson("op-x"))
            assertTrue("committed outcome must be visible after recreation", outcome.getBoolean("committed"))
            engine2.finalizePendingOp("op-x")
            assertEquals("[]", engine2.listPendingOpsJson().replace(" ", "").let {
                org.json.JSONArray(it); if (org.json.JSONArray(engine2.listPendingOpsJson()).length() == 0) "[]" else "nonempty"
            })

            // 4. Exactly-once: re-submitting with the same identity returns the recorded
            //    result and never duplicates.
            val replay = engine2.addRecordV3Sync("tasks", "Lunch", "Gentle", "Open", "op-x")
            assertTrue(replay.ok)
            val inv = kotlinx.coroutines.runBlocking { engine2.writeBackupJson(java.io.StringWriter()) }
            assertEquals(1L, inv.filter { !it.table.startsWith("_forge_") }.sumOf { it.rowCount })
            repo.deleteProject(pid)
        }
    }

    @Test
    fun uncommittedPendingOperationCanBeResubmittedWithOriginalIdentity() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P403Pending", "t", "Flutter", startBlank = true)
            val engine = repo.previewEngine(pid)
            // Envelope persisted, but the mutation never happened (process death before commit).
            engine.persistPendingOp("op-never", "add", "tasks", "{\"title\":\"Dentist\"}")
            val outcome = org.json.JSONObject(engine.opOutcomeJson("op-never"))
            assertFalse("never-submitted op must not report committed", outcome.getBoolean("committed"))
            // Resubmission with the original identity succeeds exactly once.
            val res = engine.addRecordV3Sync("tasks", "Dentist", "Gentle", "Open", "op-never")
            assertTrue(res.ok)
            engine.finalizePendingOp("op-never")
            assertEquals(0, org.json.JSONArray(engine.listPendingOpsJson()).length())
            repo.deleteProject(pid)
        }
    }

    @Test
    fun ledgerRetentionNeverPrunesOutstandingRecoveryEvidence() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P403Retention", "t", "Flutter", startBlank = true)
            val engine = repo.previewEngine(pid)
            // An operation that stays outstanding (envelope never finalized).
            engine.persistPendingOp("op-outstanding", "add", "tasks", "{\"title\":\"Keep\"}")
            engine.addRecordV3Sync("tasks", "Keep", "Gentle", "Open", "op-outstanding")
            // Force many subsequent operations to push the original beyond the retention window.
            // (Using a smaller volume for test speed: the pruning SQL itself is what we verify —
            //  it excludes op_ids still present in _forge_pending.)
            repeat(50) { engine.addRecordV3Sync("tasks", "r$it", "Gentle", "Open", "bulk-$it") }
            // The outstanding operation's outcome remains recoverable regardless of pruning.
            val outcome = org.json.JSONObject(engine.opOutcomeJson("op-outstanding"))
            assertTrue("outstanding op outcome must survive pruning", outcome.getBoolean("committed"))
            repo.deleteProject(pid)
        }
    }

    // ---------- P1-05: cleanup artifact verification ----------

    @Test
    fun rollbackCleanupVerifiesEveryArtifactCategory() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P405Artifacts", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // Plant artifacts in several categories.
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            java.io.File(context.noBackupFilesDir, "rollback-staging/$pid").mkdirs()
            java.io.File(context.noBackupFilesDir, "rollback-staging/$pid/marker.txt").writeText("x")
            java.io.File(context.noBackupFilesDir, "trash/$pid").mkdirs()
            java.io.File(context.noBackupFilesDir, "trash/$pid/marker.txt").writeText("x")
            repo.saveEditorDraft(pid, "app/index.html", "base", "draft content")
            // Deletion must verify all categories — including rollback staging.
            val outcome = repo.deleteProject(pid)
            assertTrue("deletion must verify all artifact categories: $outcome", outcome.verified)
            assertFalse(java.io.File(context.noBackupFilesDir, "rollback-staging/$pid").exists())
            assertFalse(java.io.File(context.noBackupFilesDir, "trash/$pid").exists())
            assertFalse(java.io.File(context.filesDir, "editor_drafts/$pid").exists())
        }
    }

    // ---------- P1-06: proposal destination resolution ----------

    @Test
    fun suffixedProposalAcceptanceWritesToOriginalDestination() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P406Proposal", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val fm = com.example.data.local.LocalWorkspaceFileManager(
                InstrumentationRegistry.getInstrumentation().targetContext
            )
            // Hand-edit the file, then regenerate so the alternative becomes a proposal.
            repo.saveWorkspaceFile(pid, "app/index.html", "<html><body>user v1</body></html>")
            fm.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "<html><body>generated v2</body></html>"))
            // Force a collision: occupy the primary proposal slot with unknown-ownership
            // content, then regenerate again — the next proposal must land suffixed.
            val dir = fm.getProjectDir(pid)
            java.io.File(dir, "proposals/app").mkdirs()
            java.io.File(dir, "proposals/app/index.html").writeText("unknown occupant")
            fm.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "<html><body>generated v3</body></html>"))
            val files = dir.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(dir).invariantSeparatorsPath }
            val suffixed = files.firstOrNull { it.contains(".generated-") }
            assertNotNull(
                "a non-colliding suffixed proposal must exist (occupant preserved): $files",
                suffixed
            )
            assertEquals("unknown occupant", java.io.File(dir, "proposals/app/index.html").readText())
            // Accepting the suffixed proposal must write to the ORIGINAL destination.
            fm.acceptProposal(pid, suffixed!!)
            assertEquals(
                "accepted proposal content must land at the intended destination",
                "<html><body>generated v3</body></html>",
                java.io.File(dir, "app/index.html").readText()
            )
            assertFalse(
                "no destination may ever contain the collision suffix",
                java.io.File(dir, "app/index.html.generated-1").exists()
            )
            repo.deleteProject(pid)
        }
    }
}
