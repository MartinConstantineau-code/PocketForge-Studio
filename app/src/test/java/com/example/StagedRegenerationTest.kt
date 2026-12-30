package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LocalWorkspaceFileManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * P0-03 regression tests: regeneration must be non-destructive, staged,
 * recoverable and reversible.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StagedRegenerationTest {

    private fun manager(): LocalWorkspaceFileManager {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return LocalWorkspaceFileManager(context)
    }

    private fun editableFile(projectId: Long, rel: String): File {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return File(File(context.filesDir, "workspaces/project_$projectId"), rel)
    }

    @Test
    fun `regeneration preserves user-modified files as proposals`() = runTest {
        val m = manager()
        val pid = 101L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1", "lib/main.dart" to "dart1"))
        // User edits the file
        m.writeSingleFile(pid, "app/index.html", "user edited content")
        // Regenerate with new generated content
        val outcome = m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2", "lib/main.dart" to "dart2"))
        assertEquals("user edited content", m.readSingleFile(pid, "app/index.html"))
        assertEquals("dart2", m.readSingleFile(pid, "lib/main.dart"))
        assertEquals("v2", m.readSingleFile(pid, "proposals/app/index.html"))
        assertTrue(outcome.preservedUserFiles.contains("app/index.html"))
        assertTrue(outcome.proposalPaths.contains("proposals/app/index.html"))
    }

    @Test
    fun `untouched generated files upgrade cleanly`() = runTest {
        val m = manager()
        val pid = 102L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2"))
        assertEquals("v2", m.readSingleFile(pid, "app/index.html"))
        assertFalse(editableFile(pid, "proposals/app/index.html").exists())
    }

    @Test
    fun `user-created files survive regeneration`() = runTest {
        val m = manager()
        val pid = 103L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        m.writeSingleFile(pid, "notes/my-notes.md", "precious user notes")
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2"))
        assertEquals("precious user notes", m.readSingleFile(pid, "notes/my-notes.md"))
    }

    @Test
    fun `rollback restores the pre-regeneration tree`() = runTest {
        val m = manager()
        val pid = 104L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        m.writeSingleFile(pid, "notes.md", "user file before regen")
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2", "extra.txt" to "new gen file"))
        assertTrue(m.hasRollbackSnapshot(pid))
        assertTrue(m.rollbackRegeneration(pid))
        assertEquals("v1", m.readSingleFile(pid, "app/index.html"))
        assertEquals("user file before regen", m.readSingleFile(pid, "notes.md"))
        assertEquals("", m.readSingleFile(pid, "extra.txt"))
    }

    @Test
    fun `interrupted activation recovers the original tree`() = runTest {
        val m = manager()
        val pid = 105L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        // Simulate interruption: journal in activating state, editable renamed to trash,
        // staging still present.
        val context = ApplicationProvider.getApplicationContext<Context>()
        val editable = File(context.filesDir, "workspaces/project_$pid")
        val trash = File(context.noBackupFilesDir, "trash/$pid")
        trash.parentFile?.mkdirs()
        editable.renameTo(trash)
        val stateDir = File(context.noBackupFilesDir, "generated/$pid")
        File(stateDir, "journal.json").writeText("{\"revision\":1,\"phase\":\"activating\",\"at\":1}")
        m.recoverInterruptedRegenerations()
        assertTrue("editable tree must be restored", editable.isDirectory)
        assertEquals("v1", m.readSingleFile(pid, "app/index.html"))
    }

    @Test
    fun `accept proposal replaces the live file`() = runTest {
        val m = manager()
        val pid = 106L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        m.writeSingleFile(pid, "app/index.html", "user version")
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2"))
        assertTrue(m.acceptProposal(pid, "proposals/app/index.html"))
        assertEquals("v2", m.readSingleFile(pid, "app/index.html"))
        assertFalse(editableFile(pid, "proposals/app/index.html").exists())
    }

    @Test
    fun `reject proposal removes it but keeps the live file`() = runTest {
        val m = manager()
        val pid = 107L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        m.writeSingleFile(pid, "app/index.html", "user version")
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2"))
        assertTrue(m.rejectProposal(pid, "proposals/app/index.html"))
        assertEquals("user version", m.readSingleFile(pid, "app/index.html"))
        assertFalse(editableFile(pid, "proposals/app/index.html").exists())
    }

    @Test
    fun `manifest is written outside the editable tree with ownership classification`() = runTest {
        val m = manager()
        val pid = 108L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manifest = File(context.noBackupFilesDir, "generated/$pid/manifest.json")
        assertTrue(manifest.isFile)
        val text = manifest.readText()
        assertTrue(text.contains("generator_owned"))
        assertTrue(text.contains("app/index.html"))
        // The editable tree must not contain the manifest.
        assertFalse(editableFile(pid, "manifest.json").exists())
    }

    @Test
    fun `legacy user files under proposals path are never destroyed by activation`() = runTest {
        val m = manager()
        val pid = 109L
        // Pre-upgrade user file inside proposals/ (written directly, bypassing protections)
        val legacy = editableFile(pid, "proposals/user-legacy-notes.txt")
        legacy.parentFile?.mkdirs()
        legacy.writeText("legacy user content")
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        assertEquals("legacy user content", m.readSingleFile(pid, "proposals/user-legacy-notes.txt"))
    }

    @Test
    fun `legacy user files with internal-looking names are included in export`() = runTest {
        val m = manager()
        val pid = 110L
        val legacy = editableFile(pid, ".forge-user-config.json")
        legacy.parentFile?.mkdirs()
        legacy.writeText("{\"mine\": true}")
        val snapshot = m.snapshotForExport(pid)
        assertEquals("{\"mine\": true}", snapshot[".forge-user-config.json"])
    }

    @Test
    fun `interrupted-write artifacts are relocated to recovered not deleted`() = runTest {
        val m = manager()
        val pid = 111L
        val orphan = editableFile(pid, "lib/.forge-12345.part")
        orphan.parentFile?.mkdirs()
        orphan.writeText("partial content from crashed write")
        // listing triggers the one-time migration
        m.listProjectFiles(pid)
        assertEquals("partial content from crashed write", m.readSingleFile(pid, "recovered/lib_.forge-12345.part"))
    }

    @Test
    fun `proposal of unknown provenance is archived not silently deleted`() = runTest {
        val m = manager()
        val pid = 112L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1", "lib/main.dart" to "gen-v1"))
        // user-modify main.dart so the next regen produces a proposal
        m.writeSingleFile(pid, "lib/main.dart", "user edit")
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1", "lib/main.dart" to "gen-v2"))
        // simulate a legacy proposal of unknown provenance at a path the generator no longer emits
        val legacyProposal = editableFile(pid, "proposals/old/legacy.dart")
        legacyProposal.parentFile?.mkdirs()
        legacyProposal.writeText("unknown origin content")
        // regen that does not include old/legacy.dart leaves the unknown proposal untouched
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1", "lib/main.dart" to "gen-v3"))
        assertEquals("unknown origin content", m.readSingleFile(pid, "proposals/old/legacy.dart"))
    }

    @Test
    fun `repeated regeneration keeps user edits stable across cycles`() = runTest {
        val m = manager()
        val pid = 113L
        m.stagedWriteProjectFiles(pid, mapOf("lib/main.dart" to "gen-1"))
        m.writeSingleFile(pid, "lib/main.dart", "user final")
        repeat(3) { i ->
            m.stagedWriteProjectFiles(pid, mapOf("lib/main.dart" to "gen-${'$'}{i + 2}"))
            assertEquals("user final", m.readSingleFile(pid, "lib/main.dart"))
        }
    }
}
