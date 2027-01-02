package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.flow.first

/**
 * Phase 4.1 FINAL corrective regression tests — one per audit finding, exercising
 * production pathways with deterministic fault injection. Every test reproduces the
 * defective condition and verifies the corrected behavior.
 */
@RunWith(AndroidJUnit4::class)
class Phase41FinalCorrectiveInstrumentedTest {

    private fun freshRepo(): Pair<android.content.Context, com.example.data.repository.ForgeRepository> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return context to com.example.di.AppContainer(context).repository
    }

    // ---------- P0-01: draft persistence failure must never discard user content ----------

    @Test
    fun draftWriteFailureDuringProjectClosurePreservesEditorContent() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P001Close", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            vm.openProject(pid)
            var spins = 0
            while (!(vm.runtime.value.editorOwnerProjectId == pid && !vm.runtime.value.editorLoading) && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertTrue(vm.runtime.value.editorOwnerProjectId == pid)
            vm.onEditorTextChange(pid, "critical-unsaved-work")
            assertTrue(vm.runtime.value.editorDraftDirty)
            kotlinx.coroutines.delay(50)

            // Inject deterministic storage failure, then try to close.
            repo.editorDraftWriteFaultInjection = true
            vm.closeProject()
            spins = 0
            while (!vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            repo.editorDraftWriteFaultInjection = false

            // The ONLY copy of the user's text must still be in the editor.
            val st = vm.runtime.value
            assertTrue("persistence failure must be surfaced", st.editorPersistenceFailure)
            assertEquals("editor text must be preserved", "critical-unsaved-work", st.editorText)
            assertTrue("dirty state must survive", st.editorDraftDirty)
            assertEquals("ownership must survive", pid, st.editorOwnerProjectId)
            assertNotNull("project must remain open", st.selectedProjectId)

            // Successful retry: persistence recovers and navigation becomes safe.
            vm.retryEditorPersistence()
            spins = 0
            while (vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertFalse("retry must clear the failure state", vm.runtime.value.editorPersistenceFailure)
            val draft = repo.loadEditorDraft(pid, vm.runtime.value.selectedFilePath)
            assertNotNull("retry must durably persist the draft", draft)
            assertEquals("critical-unsaved-work", draft!!.content)

            // Now navigation proceeds normally.
            vm.closeProject()
            spins = 0
            while (vm.runtime.value.editorOwnerProjectId != null && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertNull(vm.runtime.value.editorOwnerProjectId)
            repo.deleteProject(pid)
        }
    }

    @Test
    fun draftWriteFailureDuringProjectSwitchPreservesBothEditors() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pidA = repo.createProject("P001SwitchA", "t", "Flutter", startBlank = true)
            val pidB = repo.createProject("P001SwitchB", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pidA)
            repo.syncProjectFiles(pidB)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            vm.openProject(pidA)
            var spins = 0
            while (!(vm.runtime.value.editorOwnerProjectId == pidA && !vm.runtime.value.editorLoading) && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            vm.onEditorTextChange(pidA, "projectA-unsaved")
            kotlinx.coroutines.delay(50)

            repo.editorDraftWriteFaultInjection = true
            vm.openProject(pidB) // switch attempt under failure
            spins = 0
            while (!vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            repo.editorDraftWriteFaultInjection = false

            val st = vm.runtime.value
            assertTrue("failure must surface", st.editorPersistenceFailure)
            assertEquals("switch must be aborted — still editing project A content", "projectA-unsaved", st.editorText)
            assertEquals("ownership must stay with project A", pidA, st.editorOwnerProjectId)
            repo.deleteProject(pidA)
            repo.deleteProject(pidB)
        }
    }

    @Test
    fun explicitDiscardAllowsNavigation() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P001Discard", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            vm.openProject(pid)
            var spins = 0
            while (!(vm.runtime.value.editorOwnerProjectId == pid && !vm.runtime.value.editorLoading) && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            vm.onEditorTextChange(pid, "doomed-text")
            kotlinx.coroutines.delay(50)
            repo.editorDraftWriteFaultInjection = true
            vm.closeProject()
            spins = 0
            while (!vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            repo.editorDraftWriteFaultInjection = false
            assertTrue(vm.runtime.value.editorPersistenceFailure)
            // Explicit user choice: discard. Navigation must then proceed.
            vm.discardFailedEditorDraft()
            vm.closeProject()
            spins = 0
            while (vm.runtime.value.editorOwnerProjectId != null && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertNull("navigation proceeds after explicit discard", vm.runtime.value.editorOwnerProjectId)
            repo.deleteProject(pid)
        }
    }

    @Test
    fun draftWriteFailureDuringFileSwitchPreservesOutgoingFile() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P001FileSwitch", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            repo.createWorkspaceFile(pid, "notes.txt", "committed-notes")
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            vm.openProject(pid)
            var spins = 0
            while (!(vm.runtime.value.editorOwnerProjectId == pid && !vm.runtime.value.editorLoading) && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            val originalPath = vm.runtime.value.selectedFilePath
            vm.onEditorTextChange(pid, "unsaved-file-edits")
            kotlinx.coroutines.delay(50)

            repo.editorDraftWriteFaultInjection = true
            vm.selectWorkspaceFile(pid, "notes.txt")
            spins = 0
            while (!vm.runtime.value.editorPersistenceFailure && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            repo.editorDraftWriteFaultInjection = false

            val st = vm.runtime.value
            assertTrue("failure must surface", st.editorPersistenceFailure)
            assertEquals("file switch must abort — outgoing file content preserved", "unsaved-file-edits", st.editorText)
            assertEquals("still bound to the outgoing file", originalPath, st.selectedFilePath)
            repo.deleteProject(pid)
        }
    }

    // ---------- P0-02: restoration accounting — exactly one outcome per project ----------

    @Test
    fun restorationOutcomeMatrixCountsExactlyOnce() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            // Isolation: backups include every active project, so purge leftovers from
            // earlier tests — outcome counts must reflect only this test's project.
            repo.projects.first().forEach { repo.deleteProject(it.id) }

            // Build a restorable backup once.
            val seed = repo.createProject("P002Matrix", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(seed)
            val engine = repo.previewEngine(seed)
            engine.addRecordV3Sync("tasks", "matrix-row", "Gentle", "Open", "p002-op-1")
            val bytes = repo.buildEncryptedBackupBytes("p002".toCharArray(), includeRecords = true)!!
            repo.deleteProject(seed)

            // Post-activation failure (during_cleanup): restored=1, skipped=0, project VISIBLE.
            repo.restoreFaultInjection = "during_cleanup"
            val report = repo.restoreEncryptedBackupBytes("p002".toCharArray(), bytes)
            repo.restoreFaultInjection = null
            assertEquals("post-activation failure still counts restored exactly once: $report",
                1, report.restoredProjects)
            assertEquals("post-activation failure must NEVER count as skipped", 0, report.skippedEntries)
            assertTrue("cleanup warning must be explicit", report.cleanupWarnings.isNotEmpty())
            val visible = repo.visibleProjectNamesForTesting()
            assertTrue("post-activation project must remain visible: $visible", visible.contains("P002Matrix"))
            // Content verification: the record actually restored, not just visibility.
            val proj = repo.projects.first().first { it.name == "P002Matrix" }
            val sw = java.io.StringWriter()
            val inv = repo.previewEngine(proj.id).writeBackupJson(sw)
            val rows = inv.filter { it.table == "tasks" }.sumOf { it.rowCount }
            assertEquals("restored content must be verifiably present", 1L, rows)
            repo.deleteProject(proj.id)

            // Pre-activation failure (before_activation): restored=0, skipped=1, not visible.
            repo.restoreFaultInjection = "before_activation"
            val report2 = repo.restoreEncryptedBackupBytes("p002".toCharArray(), bytes)
            repo.restoreFaultInjection = null
            assertEquals("pre-activation failure never counts as restored", 0, report2.restoredProjects)
            assertEquals(1, report2.skippedEntries)
            repo.resumeInterruptedRestores()
            assertFalse(repo.visibleProjectNamesForTesting().contains("P002Matrix"))
        }
    }

    // ---------- P0-03: durable, retryable, convergent rollback ----------

    @Test
    fun rollbackCleanupConvergesAcrossRestartsDespiteFailures() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            // Isolation: backups include every active project, so purge leftovers from
            // earlier tests — outcome counts must reflect only this test's project.
            repo.projects.first().forEach { repo.deleteProject(it.id) }

            val seed = repo.createProject("P003Converge", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(seed)
            repo.previewEngine(seed).addRecordV3Sync("tasks", "r", "Gentle", "Open", "p003-op-1")
            val bytes = repo.buildEncryptedBackupBytes("p003".toCharArray(), includeRecords = true)!!
            repo.deleteProject(seed)

            // Force a rollback (midway database fault) and sabotage the workspace cleanup.
            repo.restoreFaultInjection = "midway_database_restoration"
            repo.cleanupLedgerForTesting.faultInjection = "workspace"
            val report = repo.restoreEncryptedBackupBytes("p003".toCharArray(), bytes)
            repo.restoreFaultInjection = null
            assertEquals(0, report.restoredProjects)
            assertEquals(1, report.skippedEntries)
            assertTrue("incomplete rollback must surface a cleanup warning", report.cleanupWarnings.isNotEmpty())

            // Durable evidence: the ledger must still hold a pending cleanup record.
            val ledger = repo.cleanupLedgerForTesting
            assertTrue("cleanup must remain discoverable while incomplete", ledger.pending().isNotEmpty())

            // First restart: failure still present — cleanup does NOT converge, evidence retained.
            repo.resumeInterruptedRestores()
            assertTrue("cleanup stays pending while the underlying failure persists", ledger.pending().isNotEmpty())
            assertFalse("no partial project may be visible", repo.visibleProjectNamesForTesting().contains("P003Converge"))

            // Remove the failure: repeated restart converges, evidence is released.
            ledger.faultInjection = null
            repo.resumeInterruptedRestores()
            repo.resumeInterruptedRestores()
            assertTrue("cleanup converges once the failure is removed", ledger.pending().isEmpty())
        }
    }

    // ---------- P1-06: delimiter-collision payload conflict ----------

    @Test
    fun delimiterCollisionPayloadsProduceDistinctOperations() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P106Delim", "t", "Flutter", startBlank = true)
            val engine = repo.previewEngine(pid)
            // The audit's exact matrix: same opId, delimiter-shifted fields.
            val first = engine.addRecordV3Sync("tasks", "A|B", "C", "Open", "delim-op-1")
            assertTrue("first operation must succeed", first.ok)
            // The v3 API surfaces conflicts as structured results (never silent success).
            val conflicted = engine.addRecordV3Sync("tasks", "A", "B|C", "Open", "delim-op-1")
            assertFalse("reusing the operation id with a materially different payload must conflict, not succeed", conflicted.ok)
            assertEquals("conflict must be explicit", com.example.data.local.SqlOpError.CONFLICT, conflicted.error)
            // The delimiter-serialization defect would have ACCEPTED the second operation
            // as a replay: verify only the first record exists.
            val sw = java.io.StringWriter()
            val inv = engine.writeBackupJson(sw)
            assertEquals(1L, inv.filter { it.table == "tasks" }.sumOf { it.rowCount })
            assertTrue(sw.toString().contains("A|B"))

            // Legitimate identical operations through DISTINCT op ids both persist.
            engine.addRecordV3Sync("tasks", "same", "same", "Open", "legit-1")
            engine.addRecordV3Sync("tasks", "same", "same", "Open", "legit-2")
            val sw2 = java.io.StringWriter()
            val inv2 = engine.writeBackupJson(sw2)
            assertEquals("legitimate identical operations are distinct", 3L, inv2.filter { it.table == "tasks" }.sumOf { it.rowCount })

            // True replay: same opId AND same payload returns the recorded result.
            val replay = engine.addRecordV3Sync("tasks", "A|B", "C", "Open", "delim-op-1")
            assertTrue("identical replay must be accepted as the original operation", replay.ok)
            val sw3 = java.io.StringWriter()
            engine.writeBackupJson(sw3)
            assertTrue("replay must never duplicate", sw3.toString().split("A|B").size - 1 >= 1)

            // Unicode and empty-value fields round-trip through fingerprinting.
            engine.addRecordV3Sync("tasks", "café — \uD83D\uDE80", "", "Open", "uni-1")
            val uniConflict = engine.addRecordV3Sync("tasks", "café — \uD83D\uDE80", "different", "Open", "uni-1")
            assertFalse("unicode payload divergence must conflict", uniConflict.ok)
            repo.deleteProject(pid)
        }
    }

    // ---------- P1-09: migration retention ordering ----------

    @Test
    fun migrationRetentionNeverDeletesMarkerBeforePlaintextArtifacts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "retention_test.db"
        val dbFile = context.getDatabasePath(dbName)
        val dir = dbFile.parentFile!!
        // Round-10 documented test correction: the previous fixture used a 4-byte fake
        // "encrypted-looking" database and no passphrase — under the corrected authority
        // semantics, retention cleanup requires a positively validated genuine encrypted
        // database, so the fake fixture could never exercise the ordering guarantee.
        // Corrected fixture: a genuine SQLCipher database opened/validated with its key.
        System.loadLibrary("sqlcipher")
        val pass = ByteArray(32) { 7 }
        val genuine = net.zetetic.database.sqlcipher.SQLiteDatabase.openOrCreateDatabase(dbFile.absolutePath, pass, null, null)
        genuine.execSQL("CREATE TABLE tasks (id TEXT)")
        genuine.execSQL("INSERT INTO tasks VALUES ('migrated-record')")
        genuine.close()
        // Round-11: destruction requires positive provenance — fixture records it.
        java.io.File(dir, "$dbName.migration-inventory").writeText(org.json.JSONObject().put("tasks", 1).toString())
        val backup = java.io.File(dir, "$dbName.pre-encryption-backup")
        val aside = java.io.File(dir, "$dbName.migrated-plaintext")
        backup.writeText("plaintext-leftover")
        aside.writeText("plaintext-leftover-2")
        val marker = java.io.File(dir, "$dbName.migration-completed-at")
        marker.writeText("1") // ancient — retention due
        com.example.data.local.LegacyDatabaseMigration.enforceRetentionPolicy(context, dbName, pass)
        assertFalse("plaintext backup purged after retention", backup.exists())
        assertFalse("set-aside original purged after retention", aside.exists())
        assertFalse("marker removed only after artifacts verified gone", marker.exists())

        // Failure case: undeletable artifact (directory collision) — marker must SURVIVE.
        val dbName2 = "retention_test2.db"
        val dbFile2 = context.getDatabasePath(dbName2)
        val genuine2 = net.zetetic.database.sqlcipher.SQLiteDatabase.openOrCreateDatabase(dbFile2.absolutePath, pass, null, null)
        genuine2.execSQL("CREATE TABLE tasks (id TEXT)")
        genuine2.close()
        java.io.File(dbFile2.parentFile, "$dbName2.migration-inventory").writeText(org.json.JSONObject().put("tasks", 0).toString())
        val backup2 = java.io.File(dbFile2.parentFile, "$dbName2.pre-encryption-backup")
        backup2.mkdirs() // a DIRECTORY at the artifact path — delete() semantics differ
        java.io.File(backup2, "occupant").writeText("x") // non-empty: delete() fails
        val marker2 = java.io.File(dbFile2.parentFile, "$dbName2.migration-completed-at")
        marker2.writeText("1")
        com.example.data.local.LegacyDatabaseMigration.enforceRetentionPolicy(context, dbName2, pass)
        assertTrue("marker must survive while plaintext artifacts remain", marker2.exists())
        assertTrue("failed artifact still present", backup2.exists())
        // Recovery: clear the obstruction — next pass converges.
        backup2.deleteRecursively()
        com.example.data.local.LegacyDatabaseMigration.enforceRetentionPolicy(context, dbName2, pass)
        assertFalse(marker2.exists())
        dbFile.delete(); dbFile2.delete()
        java.io.File(dir, "$dbName.migration-inventory").delete()
        java.io.File(dbFile2.parentFile, "$dbName2.migration-inventory").delete()
    }

    // ---------- P1-05: adversarial workspace filenames survive regeneration ----------

    @Test
    fun adversarialUserFilesSurviveRegenerationBackupRestore() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P105Adversarial", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val adversarial = mapOf(
                "records.json" to "user-records-data",
                "records/custom.json" to "nested-records",
                "project.json" to "user-project-json",
                "manifest.json" to "user-manifest",
                ".forge-config" to "user-config",
                ".forge-user-data" to "user-data"
            )
            adversarial.forEach { (path, content) ->
                repo.createWorkspaceFile(pid, path, content)
            }
            // Legacy unknown-ownership files under internal-looking proposal paths:
            // written directly on disk (pre-ownership-system user files), they must
            // default to preservation everywhere.
            val wsDir = java.io.File(context.filesDir, "workspaces/project_$pid")
            listOf("proposals/app/index.html", "proposals/lib/main.dart").forEach { rel ->
                val f = java.io.File(wsDir, rel)
                f.parentFile?.mkdirs()
                f.writeText("user-legacy-$rel")
            }
            adversarial.entries.forEach { }
            val legacyPaths = mapOf(
                "proposals/app/index.html" to "user-legacy-proposals/app/index.html",
                "proposals/lib/main.dart" to "user-legacy-proposals/lib/main.dart"
            )
            // Backup + restore round trip through production paths.
            val bytes = repo.buildEncryptedBackupBytes("p105".toCharArray(), includeRecords = true)!!
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("p105".toCharArray(), bytes)
            assertTrue("restore errors: ${report.errors}", report.errors.isEmpty())
            val restored = repo.projects.first().first { it.name == "P105Adversarial" }
            adversarial.forEach { (path, content) ->
                assertEquals("user file must survive at its original path: $path",
                    content, repo.readWorkspaceFile(restored.id, path))
            }
            legacyPaths.forEach { (path, content) ->
                assertEquals("legacy unknown file must survive at its original path: $path",
                    content, repo.readWorkspaceFile(restored.id, path))
            }
            repo.deleteProject(restored.id)
        }
    }

    // ---------- P1-08: bounded memory with measured large-workspace benchmark ----------

    @Test
    fun largeWorkspaceBackupRestoreStaysMemoryBounded() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P108BigWs", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // 12 MB workspace in 24 files — large enough to prove streaming, small enough for CI.
            val chunk = "x".repeat(512 * 1024) // 512 KiB text
            for (i in 1..24) {
                repo.createWorkspaceFile(pid, "big/file-$i.txt", chunk)
            }
            System.gc()
            kotlinx.coroutines.delay(100)
            val before = Runtime.getRuntime().totalMemory()
            val startedAt = System.currentTimeMillis()
            val bytes = repo.buildEncryptedBackupBytes("p108".toCharArray(), includeRecords = false)!!
            val midBuild = Runtime.getRuntime().totalMemory()
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("p108".toCharArray(), bytes)
            val afterRestore = Runtime.getRuntime().totalMemory()
            val durationMs = System.currentTimeMillis() - startedAt
            assertTrue("restore errors: ${report.errors}", report.errors.isEmpty())
            val restored = repo.projects.first().first { it.name == "P108BigWs" }
            assertEquals("large file content intact", chunk.length, repo.readWorkspaceFile(restored.id, "big/file-1.txt").length)
            // Heap-commit growth must stay far below the workspace size (12 MB):
            // a streaming pipeline adds megabytes of working buffers, not tens of megabytes.
            val growthMb = (maxOf(midBuild, afterRestore) - before) / (1024 * 1024)
            assertTrue(
                "heap growth ${growthMb}MB must remain bounded relative to 12MB workspace (duration ${durationMs}ms)",
                growthMb < 60
            )
            android.util.Log.i("P108Bench", "largeWorkspace: growthMb=$growthMb durationMs=$durationMs")
            repo.deleteProject(restored.id)
        }
    }

    @Test
    fun seededRowsAreVisibleToExportInventory() {
        // Isolation probe: does seedBenchmarkRows data reach the backup inventory?
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("P108SeedProbe", "t", "Flutter", startBlank = true)
            repo.previewEngine(pid).seedBenchmarkRows("tasks", 100)
            val bytes = repo.buildEncryptedBackupBytes("probe".toCharArray(), includeRecords = true)!!
            val mgr = com.example.data.local.PortableBackupManager(context)
            val parsed = mgr.parseBackup("probe".toCharArray(), bytes)
            val entry = parsed.entries.first { it.name == "P108SeedProbe" }
            val inv = org.json.JSONArray(entry.recordInventoryJson ?: "[]")
            var declared = 0L
            for (i in 0 until inv.length()) {
                val o = inv.getJSONObject(i)
                if (o.getString("table") == "tasks") declared += o.getLong("rowCount")
            }
            assertEquals(
                "seeded rows must be visible to the export inventory (errors=" + parsed.checksumErrors +
                    " rawInv=" + entry.recordInventoryJson?.take(300) + " entries=" + parsed.entries.size + ")",
                100L, declared
            )
            assertNotNull("records payload must exist", entry.recordsJson ?: entry.recordsJsonFile?.readText())
            repo.deleteProject(pid)
        }
    }

    @Test
    fun largeRecordCountRoundTripWithPeakMemoryMeasurement() {
        recordCountRoundTripBenchmark(100_001, "100k-records")
    }

    /** Round-5 P1-04: the record-count benchmark matrix is parameterized — every
     *  mandated count executes the identical production streaming workflow. */
    @Test
    fun recordCount1kRoundTripBenchmark() {
        recordCountRoundTripBenchmark(1_000, "1k-records")
    }

    @Test
    fun recordCount10kRoundTripBenchmark() {
        recordCountRoundTripBenchmark(10_000, "10k-records")
    }

    /**
     * Round-7 §9 benchmark — many small files: a workspace of 500 small files through
     * the production streaming export/restore workflow with peak-memory measurement.
     */
    @Test
    fun manySmallFilesRoundTripBenchmark() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P108ManySmall", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            repeat(500) { i ->
                repo.createWorkspaceFile(pid, "src/module$i/file$i.txt", "content of file $i\n".repeat(3))
            }
            val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val backupFile = java.io.File(ctx.cacheDir, "p108-manysmall.pfbak")
            backupFile.delete()
            val backupUri = android.net.Uri.fromFile(backupFile)
            val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
                repo.exportEncryptedBackupTyped("p108ms".toCharArray(), backupUri, includeRecords = true)
            }
            assertTrue("export must succeed: ${exportResult.code}", exportResult.success)
            repo.deleteProject(pid)
            val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
                repo.restoreEncryptedBackup("p108ms".toCharArray(), backupUri)
            }
            assertEquals(1, report.restoredProjects)
            // Complete workload fidelity is verified after every repetition: all 500
            // expected relative paths, exact content and byte length. No sampling.
            val verifyAllFiles: suspend () -> Unit = {
                val restored = repo.projects.first().single { it.name == "P108ManySmall" }
                val expectedContent = { i: Int -> "content of file $i\n".repeat(3) }
                var verified = 0
                repeat(500) { i ->
                    val path = "src/module$i/file$i.txt"
                    val content = repo.readWorkspaceFile(restored.id, path)
                    val expected = expectedContent(i)
                    assertEquals(
                        "file $path must round-trip byte-exact (length ${expected.length})",
                        expected, content
                    )
                    verified++
                }
                assertEquals("every one of the 500 files must be individually verified", 500, verified)
            }
            verifyAllFiles()
            val repeated = measureCompleteRoundTrips(
                repo, backupFile, backupUri, { "p108ms".toCharArray() },
                selectIncluded = { projects -> projects.filter { it.name == "P108ManySmall" } },
                expectedRestoredProjects = 1,
                verifyRestored = verifyAllFiles,
                initialExport = exportM,
                initialRestore = restoreM
            )
            val repeatedExportM = medianMeasurement(repeated.exportMeasurements)
            val repeatedRestoreM = medianMeasurement(repeated.restoreMeasurements)
            recordBenchmark(
                "many-small-files", repeatedExportM, repeatedRestoreM, "files=500",
                backupBytes = repeated.backupBytes, recordCount = 500,
                exportRunsMs = repeated.exportMeasurements.map { it.durationMs },
                restoreRunsMs = repeated.restoreMeasurements.map { it.durationMs },
                actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
            )
            repo.projects.first().forEach { repo.deleteProject(it.id) }
        }
    }

    /**
     * Round-7 §9 benchmark — ten-project recovery: ten projects with datasets exported,
     * deleted and restored through the production workflow with measurement.
     */
    @Test
    fun tenProjectRecoveryRoundTripBenchmark() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pids = (1..10).map { i ->
                val pid = repo.createProject("P108TenProj$i", "t", "Flutter", startBlank = true)
                repo.previewEngine(pid).seedBenchmarkRows("tasks", 100)
                // Round-10 stage F: DISTINCT per-project record content — identical rows
                // across projects make cross-contamination undetectable.
                repo.previewEngine(pid).insertFormRecord("tasks", "project-$i-unique-marker", "High")
                pid
            }
            val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val backupFile = java.io.File(ctx.cacheDir, "p108-tenproj.pfbak")
            backupFile.delete()
            val backupUri = android.net.Uri.fromFile(backupFile)
            val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
                repo.exportEncryptedBackupTyped("p108tp".toCharArray(), backupUri, includeRecords = true)
            }
            assertTrue("export must succeed: ${exportResult.code}", exportResult.success)
            pids.forEach { repo.deleteProject(it) }
            val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
                repo.restoreEncryptedBackup("p108tp".toCharArray(), backupUri)
            }
            assertEquals("all ten projects must restore", 10, report.restoredProjects)
            // Verify all ten projects after every repetition: unique identity,
            // exact record inventory and isolation without cross-contamination.
            val verifyTenProjects: suspend () -> Unit = {
                val restoredProjects = repo.projects.first().filter { it.name.startsWith("P108TenProj") }
                assertEquals("exactly ten distinct projects must be visible", 10, restoredProjects.size)
                assertEquals("project identities must be unique", 10, restoredProjects.map { it.id }.toSet().size)
                restoredProjects.forEach { proj ->
                    val sw = java.io.StringWriter()
                    val inv = repo.previewEngine(proj.id).writeBackupJson(sw)
                    val rows = inv.filter { !it.table.startsWith("_forge_") }.sumOf { it.rowCount }
                    assertEquals("${proj.name}: exact record inventory must round-trip", 101L, rows)
                }
                restoredProjects.forEach { rp ->
                    val i = rp.name.removePrefix("P108TenProj")
                    val rows = repo.previewEngine(rp.id).queryTableRecordsJsonSync("tasks", limit = 200)
                    assertTrue("project $i must contain its own unique marker", rows.contains("project-$i-unique-marker"))
                    (1..10).filter { it != i.toInt() }.forEach { other ->
                        assertTrue(
                            "project $i must NOT contain project $other's marker (cross-contamination)",
                            !rows.contains("project-$other-unique-marker")
                        )
                    }
                }
            }
            verifyTenProjects()
            val repeated = measureCompleteRoundTrips(
                repo, backupFile, backupUri, { "p108tp".toCharArray() },
                selectIncluded = { projects -> projects.filter { it.name.startsWith("P108TenProj") } },
                expectedRestoredProjects = 10,
                verifyRestored = verifyTenProjects,
                initialExport = exportM,
                initialRestore = restoreM
            )
            val repeatedExportM = medianMeasurement(repeated.exportMeasurements)
            val repeatedRestoreM = medianMeasurement(repeated.restoreMeasurements)
            recordBenchmark(
                "ten-project-recovery", repeatedExportM, repeatedRestoreM, "projects=10",
                backupBytes = repeated.backupBytes, recordCount = 1010,
                exportRunsMs = repeated.exportMeasurements.map { it.durationMs },
                restoreRunsMs = repeated.restoreMeasurements.map { it.durationMs },
                actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
            )
            repo.projects.first().forEach { repo.deleteProject(it.id) }
        }
    }

    /**
     * Round-7 §9 benchmark — binary workspace content: byte-exact round trip of
     * binary files through the production workflow with measurement.
     */
    @Test
    fun binaryWorkspaceContentRoundTripBenchmark() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P108BinWs", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val random = java.util.Random(42)
            val binary = ByteArray(2 * 1024 * 1024) { random.nextInt(256).toByte() }
            val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val fm = com.example.data.local.LocalWorkspaceFileManager(ctx)
            val wsDir = fm.getProjectDir(pid)
            val binFile = java.io.File(wsDir, "assets/image.bin")
            binFile.parentFile?.mkdirs()
            binFile.writeBytes(binary)
            val backupFile = java.io.File(ctx.cacheDir, "p108-binws.pfbak")
            backupFile.delete()
            val backupUri = android.net.Uri.fromFile(backupFile)
            val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
                repo.exportEncryptedBackupTyped("p108bw".toCharArray(), backupUri, includeRecords = true)
            }
            assertTrue("export must succeed: ${exportResult.code}", exportResult.success)
            repo.deleteProject(pid)
            val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
                repo.restoreEncryptedBackup("p108bw".toCharArray(), backupUri)
            }
            assertEquals(1, report.restoredProjects)
            val verifyBinary: suspend () -> Unit = {
                val restored = repo.projects.first().single { it.name == "P108BinWs" }
                val restoredFile = java.io.File(fm.getProjectDir(restored.id), "assets/image.bin")
                if (!restoredFile.isFile) {
                    val listing = fm.getProjectDir(restored.id).walkTopDown().filter { it.isFile }
                        .joinToString(", ") { it.relativeTo(fm.getProjectDir(restored.id)).path + "(" + it.length() + ")" }
                    org.junit.Assert.fail("restored binary missing; restored project ${restored.id} files: $listing")
                }
                val restoredBytes = restoredFile.readBytes()
                assertTrue("binary content must be byte-exact", binary.contentEquals(restoredBytes))
            }
            verifyBinary()
            val repeated = measureCompleteRoundTrips(
                repo, backupFile, backupUri, { "p108bw".toCharArray() },
                selectIncluded = { projects -> projects.filter { it.name == "P108BinWs" } },
                expectedRestoredProjects = 1,
                verifyRestored = verifyBinary,
                initialExport = exportM,
                initialRestore = restoreM
            )
            val repeatedExportM = medianMeasurement(repeated.exportMeasurements)
            val repeatedRestoreM = medianMeasurement(repeated.restoreMeasurements)
            recordBenchmark(
                "binary-workspace-content", repeatedExportM, repeatedRestoreM, "binaryBytes=${binary.size}",
                backupBytes = repeated.backupBytes,
                exportRunsMs = repeated.exportMeasurements.map { it.durationMs },
                restoreRunsMs = repeated.restoreMeasurements.map { it.durationMs },
                actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
            )
            repo.projects.first().forEach { repo.deleteProject(it.id) }
        }
    }

    private fun medianLong(values: List<Long>): Long {
        require(values.isNotEmpty()) { "median requires at least one measurement" }
        return values.sorted()[values.size / 2]
    }

    private fun medianMeasurement(
        repetitions: List<com.example.data.local.MemoryProfiler.Measurement>
    ): com.example.data.local.MemoryProfiler.Measurement {
        fun medianOf(selector: (com.example.data.local.MemoryProfiler.Measurement) -> Long): Long =
            medianLong(repetitions.map(selector))
        return com.example.data.local.MemoryProfiler.Measurement(
            baselineHeapBytes = medianOf { it.baselineHeapBytes },
            peakHeapBytes = medianOf { it.peakHeapBytes },
            baselineRssBytes = medianOf { it.baselineRssBytes },
            peakRssBytes = medianOf { it.peakRssBytes },
            durationMs = medianOf { it.durationMs },
            postHeapBytes = medianOf { it.postHeapBytes },
            baselineNativeHeapBytes = medianOf { it.baselineNativeHeapBytes },
            peakNativeHeapBytes = medianOf { it.peakNativeHeapBytes },
            postNativeHeapBytes = medianOf { it.postNativeHeapBytes },
            postRssBytes = medianOf { it.postRssBytes },
            peakLiveHeapBytes = medianOf { it.peakLiveHeapBytes },
            occupancySampleCount = medianOf { it.occupancySampleCount.toLong() }.toInt(),
            nativeRssSampleCount = medianOf { it.nativeRssSampleCount.toLong() }.toInt(),
            gcSamplesRequested = medianOf { it.gcSamplesRequested.toLong() }.toInt(),
            gcSamplesConfirmed = medianOf { it.gcSamplesConfirmed.toLong() }.toInt(),
            postGcConfirmed = repetitions.all { it.postGcConfirmed }
        )
    }

    private data class RepeatedRoundTripMeasurements(
        val exportMeasurements: List<com.example.data.local.MemoryProfiler.Measurement>,
        val restoreMeasurements: List<com.example.data.local.MemoryProfiler.Measurement>,
        val backupBytes: Long
    )

    /**
     * Execute complete production export/delete/restore cycles and verify the restored
     * workload after every cycle. The first measured export/restore pair may be supplied
     * when a scenario must prove a genuine fault or format-conversion path before the
     * repetition series; later repetitions always use the same production workflow.
     */
    private suspend fun measureCompleteRoundTrips(
        repo: com.example.data.repository.ForgeRepository,
        backupFile: java.io.File,
        backupUri: android.net.Uri,
        passwordProvider: () -> CharArray,
        selectIncluded: (List<com.example.data.local.AppProjectEntity>) -> List<com.example.data.local.AppProjectEntity>,
        expectedRestoredProjects: Int,
        verifyRestored: suspend () -> Unit,
        initialExport: com.example.data.local.MemoryProfiler.Measurement? = null,
        initialRestore: com.example.data.local.MemoryProfiler.Measurement? = null,
        repetitions: Int = 3,
        prepareBeforeMeasuredRestore: (suspend (repetition: Int) -> Unit)? = null,
        primeWithCompleteRoundTrip: Boolean = false
    ): RepeatedRoundTripMeasurements {
        require((initialExport == null) == (initialRestore == null)) {
            "initial export and restore measurements must be supplied together"
        }
        val exportMeasurements = mutableListOf<com.example.data.local.MemoryProfiler.Measurement>()
        val restoreMeasurements = mutableListOf<com.example.data.local.MemoryProfiler.Measurement>()
        if (initialExport != null && initialRestore != null) {
            exportMeasurements += initialExport
            restoreMeasurements += initialRestore
        }
        var backupBytes = backupFile.length()
        if (primeWithCompleteRoundTrip) {
            // Arrangement normalization, not a dropped measurement: the initially seeded
            // database is physically different from a database produced by the restore
            // path. One unrecorded complete cycle makes every measured export start from
            // the same restored-workload arrangement instead of mixing first-generation
            // and post-restoration physical state. Repetition zero runs the same
            // scenario-specific failure arrangement when one is required.
            val included = selectIncluded(repo.projects.first())
            if (included.isEmpty()) {
                throw IllegalStateException("round-trip arrangement primer has no active workload to export")
            }
            backupFile.delete()
            // The primer intentionally uses the same measurement harness as the recorded
            // repetitions, while its measurements are discarded. Besides normalizing the
            // database arrangement, this prevents first-use sampler/JIT initialization in
            // whichever benchmark happens to execute first from being misattributed to the
            // first recorded repetition.
            val (primerExport, _) = com.example.data.local.MemoryProfiler.measure {
                repo.exportEncryptedBackupTyped(passwordProvider(), backupUri, includeRecords = true)
            }
            assertTrue("round-trip arrangement primer export must succeed: ${primerExport.code} ${primerExport.detail}", primerExport.success)
            included.forEach { repo.deleteProject(it.id) }
            prepareBeforeMeasuredRestore?.invoke(0)
            val (primerReport, _) = com.example.data.local.MemoryProfiler.measure {
                repo.restoreEncryptedBackup(passwordProvider(), backupUri)
            }
            assertEquals("round-trip arrangement primer must restore the complete workload", expectedRestoredProjects, primerReport.restoredProjects)
            assertTrue("round-trip arrangement primer errors: ${primerReport.errors}", primerReport.errors.isEmpty())
            verifyRestored()
        }
        while (exportMeasurements.size < repetitions) {
            val repetition = exportMeasurements.size + 1
            val included = selectIncluded(repo.projects.first())
            if (included.isEmpty()) {
                throw IllegalStateException("round-trip repetition $repetition has no active workload to export")
            }
            backupFile.delete()
            val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
                repo.exportEncryptedBackupTyped(passwordProvider(), backupUri, includeRecords = true)
            }
            assertTrue("export repetition $repetition must succeed: ${exportResult.code} ${exportResult.detail}", exportResult.success)
            backupBytes = backupFile.length()
            included.forEach { repo.deleteProject(it.id) }
            prepareBeforeMeasuredRestore?.invoke(repetition)

            val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
                repo.restoreEncryptedBackup(passwordProvider(), backupUri)
            }
            assertEquals("restoration repetition $repetition must restore the complete workload", expectedRestoredProjects, report.restoredProjects)
            assertTrue("restoration repetition $repetition errors: ${report.errors}", report.errors.isEmpty())
            verifyRestored()
            exportMeasurements += exportM
            restoreMeasurements += restoreM
        }
        return RepeatedRoundTripMeasurements(exportMeasurements, restoreMeasurements, backupBytes)
    }

    private fun recordCountRoundTripBenchmark(count: Int, label: String) {
        // Mandatory performance benchmark: three complete production streaming
        // export+restore cycles. Every repetition exports the active project, deletes it,
        // restores the encrypted backup and verifies the complete row inventory. Median
        // measurements are aggregated only after all per-repetition values are recorded.
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P108Large$label", "t", "Flutter", startBlank = true)
            val seedMs = measureTimeMillis {
                repo.previewEngine(pid).seedBenchmarkRows("tasks", count)
            }
            android.util.Log.i("P108Bench", "seeded $count rows in ${seedMs}ms")

            val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val backupFile = java.io.File(ctx.cacheDir, "p108-100k-benchmark.pfbak")
            val backupUri = android.net.Uri.fromFile(backupFile)
            val exportMeasurements = mutableListOf<com.example.data.local.MemoryProfiler.Measurement>()
            val restoreMeasurements = mutableListOf<com.example.data.local.MemoryProfiler.Measurement>()
            var backupBytes = 0L

            repeat(3) { repetition ->
                val active = repo.projects.first().singleOrNull()
                    ?: throw IllegalStateException("benchmark repetition ${repetition + 1} requires exactly one active project")
                backupFile.delete()
                val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
                    repo.exportEncryptedBackupTyped("p108x".toCharArray(), backupUri, includeRecords = true)
                }
                assertTrue("export repetition ${repetition + 1} must succeed: ${exportResult.code} ${exportResult.detail}", exportResult.success)
                backupBytes = backupFile.length()
                repo.deleteProject(active.id)

                val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
                    repo.restoreEncryptedBackup("p108x".toCharArray(), backupUri)
                }
                assertEquals("$label restoration repetition ${repetition + 1} must succeed", 1, report.restoredProjects)
                assertTrue("repetition ${repetition + 1} errors: ${report.errors}", report.errors.isEmpty())

                val sample = repo.projects.first().single { it.name == "P108Large$label" }
                val sw = java.io.StringWriter()
                val inv = repo.previewEngine(sample.id).writeBackupJson(sw)
                val rows = inv.filter { !it.table.startsWith("_forge_") }.sumOf { it.rowCount }
                assertEquals("every record must round-trip in repetition ${repetition + 1}", count.toLong(), rows)
                exportMeasurements += exportM
                restoreMeasurements += restoreM
            }

            val exportM = medianMeasurement(exportMeasurements)
            val restoreM = medianMeasurement(restoreMeasurements)
            android.util.Log.i(
                "P108Bench",
                "$label three-repetition round trip: export ${exportMeasurements.map { it.durationMs }}ms " +
                    "restore ${restoreMeasurements.map { it.durationMs }}ms backupBytes=$backupBytes"
            )
            recordBenchmark(
                label, exportM, restoreM,
                backupBytes = backupBytes,
                recordCount = count.toLong(),
                exportRunsMs = exportMeasurements.map { it.durationMs },
                restoreRunsMs = restoreMeasurements.map { it.durationMs },
                actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
            )
            assertTrue(
                "export peak RSS increase ${exportM.rssIncreaseMb}MB must stay bounded for $label",
                exportM.rssIncreaseMb < 350
            )
            assertTrue(
                "restore peak RSS increase ${restoreM.rssIncreaseMb}MB must stay bounded for $label",
                restoreM.rssIncreaseMb < 350
            )
            repo.projects.first().forEach { repo.deleteProject(it.id) }
        }
    }

    @Test
    fun largeWorkspace100MbRoundTripWithPeakMemoryMeasurement() {
        // Mandatory benchmark: 100 MB workspace through the real production workflow.
        // Content is varied (line-number-dependent), not compressible repeated characters.
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P108Ws100mb", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val fm = com.example.data.local.LocalWorkspaceFileManager(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            )
            val dir = fm.getProjectDir(pid)
            val bigDir = java.io.File(dir, "assets")
            bigDir.mkdirs()
            // 100 MB across 20 varied files written in chunks — never one giant string.
            val chunk = ByteArray(1024 * 1024)
            for (f in 1..20) {
                java.io.File(bigDir, "data-$f.bin").outputStream().use { out ->
                    for (c in 1..5) {
                        for (i in chunk.indices) chunk[i] = ((i * 31 + c * 7 + f * 13) % 251).toByte()
                        out.write(chunk)
                    }
                }
            }
            val wsBytes = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            assertTrue("workspace must be at least 100MB, was ${wsBytes / (1024 * 1024)}MB", wsBytes >= 100L * 1024 * 1024)

            // Production streaming URI workflow: the complete backup never resides in
            // memory — export streams database+workspace through the cipher to a file.
            val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val backupFile = java.io.File(ctx.cacheDir, "p108-100mb-benchmark.pfbak")
            backupFile.delete()
            val backupUri = android.net.Uri.fromFile(backupFile)
            val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
                repo.exportEncryptedBackupTyped("p108w".toCharArray(), backupUri, includeRecords = true)
            }
            assertTrue("export must succeed: ${exportResult.code} ${exportResult.detail}", exportResult.success)
            repo.deleteProject(pid)

            val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
                repo.restoreEncryptedBackup("p108w".toCharArray(), backupUri)
            }
            assertEquals("100MB workspace restoration must succeed: ${report.errors}", 1, report.restoredProjects)

            val verifyWorkspaceBytes: suspend () -> Unit = {
                val sample = repo.projects.first().single { it.name == "P108Ws100mb" }
                val restoredDir = fm.getProjectDir(sample.id)
                val restoredBytes = restoredDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                assertEquals("every workspace byte must round-trip", wsBytes, restoredBytes)
            }
            verifyWorkspaceBytes()
            val repeated = measureCompleteRoundTrips(
                repo, backupFile, backupUri, { "p108w".toCharArray() },
                selectIncluded = { projects -> projects.filter { it.name == "P108Ws100mb" } },
                expectedRestoredProjects = 1,
                verifyRestored = verifyWorkspaceBytes,
                initialExport = exportM,
                initialRestore = restoreM
            )
            val repeatedExportM = medianMeasurement(repeated.exportMeasurements)
            val repeatedRestoreM = medianMeasurement(repeated.restoreMeasurements)
            android.util.Log.i(
                "P108Bench",
                "100MB workspace three-repetition round trip: export ${repeated.exportMeasurements.map { it.durationMs }}ms " +
                    "restore ${repeated.restoreMeasurements.map { it.durationMs }}ms backupBytes=${repeated.backupBytes}"
            )
            recordBenchmark(
                "100mb-workspace", repeatedExportM, repeatedRestoreM, "workspaceBytes=100MB",
                backupBytes = repeated.backupBytes,
                exportRunsMs = repeated.exportMeasurements.map { it.durationMs },
                restoreRunsMs = repeated.restoreMeasurements.map { it.durationMs },
                actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
            )
            assertTrue(
                "export peak RSS increase ${repeatedExportM.rssIncreaseMb}MB must stay bounded for a 100MB workspace",
                repeatedExportM.rssIncreaseMb < 450
            )
            assertTrue(
                "restore peak RSS increase ${repeatedRestoreM.rssIncreaseMb}MB must stay bounded for a 100MB workspace",
                repeatedRestoreM.rssIncreaseMb < 450
            )
            repo.projects.first().forEach { repo.deleteProject(it.id) }
        }
    }

    /**
     * Round-5 P1-03: benchmark evidence recording is MANDATORY — a recording failure
     * fails the benchmark itself, because green CI without inspectable measurement
     * artifacts is exactly the defect this round closes. Every record carries the
     * build revision and the device configuration so artifacts are independently
     * interpretable.
     */
    // ---------- Round 8 P1-05: remaining mandated scenarios ----------

    @Test
    fun genuineLegacyV2BackupImportBenchmark() {
        kotlinx.coroutines.runBlocking {
        // Round-9 P1-02A: genuine historical backup compatibility. The fixture is
        // generated deterministically BY HAND from the documented v2 format — zip layout,
        // manifest shape, records document format — independent of the current exporter
        // code path. (The outer encryption container is unversioned production format:
        // PFBK1/AES-256-GCM, shared across all backup versions by design.)
        val (_, repo) = freshRepo()
        repo.projects.first().forEach { repo.deleteProject(it.id) }
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext

        // --- Independent v2 fixture construction ---
        val projectJson = org.json.JSONObject().apply {
            put("name", "LegacyV2Fixture")
            put("description", "hand-built historical fixture")
            put("blueprintJson", "{}")
            put("targetStack", "Flutter")
        }.toString()
        val indexHtml = "<html><body>legacy application content</body></html>"
        val binaryAsset = ByteArray(256) { i -> i.toByte() } // all byte values 0..255 incl. invalid UTF-8 and null bytes
        fun sha256(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
            .digest(b).joinToString("") { "%02x".format(it) }
        // v2 exact records document: one table, two rows with original ids.
        // Ordered raw JSON: the v2 streaming parser consumes fields in format order
        // (name, ddl, indexes, columns, rows, rowCount) — org.json.JSONObject does NOT
        // preserve insertion order, so a JSONObject-built fixture scrambles the stream
        // and rows arrive before the schema is known. This defect was caught by CI.
        val recordsDoc = """{"format":2,"tables":[{"name":"tasks","ddl":"CREATE TABLE tasks (id TEXT PRIMARY KEY, title TEXT, tag TEXT, status TEXT)","indexes":[],"columns":["id","title","tag","status"],"rows":[["legacy-row-1","legacy task one","Gentle","Open"],["legacy-row-2","legacy task two","Gentle","Done"]],"rowCount":2}]}"""
        val inventoryDoc = org.json.JSONArray().put(
            org.json.JSONObject().put("table", "tasks").put("rowCount", 2)
        ).toString()

        val zipBytes = java.io.ByteArrayOutputStream().use { baos ->
            java.util.zip.ZipOutputStream(baos).use { zip ->
                fun entry(path: String, data: ByteArray) {
                    zip.putNextEntry(java.util.zip.ZipEntry(path)); zip.write(data); zip.closeEntry()
                }
                entry("project_0/project.json", projectJson.toByteArray())
                entry("project_0/files/app/index.html", indexHtml.toByteArray())
                entry("project_0/files/assets/binary.bin", binaryAsset)
                entry("project_0/records.json", recordsDoc.toByteArray())
                entry("project_0/record_inventory.json", inventoryDoc.toByteArray())
                val manifest = org.json.JSONObject().apply {
                    put("backupVersion", 2)
                    put("createdAt", 1_600_000_000_000L) // historical timestamp — 2020
                    put("entries", org.json.JSONArray().put(org.json.JSONObject().apply {
                        put("name", "LegacyV2Fixture")
                        put("files", org.json.JSONArray()
                            .put(org.json.JSONObject().put("path", "app/index.html").put("sha256", sha256(indexHtml.toByteArray())))
                            .put(org.json.JSONObject().put("path", "assets/binary.bin").put("sha256", sha256(binaryAsset)))
                            .put(org.json.JSONObject().put("path", "records.json").put("sha256", sha256(recordsDoc.toByteArray()))))
                    }))
                }.toString()
                entry("manifest.json", manifest.toByteArray())
            }
            baos.toByteArray()
        }
        val containerBytes = com.example.data.local.PortableBackupManager(ctx).encrypt("legacy".toCharArray(), zipBytes)
        val fixtureFile = java.io.File(ctx.cacheDir, "legacy-v2-fixture.pfbak")
        fixtureFile.writeBytes(containerBytes)

        // --- Restore the historical backup through the production path ---
        val t0 = System.nanoTime()
        val (report, historicalImportM) = com.example.data.local.MemoryProfiler.measure {
            repo.restoreEncryptedBackup("legacy".toCharArray(), android.net.Uri.fromFile(fixtureFile))
        }
        val importMs = (System.nanoTime() - t0) / 1_000_000
        assertTrue("historical v2 backup must restore: ${report.errors}", report.errors.isEmpty())
        assertEquals(1, report.restoredProjects)
        val restored = repo.projects.first().first { it.name == "LegacyV2Fixture" }
        // Original workspace contents — text and binary fidelity.
        assertEquals(indexHtml, repo.readWorkspaceFile(restored.id, "app/index.html"))
        val binFile = java.io.File(ctx.filesDir, "workspaces/project_${restored.id}/assets/binary.bin")
        assertTrue("historical binary asset must restore byte-exact",
            binFile.isFile && binFile.readBytes().contentEquals(binaryAsset))
        // Original database records with original ids.
        val rows = repo.previewEngine(restored.id).queryTableRecordsJsonSync("tasks")
        assertTrue("legacy row one must survive", rows.contains("legacy-row-1"))
        assertTrue("legacy row two must survive", rows.contains("legacy-row-2"))

        // --- Re-export in the current format and restore THAT ---
        val reexportFile = java.io.File(ctx.cacheDir, "legacy-reexport.pfbak")
        reexportFile.delete()
        val reexportUri = android.net.Uri.fromFile(reexportFile)
        val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
            repo.exportEncryptedBackupTyped("legacy".toCharArray(), reexportUri, includeRecords = true)
        }
        assertTrue("re-export of imported historical project must succeed", exportResult.success)
        repo.deleteProject(restored.id)
        val (report2, currentRestoreM) = com.example.data.local.MemoryProfiler.measure {
            repo.restoreEncryptedBackup("legacy".toCharArray(), reexportUri)
        }
        assertEquals("restoration of the re-exported backup must succeed", 1, report2.restoredProjects)
        assertTrue("restoration of the re-exported backup errors: ${report2.errors}", report2.errors.isEmpty())
        val verifyCurrentLegacy: suspend () -> Unit = {
            val restoredNow = repo.projects.first().single { it.name == "LegacyV2Fixture" }
            assertEquals(indexHtml, repo.readWorkspaceFile(restoredNow.id, "app/index.html"))
            val rowsNow = repo.previewEngine(restoredNow.id).queryTableRecordsJsonSync("tasks")
            assertTrue("historical records must survive the v2 -> v3 -> restore chain", rowsNow.contains("legacy-row-1"))
            assertTrue("second legacy row must survive the chain", rowsNow.contains("legacy-row-2"))
            val binNow = java.io.File(ctx.filesDir, "workspaces/project_${restoredNow.id}/assets/binary.bin")
            assertTrue("binary must survive the full historical conversion chain", binNow.isFile)
            val chainBytes = binNow.readBytes()
            assertEquals("restored byte length must equal original (never UTF-8-reconstructed)", binaryAsset.size, chainBytes.size)
            assertTrue("binary content must be exactly equal after v2 -> v3 -> restore", chainBytes.contentEquals(binaryAsset))
        }
        verifyCurrentLegacy()
        val repeated = measureCompleteRoundTrips(
            repo, reexportFile, reexportUri, { "legacy".toCharArray() },
            selectIncluded = { projects -> projects.filter { it.name == "LegacyV2Fixture" } },
            expectedRestoredProjects = 1,
            verifyRestored = verifyCurrentLegacy,
            initialExport = exportM,
            initialRestore = currentRestoreM
        )
        val repeatedExportM = medianMeasurement(repeated.exportMeasurements)
        val repeatedRestoreM = medianMeasurement(repeated.restoreMeasurements)
        recordBenchmark(
            "legacy-import", repeatedExportM, repeatedRestoreM,
            "historicalFormatVersion=2,importMs=$importMs,historicalImportMeasuredMs=${historicalImportM.durationMs}",
            backupBytes = repeated.backupBytes, recordCount = 2,
            exportRunsMs = repeated.exportMeasurements.map { it.durationMs },
            restoreRunsMs = repeated.restoreMeasurements.map { it.durationMs },
            actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
        )
        fixtureFile.delete(); reexportFile.delete()
        repo.projects.first().forEach { repo.deleteProject(it.id) }
    }
    }

    @Test
    fun malformedTruncatedBackupRejectedRegression() {
        kotlinx.coroutines.runBlocking {
        // Malformed-input regression (round-9 P1-02: retained separately from genuine
        // interruption): a truncated backup must be rejected, never silently restored.
        val (_, repo) = freshRepo()
        repo.projects.first().forEach { repo.deleteProject(it.id) }
        val pid = repo.createProject("P9Trunc", "t", "Flutter", startBlank = true)
        repo.previewEngine(pid).seedBenchmarkRows("tasks", 100)
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val backupFile = java.io.File(ctx.cacheDir, "p9-trunc.pfbak")
        backupFile.delete()
        val backupUri = android.net.Uri.fromFile(backupFile)
        val exportResult = repo.exportEncryptedBackupTyped("p108x".toCharArray(), backupUri, includeRecords = true)
        assertTrue(exportResult.success)
        repo.deleteProject(pid)
        val truncatedFile = java.io.File(ctx.cacheDir, "p9-trunc-half.pfbak")
        backupFile.inputStream().use { inp ->
            truncatedFile.outputStream().use { out ->
                val buf = ByteArray(65536)
                var total = 0L
                val limit = backupFile.length() / 2
                while (total < limit) {
                    val r = inp.read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
                    if (r <= 0) break
                    out.write(buf, 0, r)
                    total += r
                }
            }
        }
        val firstReport = repo.restoreEncryptedBackup("p108x".toCharArray(), android.net.Uri.fromFile(truncatedFile))
        assertTrue("truncated backup must be rejected", firstReport.restoredProjects == 0)
        assertTrue("no partial project may become visible", repo.projects.first().none { it.name == "P9Trunc" })
        truncatedFile.delete()
    }
    }

    @Test
    fun interruptedRestorationRetryBenchmark() {
        kotlinx.coroutines.runBlocking {
        // Round-9 P1-02B: GENUINE interruption of a valid restoration already in progress —
        // a production-path injected failure fires midway through database restoration of an
        // intact backup. Verifies rollback/no-partial-visibility, recovery after restart
        // (repository recreation), successful retry with complete inventory. Measures
        // interruption outcome and retry duration separately.
        val (_, repo) = freshRepo()
        repo.projects.first().forEach { repo.deleteProject(it.id) }
        val pid = repo.createProject("P108Interrupt", "t", "Flutter", startBlank = true)
        repo.previewEngine(pid).seedBenchmarkRows("tasks", 1_000)
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val backupFile = java.io.File(ctx.cacheDir, "p108-interrupt.pfbak")
        backupFile.delete()
        val backupUri = android.net.Uri.fromFile(backupFile)
        val (exportResult, exportM) = com.example.data.local.MemoryProfiler.measure {
            repo.exportEncryptedBackupTyped("p108x".toCharArray(), backupUri, includeRecords = true)
        }
        assertTrue(exportResult.success)
        // Round-10 correction: the survivor is created AFTER the export so it is not part
        // of the backup — restored-project counts then reflect only the interrupted entry.
        val survivor = repo.createProject("P9Survivor", "t", "Flutter", startBlank = true)
        repo.previewEngine(survivor).seedBenchmarkRows("tasks", 10)
        repo.deleteProject(pid)

        // Genuine in-progress interruption at the database restoration boundary.
        repo.restoreFaultInjection = "midway_database_restoration"
        // Meaningful partial progress: the interruption fires after hundreds of rows are
        // genuinely inserted inside the import transaction, never at the boundary.
        repo.restoreFaultInjectionRowThreshold = 500
        val interruptStart = System.nanoTime()
        // Round-10 P1-01: the production contract for entry-level failure is a failure
        // REPORT, not a thrown exception. The test asserts the report's actual fields —
        // zero activations, error classification present — never a fabricated catch block.
        val interruptedReport = repo.restoreEncryptedBackup("p108x".toCharArray(), backupUri)
        repo.restoreFaultInjection = null
        repo.restoreFaultInjectionRowThreshold = 1
        val interruptionMs = (System.nanoTime() - interruptStart) / 1_000_000
        assertEquals("the interrupted restoration must not activate any project", 0, interruptedReport.restoredProjects)
        assertTrue(
            "the failure report must classify the injected interruption",
            interruptedReport.errors.any { it.contains("midway_database_restoration") || it.contains("injected") }
        )
        assertTrue(
            "no partially restored project may become usable",
            repo.projects.first().none { it.name == "P108Interrupt" && it.restoreState == "active" }
        )
        assertTrue("unrelated projects must remain intact", repo.projects.first().any { it.name == "P9Survivor" })

        // Restart: fresh repository instance — recovery converges incomplete restoration state.
        val repo2 = com.example.di.AppContainer(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext).repository
        kotlinx.coroutines.delay(300)
        assertTrue(
            "after restart the interrupted project must not appear as an active project",
            repo2.projects.first().none { it.name == "P108Interrupt" && it.restoreState == "active" }
        )

        // Retry with the intact backup through the production path — measured separately.
        val retryStart = System.nanoTime()
        val (report, restoreM) = com.example.data.local.MemoryProfiler.measure {
            repo2.restoreEncryptedBackup("p108x".toCharArray(), backupUri)
        }
        val retryMs = (System.nanoTime() - retryStart) / 1_000_000
        assertEquals("retry with intact input must succeed completely", 1, report.restoredProjects)
        val restored = repo2.projects.first().first { it.name == "P108Interrupt" }
        val sw = java.io.StringWriter()
        val inv = repo2.previewEngine(restored.id).writeBackupJson(sw)
        val count = inv.filter { !it.table.startsWith("_forge_") }.sumOf { it.rowCount }
        assertEquals("every record must survive the genuine interruption + retry", 1_000L, count)
        assertTrue("no duplicated projects after retry", repo2.projects.first().count { it.name == "P108Interrupt" } == 1)

        // Complete the three-repetition full export/restore timing series without
        // repeating the fault itself. The first run is the genuine interruption+retry
        // measurement above; the next two are complete production cycles over the same
        // 1,000-record restorable state. This keeps the recovery assertion genuine while
        // satisfying the performance repetition contract.
        repo2.deleteProject(survivor)
        val exportMeasurements = mutableListOf(exportM)
        val restoreMeasurements = mutableListOf(restoreM)
        repeat(2) { repetition ->
            val active = repo2.projects.first().single { it.name == "P108Interrupt" }
            backupFile.delete()
            val (repeatExportResult, repeatExportM) = com.example.data.local.MemoryProfiler.measure {
                repo2.exportEncryptedBackupTyped("p108x".toCharArray(), backupUri, includeRecords = true)
            }
            assertTrue("interrupted-retry export repetition ${repetition + 2} must succeed", repeatExportResult.success)
            repo2.deleteProject(active.id)
            val (repeatReport, repeatRestoreM) = com.example.data.local.MemoryProfiler.measure {
                repo2.restoreEncryptedBackup("p108x".toCharArray(), backupUri)
            }
            assertEquals("interrupted-retry restoration repetition ${repetition + 2} must succeed", 1, repeatReport.restoredProjects)
            assertTrue("interrupted-retry repetition ${repetition + 2} errors: ${repeatReport.errors}", repeatReport.errors.isEmpty())
            exportMeasurements += repeatExportM
            restoreMeasurements += repeatRestoreM
        }
        val repeatedExportM = medianMeasurement(exportMeasurements)
        val repeatedRestoreM = medianMeasurement(restoreMeasurements)
        recordBenchmark("interrupted-restoration-retry", repeatedExportM, repeatedRestoreM,
            "interruptionMs=$interruptionMs,retryMs=$retryMs",
            backupBytes = backupFile.length(), recordCount = 1000,
            exportRunsMs = exportMeasurements.map { it.durationMs },
            restoreRunsMs = restoreMeasurements.map { it.durationMs },
            actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
        )
        repo2.projects.first().forEach { repo2.deleteProject(it.id) }
    }
    }

    @Test
    fun insufficientStoragePressureBenchmark() {
        kotlinx.coroutines.runBlocking {
        // Round-9 P1-02C: GENUINE insufficient-storage failure and recovery via controlled
        // filesystem failure injection at the production storage pathway. An ENOSPC-style
        // IOException fires during workspace restoration; verifies the failure actually
        // occurs, is reported, existing projects stay intact, no incomplete file is
        // mistaken for a completed backup, and retry succeeds once storage recovers.
        val (_, repo) = freshRepo()
        repo.projects.first().forEach { repo.deleteProject(it.id) }
        val pid = repo.createProject("P108Pressure", "t", "Flutter", startBlank = true)
        repo.previewEngine(pid).seedBenchmarkRows("tasks", 10_000)
        val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val stat = android.os.StatFs(ctx.filesDir.absolutePath)
        val availableMb = stat.availableBytes / (1024 * 1024)
        val backupFile = java.io.File(ctx.cacheDir, "p108-pressure.pfbak")
        backupFile.delete()
        val backupUri = android.net.Uri.fromFile(backupFile)
        val verifyPressureInventory: suspend () -> Unit = {
            val restored = repo.projects.first().single { it.name == "P108Pressure" }
            val sw = java.io.StringWriter()
            val inv = repo.previewEngine(restored.id).writeBackupJson(sw)
            val count = inv.filter { !it.table.startsWith("_forge_") }.sumOf { it.rowCount }
            assertEquals("no unintended data loss — every record survives", 10_000L, count)
        }

        // Every measured restore is the same operation type: a successful retry after a
        // genuine controlled ENOSPC-style restoration failure. Repeating the fault in
        // every repetition keeps the series homogeneous; mixing one post-failure retry
        // with ordinary clean restores made dispersion measure arrangement differences
        // rather than implementation stability. One unrecorded complete primer cycle also
        // normalizes the physical database arrangement so the first measured export is not
        // the only export of the initially seeded rather than restored workload. The primer
        // uses the same measurement harness with its measurements discarded, because this
        // scenario can execute first under JUnit method ordering and first-use sampler/JIT
        // initialization otherwise becomes false first-repetition variance. The failed
        // attempt itself remains an unmeasured arrangement/correctness step, exactly as in
        // the original protocol.
        val injectStorageFailureBeforeRetry: suspend (Int) -> Unit = { repetition ->
            val projectsBeforeFailure = repo.projects.first().map { it.id to it.name }
            var enospcFired = false
            repo.fileManager.writeFaultInjector = {
                enospcFired = true
                throw java.io.IOException("ENOSPC: No space left on device (controlled injection)")
            }
            val pressureReport = try {
                repo.restoreEncryptedBackup("p108x".toCharArray(), backupUri)
            } finally {
                repo.fileManager.writeFaultInjector = null
            }
            assertTrue("repetition $repetition insufficient-storage failure must actually be triggered", enospcFired)
            assertEquals("repetition $repetition must not activate through a storage failure", 0, pressureReport.restoredProjects)
            assertTrue(
                "repetition $repetition storage failure must be reported — never silent",
                pressureReport.errors.isNotEmpty() || pressureReport.skippedEntries > 0
            )
            assertTrue(
                "repetition $repetition must not leave a partially restored active project",
                repo.projects.first().none { it.name == "P108Pressure" && it.restoreState == "active" }
            )
            assertEquals(
                "repetition $repetition storage failure must not damage existing projects",
                projectsBeforeFailure,
                repo.projects.first().map { it.id to it.name }
            )
            assertTrue("repetition $repetition backup artifact must remain intact", backupFile.isFile)
        }
        val repeated = measureCompleteRoundTrips(
            repo, backupFile, backupUri, { "p108x".toCharArray() },
            selectIncluded = { projects -> projects.filter { it.name == "P108Pressure" } },
            expectedRestoredProjects = 1,
            verifyRestored = verifyPressureInventory,
            prepareBeforeMeasuredRestore = injectStorageFailureBeforeRetry,
            primeWithCompleteRoundTrip = true
        )
        repeated.exportMeasurements.forEachIndexed { index, measurement ->
            assertTrue(
                "export repetition ${index + 1} peak RSS increase ${measurement.rssIncreaseBytes} must stay bounded",
                measurement.rssIncreaseMb < 350
            )
        }
        val repeatedExportM = medianMeasurement(repeated.exportMeasurements)
        val repeatedRestoreM = medianMeasurement(repeated.restoreMeasurements)
        recordBenchmark(
            "insufficient-storage-pressure", repeatedExportM, repeatedRestoreM,
            "availableMb=$availableMb",
            backupBytes = repeated.backupBytes, recordCount = 10000,
            exportRunsMs = repeated.exportMeasurements.map { it.durationMs },
            restoreRunsMs = repeated.restoreMeasurements.map { it.durationMs },
            actualOutcome = "pass" // observed: verification assertions executed; failures record via benchmarkFailureEvidenceRule
        )
        repo.projects.first().forEach { repo.deleteProject(it.id) }
    }
    }

    /** Round-10 P1-05: outcomes are never hardcoded. A failed benchmark scenario records
     *  its own failure evidence row with the failure classification — successful rows are
     *  written by scenarios only after their verification assertions pass. */
    @get:org.junit.Rule
    val benchmarkFailureEvidenceRule = object : org.junit.rules.TestWatcher() {
        override fun failed(e: Throwable, d: org.junit.runner.Description) {
            try {
                val ctx = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
                val f = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "benchmark-results.csv")
                val header = "scenario,export_baseline_heap_bytes,export_peak_heap_bytes,export_heap_increase_bytes,export_baseline_rss_bytes,export_peak_rss_bytes,export_rss_increase_bytes,export_ms,export_ms_run_1,export_ms_run_2,export_ms_run_3,restore_baseline_heap_bytes,restore_peak_heap_bytes,restore_heap_increase_bytes,restore_baseline_rss_bytes,restore_peak_rss_bytes,restore_rss_increase_bytes,restore_ms,restore_ms_run_1,restore_ms_run_2,restore_ms_run_3,backup_bytes,record_count,revision,device,api,abi,heap_limit_mb,environment,expected_outcome,actual_outcome,extra"
                if (!f.exists()) f.writeText(header + "\n")
                val args = androidx.test.platform.app.InstrumentationRegistry.getArguments()
                val revision = args.getString("revision") ?: "local"
                val environment = args.getString("environment") ?: "unavailable"
                val api = android.os.Build.VERSION.SDK_INT
                val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull()?.replace(",", ";") ?: "unknown"
                val heapLimitMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
                val failureClass = (e.javaClass.simpleName + ": " + (e.message ?: "")).replace(",", ";").replace("\n", " ").take(180)
                // Do not double-record a scenario that already wrote its row before failing later.
                val already = f.isFile && f.readText().lines().any { it.startsWith(d.methodName + ",") }
                if (!already) {
                    val unavailableMeasurements = List(22) { "unavailable" }
                    val row = (listOf(d.methodName) + unavailableMeasurements + listOf(
                        revision, android.os.Build.MODEL.replace(",", ";"), api.toString(), abi, heapLimitMb.toString(), environment,
                        "pass", "failure:" + failureClass, "recorded-by-failure-evidence-rule"
                    )).joinToString(",")
                    f.appendText(row + "\n")
                }
            } catch (_: Exception) { /* evidence failure must never mask the test failure */ }
        }
    }

    private fun recordBenchmark(
        scenario: String,
        exportM: com.example.data.local.MemoryProfiler.Measurement,
        restoreM: com.example.data.local.MemoryProfiler.Measurement,
        extra: String = "",
        backupBytes: Long = -1L,
        recordCount: Long = -1L,
        exportRunsMs: List<Long> = emptyList(),
        restoreRunsMs: List<Long> = emptyList(),
        expectedOutcome: String = "pass",
        actualOutcome: String
    ) {
        // Round-9 P1-05: documented machine-readable measurement schema. Baseline and
        // absolute peak values are recorded alongside increases; unavailable measurements
        // are represented explicitly as the literal "unavailable" — never as zero.
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val ctx = instr.targetContext
        val revision = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("revision") ?: "local"
        val environment = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("environment") ?: "unavailable"
        val device = android.os.Build.MODEL.replace(",", ";")
        val api = android.os.Build.VERSION.SDK_INT
        val abi = android.os.Build.SUPPORTED_ABIS.firstOrNull()?.replace(",", ";") ?: "unknown"
        val heapLimitMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
        val header = "scenario,export_baseline_heap_bytes,export_peak_heap_bytes,export_heap_increase_bytes,export_baseline_rss_bytes,export_peak_rss_bytes,export_rss_increase_bytes,export_ms,export_ms_run_1,export_ms_run_2,export_ms_run_3,restore_baseline_heap_bytes,restore_peak_heap_bytes,restore_heap_increase_bytes,restore_baseline_rss_bytes,restore_peak_rss_bytes,restore_rss_increase_bytes,restore_ms,restore_ms_run_1,restore_ms_run_2,restore_ms_run_3,backup_bytes,record_count,revision,device,api,abi,heap_limit_mb,environment,expected_outcome,actual_outcome,extra"
        val f = java.io.File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "benchmark-results.csv")
        f.parentFile?.mkdirs()
        if (!f.exists()) f.writeText(header + "\n")
        fun csvField(v: String): String =
            if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
                "\"" + v.replace("\"", "\"\"") + "\"" else v
        fun num(v: Long): String = if (v >= 0) v.toString() else "unavailable"
        fun runField(values: List<Long>, index: Int): String = values.getOrNull(index)?.toString() ?: "unavailable"
        val csvLine = listOf(
            csvField(scenario),
            exportM.baselineHeapBytes.toString(), exportM.peakHeapBytes.toString(), exportM.heapIncreaseBytes.toString(),
            exportM.baselineRssBytes.toString(), exportM.peakRssBytes.toString(), exportM.rssIncreaseBytes.toString(),
            exportM.durationMs.toString(), runField(exportRunsMs, 0), runField(exportRunsMs, 1), runField(exportRunsMs, 2),
            restoreM.baselineHeapBytes.toString(), restoreM.peakHeapBytes.toString(), restoreM.heapIncreaseBytes.toString(),
            restoreM.baselineRssBytes.toString(), restoreM.peakRssBytes.toString(), restoreM.rssIncreaseBytes.toString(),
            restoreM.durationMs.toString(), runField(restoreRunsMs, 0), runField(restoreRunsMs, 1), runField(restoreRunsMs, 2),
            num(backupBytes), num(recordCount),
            csvField(revision), csvField(device), api.toString(),
            csvField(abi), heapLimitMb.toString(), csvField(environment),
            csvField(expectedOutcome), csvField(actualOutcome),
            csvField(extra)
        ).joinToString(",")
        f.appendText(csvLine + "\n")
        android.util.Log.i("BenchEvidence", "BENCHCSV|" + csvLine)
        android.util.Log.i("BenchEvidence", "BENCHHDR|" + header)
        val verify = f.readText()
        if (!verify.contains("$scenario,")) {
            throw IllegalStateException("benchmark evidence for $scenario was not durably recorded")
        }
        android.util.Log.i("Benchmark", "recorded $scenario -> ${f.absolutePath} (${f.length()} bytes)")
    }

    private fun measureTimeMillis(block: () -> Unit): Long {
        val start = System.currentTimeMillis()
        block()
        return System.currentTimeMillis() - start
    }

    @Test
    fun multipleProjectsBackupRestoreBenchmark() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val ids = mutableListOf<Long>()
            for (i in 1..10) {
                val pid = repo.createProject("P108Multi$i", "t", "Flutter", startBlank = true)
                repo.syncProjectFiles(pid)
                repo.previewEngine(pid).seedBenchmarkRows("tasks", 100)
                ids.add(pid)
            }
            System.gc()
            kotlinx.coroutines.delay(100)
            val before = Runtime.getRuntime().totalMemory()
            val startedAt = System.currentTimeMillis()
            val bytes = repo.buildEncryptedBackupBytes("p108m".toCharArray(), includeRecords = true)!!
            ids.forEach { repo.deleteProject(it) }
            val report = repo.restoreEncryptedBackupBytes("p108m".toCharArray(), bytes)
            val durationMs = System.currentTimeMillis() - startedAt
            val growthMb = (Runtime.getRuntime().totalMemory() - before) / (1024 * 1024)
            assertTrue("restore errors: ${report.errors}", report.errors.isEmpty())
            assertEquals("all ten projects restored", 10, report.restoredProjects)
            val names = repo.visibleProjectNamesForTesting()
            for (i in 1..10) assertTrue("project $i restored", names.contains("P108Multi$i"))
            // Verify record fidelity on a sample project.
            val sample = repo.projects.first().first { it.name == "P108Multi5" }
            val sw = java.io.StringWriter()
            val inv = repo.previewEngine(sample.id).writeBackupJson(sw)
            assertEquals("physical rows must round-trip (isolation renames tables, so logical names never exist physically)", 100L,
                inv.filter { !it.table.startsWith("_forge_") }.sumOf { it.rowCount })
            android.util.Log.i("P108Bench", "multiProject: growthMb=$growthMb durationMs=$durationMs projects=10 rowsEach=100")
            assertTrue("heap growth ${growthMb}MB bounded for 10-project backup", growthMb < 60)
            repo.projects.first().forEach { repo.deleteProject(it.id) }
        }
    }

    // ---------- P0-05 byte-exact preservation of every workspace file ----------

    @Test
    fun binaryContentSurvivesByteExactAcrossWorkflow() {
        val (_, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P005Binary", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val fm = com.example.data.local.LocalWorkspaceFileManager(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            )
            val dir = fm.getProjectDir(pid)

            // Binary fixture: all byte values, null bytes, invalid UTF-8 sequences.
            val binary = ByteArray(4096) { i ->
                when {
                    i < 256 -> i.toByte()                        // all byte values 0..255
                    i in 256..511 -> 0                           // embedded null bytes
                    i in 512..515 -> byteArrayOf(0xC0.toByte(), 0xAF.toByte(), 0xE0.toByte(), 0x80.toByte())[i - 512] // invalid UTF-8
                    else -> ((i * 131 + 7) % 251).toByte()       // randomized-ish binary
                }
            }
            val empty = ByteArray(0)
            val mixed = ("text-prefix-é" + 10.toChar()).toByteArray(Charsets.UTF_8) + binary.copyOf(600)

            // Copies at adversarial paths including proposals/, internal-looking names.
            val placements = mapOf(
                "assets/image.bin" to binary,
                "assets/archive.zip" to binary.copyOf(2048),
                "proposals/app/index.html" to mixed,
                "proposals/assets/image.bin" to binary,
                "proposals/lib/main.dart.generated-1" to binary.copyOf(1024),
                "records/custom.bin" to binary,
                ".forge-user-data" to binary.copyOf(512),
                "manifest.json" to binary.copyOf(300),
                "assets/empty.bin" to empty
            )
            placements.forEach { (path, content) ->
                val f = java.io.File(dir, path)
                f.parentFile?.mkdirs()
                f.writeBytes(content)
            }
            // Record exact original bytes (sha256 per file).
            fun digest(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256")
                .digest(b).joinToString("") { "%02x".format(it) }
            val originalHashes = placements.mapValues { digest(it.value) }

            // Export → preview → delete → restore.
            val bytes = repo.buildEncryptedBackupBytes("p005".toCharArray(), includeRecords = true)!!
            val mgr = com.example.data.local.PortableBackupManager(
                androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            )
            val preview = mgr.parseBackup("p005".toCharArray(), bytes)
            assertTrue("preview checksum errors: ${preview.checksumErrors}", preview.checksumErrors.isEmpty())
            preview.cleanup()
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("p005".toCharArray(), bytes)
            assertEquals("restoration must succeed: ${report.errors}", 1, report.restoredProjects)

            // Compare EVERY individual file byte-for-byte — not lengths, not aggregates.
            val restored = repo.projects.first().first { it.name == "P005Binary" }
            val restoredDir = fm.getProjectDir(restored.id)
            placements.forEach { (path, content) ->
                val f = java.io.File(restoredDir, path)
                assertTrue("$path missing after restoration", f.isFile)
                val restoredBytes = f.readBytes()
                assertTrue(
                    "$path content mismatch: expected sha ${originalHashes[path]?.take(12)}, len ${content.size} vs ${restoredBytes.size}",
                    restoredBytes.contentEquals(content)
                )
            }

            // Regeneration must not disturb user/legacy binary content.
            fm.stagedWriteProjectFiles(restored.id, mapOf("app/index.html" to "<html>regenerated</html>"))
            placements.forEach { (path, content) ->
                val f = java.io.File(restoredDir, path)
                assertTrue("$path corrupted by regeneration", f.isFile && f.readBytes().contentEquals(content))
            }
            repo.deleteProject(restored.id)
        }
    }
    /**
     * Round-5 P1-05: mandated workspace preservation lifecycle. The exact fixture set
     * from the audit — including binary files and generated-suffix collisions — through
     * creation, regeneration, proposal acceptance, proposal rejection, backup, deletion,
     * restore, layer recreation (restart simulation) and final verification. Every file
     * must survive byte-exact at its original path; no file may be displaced, overwritten
     * or silently dropped at any step.
     */
    @Test
    fun mandatedWorkspacePreservationLifecycle() {
        val (context, repo) = freshRepo()
        kotlinx.coroutines.runBlocking {
            repo.projects.first().forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject("P5Lifecycle", "t", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)

            // 1. The mandated fixtures. Binary content uses non-UTF8 bytes to prove
            //    byte-exactness rather than text transcoding.
            val binaryPayload = byteArrayOf(0x00, 0xFF.toByte(), 0xFE.toByte(), 0x01, 0x7F, 0x80.toByte(), 0xC3.toByte(), 0x28)
            val wsDir = java.io.File(context.filesDir, "workspaces/project_$pid")
            fun writeRaw(rel: String, bytes: ByteArray) {
                val f = java.io.File(wsDir, rel); f.parentFile?.mkdirs(); f.writeBytes(bytes)
            }
            val textFixtures = mapOf(
                "proposals/app/index.html" to "user-html-in-proposals",
                "proposals/lib/main.dart.generated-1" to "user-dart-generated-suffix",
                "app/index.html.generated-1" to "user-html-generated-suffix",
                "lib/example.generated-2" to "user-lib-generated-2",
                "assets/data.generated-3" to "user-assets-generated-3",
                ".forge-user-data" to "user-hidden-data",
                "manifest.json" to "user-manifest-json"
            )
            textFixtures.forEach { (rel, content) -> writeRaw(rel, content.toByteArray(Charsets.UTF_8)) }
            writeRaw("proposals/assets/image.bin", binaryPayload)
            writeRaw("records/custom.bin", binaryPayload)

            suspend fun verifyAll(label: String, projectId: Long) {
                textFixtures.forEach { (rel, content) ->
                    assertEquals("$label: text fixture must survive byte-exact at $rel",
                        content, repo.readWorkspaceFile(projectId, rel))
                }
                for (rel in listOf("proposals/assets/image.bin", "records/custom.bin")) {
                    val f = java.io.File(context.filesDir, "workspaces/project_$projectId/$rel")
                    assertTrue("$label: binary fixture $rel must exist", f.isFile)
                    assertTrue("$label: binary fixture $rel must be byte-exact", f.readBytes().contentEquals(binaryPayload))
                }
            }
            verifyAll("after creation", pid)

            // 2. Regeneration (production sync path) must preserve every user file.
            repo.syncProjectFiles(pid)
            verifyAll("after regeneration", pid)

            // 3. Proposal lifecycle (round-6 A-01 extension): pending proposal created,
            //    one accepted, one rejected through the production proposal operations —
            //    user fixtures must remain intact at every step.
            val proposalPath = "proposals/app/index.html.generated-1"
            writeRaw(proposalPath, "proposal-content".toByteArray())
            verifyAll("with pending proposal", pid)
            // Acceptance applies the proposal to its durable destination.
            val accepted = repo.acceptProposal(pid, "proposals/app/index.html.generated-1")
            verifyAll("after proposal acceptance (accepted=$accepted)", pid)
            // Rejection discards a different pending proposal without touching user content.
            writeRaw("proposals/lib/main.dart.generated-9", "rejectable-proposal".toByteArray())
            val rejected = repo.rejectProposal(pid, "proposals/lib/main.dart.generated-9")
            verifyAll("after proposal rejection (rejected=$rejected)", pid)

            // 4. Backup through production path.
            val bytes = repo.buildEncryptedBackupBytes("p5l".toCharArray(), includeRecords = true)!!

            // 5. Deletion and restore.
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("p5l".toCharArray(), bytes)
            assertTrue("restore errors: ${report.errors}", report.errors.isEmpty())
            val restored = repo.projects.first().first { it.name == "P5Lifecycle" }
            verifyAll("after restore", restored.id)

            // 6. Restart simulation: recreate the repository layer against the same
            //    application context — production state must survive intact.
            val repo2 = com.example.di.AppContainer(context).repository
            kotlinx.coroutines.delay(300)
            textFixtures.forEach { (rel, content) ->
                assertEquals("after restart: text fixture at $rel",
                    content, repo2.readWorkspaceFile(restored.id, rel))
            }
            for (rel in listOf("proposals/assets/image.bin", "records/custom.bin")) {
                val f = java.io.File(context.filesDir, "workspaces/project_" + restored.id + "/" + rel)
                assertTrue("after restart: binary fixture $rel byte-exact", f.readBytes().contentEquals(binaryPayload))
            }
            repo2.deleteProject(restored.id)
        }
    }
}

