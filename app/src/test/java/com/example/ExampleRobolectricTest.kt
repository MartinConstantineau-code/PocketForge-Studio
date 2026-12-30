package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.crypto.KeystoreCryptoEngine
import com.example.data.local.FineTuneSampleEntity
import com.example.data.local.LocalWorkspaceFileManager
import com.example.data.local.SqlDialect
import com.example.data.local.UserSqlEngine
import com.example.engine.OfflineAiOrchestrator
import com.example.engine.VectorRagEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertTrue("Expected non-blank app_name", appName.isNotBlank())
    }

    @Test
    fun `all built-in PostgreSQL presets and form inserts execute without error`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = UserSqlEngine(context)

        val presets = listOf(
            "\\dt",
            "\\dx",
            "CREATE TABLE IF NOT EXISTS journal_entries (id SERIAL PRIMARY KEY, title TEXT NOT NULL, tags JSONB DEFAULT '{}'::jsonb, created_at TIMESTAMPTZ DEFAULT NOW());",
            "INSERT INTO pg_notes (title, metadata, created_at) VALUES ('Offline PG Entry', '{\"calm\":true}'::jsonb, NOW()) RETURNING *;",
            "INSERT INTO pg_notes (title, metadata) VALUES ('Minimal PG Entry', '{}'::jsonb) RETURNING *;",
            "SELECT id, title, metadata FROM pg_notes WHERE title ILIKE '%calm%';",
            "CREATE EXTENSION IF NOT EXISTS vector;"
        )

        for (sql in presets) {
            val res = engine.executeSql(sql, SqlDialect.POSTGRESQL)
            assertFalse("Preset failed ($sql): ${res.affectedMessage}", res.isError)
        }

        val tablesToTest = listOf("tasks", "inventory_items", "pg_notes", "custom_habits")
        for (table in tablesToTest) {
            val insertRes = engine.insertFormRecord(table, "Calm Test Item", "Gentle")
            assertFalse(
                "insertFormRecord failed for $table: ${insertRes.affectedMessage}",
                insertRes.isError
            )
        }

        val listedTables = engine.listTables().map { it.name }
        assertTrue(listedTables.contains("journal_entries"))
        assertTrue(listedTables.contains("custom_habits"))
    }

    @Test
    fun `ai generated postgres ddl provisions cleanly lora trains and loads and binary magic detects gguf and tflite`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = UserSqlEngine(context)
        val fileManager = LocalWorkspaceFileManager(context)
        val orchestrator = OfflineAiOrchestrator(VectorRagEngine(), KeystoreCryptoEngine())

        val samples = listOf(
            FineTuneSampleEntity(
                adapterName = "grocery_lora",
                instruction = "Add a grocery tracker with offline search",
                expectedOutput = "Provision groceries table with local vector search."
            )
        )
        val trained = orchestrator.trainLocalLoraAdapter(
            adapterName = "grocery_lora",
            baseModelId = "model_qwen25_coder_3b",
            samples = samples,
            rankR = 16,
            alpha = 32,
            learningRate = 0.0003f,
            epochs = 5
        )
        val loadedAdapter = orchestrator.parseLoraAdapterJson(trained.adapterJson)
        assertNotNull(loadedAdapter)

        val report = orchestrator.executePipeline(
            userGoal = "Add a grocery tracker with search",
            steps = orchestrator.defaultPipelineSteps(),
            installedModels = emptyList(),
            ragHits = emptyList(),
            fineTuneSamples = samples,
            loadedLoraAdapter = loadedAdapter
        )
        assertTrue(report.generatedSqlDdl.isNotBlank())
        assertNotNull(report.appliedLoraAdapter)
        assertTrue(report.appliedLoraAdapter!!.contains("grocery_lora"))

        val ddlRes = engine.executeSql(report.generatedSqlDdl, SqlDialect.POSTGRESQL)
        assertFalse("AI-generated DDL failed: ${ddlRes.affectedMessage}", ddlRes.isError)

        val insertRes = engine.insertFormRecord("groceries", "Oat Milk", "Gentle")
        assertFalse("Insert into AI-provisioned table failed: ${insertRes.affectedMessage}", insertRes.isError)

        val ggufHeader = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte(), 3, 0, 0, 0)
        val tfliteHeader = byteArrayOf(0, 0, 0, 0, 'T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte())
        assertEquals("GGUF", fileManager.detectBinaryModelFormat(ggufHeader, ggufHeader.size, "weights.bin"))
        assertEquals("LITERT", fileManager.detectBinaryModelFormat(tfliteHeader, tfliteHeader.size, "model.bin"))
    }

    @Test
    fun `offline runnable app generator emits zero-network domain apps and sqlite crud bridge works`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = UserSqlEngine(context)
        val orchestrator = OfflineAiOrchestrator(VectorRagEngine(), KeystoreCryptoEngine())
        val generator = com.example.engine.OfflineRunnableAppGenerator()

        val prompts = listOf(
            "An ADHD focus companion with gentle timer and notes search" to "timerReadout",
            "A personal budget expense tracker with categories" to "budgetChart",
            "An offline study flashcard quiz vault" to "flashcardSurface",
            "A family grocery shopping list by aisle" to "aisleGroups"
        )

        for ((prompt, expectedFeatureId) in prompts) {
            val plan = orchestrator.generateFullAppPlan(
                prompt = prompt,
                installedModels = emptyList(),
                ragHits = emptyList()
            )
            val entity = com.example.data.local.AppProjectEntity(
                name = plan.appName,
                description = plan.description,
                targetStack = "Flutter + SQLite",
                blueprintJson = com.example.engine.BlueprintCodec.toJson(plan.blueprint),
                primaryModelId = "model_gemma3_2b",
                coderModelId = "model_qwen25_coder_3b",
                embedModelId = "model_bge_small_v15",
                ragCollection = "architecture"
            )
            val html = generator.generateStandaloneHtml(entity, plan.blueprint)
            assertTrue("Expected feature $expectedFeatureId for '$prompt'", html.contains(expectedFeatureId))
            assertFalse("Generated offline HTML must never embed external URLs", html.contains("http://") || html.contains("https://"))
            assertTrue("Expected window.ForgeLocal bridge wiring", html.contains("window.ForgeLocal"))
        }

        val id1 = engine.insertAppRecordSync("adhd_test_items", "Finish 10m focus sprint", "Focus", "Open")
        assertTrue(id1 > 0L)
        val initialJson = engine.queryTableRecordsJsonSync("adhd_test_items")
        assertTrue(initialJson.contains("Finish 10m focus sprint"))

        val toggled = engine.toggleRecordStatusSync("adhd_test_items", id1)
        assertEquals("Done", toggled)

        val cleared = engine.clearCompletedRecordsSync("adhd_test_items")
        assertEquals(1, cleared)

        val id2 = engine.insertAppRecordSync("adhd_test_items", "Delete me", "Gentle", "Open")
        assertTrue(engine.deleteRecordByIdSync("adhd_test_items", id2))
    }

    @Test
    fun `playable games calculator html extraction and zip export work offline`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fileManager = LocalWorkspaceFileManager(context)
        val orchestrator = OfflineAiOrchestrator(VectorRagEngine(), KeystoreCryptoEngine())
        val generator = com.example.engine.OfflineRunnableAppGenerator()

        val playablePrompts = listOf(
            "A calculator with dark mode" to "histToggleBtn",
            "A playable Snake arcade game" to "centerPauseBtn",
            "Tic-Tac-Toe with smart AI" to "modeAiBtn",
            "An offline notepad scratchpad" to "noteForm"
        )
        for ((prompt, expectedId) in playablePrompts) {
            val plan = orchestrator.generateFullAppPlan(
                prompt = prompt,
                installedModels = emptyList(),
                ragHits = emptyList()
            )
            val entity = com.example.data.local.AppProjectEntity(
                name = plan.appName,
                description = plan.description,
                targetStack = "Flutter + SQLite",
                blueprintJson = com.example.engine.BlueprintCodec.toJson(plan.blueprint),
                primaryModelId = "model_gemma3_2b",
                coderModelId = "model_qwen25_coder_3b",
                embedModelId = "model_bge_small_v15",
                ragCollection = "architecture"
            )
            val html = generator.generateStandaloneHtml(entity, plan.blueprint)
            assertTrue("Expected $expectedId for '$prompt'", html.contains(expectedId))
            assertFalse("Zero external URLs allowed", html.contains("http://") || html.contains("https://"))
        }

        val sampleLlmReply = """
            Here is your app:
            ```html
            <!DOCTYPE html>
            <html><head><title>Calc</title><style>body{background:#111;color:#fff;}</style></head>
            <body><h1>Calculator</h1><button id="b">1</button><script>console.log('ready');</script></body></html>
            ```
        """.trimIndent()
        val extracted = com.example.engine.extractStandaloneHtml(sampleLlmReply)
        assertNotNull(extracted)
        assertTrue(extracted!!.startsWith("<!DOCTYPE html>"))
        assertTrue(extracted.endsWith("</html>"))

        val zipBytes = fileManager.buildZipBytes(
            mapOf(
                "my_app/app/index.html" to extracted,
                "my_app/lib/main.dart" to "void main() {}"
            )
        )
        assertTrue("ZIP archive should be non-empty", zipBytes.size > 40)
        val entryNames = mutableListOf<String>()
        java.util.zip.ZipInputStream(zipBytes.inputStream()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                entryNames.add(entry.name)
                entry = zis.nextEntry
            }
        }
        assertTrue(entryNames.contains("my_app/app/index.html"))
        assertTrue(entryNames.contains("my_app/lib/main.dart"))
    }
}

