package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SqlOpError
import com.example.data.local.UserSqlEngine
import com.example.engine.FlutterCodeGenerator
import com.example.engine.OfflineRunnableAppGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P0-01 regression tests: database mutations must report structured results and
 * generated applications must never report success for a failed save.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PersistenceContractTest {

    private fun engine(): UserSqlEngine {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return UserSqlEngine(context, allowPlainForTests = true)
    }

    @Test
    fun `successful insert reports ok with row id`() {
        val res = engine().insertAppRecordResultSync("tasks", "Write the report", "Gentle", "Open")
        assertTrue("insert should succeed: ${res.message}", res.ok)
        assertTrue("insert should return a positive row id", res.id > 0)
        assertEquals(SqlOpError.NONE, res.error)
        val json = res.toJson()
        assertTrue(json.contains("\"ok\":true"))
    }

    @Test
    fun `blank input is a validation failure, never a save`() {
        val res = engine().insertAppRecordResultSync("tasks", "   ", "Gentle", "Open")
        assertFalse(res.ok)
        assertEquals(SqlOpError.VALIDATION, res.error)
        assertTrue(res.toJson().contains("\"ok\":false"))
    }

    @Test
    fun `deleting a missing row is a failure, not a success`() {
        val eng = engine()
        val res = eng.deleteRecordResultSync("tasks", 999999L)
        assertFalse(res.ok)
        assertTrue(res.message.isNotBlank())
    }

    @Test
    fun `successful delete and toggle report structured success`() {
        val eng = engine()
        val insert = eng.insertAppRecordResultSync("tasks", "toggle me", "Gentle", "Open")
        assertTrue(insert.ok)
        val toggle = eng.toggleRecordStatusResultSync("tasks", insert.id)
        assertTrue("toggle should succeed: ${toggle.message}", toggle.ok)
        assertEquals("Done", toggle.status)
        val delete = eng.deleteRecordResultSync("tasks", insert.id)
        assertTrue("delete should succeed: ${delete.message}", delete.ok)
    }

    @Test
    fun `clear completed reports affected row count`() {
        val eng = engine()
        val ins = eng.insertAppRecordResultSync("tasks", "done item", "Gentle", "Done")
        assertTrue(ins.ok)
        val res = eng.clearCompletedResultSync("tasks")
        assertTrue(res.ok)
        assertTrue(res.affected >= 1)
    }

    @Test
    fun `generated runnable html embeds the shared persistence runtime`() {
        val html = generatedGeneralHtml()
        assertTrue("runtime missing", html.contains("ForgePersistence.createRuntime"))
        // Version floor, not exact equality: the runtime legitimately advanced to v4
        // (durable pending-operation ledger, P0-03) — pinning v3 would reject every
        // future capability addition even when backward compatible.
        assertTrue("runtime version marker missing", Regex("""version: [3-9]\d*""").containsMatchIn(html))
        assertTrue("save error banner missing", html.contains("save-error-banner"))
    }

    @Test
    fun `generated forms clear inputs only on confirmed save`() {
        val html = generatedGeneralHtml()
        // Every input-clearing must be guarded by a success condition.
        val unguarded = Regex("""addRecord\([^)]*\);\s*\n\s*(input\.value|if \(amtEl\)|front\.value)""").find(html)
        assertTrue(
            "found input clearing that is not guarded by a successful save: ${unguarded?.value?.take(80)}",
            unguarded == null
        )
    }

    @Test
    fun `generated apps no longer call legacy bridge methods directly`() {
        val html = generatedGeneralHtml()
        assertFalse(html.contains("window.ForgeLocal.addRecord("))
        assertFalse(html.contains("window.ForgeLocal.deleteRecord("))
        assertFalse(html.contains("window.ForgeLocal.toggleStatus("))
        assertFalse(html.contains("window.ForgeLocal.clearCompleted("))
    }

    @Test
    fun `playable templates embed persistence runtime and never call legacy bridge directly`() {
        val generator = com.example.engine.OfflinePlayableAppsGenerator
        val samples = listOf(
            generator.generateCalculatorHtml("t", "s", "tbl"),
            generator.generateSnakeHtml("t", "s", "tbl"),
            generator.generateTicTacToeHtml("t", "s", "tbl"),
            generator.generateNotepadHtml("t", "s", "tbl")
        )
        samples.forEachIndexed { idx, html ->
            assertTrue("template $idx missing runtime", html.contains("ForgePersistence.createRuntime"))
            assertFalse("template $idx uses legacy addRecord", html.contains("window.ForgeLocal.addRecord("))
            assertFalse("template $idx uses legacy deleteRecord", html.contains("window.ForgeLocal.deleteRecord("))
        }
    }

    @Test
    fun `generated flutter project html embeds persistence runtime`() {
        val files = flutterProjectFiles()
        val html = files.getValue("app/index.html")
        assertTrue(html.contains("ForgePersistence.createRuntime"))
    }

    @Test
    fun `generated error banners clear submitted inputs only after confirmed retry`() {
        val html = com.example.engine.OfflinePlayableAppsGenerator.generateCalculatorHtml("t", "s", "tbl")
        assertTrue(html.contains("forgeCaptureInputs"))
        assertTrue(html.contains("forgeClearSubmittedInputs"))
        // clearing happens inside the retry-success branch, never on failure paths
        val retryBranch = html.substringAfter("store.retryLast()")
        assertTrue(retryBranch.substringBefore("} else").contains("forgeClearSubmittedInputs"))
        val runnable = generatedGeneralHtml()
        assertTrue(runnable.contains("forgeClearSubmittedInputs"))
    }

    @Test
    fun `persistence runtime v3 exposes explicit states and mutation gating`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val js = ctx.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        assertTrue(js.contains("invalid_data"))
        assertTrue(js.contains("temporarily_unavailable"))
        assertTrue(js.contains("confirmResetCorrupted"))
        assertTrue(js.contains("getState"))
        // malformed or failed reads must never be silently treated as empty
        assertTrue(js.contains("Genuinely missing key"))
    }

    @Test
    fun `export playable template fixtures for node validation`() {
        val root = System.getenv("FORGE_FIXTURE_DIR") ?: return
        val generator = com.example.engine.OfflinePlayableAppsGenerator
        val samples = mapOf(
            "playable_calculator.html" to generator.generateCalculatorHtml("t", "s", "tbl"),
            "playable_snake.html" to generator.generateSnakeHtml("t", "s", "tbl"),
            "playable_tictactoe.html" to generator.generateTicTacToeHtml("t", "s", "tbl"),
            "playable_notepad.html" to generator.generateNotepadHtml("t", "s", "tbl"),
            "playable_general.html" to generatedGeneralHtml()
        )
        samples.forEach { (name, html) ->
            val out = java.io.File(root, name)
            out.parentFile?.mkdirs()
            out.writeText(html)
        }
    }

    private fun generatedGeneralHtml(): String {
        val project = com.example.data.local.AppProjectEntity(
            id = 42,
            name = "Habit tracker",
            description = "Gentle daily habit tracker",
            targetStack = "x",
            blueprintJson = "{}",
            primaryModelId = "",
            coderModelId = "",
            embedModelId = "",
            ragCollection = ""
        )
        val blueprint = com.example.engine.AppBlueprint(
            appTitle = "Habit tracker",
            subtitle = "sub",
            blocks = listOf(
                com.example.engine.UiBlock("b1", com.example.engine.UiBlockType.SQL_FORM, "Add", "sub", boundTable = "habits")
            )
        )
        return OfflineRunnableAppGenerator().generateStandaloneHtml(project, blueprint)
    }

    private fun flutterProjectFiles(): Map<String, String> {
        val project = com.example.data.local.AppProjectEntity(
            id = 7,
            name = "Tracker",
            description = "d",
            targetStack = "x",
            blueprintJson = "{}",
            primaryModelId = "",
            coderModelId = "",
            embedModelId = "",
            ragCollection = ""
        )
        val blueprint = com.example.engine.AppBlueprint(
            appTitle = "Tracker",
            subtitle = "s",
            blocks = listOf(
                com.example.engine.UiBlock("b1", com.example.engine.UiBlockType.SQL_FORM, "Add", "sub", boundTable = "items_entries")
            )
        )
        return FlutterCodeGenerator().generateFullStackProject(project, blueprint, "A", "B", "C")
    }
}
