package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Instrumented test, which will execute on an Android device.
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {
  @Test
  fun encryptedPreviewPersistsAndRemainsIsolated() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val id = System.currentTimeMillis()
    val otherId = id + 1
    fun database(key: Long) = com.example.data.local.UserSqlEngine(context, projectId = key)
    val first = database(id)
    val other = database(otherId)
    try {
      assertTrue(first.insertAppRecordSync("order", "device persistence test") > 0)
      first.close()
      val reopened = database(id)
      try {
        assertTrue(reopened.queryTableRecordsJsonSync("order").contains("device persistence test"))
        assertEquals("[]", other.queryTableRecordsJsonSync("order"))
      } finally {
        reopened.close()
      }
    } finally {
      first.close()
      other.close()
      context.deleteDatabase("preview_$id.db")
      context.deleteDatabase("preview_$otherId.db")
    }
  }

  @Test
  fun verifiedDeletionRemovesEverythingOrReportsIncomplete() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val container = com.example.di.AppContainer(context)
    val repo = container.repository
    kotlinx.coroutines.runBlocking {
      // Create a project with real generated files and preview data.
      val projectId = repo.createProject(
        name = "Deletion Probe",
        description = "temporary",
        targetStack = "Flutter"
      )
      assertTrue(projectId > 0)
      repo.syncProjectFiles(projectId)
      val outcome = repo.deleteProject(projectId)
      assertTrue("deletion must verify cleanly: ${outcome.failedSteps}", outcome.verified)
      assertTrue(outcome.failedSteps.isEmpty())
    }
  }

  @Test
  fun editorSessionsAreIsolatedAcrossProjects() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val container = com.example.di.AppContainer(context)
    val repo = container.repository
    kotlinx.coroutines.runBlocking {
      val a = repo.createProject("IsoA", "a", "Flutter", startBlank = true)
      val b = repo.createProject("IsoB", "b", "Flutter", startBlank = true)
      repo.syncProjectFiles(a)
      repo.syncProjectFiles(b)
      // Write distinct committed content per project.
      repo.saveWorkspaceFile(a, "app/index.html", "PROJECT-A-CONTENT")
      repo.saveWorkspaceFile(b, "app/index.html", "PROJECT-B-CONTENT")
      // Drafts are isolated per project even for the same relative path.
      repo.saveEditorDraft(a, "app/index.html", "ha", "draft-A")
      repo.saveEditorDraft(b, "app/index.html", "hb", "draft-B")
      org.junit.Assert.assertEquals("draft-A", repo.loadEditorDraft(a, "app/index.html")!!.content)
      org.junit.Assert.assertEquals("draft-B", repo.loadEditorDraft(b, "app/index.html")!!.content)
      // Saving B never touches A.
      repo.saveWorkspaceFile(b, "app/index.html", "PROJECT-B-EDITED")
      org.junit.Assert.assertEquals("PROJECT-A-CONTENT", repo.readWorkspaceFile(a, "app/index.html"))
      org.junit.Assert.assertEquals("PROJECT-B-EDITED", repo.readWorkspaceFile(b, "app/index.html"))
      repo.deleteProject(a)
      repo.deleteProject(b)
    }
  }

  @Test
  fun legitimateEmptyFilesRemainSupported() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val container = com.example.di.AppContainer(context)
    val repo = container.repository
    kotlinx.coroutines.runBlocking {
      val p = repo.createProject("EmptyFile", "e", "Flutter", startBlank = true)
      repo.syncProjectFiles(p)
      repo.saveWorkspaceFile(p, "empty.txt", "")
      org.junit.Assert.assertEquals("", repo.readWorkspaceFile(p, "empty.txt"))
      // An empty committed file must not be confused with an uninitialized editor:
      // the file exists on disk and reads back empty.
      val files = repo.listWorkspaceFiles(p)
      org.junit.Assert.assertTrue(files.any { it.relativePath == "empty.txt" })
      repo.deleteProject(p)
    }
  }

  @Test
  fun backupRestorePreservesBlueprintAndFiles() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val container = com.example.di.AppContainer(context)
    val repo = container.repository
    kotlinx.coroutines.runBlocking {
      val pid = repo.createProject("RestoreMe", "desc here", "Flutter")
      repo.syncProjectFiles(pid)
      // user modification of a file
      repo.saveWorkspaceFile(pid, "lib/custom.dart", "// user written dart")
      val originalProject = repo.getProject(pid)!!
      val entries = listOf(
        com.example.data.local.PortableBackupManager.BackupEntry(
          name = originalProject.name,
          description = originalProject.description,
          blueprintJson = originalProject.blueprintJson,
          targetStack = originalProject.targetStack,
          files = repo.fileManager.snapshotForExport(pid)
        )
      )
      val mgr = com.example.data.local.PortableBackupManager(context)
      val containerBytes = mgr.buildBackup("pw123456".toCharArray(), entries)
      // write to a temp file URI-free path: exercise parse+restore pipeline pieces
      val parsed = mgr.parseBackup("pw123456".toCharArray(), containerBytes)
      org.junit.Assert.assertEquals(1, parsed.entries.size)
      org.junit.Assert.assertTrue(parsed.checksumErrors.isEmpty())
      // blueprint round-trips byte-identically
      // v3 parse is file-backed by design: content is read through workspaceFileContent(),
      // not the legacy in-memory map.
      org.junit.Assert.assertEquals(originalProject.blueprintJson, parsed.entries[0].blueprintJson)
      org.junit.Assert.assertEquals("// user written dart", parsed.entries[0].workspaceFileContent("lib/custom.dart"))
      repo.deleteProject(pid)
    }
  }

  @Test
  fun wrongPassphraseNeverProducesPartialRestore() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val mgr = com.example.data.local.PortableBackupManager(context)
    val entries = listOf(
      com.example.data.local.PortableBackupManager.BackupEntry("X", "", "{}", "Flutter", mapOf("a.txt" to "data"))
    )
    val bytes = mgr.buildBackup("right-pw".toCharArray(), entries)
    try {
      mgr.parseBackup("wrong-pw".toCharArray(), bytes)
      org.junit.Assert.fail("wrong passphrase must throw")
    } catch (e: javax.crypto.AEADBadTagException) {
      // expected: loud failure, no partial data
    }
  }

  @Test
  fun preEncryptionDatabaseMigratesWithDataIntact() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val dbName = "migration_test_legacy.db"
    val dbFile = context.getDatabasePath(dbName)
    dbFile.delete()
    java.io.File(dbFile.parentFile, dbName + ".pre-encryption-backup").delete()
    // Build a legacy plaintext database directly (SQLite with no encryption)
    val plain = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    plain.execSQL("CREATE TABLE app_projects (id INTEGER PRIMARY KEY, name TEXT)")
    plain.execSQL("INSERT INTO app_projects (id, name) VALUES (1, 'legacy project')")
    plain.close()
    org.junit.Assert.assertTrue(
      com.example.data.local.LegacyDatabaseMigration.isPlaintextSqlite(dbFile)
    )
    val passphrase = ByteArray(32) { it.toByte() }
    val report = com.example.data.local.LegacyDatabaseMigration
      .migrateIfNeeded(context, passphrase, dbName)
    org.junit.Assert.assertTrue(report.migrated)
    org.junit.Assert.assertEquals(1L, report.rowsCopied)
    // original preserved as backup
    org.junit.Assert.assertTrue(java.io.File(report.backupPath!!).isFile)
    // encrypted replacement opens only with the key and contains the row
    org.junit.Assert.assertFalse(
      com.example.data.local.LegacyDatabaseMigration.isPlaintextSqlite(dbFile)
    )
    val encrypted = net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
      dbFile.absolutePath, passphrase, null,
      net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READONLY, null, null
    )
    encrypted.rawQuery("SELECT name FROM app_projects WHERE id = 1", null).use { c ->
      org.junit.Assert.assertTrue(c.moveToFirst())
      org.junit.Assert.assertEquals("legacy project", c.getString(0))
    }
    encrypted.close()
    // re-running is a no-op (idempotent), never re-migrates or destroys
    val second = com.example.data.local.LegacyDatabaseMigration
      .migrateIfNeeded(context, passphrase, dbName)
    org.junit.Assert.assertFalse(second.migrated)
    dbFile.delete()
  }

  @Test
  fun useAppContext() {
    // Context of the app under test.
    val appContext = InstrumentationRegistry.getInstrumentation().targetContext
    assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
  }
}
