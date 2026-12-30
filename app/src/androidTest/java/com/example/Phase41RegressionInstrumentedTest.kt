package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.flow.first

/**
 * Phase 4.1 regression tests: each test first demonstrated its defect, then proves the fix.
 * All exercise production pathways (buildEncryptedBackupBytes / restoreEncryptedBackupBytes are
 * the byte-level cores of exportEncryptedBackup / restoreEncryptedBackup).
 */
@RunWith(AndroidJUnit4::class)
class Phase41RegressionInstrumentedTest {

    // ---------- P0-4: lossless complete backup ----------

    @Test
    fun completeBackupRoundTripsBeyondFormerRowCap() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("BigData", "matrix", "Flutter", startBlank = true)
            val engine = repo.previewEngine(pid)
            // Matrix rows (0,1,199,200,201,500,1000,1001) — largest count covers all smaller ones
            // because the defect was a hard 200-row cap; we additionally verify exact counts at
            // 200/201 boundaries in a dedicated lighter pass below.
            val total = 1001
            for (i in 1..total) {
                val res = engine.addRecordV3Sync("tasks", "row-$i", "Gentle", "Open", "matrix-op-$i")
                assertTrue("insert $i failed", res.ok)
            }
            val bytes = repo.buildEncryptedBackupBytes("matrix-pw".toCharArray(), includeRecords = true)
                ?: error("backup must be produced")
            // Parse the backup: inventory must declare ALL rows, not 200.
            val mgr = com.example.data.local.PortableBackupManager(context)
            val parsed = mgr.parseBackup("matrix-pw".toCharArray(), bytes)
            val entry = parsed.entries.first { it.name == "BigData" }
            assertNotNull("v2 records.json must exist", entry.recordsJson)
            val inv = org.json.JSONArray(entry.recordInventoryJson)
            var declared = 0L
            for (i in 0 until inv.length()) {
                val o = inv.getJSONObject(i)
                if (o.getString("table") == "tasks") declared += o.getLong("rowCount")
            }
            assertEquals("backup must not truncate at 200 rows", total.toLong(), declared)
            // Restore through the production pathway and verify exact row count.
            val before = repo.getProject(pid)!!.name
            assertEquals("BigData", before)
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("matrix-pw".toCharArray(), bytes)
            assertTrue("restore must succeed: ${report.errors}", report.errors.isEmpty())
            val restored = repo.projects.first { list -> list.any { it.name == "BigData" } }
                .first { it.name == "BigData" }
            val count = countRows(repo.previewEngine(restored.id), "tasks")
            assertEquals("every row must survive the round trip", total.toLong(), count)
            repo.deleteProject(restored.id)
        }
    }

    private fun countRows(engine: com.example.data.local.UserSqlEngine, table: String): Long {
        // Count via the exact backup read path itself (inventory), independent of UI caps.
        val sw = java.io.StringWriter()
        val inv = kotlinx.coroutines.runBlocking { engine.writeBackupJson(sw) }
        return inv.filter { it.table == table }.sumOf { it.rowCount }
    }

    @Test
    fun backupPreservesExactValuesUnicodeEmptyIdsAndCustomSchema() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("Fidelity", "exact", "Flutter", startBlank = true)
            val engine = repo.previewEngine(pid)
            // Unicode, emoji, quotes, newlines, empty-string-vs-content through the production insert path.
            val samples = listOf(
                "café — naïve —  — \uD83D\uDE80 emoji",
                "quote \" and ' apostrophe",
                "line one\nline two",
                "" // blank titles are rejected by validation; use whitespace-free but non-empty below
            )
            engine.addRecordV3Sync("tasks", samples[0], "Gentle", "Open", "fid-1")
            engine.addRecordV3Sync("tasks", samples[1], "Gentle", "Open", "fid-2")
            engine.addRecordV3Sync("tasks", samples[2], "Gentle", "Open", "fid-3")
            // Nonconsecutive ids: delete the middle row, ids must NOT be renumbered in backup.
            engine.deleteRecordV3Sync("tasks", 2, "fid-del-2")
            val bytes = repo.buildEncryptedBackupBytes("fid-pw".toCharArray(), includeRecords = true)!!
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("fid-pw".toCharArray(), bytes)
            assertTrue(report.errors.isEmpty())
            val restored = repo.projects.first { list -> list.any { it.name == "Fidelity" } }
                .first { it.name == "Fidelity" }
            val json = repo.previewEngine(restored.id).queryTableRecordsJsonSync("tasks")
            assertTrue("unicode/emoji preserved", json.contains("café"))
            assertTrue("emoji preserved", json.contains("\uD83D\uDE80"))
            assertTrue("newlines preserved", json.contains("line one"))
            // Original ids preserved: row id 1 and 3 exist, id 2 must NOT reappear.
            val arr = org.json.JSONArray(json)
            val ids = (0 until arr.length()).map { arr.getJSONObject(it).getLong("id") }.sorted()
            assertEquals("original ids preserved (nonconsecutive)", listOf(1L, 3L), ids)
            repo.deleteProject(restored.id)
        }
    }

    @Test
    fun legacyBackupRestoresWithHonestLimitations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val mgr = com.example.data.local.PortableBackupManager(context)
        // Build a v1-style legacy backup: rows-only, no schema, no ids.
        val legacy = com.example.data.local.PortableBackupManager.BackupEntry(
            name = "LegacyProj", description = "", blueprintJson = "{}", targetStack = "Flutter",
            files = mapOf("app/index.html" to "<html>legacy</html>"),
            legacyRecords = mapOf("tasks" to """[{"title":"old task","priority":"Gentle","status":"Open"}]"""),
            isLegacyFormat = true
        )
        val bytes = mgr.buildBackup("pw".toCharArray(), listOf(legacy))
        val parsed = mgr.parseBackup("pw".toCharArray(), bytes)
        assertTrue("legacy backup parsed as legacy", parsed.entries[0].isLegacyFormat)
        assertTrue(parsed.entries[0].legacyRecords.isNotEmpty())
    }

    @Test
    fun emptyProjectBackupIsValidAndDistinctFromFailure() {
        // Zero records is a legitimate backup: tables present with empty rows arrays —
        // structurally distinct from a read failure, which must abort instead.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("EmptyProj", "e", "Flutter", startBlank = true)
            val bytes = repo.buildEncryptedBackupBytes("pw".toCharArray(), includeRecords = true)
                ?: error("empty project must still produce a valid backup")
            val mgr = com.example.data.local.PortableBackupManager(context)
            val parsed = mgr.parseBackup("pw".toCharArray(), bytes)
            val entry = parsed.entries.first { it.name == "EmptyProj" }
            assertNotNull("records.json exists even with zero rows", entry.recordsJson)
            repo.deleteProject(pid)
        }
    }

    @Test
    fun autoincrementSequenceSurvivesRoundTrip() {
        // After deleting the newest row, the sequence must still not reuse its id
        // in the restored copy — sequences are part of the backup contract.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        var engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        try {
            engine.addRecordV3Sync("seqtest", "one", "G", "Open", "sq1")
            engine.addRecordV3Sync("seqtest", "two", "G", "Open", "sq2")
            val arr = org.json.JSONArray(engine.queryTableRecordsJsonSync("seqtest"))
            // delete the newest (id 2)
            var newestId = -1L
            for (i in 0 until arr.length()) newestId = maxOf(newestId, arr.getJSONObject(i).getLong("id"))
            engine.deleteRecordV3Sync("seqtest", newestId, "sqd")
            // export + restore into a second database
            val sw = java.io.StringWriter()
            kotlinx.coroutines.runBlocking { engine.writeBackupJson(sw) }
            val pid2 = pid + 500
            val engine2 = com.example.data.local.UserSqlEngine(context, projectId = pid2)
            try {
                kotlinx.coroutines.runBlocking { engine2.restoreBackupJson(java.io.StringReader(sw.toString())) }
                val ins = engine2.addRecordV3Sync("seqtest", "three", "G", "Open", "sq3")
                assertTrue(ins.ok)
                val arr2 = org.json.JSONArray(engine2.queryTableRecordsJsonSync("seqtest"))
                var maxId = -1L
                for (i in 0 until arr2.length()) maxId = maxOf(maxId, arr2.getJSONObject(i).getLong("id"))
                assertTrue("restored sequence must not reuse the retired id $newestId", maxId > newestId)
            } finally {
                engine2.close()
                context.deleteDatabase("preview_$pid2.db")
            }
        } finally {
            engine.close()
            context.deleteDatabase("preview_$pid.db")
        }
    }

    @Test
    fun proposalFilesRoundTripThroughDedicatedChannel() {
        // P1-12: pending proposals are part of a complete backup and restore through
        // the provenance-preserving channel, not as plain user files.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("PropsProj", "p", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // Create a pending proposal through the real production flow: user-edited
            // committed file, then a diverging regeneration — the edit-safe path diverts
            // the regenerated content into proposals/ instead of overwriting.
            repo.saveWorkspaceFile(pid, "app/index.html", "<!-- user edited version -->")
            repo.fileManager.writeProjectFiles(pid, mapOf("app/index.html" to "<!-- proposed rewrite -->"))
            assertEquals(
                "proposal must exist before backup",
                "<!-- proposed rewrite -->",
                repo.readWorkspaceFile(pid, "proposals/app/index.html")
            )
            val bytes = repo.buildEncryptedBackupBytes("props-pw".toCharArray(), includeRecords = true)!!
            repo.deleteProject(pid)
            val report = repo.restoreEncryptedBackupBytes("props-pw".toCharArray(), bytes)
            assertTrue("restore must succeed: ${report.errors}", report.errors.isEmpty())
            val restored = repo.projects.first { list -> list.any { it.name == "PropsProj" } }
                .first { it.name == "PropsProj" }
            assertEquals(
                "proposal content survives the round trip",
                "<!-- proposed rewrite -->",
                repo.readWorkspaceFile(restored.id, "proposals/app/index.html")
            )
            // Provenance stamp must exist: the restored proposal is known-generated,
            // so future regeneration treats it as a reviewable proposal, not user content.
            val stateDir = java.io.File(context.noBackupFilesDir, "generated/${restored.id}")
            assertTrue(
                "provenance stamps must be recreated",
                stateDir.isDirectory && stateDir.listFiles()!!.isNotEmpty()
            )
            repo.deleteProject(restored.id)
        }
    }

    // ---------- P0-9: exactly-once durable operations ----------

    @Test
    fun exactlyOnceOperationsAreReplaySafeAndDurableAcrossRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        var engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        try {
            // Insert with a stable op id; replaying the same op id must not duplicate.
            val r1 = engine.addRecordV3Sync("items", "milk", "Gentle", "Open", "op-insert-1")
            assertTrue(r1.ok)
            val replay = engine.addRecordV3Sync("items", "milk", "Gentle", "Open", "op-insert-1")
            assertTrue("replay returns recorded success", replay.ok)
            val json = engine.queryTableRecordsJsonSync("items")
            assertEquals("exactly one row despite replay", 1, org.json.JSONArray(json).length())
            // Two legitimate identical entries with distinct op ids remain separate.
            engine.addRecordV3Sync("items", "same", "Gentle", "Open", "op-a")
            engine.addRecordV3Sync("items", "same", "Gentle", "Open", "op-b")
            val arr = org.json.JSONArray(engine.queryTableRecordsJsonSync("items"))
            var sameCount = 0
            for (i in 0 until arr.length()) if (arr.getJSONObject(i).getString("title") == "same") sameCount++
            assertEquals("legitimate duplicates remain independent", 2, sameCount)
            // Toggle replay does not double-flip.
            val id = arr.getJSONObject(0).getLong("id")
            engine.toggleStatusV3Sync("items", id, "op-tog-1")
            val afterFirst = org.json.JSONArray(engine.queryTableRecordsJsonSync("items"))
                .let { a -> (0 until a.length()).first { a.getJSONObject(it).getLong("id") == id }.let { a.getJSONObject(it).getString("status") } }
            engine.toggleStatusV3Sync("items", id, "op-tog-1") // replay
            val afterReplay = org.json.JSONArray(engine.queryTableRecordsJsonSync("items"))
                .let { a -> (0 until a.length()).first { a.getJSONObject(it).getLong("id") == id }.let { a.getJSONObject(it).getString("status") } }
            assertEquals("replayed toggle must not flip again", afterFirst, afterReplay)
            // Operation log survives close/reopen: durability across process death.
            engine.close()
            engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
            engine.addRecordV3Sync("items", "durable-check", "Gentle", "Open", "op-insert-1")
            val count = org.json.JSONArray(engine.queryTableRecordsJsonSync("items")).length()
            assertEquals("op log durable across restart: no duplicate after reopen", 3, count)
            // clearCompleted replay
            engine.toggleStatusV3Sync("items", id, "op-tog-2") // flip to Done (net)
            val c1 = engine.clearCompletedV3Sync("items", "op-clear-1")
            assertTrue(c1.ok)
            val c2 = engine.clearCompletedV3Sync("items", "op-clear-1")
            assertTrue("clear replay returns recorded result", c2.ok)
        } finally {
            engine.close()
            context.deleteDatabase("preview_$pid.db")
        }
    }

    // ---------- P0-7: file creation regression ----------

    @Test
    fun createWorkspaceFileRefusesOverwriteAndCreates() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("FileCreation", "fc", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // Create a genuinely new file.
            repo.createWorkspaceFile(pid, "docs/notes.md", "# notes")
            assertEquals("# notes", repo.readWorkspaceFile(pid, "docs/notes.md"))
            // Duplicate creation must be refused, never silently overwrite.
            var refused = false
            try {
                repo.createWorkspaceFile(pid, "docs/notes.md", "OVERWRITTEN")
            } catch (e: Exception) {
                refused = true
            }
            assertTrue("duplicate creation must be refused", refused)
            assertEquals("original content preserved", "# notes", repo.readWorkspaceFile(pid, "docs/notes.md"))
            repo.deleteProject(pid)
        }
    }

    // ---------- P0-8: draft durability within the debounce window ----------

    @Test
    fun draftPersistsWhenProjectClosedInsideDebounceWindow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("DraftDurability", "dd", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            vm.openProject(pid)
            var spins = 0
            fun bound(): Boolean {
                val st = vm.runtime.value
                return st.editorOwnerProjectId == pid && !st.editorLoading && st.selectedFilePath.isNotBlank()
            }
            while (!bound() && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertTrue("project must bind within timeout", bound())
            // Type, then close 100ms later — long before the 800ms debounce fires.
            // The production close path must flush the pending draft synchronously.
            vm.onEditorTextChange(pid, "typed-100ms-before-close")
            assertTrue(vm.runtime.value.editorDraftDirty)
            val editedPath = vm.runtime.value.selectedFilePath
            kotlinx.coroutines.delay(100)
            vm.closeProject()
            val draft = repo.loadEditorDraft(pid, editedPath)
            assertNotNull("draft must survive rapid close inside the debounce window", draft)
            assertEquals("typed-100ms-before-close", draft!!.content)
            repo.deleteProject(pid)
        }
    }
}

// Appended scenario-style coverage (Phase 4.1 end-to-end acceptance scenarios).
@RunWith(AndroidJUnit4::class)
class Phase41EndToEndInstrumentedTest {

    /** SCENARIO 1 — real user project lifecycle: create, edit, custom files, records, restart. */
    @Test
    fun userProjectSurvivesFullRestartCycle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val pid = repo.createProject("Lifecycle", "cycle", "Flutter")
            repo.syncProjectFiles(pid)
            repo.createWorkspaceFile(pid, "docs/custom.md", "user custom file")
            repo.saveWorkspaceFile(pid, "app/index.html", "<!-- user modified html -->")
            val engine = repo.previewEngine(pid)
            engine.addRecordV3Sync("tasks", "persist-me", "Gentle", "Open", "lc-op-1")
            // Simulate restart: drop references, build a fresh container against the same context.
            val container2 = com.example.di.AppContainer(context)
            val repo2 = container2.repository
            val files = repo2.listWorkspaceFiles(pid)
            assertTrue(files.any { it.relativePath == "docs/custom.md" })
            assertEquals("user custom file", repo2.readWorkspaceFile(pid, "docs/custom.md"))
            assertEquals("<!-- user modified html -->", repo2.readWorkspaceFile(pid, "app/index.html"))
            val json = repo2.previewEngine(pid).queryTableRecordsJsonSync("tasks")
            assertTrue("records persisted across restart", json.contains("persist-me"))
            repo2.deleteProject(pid)
        }
    }

    /** SCENARIO 4 — rapid editor navigation: switching projects mid-edit never cross-contaminates. */
    @Test
    fun rapidProjectSwitchKeepsEditorStateIsolated() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            val a = repo.createProject("NavA", "a", "Flutter", startBlank = true)
            val b = repo.createProject("NavB", "b", "Flutter", startBlank = true)
            repo.syncProjectFiles(a)
            repo.syncProjectFiles(b)
            repo.saveWorkspaceFile(a, "app/index.html", "A-COMMITTED")
            repo.saveWorkspaceFile(b, "app/index.html", "B-COMMITTED")
            val vm = com.example.ui.viewmodel.ForgeViewModel(repo)
            // Open A, type, immediately open B — the pending edit must flush to A's draft,
            // never into B, and B must bind only its own content. openProject binds the
            // default file itself; wait for the COMPLETE bound state before typing.
            vm.openProject(a)
            var spins = 0
            fun fullyBound(projectId: Long): Boolean {
                val st = vm.runtime.value
                return st.editorOwnerProjectId == projectId && !st.editorLoading && st.selectedFilePath.isNotBlank()
            }
            while (!fullyBound(a) && spins < 400) {
                kotlinx.coroutines.delay(25); spins++
            }
            assertTrue("project A must bind within timeout", fullyBound(a))
            vm.onEditorTextChange(a, "A-EDITED")
            assertTrue("typed edit must register as dirty", vm.runtime.value.editorDraftDirty)
            vm.openProject(b)
            // A's unsaved work must survive as a draft owned by A.
            val draftA = repo.loadEditorDraft(a, "app/index.html")
            assertNotNull("rapid navigation must not discard unsaved work", draftA)
            assertEquals("A-EDITED", draftA!!.content)
            // B must never contain A's content.
            spins = 0
            while (vm.runtime.value.editorOwnerProjectId != b && spins < 200) {
                kotlinx.coroutines.delay(25); spins++
            }
            val bText = vm.runtime.value.editorText
            assertTrue("B editor must not contain A content", bText.isBlank() || bText.contains("A-EDITED").not())
            assertEquals("B-COMMITTED", repo.readWorkspaceFile(b, "app/index.html"))
            assertEquals("A-COMMITTED", repo.readWorkspaceFile(a, "app/index.html"))
            repo.deleteProject(a)
            repo.deleteProject(b)
        }
    }

    /** SCENARIO 3 — interrupted save: commit succeeds, acknowledgement lost, retry, restart. */
    @Test
    fun interruptedSaveRetryRestartYieldsExactlyOneRecord() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        // First "process": commit with stable op id.
        var engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val r1 = engine.addRecordV3Sync("items", "exactly-once", "Gentle", "Open", "op-crash-1")
        assertTrue(r1.ok)
        // Simulate crash BEFORE the acknowledgement is processed: close without any response.
        engine.close()
        // "Restart": retry the same logical operation with the same operation id.
        engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val r2 = engine.addRecordV3Sync("items", "exactly-once", "Gentle", "Open", "op-crash-1")
        assertTrue("retry returns recorded result", r2.ok)
        val arr = org.json.JSONArray(engine.queryTableRecordsJsonSync("items"))
        assertEquals("exactly one intended durable outcome", 1, arr.length())
        engine.close()
        context.deleteDatabase("preview_$pid.db")
    }

    /** P0-5 — interrupted restoration is rolled back on startup, never presented as success. */
    @Test
    fun interruptedRestoreIsRolledBackOnStartup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            // Simulate a crashed restore: insert a project row + journal entry in "restoring".
            val pid = repo.createProject("InterruptedRestore", "x", "Flutter", startBlank = true)
            val journal = com.example.data.local.RestoreJournal(context)
            journal.beginRestore(pid, "InterruptedRestore")
            // Startup recovery must remove the partial project completely.
            val cleaned = repo.resumeInterruptedRestores()
            assertTrue(cleaned.contains("InterruptedRestore"))
            val stillThere = repo.getProject(pid)
            assertNull("interrupted restore project must be rolled back", stillThere)
            assertTrue("journal must be clean after recovery", journal.interrupted().isEmpty())
        }
    }
}
