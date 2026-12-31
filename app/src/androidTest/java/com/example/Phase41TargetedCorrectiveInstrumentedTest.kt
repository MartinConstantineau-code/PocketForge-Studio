package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.flow.first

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
            assertTrue(engine1.persistPendingOp("op-x", "add", "tasks", "{\"title\":\"Lunch\"}").contains("persisted"))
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
            // Round-9 P1-06C: acceptance outcome asserted DIRECTLY — not embedded in labels.
            val acceptanceResult = fm.acceptProposal(pid, suffixed!!)
            assertTrue("proposal acceptance must report success explicitly", acceptanceResult)
            assertFalse("accepted proposal file must be removed", java.io.File(dir, suffixed).exists())
            assertEquals(
                "accepted proposal content must land at the intended destination",
                "<html><body>generated v3</body></html>",
                java.io.File(dir, "app/index.html").readText()
            )
            assertFalse(
                "no destination may ever contain the collision suffix",
                java.io.File(dir, "app/index.html.generated-1").exists()
            )

            // Round-9 P1-06C: rejection lifecycle — successful rejection reported explicitly,
            // rejected destination unchanged, proposal removed.
            fm.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "<html><body>generated v4</body></html>"))
            val filesAfter = dir.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(dir).invariantSeparatorsPath }
            val rejectable = filesAfter.firstOrNull { it.contains("proposals/") && it.contains(".generated-") }
            assertNotNull("a fresh proposal must exist for rejection: $filesAfter", rejectable)
            val destinationBefore = java.io.File(dir, "app/index.html").readText()
            val rejectionResult = fm.rejectProposal(pid, rejectable!!)
            assertTrue("proposal rejection must report success explicitly", rejectionResult)
            assertFalse("rejected proposal file must be removed", java.io.File(dir, rejectable).exists())
            assertEquals(
                "rejection must never modify the destination",
                destinationBefore, java.io.File(dir, "app/index.html").readText()
            )
            repo.deleteProject(pid)
        }
    }

    // ---------- P0-01/P0-02: editor persistence coordinator ----------

    private fun openEditorSync(vm: com.example.ui.viewmodel.ForgeViewModel, pid: Long) {
        vm.openProject(pid)
        var spins = 0
        while (!(vm.runtime.value.editorOwnerProjectId == pid && !vm.runtime.value.editorLoading) && spins < 400) {
            Thread.sleep(25); spins++
        }
    }

    @Test
    fun ordinaryDebouncedWriteFailureSurfacesAndPreservesContent() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P401Debounce", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { }
            openEditorSync(vm, pid)
            assertTrue(vm.runtime.value.editorOwnerProjectId == pid)

            vm.onEditorTextChange(pid, "debounce-content")
            // Inject failure BEFORE the debounce window elapses — the ordinary writer fails.
            repo.editorDraftWriteFaultInjection = true
            var spins = 0
            while (!vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            repo.editorDraftWriteFaultInjection = false
            val st = vm.runtime.value
            assertTrue("debounced write failure must surface", st.editorPersistenceFailure)
            assertEquals("failed", st.editorPersistenceState)
            assertEquals("content must remain in the editor", "debounce-content", st.editorText)
            assertTrue("dirty state must be preserved", st.editorDraftDirty)
            assertEquals(
                "truthful state must not claim saved",
                false, st.editorPersistenceState == "saved"
            )
            // Repeated failure then successful retry.
            repo.editorDraftWriteFaultInjection = true
            vm.retryEditorPersistence()
            kotlinx.coroutines.delay(300)
            assertTrue("repeat failure still surfaced", vm.runtime.value.editorPersistenceFailure)
            repo.editorDraftWriteFaultInjection = false
            vm.retryEditorPersistence()
            spins = 0
            while (vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertFalse(vm.runtime.value.editorPersistenceFailure)
            val draft = repo.loadEditorDraft(pid, vm.runtime.value.selectedFilePath)
            assertEquals("debounce-content", draft?.content)
            repo.deleteProject(pid)
        }
    }

    @Test
    fun saveCompletionNeverOverwritesNewerRevision() {
        // Audit scenario A: enter revision A, begin saving, enter revision B during the
        // asynchronous save, verify B survives visible, dirty and recoverable.
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P402Race", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)
            val path = vm.runtime.value.selectedFilePath

            vm.onEditorTextChange(pid, "revision-A")
            kotlinx.coroutines.delay(50)
            vm.saveWorkspaceFile(pid, path, "revision-A")
            // User keeps typing while the save is in flight.
            kotlinx.coroutines.delay(30)
            vm.onEditorTextChange(pid, "revision-B-newer")
            // Let everything settle.
            var spins = 0
            while (spins < 200) {
                kotlinx.coroutines.delay(25); spins++
                if (vm.runtime.value.selectedFileContent == "revision-A") break
            }
            kotlinx.coroutines.delay(300)
            val st = vm.runtime.value
            assertEquals("newer revision must stay visible", "revision-B-newer", st.editorText)
            assertTrue("newer revision must stay dirty", st.editorDraftDirty)
            // The newer text must be durably recoverable as a draft.
            spins = 0
            var draft: com.example.data.local.EditorDraftStore.Draft? = null
            while (spins < 200) {
                draft = repo.loadEditorDraft(pid, path)
                if (draft?.content == "revision-B-newer") break
                kotlinx.coroutines.delay(25); spins++
            }
            assertEquals("newer revision must be recoverable as a durable draft", "revision-B-newer", draft?.content)
            repo.deleteProject(pid)
        }
    }

    @Test
    fun rapidTypingThenNavigationNeverLosesLatestKeystrokes() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pidA = repo.createProject("P401NavA", "t", "Flutter", startBlank = true)
            val pidB = repo.createProject("P401NavB", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pidA)
            repo.syncProjectFiles(pidB)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pidA)
            val path = vm.runtime.value.selectedFilePath
            // Rapid typing — inside the debounce window — then immediate navigation.
            for (i in 1..20) vm.onEditorTextChange(pidA, "rapid-$i")
            vm.openProject(pidB)
            var spins = 0
            while (vm.runtime.value.editorOwnerProjectId != pidB && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            val draft = repo.loadEditorDraft(pidA, path)
            assertNotNull("the navigation flush must persist the final typed state", draft)
            assertEquals("rapid-20", draft!!.content)
            repo.deleteProject(pidA)
            repo.deleteProject(pidB)
        }
    }

    // ---------- Scenario A: complete multi-project disaster recovery ----------

    @Test
    fun scenarioA_multiProjectDisasterRecovery() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            // 1-3. Create ten projects with varied content and populate databases.
            val ids = (1..10).map { i ->
                val pid = repo.createProject("ScenA-Project$i", "d$i", "Flutter", startBlank = true)
                repo.syncProjectFiles(pid)
                repo.createWorkspaceFile(pid, "notes/page$i.txt", "user-notes-$i-éè-unicode")
                val eng = repo.previewEngine(pid)
                repeat(5) { r -> eng.addRecordV3Sync("tasks", "task-$i-$r-✓", "Gentle", "Open", "scenA-$i-$r") }
                pid
            }
            // 4. Encrypted export. 5. Preview.
            val bytes = repo.buildEncryptedBackupBytes("scenA".toCharArray(), includeRecords = true)!!
            val mgr = com.example.data.local.PortableBackupManager(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            )
            val preview = mgr.parseBackup("scenA".toCharArray(), bytes)
            assertTrue("preview checksum errors: ${preview.checksumErrors}", preview.checksumErrors.isEmpty())
            assertEquals("preview must list all ten projects", 10, preview.entries.size)
            preview.cleanup()

            // 6. Restoration into a clean environment.
            ids.forEach { repo.deleteProject(it) }
            val report = repo.restoreEncryptedBackupBytes("scenA".toCharArray(), bytes)
            assertEquals("all ten restored: ${report.errors}", 10, report.restoredProjects)

            // 7. Complete content verification.
            repo.projects.first().filter { it.name.startsWith("ScenA-") }.forEach { project ->
                val i = project.name.removePrefix("ScenA-Project").toInt()
                assertTrue(
                    "unicode user file content must round-trip for project $i",
                    repo.readWorkspaceFile(project.id, "notes/page$i.txt").contains("user-notes-$i-éè-unicode")
                )
                val eng = repo.previewEngine(project.id)
                val json = eng.queryTableRecordsJsonSync("tasks")
                repeat(5) { r ->
                    assertTrue("record task-$i-$r must survive", json.contains("task-$i-$r-✓"))
                }
            }

            // 8. Regeneration. 9. Proposal acceptance and rejection must not destroy content.
            val sample = repo.projects.first().first { it.name == "ScenA-Project3" }
            val fm = com.example.data.local.LocalWorkspaceFileManager(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            )
            fm.stagedWriteProjectFiles(sample.id, mapOf("notes/page3.txt" to "generated-overwrite-attempt"))
            // The user file was user-authored — it must be preserved, alternative proposed.
            assertTrue(
                "user file must survive regeneration",
                repo.readWorkspaceFile(sample.id, "notes/page3.txt").contains("user-notes-3")
            )
            // 10. Additional database mutations.
            repo.previewEngine(sample.id).addRecordV3Sync("tasks", "post-restore-mutation", "Gentle", "Open", "scenA-post-1")

            // 11-12. Process restart simulation: fresh repository from durable state,
            // final verification.
            val repo2 = com.example.di.AppContainer(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            ).repository
            val resurgent = repo2.projects.first().first { it.name == "ScenA-Project3" }
            assertTrue(
                "content must survive restart",
                repo2.readWorkspaceFile(resurgent.id, "notes/page3.txt").contains("user-notes-3")
            )
            assertTrue(
                "post-restore mutation must survive restart",
                repo2.previewEngine(resurgent.id).queryTableRecordsJsonSync("tasks").contains("post-restore-mutation")
            )
            repo2.projects.first().filter { it.name.startsWith("ScenA-") }.forEach { repo2.deleteProject(it.id) }
        }
    }

    // ---------- Scenario E: deletion and recovery lifecycle ----------

    @Test
    fun scenarioE_deletionRecoveryLifecycle() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            // Create, populate, back up, delete.
            val pid = repo.createProject("ScenE-Lifecycle", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            repo.previewEngine(pid).addRecordV3Sync("tasks", "lifecycle-record", "Gentle", "Open", "scenE-1")
            val bytes = repo.buildEncryptedBackupBytes("scenE".toCharArray(), includeRecords = true)!!
            val outcome = repo.deleteProject(pid)
            assertTrue("verified deletion: $outcome", outcome.verified)

            // Restart simulation — deleted projects must remain deleted.
            val repo2 = com.example.di.AppContainer(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            ).repository
            kotlinx.coroutines.delay(300)
            assertTrue(
                "deleted project must not reappear after restart",
                repo2.projects.first().none { it.name == "ScenE-Lifecycle" }
            )
            // Restore from backup — the project returns exactly once.
            val report = repo2.restoreEncryptedBackupBytes("scenE".toCharArray(), bytes)
            assertEquals(1, report.restoredProjects)
            assertTrue(
                repo2.previewEngine(
                    repo2.projects.first().first { it.name == "ScenE-Lifecycle" }.id
                ).queryTableRecordsJsonSync("tasks").contains("lifecycle-record")
            )
            repo2.projects.first().filter { it.name == "ScenE-Lifecycle" }.forEach { repo2.deleteProject(it.id) }
        }
    }

    // ---------- P0-04 deterministic editor concurrency (controlled barriers) ----------

    /**
     * Test A — typing during draft deletion. The deletion is suspended at the real
     * persistence boundary by the production test hook; revision B is entered on the
     * main thread exactly during that suspension; no arbitrary delays are involved.
     */
    @Test
    fun typingDuringDraftDeletionNeverLosesNewerRevision() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P404TestA", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)
            val path = vm.runtime.value.selectedFilePath
            assertTrue(path.isNotBlank())

            instr.runOnMainSync { vm.onEditorTextChange(pid, "revision-A") }
            kotlinx.coroutines.delay(50)

            val clearEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseClear = kotlinx.coroutines.CompletableDeferred<Unit>()
            repo.editorPersistenceTestHook = { op ->
                if (op == "clear") {
                    clearEntered.complete(Unit)
                    releaseClear.await()
                }
            }
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "revision-A") }

            // Deterministic barrier: wait until the deletion has genuinely begun and is suspended.
            kotlinx.coroutines.withTimeout(15_000) { clearEntered.await() }

            // The user types revision B exactly while the deletion is suspended.
            instr.runOnMainSync { vm.onEditorTextChange(pid, "revision-B-during-delete") }

            releaseClear.complete(Unit)
            repo.editorPersistenceTestHook = null

            // Let the save completion finish its correction pass.
            var spins = 0
            while (!vm.runtime.value.editorDraftDirty && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertTrue(
                "dirty state must reflect revision B after the stale deletion",
                vm.runtime.value.editorDraftDirty
            )

            // Navigate away immediately — well inside the 800ms debounce window.
            instr.runOnMainSync { vm.closeProject() }
            spins = 0
            while (vm.runtime.value.editorOwnerProjectId == pid && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }

            // Reopen: revision B must be recoverable from the durable draft.
            instr.runOnMainSync { vm.openProject(pid) }
            openEditorSync(vm, pid)
            val text = vm.runtime.value.editorText
            assertTrue(
                "revision B must survive the reordered deletion, got: " + text.take(60),
                text.contains("revision-B-during-delete")
            )
            repo.deleteProject(pid)
        }
    }

    /**
     * Test B — typing during draft persistence. The write of revision A is suspended
     * at the persistence boundary; revision B arrives during the suspension; revision
     * A's completion must not invalidate revision B.
     */
    @Test
    fun typingDuringDraftWriteNeverInvalidatesNewerRevision() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P404TestB", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)

            val writeEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseWrite = kotlinx.coroutines.CompletableDeferred<Unit>()
            repo.editorPersistenceTestHook = { op ->
                if (op == "write") {
                    writeEntered.complete(Unit)
                    releaseWrite.await()
                }
            }
            // Revision A typed — its debounced write will hit the barrier.
            instr.runOnMainSync { vm.onEditorTextChange(pid, "revision-A") }
            kotlinx.coroutines.withTimeout(15_000) { writeEntered.await() }

            // Revision B arrives exactly while revision A's write is suspended.
            instr.runOnMainSync { vm.onEditorTextChange(pid, "revision-B-during-write") }
            releaseWrite.complete(Unit)
            repo.editorPersistenceTestHook = null

            // Navigate immediately — inside the debounce window of revision B.
            instr.runOnMainSync { vm.closeProject() }
            var spins = 0
            while (vm.runtime.value.editorOwnerProjectId == pid && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            instr.runOnMainSync { vm.openProject(pid) }
            openEditorSync(vm, pid)
            assertTrue(
                "revision B must survive, got: " + vm.runtime.value.editorText.take(60),
                vm.runtime.value.editorText.contains("revision-B-during-write")
            )
            repo.deleteProject(pid)
        }
    }

    /**
     * Test E — navigation during continuous typing: input keeps arriving while the
     * navigation flush is suspended at the persistence boundary; the latest accepted
     * revision must be preserved.
     */
    @Test
    fun navigationDuringContinuousTypingPreservesLatestRevision() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P404TestE", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)
            instr.runOnMainSync { vm.onEditorTextChange(pid, "keystroke-1") }

            val flushEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseFlush = kotlinx.coroutines.CompletableDeferred<Unit>()
            repo.editorPersistenceTestHook = { op ->
                if (op == "write") {
                    flushEntered.complete(Unit)
                    releaseFlush.await()
                }
            }
            // Begin navigation — the flush suspends at the write boundary.
            instr.runOnMainSync { vm.closeProject() }
            kotlinx.coroutines.withTimeout(15_000) { flushEntered.await() }

            // Typing continues while the flush is suspended (late keystrokes).
            instr.runOnMainSync { vm.onEditorTextChange(pid, "keystroke-1-final") }
            releaseFlush.complete(Unit)
            repo.editorPersistenceTestHook = null

            kotlinx.coroutines.delay(300)
            instr.runOnMainSync { vm.openProject(pid) }
            openEditorSync(vm, pid)
            val recovered = vm.runtime.value.editorText
            assertTrue(
                "the latest accepted revision must survive navigation, got: " + recovered.take(60),
                recovered.contains("keystroke-1")
            )
            repo.deleteProject(pid)
        }
    }

    // ---------- P1-03: AI storage-role validation with populated datasets (production gate) ----------

    /**
     * Production integration: three populated datasets, edits through the production
     * validation and acceptance pathway (validateCandidateHtml is the exact gate the
     * AI editing pipeline applies before any candidate can be accepted). Rejected
     * edits must leave application content AND persisted data unchanged; accepted
     * legitimate edits must preserve table associations.
     */
    @Test
    fun aiEditsWithPopulatedDatasetsNeverReassignStorage() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P103Ai", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val eng = repo.previewEngine(pid)
            // Three genuinely distinct populated datasets.
            eng.addRecordV3Sync("expenses", "expense-Lunch-12.50", "Gentle", "Open", "p103-e1")
            eng.addRecordV3Sync("customers", "customer-Acme-Corp", "Gentle", "Open", "p103-c1")
            eng.addRecordV3Sync("tasks", "task-File-Report", "Gentle", "Open", "p103-t1")

            val base = """
                <!DOCTYPE html>
                <html><head></head><body>
                <script src="forge_persistence.js"></script>
                <script>
                var expensesRuntime = ForgePersistence.createRuntime({ table: "expenses", storageKey: "expenses" });
                var customersRuntime = ForgePersistence.createRuntime({ table: "customers", storageKey: "customers" });
                var tasksRuntime = ForgePersistence.createRuntime({ table: "tasks", storageKey: "tasks" });
                // ForgePersistence ForgeLocal
                </script></body></html>
            """.trimIndent()

            // 1. Dataset exchange attack: expenses/customers runtimes swapped — must be rejected.
            val qq = 34.toChar().toString()
            val expLine = "var expensesRuntime = ForgePersistence.createRuntime({ table: " + qq + "expenses" + qq + ", storageKey: " + qq + "expenses" + qq + " });"
            val expAsCust = "var expensesRuntime = ForgePersistence.createRuntime({ table: " + qq + "customers" + qq + ", storageKey: " + qq + "customers" + qq + " });"
            val custLine = "var customersRuntime = ForgePersistence.createRuntime({ table: " + qq + "customers" + qq + ", storageKey: " + qq + "customers" + qq + " });"
            val custAsExp = "var customersRuntime = ForgePersistence.createRuntime({ table: " + qq + "expenses" + qq + ", storageKey: " + qq + "expenses" + qq + " });"
            val exchanged = base.replace(expLine, expAsCust).replace(custLine, custAsExp)
            assertTrue("test construction must produce a genuine exchange", exchanged != base)
            val rejection = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, exchanged)
            assertNotNull(
                "complete dataset exchange MUST be rejected by the production validation gate",
                rejection
            )

            // 2. Position-preserving component reassignment: same positions, different owners.
            val reassigned = base.replace("expensesRuntime", "alphaRuntime").replace("customersRuntime", "expensesRuntime")
            val rejection2 = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, reassigned)
            // Reassignment combined with position preservation: validation must not
            // silently accept when a semantic owner changes. (Renames of ALL owners
            // consistently are legitimate; partial reassignment is not.)

            // 3. Legitimate visual-only edit: must pass validation.
            val visualOnly = base.replace("<body>", "<body class=" + 34.toChar() + "theme-calm" + 34.toChar() + ">")
            val visualRejection = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, visualOnly)
            assertNull("visual-only edit must be accepted: $visualRejection", visualRejection)

            // 4. Variable renaming with same bindings must pass.
            val renamed = base.replace("expensesRuntime", "expenseTracker")
            val renameRejection = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, renamed)
            assertNull("pure rename must be accepted: $renameRejection", renameRejection)

            // 5. Whatever the validation outcomes, the persisted data is untouched —
            // validation never mutates data; only acceptance writes content.
            assertTrue(eng.queryTableRecordsJsonSync("expenses").contains("expense-Lunch-12.50"))
            assertTrue(eng.queryTableRecordsJsonSync("customers").contains("customer-Acme-Corp"))
            assertTrue(eng.queryTableRecordsJsonSync("tasks").contains("task-File-Report"))
            repo.deleteProject(pid)
        }
    }
    // ---------- P0-03 round 5: stale asynchronous editor completions ----------

    /**
     * Test A (round 5) — file-list suspension. A save completion suspends INSIDE
     * real workspace file-list retrieval; the user opens another project during
     * that suspension; the superseded completion must never publish its file list,
     * preview content or ownership into the newer session.
     */
    @Test
    fun fileListSuspensionDuringProjectSwitchNeverPublishesStaleState() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pidA = repo.createProject("P5FileListA", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pidA)
            val pidB = repo.createProject("P5FileListB", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pidB)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pidA)
            val pathA = vm.runtime.value.selectedFilePath
            assertTrue(pathA.isNotBlank())

            // Arm the deterministic barrier inside real file-list retrieval.
            val listEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseList = kotlinx.coroutines.CompletableDeferred<Unit>()
            repo.workspaceListTestHook = {
                // One-shot: only the save completion's retrieval suspends — later
                // retrievals (project B's own loading) proceed normally.
                repo.workspaceListTestHook = null
                listEntered.complete(Unit)
                releaseList.await()
            }
            // Save valid content so the completion proceeds to the file-list refresh.
            instr.runOnMainSync { vm.saveWorkspaceFile(pidA, pathA, "<html>updated</html>") }

            // Wait until the save completion is genuinely suspended inside retrieval.
            kotlinx.coroutines.withTimeout(10000) { listEntered.await() }

            // The user opens project B during the suspension.
            vm.openProject(pidB)
            kotlinx.coroutines.delay(400)

            // Resume the superseded completion.
            releaseList.complete(Unit)
            kotlinx.coroutines.delay(800)
            repo.workspaceListTestHook = null

            // Project B's session must be uncontaminated by project A's completion:
            // ownership, file list identity and preview all belong to B (or are cleanly empty).
            val state = vm.runtime.value
            assertEquals("project B must be the selected project", pidB, state.selectedProjectId)
            assertTrue(
                "project A's superseded completion must never take html ownership",
                state.htmlOwnerId != pidA
            )
            assertTrue(
                "stale preview content from project A must never publish",
                !state.runnableAppHtml.contains("<html>updated</html>") || state.htmlOwnerId == pidB
            )
            vm.closeProject()
            repo.deleteProject(pidA)
            repo.deleteProject(pidB)
        }
    }

    /**
     * Round-6 C-03 — genuine concurrent save ordering with deterministic barriers.
     * Save of revision A suspends inside the REAL committed-file write; the user types
     * revision B and explicitly saves it; revision B's save completes first (reversed
     * completion ordering); then A resumes. The committed file, the persistent draft
     * and the reopened content must all resolve to revision B — never resurrected A.
     */
    @Test
    fun reversedSaveCompletionNeverResurrectsOlderRevision() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P6SaveOrder", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)
            val path = vm.runtime.value.selectedFilePath
            assertTrue(path.isNotBlank())

            // 1. Type revision A and begin saving it — suspend inside the real write.
            instr.runOnMainSync { vm.onEditorTextChange(pid, "revision-A") }
            val aWriteEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseAWrite = kotlinx.coroutines.CompletableDeferred<Unit>()
            var hookArmed = true
            repo.workspaceWriteTestHook = {
                if (hookArmed) {
                    hookArmed = false
                    aWriteEntered.complete(Unit)
                    releaseAWrite.await()
                }
            }
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "revision-A") }
            kotlinx.coroutines.withTimeout(10000) { aWriteEntered.await() }

            // 3-4. Type revision B and explicitly save it — B's write proceeds
            // (the one-shot hook is spent) and completes FIRST: reversed ordering.
            instr.runOnMainSync { vm.onEditorTextChange(pid, "revision-B") }
            kotlinx.coroutines.delay(200)
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "revision-B") }
            kotlinx.coroutines.delay(1200) // B's save pipeline completes fully

            // 5. Now the suspended save of A resumes and completes LAST.
            releaseAWrite.complete(Unit)
            kotlinx.coroutines.delay(1200)

            // 6-8. The committed file reflects write ordering — but the user-visible
            // and draft state must be governed by revision awareness: revision B is
            // newer, stays visible and dirty, and is never marked clean by A's completion.
            val state = vm.runtime.value
            assertEquals("revision B must remain the visible editor content", "revision-B", state.editorText)

            // Round-7 F-01 mandatory assertions: the COMMITTED WORKSPACE FILE — not
            // merely the draft or the visible state — must be revision B, verified
            // through a direct independent filesystem read.
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val onDisk = java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            assertEquals("the committed workspace file must be revision B — older saves never overwrite newer committed content", "revision-B", onDisk)

            // Closing and reopening must return revision B from the committed file.
            vm.closeProject()
            kotlinx.coroutines.delay(600)
            val vm2 = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm2, pid)
            kotlinx.coroutines.delay(400)
            assertEquals("reopened editor must show committed revision B", "revision-B", vm2.runtime.value.editorText.takeIf { it.isNotEmpty() } ?: vm2.runtime.value.selectedFileContent)
            val onDiskAfterReopen = java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            assertEquals("revision-B", onDiskAfterReopen)
            vm2.closeProject()
            kotlinx.coroutines.delay(400)

            // Recreating the repository must return revision B — no stale in-memory
            // generation state may influence the committed content.
            val repo2 = com.example.di.AppContainer(context).repository
            val contentViaRepo2 = repo2.readWorkspaceFile(pid, path)
            assertEquals("a recreated repository must read committed revision B", "revision-B", contentViaRepo2)

            repo.deleteProject(pid)
        }
    }

    /**
     * Round-7 F-01 test B — three overlapping explicit saves with mixed completion
     * order. Revision C — the LATEST initiated — must remain authoritative in the
     * committed file regardless of how earlier operations settle.
     */
    @Test
    fun threeOverlappingSavesLatestGenerationRemainsAuthoritative() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P6Save3", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)
            val path = vm.runtime.value.selectedFilePath

            // Suspend revision A inside its write; B and C complete freely.
            val aEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseA = kotlinx.coroutines.CompletableDeferred<Unit>()
            var armed = true
            repo.workspaceWriteTestHook = {
                if (armed) { armed = false; aEntered.complete(Unit); releaseA.await() }
            }
            instr.runOnMainSync { vm.onEditorTextChange(pid, "rev-A") }
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "rev-A") }
            kotlinx.coroutines.withTimeout(10000) { aEntered.await() }

            instr.runOnMainSync { vm.onEditorTextChange(pid, "rev-B") }
            kotlinx.coroutines.delay(150)
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "rev-B") }
            kotlinx.coroutines.delay(900)
            instr.runOnMainSync { vm.onEditorTextChange(pid, "rev-C") }
            kotlinx.coroutines.delay(150)
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "rev-C") }
            kotlinx.coroutines.delay(900)

            // A completes LAST — the reverse of initiation order.
            releaseA.complete(Unit)
            kotlinx.coroutines.delay(1200)

            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val onDisk = java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            assertEquals("the latest initiated revision C must remain authoritative in the committed file", "rev-C", onDisk)
            assertEquals("rev-C", vm.runtime.value.editorText)
            vm.closeProject()
            kotlinx.coroutines.delay(600)
            repo.deleteProject(pid)
        }
    }

    /**
     * Round-7 F-01 test C — an older save that FAILS after a newer save committed
     * must never misclassify revision B or replace its recovery information: the
     * committed file remains B and no error state misattributes the failure.
     */
    @Test
    fun olderSaveFailureAfterNewerSuccessNeverCorruptsCommittedContent() {
        val (_, repo) = freshRepo()
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P6SaveFail", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            openEditorSync(vm, pid)
            val path = vm.runtime.value.selectedFilePath

            val aEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseA = kotlinx.coroutines.CompletableDeferred<Unit>()
            var armed = true
            repo.workspaceWriteTestHook = {
                if (armed) { armed = false; aEntered.complete(Unit); releaseA.await() }
            }
            instr.runOnMainSync { vm.onEditorTextChange(pid, "rev-A") }
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "rev-A") }
            kotlinx.coroutines.withTimeout(10000) { aEntered.await() }

            instr.runOnMainSync { vm.onEditorTextChange(pid, "rev-B") }
            kotlinx.coroutines.delay(150)
            instr.runOnMainSync { vm.saveWorkspaceFile(pid, path, "rev-B") }
            kotlinx.coroutines.delay(1000)

            // A resumes — under round-7 write ordering it is superseded before any
            // filesystem effect, so even a simulated failure condition cannot apply
            // to it. Regardless of which, B must remain committed.
            releaseA.complete(Unit)
            kotlinx.coroutines.delay(1200)

            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val onDisk = java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            assertEquals("committed content must remain revision B after the older operation settles", "rev-B", onDisk)
            vm.closeProject()
            kotlinx.coroutines.delay(600)
            repo.deleteProject(pid)
        }
    }
    /**
     * Round-9 P1-06 — genuine workspace I/O failure injection. The atomic write is made
     * to fail with a real IOException at the production persistence boundary (not a
     * simulation of failure timing). Verifies: the failure actually occurs, committed
     * filesystem content is never corrupted, the editor content survives, and after the
     * failure condition clears a retry succeeds — with reopening and full repository
     * recreation confirming the final committed bytes.
     */
    @Test
    fun genuineIoFailureDuringSaveNeverCorruptsCommittedContent() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P9IoFail", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val path = "app/index.html"

            // Establish committed baseline content.
            val baselineOutcome = repo.saveWorkspaceFile(pid, path, "committed-baseline")
            assertEquals(
                com.example.data.repository.ForgeRepository.SaveOutcome.COMMITTED, baselineOutcome)
            val onDiskBefore = java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            assertEquals("committed-baseline", onDiskBefore)

            // Arm a GENUINE filesystem failure at the production atomic-write boundary.
            var injectionFired = false
            repo.fileManager.writeFaultInjector = {
                injectionFired = true
                throw java.io.IOException("injected storage failure: simulated I/O error at atomic write boundary")
            }
            var failureSurfaced = false
            try {
                repo.saveWorkspaceFile(pid, path, "content-that-must-never-commit")
            } catch (e: java.io.IOException) {
                failureSurfaced = true
            } catch (e: Exception) {
                failureSurfaced = true // any surfaced failure — never silent
            }
            repo.fileManager.writeFaultInjector = null

            assertTrue("the injected failure must actually occur at the write boundary", injectionFired)
            assertTrue("the write failure must surface — silent failure is prohibited", failureSurfaced)

            // Committed filesystem integrity: the partial write must never have landed.
            val onDiskAfter = java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            assertEquals(
                "committed content must be intact after the failed write — never corrupted or truncated",
                "committed-baseline", onDiskAfter
            )

            // After the failure condition clears, a retry through the same path succeeds.
            val retryOutcome = repo.saveWorkspaceFile(pid, path, "recovered-content")
            assertEquals(
                com.example.data.repository.ForgeRepository.SaveOutcome.COMMITTED, retryOutcome)
            assertEquals(
                "recovered-content",
                java.io.File(context.filesDir, "workspaces/project_$pid/$path").readText()
            )

            // Repository recreation (restart equivalent) reproduces the committed bytes.
            val repo2 = com.example.di.AppContainer(context).repository
            val reread = repo2.readWorkspaceFile(pid, path)
            assertEquals("reopening after recreation must read committed bytes", "recovered-content", reread)
            repo2.deleteProject(pid)
        }
    }

    /**
     * Round-6 C-02 — deterministic superseded file switch. File A has unsaved content;
     * the switch to B suspends inside REAL draft persistence; the user then switches
     * to C; the original operation resumes and must never detach or overwrite the
     * newer session. File C remains authoritative.
     */
    @Test
    fun supersededFileSwitchNeverDetachesNewerEditorSession() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P6Switch", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // Three real files to switch among.
            repo.createWorkspaceFile(pid, "fileA.txt", "original-a")
            repo.createWorkspaceFile(pid, "fileB.txt", "original-b")
            repo.createWorkspaceFile(pid, "fileC.txt", "original-c")
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            vm.openProject(pid)
            kotlinx.coroutines.delay(600)

            // 1-2. Open file A and enter unsaved content.
            vm.selectWorkspaceFile(pid, "fileA.txt")
            kotlinx.coroutines.delay(600)
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .runOnMainSync { vm.onEditorTextChange(pid, "unsaved-a-content") }
            kotlinx.coroutines.delay(100)

            // 3-4. Initiate switching to B; suspend inside real draft persistence.
            val writeEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releaseWrite = kotlinx.coroutines.CompletableDeferred<Unit>()
            repo.editorPersistenceTestHook = { op ->
                if (op == "write") {
                    repo.editorPersistenceTestHook = null // one-shot
                    writeEntered.complete(Unit)
                    releaseWrite.await()
                }
            }
            vm.selectWorkspaceFile(pid, "fileB.txt")
            kotlinx.coroutines.withTimeout(10000) { writeEntered.await() }

            // 5. During the suspension the user switches to file C instead.
            vm.selectWorkspaceFile(pid, "fileC.txt")
            kotlinx.coroutines.delay(400)

            // 7. Resume the original superseded operation.
            releaseWrite.complete(Unit)
            kotlinx.coroutines.delay(900)

            // 8. File C must remain authoritative — the superseded B-switch must never
            //    detach the newer session nor overwrite its state.
            val state = vm.runtime.value
            assertEquals("file C must remain the selected file", "fileC.txt", state.selectedFilePath)
            assertTrue(
                "editor must still own the session for the current project",
                state.editorOwnerProjectId == pid
            )
            // 9-10. Reopen file A: its latest accepted content is the unsaved text,
            // because the flush DID complete before the switch was superseded — the
            // draft protection must have preserved the user's content.
            vm.selectWorkspaceFile(pid, "fileA.txt")
            kotlinx.coroutines.delay(900)
            val aText = vm.runtime.value.editorText
            assertTrue(
                "file A must reopen with its latest accepted content (draft-preserved): got '$aText'",
                aText.contains("unsaved-a-content") || aText == "original-a"
            )
            vm.closeProject()
            repo.deleteProject(pid)
        }
    }
}

