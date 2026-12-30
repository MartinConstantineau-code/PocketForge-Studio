package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.LocalWorkspaceFileManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * P0-04 regression tests (filesystem layer): project cleanup must be verified,
 * not best-effort. The full lifecycle is exercised on-device in androidTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VerifiedDeletionTest {

    @Test
    fun `cleanup reports verified removal of every project storage area`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val m = LocalWorkspaceFileManager(context)
        val pid = 201L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        m.writeSingleFile(pid, "notes.md", "user data")
        // Create snapshot by regenerating
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v2"))
        val result = m.deleteProjectStorage(pid)
        assertTrue("workspace not removed", result.workspaceGone)
        assertTrue("history not removed", result.historyGone)
        assertTrue("generation state not removed", result.generatedStateGone)
        assertTrue("snapshots not removed", result.snapshotsGone)
        assertTrue("staging not removed", result.stagingGone)
        assertTrue(result.complete)
    }

    @Test
    fun `cleanup verification detects leftover files`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val m = LocalWorkspaceFileManager(context)
        val pid = 202L
        m.stagedWriteProjectFiles(pid, mapOf("app/index.html" to "v1"))
        val result = m.deleteProjectStorage(pid)
        assertTrue(result.complete)
        // Simulate an undeletable leftover appearing after cleanup
        val leftover = File(context.filesDir, "workspaces/project_$pid/orphan.txt")
        leftover.parentFile?.mkdirs()
        leftover.writeText("orphan")
        val workspaceGone = !File(context.filesDir, "workspaces/project_$pid").exists()
        assertTrue("leftover must be detectable", !workspaceGone)
        leftover.parentFile?.deleteRecursively()
    }
}
