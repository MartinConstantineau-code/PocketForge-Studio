package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Genuine host-orchestrated process death inside backup restoration.
 *
 * Phase 1 restores a real encrypted backup through the production restoration pipeline
 * and suspends inside the checkpoint named by the host. The host then force-stops the
 * application process. Phase 2 runs in a genuinely new process, executes the production
 * startup-recovery routine against actual persisted state, verifies the checkpoint-
 * appropriate durable outcome and proves the system remains retryable.
 */
@RunWith(AndroidJUnit4::class)
class RestoreProcessDeathTest {

    private val passphraseText = "restore-process-death"

    private fun fixtureFile() =
        java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "restore-pd-state.json")

    private fun backupFile() =
        java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "restore-pd-backup.pfbak")

    private fun projectName(checkpoint: String) = "RestorePD-$checkpoint"

    private fun recordsJson(): String =
        "{\"format\":2,\"tables\":[{\"name\":\"tasks\",\"ddl\":\"CREATE TABLE tasks (id TEXT PRIMARY KEY, title TEXT)\",\"indexes\":[],\"columns\":[\"id\",\"title\"],\"rows\":[[\"r1\",\"row one\"],[\"r2\",\"row two\"],[\"r3\",\"row three\"],[\"r4\",\"row four\"],[\"r5\",\"row five\"]],\"rowCount\":5}],\"sequences\":{}}"

    private fun buildBackup(context: android.content.Context, checkpoint: String): ByteArray {
        val pm = com.example.data.local.PortableBackupManager(context)
        val entry = com.example.data.local.PortableBackupManager.BackupEntry(
            name = projectName(checkpoint),
            description = "restoration process-death fixture",
            blueprintJson = "{}",
            targetStack = "Flutter",
            files = mapOf(
                "app/index.html" to "<html>restore checkpoint</html>",
                "lib/main.dart" to "// restore checkpoint",
                "assets/data.bin" to "binary-as-text-fixture",
                "docs/README.md" to "restoration checkpoint fixture"
            ),
            recordsJson = recordsJson(),
            recordInventoryJson = "[{\"table\":\"tasks\",\"rowCount\":5}]"
        )
        return pm.buildBackup(passphraseText.toCharArray(), listOf(entry))
    }

    private suspend fun cleanupVisibleProjects(repo: com.example.data.repository.ForgeRepository, name: String) {
        repo.projects.first().filter { it.name == name }.forEach { repo.deleteProject(it.id) }
    }

    private fun verifyCompleteProject(context: android.content.Context, projectId: Long) {
        val root = com.example.data.local.LocalWorkspaceFileManager(context).getProjectDir(projectId)
        assertEquals(
            "restored workspace file content must be complete",
            "<html>restore checkpoint</html>",
            java.io.File(root, "app/index.html").readText()
        )
        assertEquals(
            "restored nested workspace file content must be complete",
            "restoration checkpoint fixture",
            java.io.File(root, "docs/README.md").readText()
        )
        val engine = com.example.data.local.UserSqlEngine(context, projectId = projectId)
        try {
            val rows = engine.queryTableRecordsJsonSync("tasks")
            assertTrue("restored database must contain the first row", rows.contains("row one"))
            assertTrue("restored database must contain the final row", rows.contains("row five"))
            assertEquals("restored database must contain exactly five rows", 5, rows.split("row ").size - 1)
        } finally {
            engine.close()
        }
    }

    @Test
    fun phase1SuspendInsideRestore() {
        val args = InstrumentationRegistry.getArguments()
        val checkpoint = args.getString("checkpoint") ?: return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        val name = projectName(checkpoint)
        kotlinx.coroutines.runBlocking {
            repo.resumeInterruptedRestores()
            cleanupVisibleProjects(repo, name)
            val bytes = buildBackup(context, checkpoint)
            backupFile().writeBytes(bytes)
            fixtureFile().writeText(org.json.JSONObject().apply {
                put("checkpoint", checkpoint)
                put("projectName", name)
                put("processId", android.os.Process.myPid())
            }.toString())
            com.example.data.local.MutationTestCheckpoints.readinessFile =
                java.io.File(context.filesDir, "restore-pd-checkpoint-ready.json")
            com.example.data.local.MutationTestCheckpoints.armedCheckpoint = checkpoint
            if (checkpoint == "midway_database_restoration") {
                // Arm the genuine in-transaction interruption point: rows are inserted
                // inside the real import transaction before the checkpoint suspends.
                repo.restoreFaultInjection = checkpoint
                repo.restoreFaultInjectionRowThreshold = 2
            }
            try {
                repo.restoreEncryptedBackupBytes(passphraseText.toCharArray(), bytes)
            } finally {
                repo.restoreFaultInjection = null
                repo.restoreFaultInjectionRowThreshold = 1
            }
            fail("checkpoint '$checkpoint' was never hit — restoration completed normally")
        }
    }

    @Test
    fun phase2VerifyRestorationRecovery() {
        val args = InstrumentationRegistry.getArguments()
        val checkpoint = args.getString("checkpoint") ?: return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue("phase-1 fixture missing", fixtureFile().isFile)
        val fixture = org.json.JSONObject(fixtureFile().readText())
        val name = fixture.getString("projectName")
        fixture.put("processIdPhase2", android.os.Process.myPid())
        fixtureFile().writeText(fixture.toString())

        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        val journal = com.example.data.local.RestoreJournal(context)
        kotlinx.coroutines.runBlocking {
            // This is the same production recovery routine the application's startup
            // ViewModel executes. It is run here against state left by genuine process death.
            repo.resumeInterruptedRestores()
            val visibleAfterRecovery = repo.projects.first().filter { it.name == name }
            if (checkpoint == "after_activation") {
                assertEquals(
                    "activation is the atomic commit point: a project activated before death must survive exactly once",
                    1, visibleAfterRecovery.size
                )
                verifyCompleteProject(context, visibleAfterRecovery.first().id)
            } else {
                assertTrue(
                    "interruption at $checkpoint must never leave a partial project visible: ${visibleAfterRecovery.map { it.id }}",
                    visibleAfterRecovery.isEmpty()
                )
            }
            assertEquals(
                "startup recovery must remove every incomplete restoration row at $checkpoint",
                0, repo.incompleteRestoreCountForTesting()
            )
            assertTrue(
                "startup recovery must converge the restoration journal at $checkpoint",
                journal.interrupted().isEmpty()
            )

            // Retryability is part of recovery: restoring the same surviving backup without
            // any fault must produce one complete, visible project.
            val bytes = backupFile().readBytes()
            val retry = repo.restoreEncryptedBackupBytes(passphraseText.toCharArray(), bytes)
            assertTrue(
                "system must remain retryable after process death at $checkpoint: ${retry.errors}",
                retry.restoredProjects == 1
            )
            val complete = repo.projects.first().filter { it.name == name }
            assertTrue("retry must produce a visible restored project", complete.isNotEmpty())
            verifyCompleteProject(context, complete.last().id)
            cleanupVisibleProjects(repo, name)
        }
    }
}
