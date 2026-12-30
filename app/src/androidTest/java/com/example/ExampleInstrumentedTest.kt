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
  fun useAppContext() {
    // Context of the app under test.
    val appContext = InstrumentationRegistry.getInstrumentation().targetContext
    assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
  }
}
