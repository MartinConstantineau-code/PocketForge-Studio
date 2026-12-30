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
        val engine = UserSqlEngine(context, allowPlainForTests = true)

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
        val engine = UserSqlEngine(context, allowPlainForTests = true)
        val fileManager = LocalWorkspaceFileManager(context)
        val orchestrator = OfflineAiOrchestrator(VectorRagEngine(), KeystoreCryptoEngine(ephemeralForTests = true))

        val samples = listOf(
            FineTuneSampleEntity(
                adapterName = "grocery_lora",
                instruction = "Add a grocery tracker with offline search",
                expectedOutput = "Provision groceries table with local vector search."
            )
        )
        val trained = orchestrator.trainLocalLoraAdapter(
            adapterName = "grocery_lora",
            baseModelId = "litert_qwen3_0_6b",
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
        val engine = UserSqlEngine(context, allowPlainForTests = true)
        val orchestrator = OfflineAiOrchestrator(VectorRagEngine(), KeystoreCryptoEngine(ephemeralForTests = true))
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
                primaryModelId = "litert_gemma4_e2b",
                coderModelId = "litert_qwen3_0_6b",
                embedModelId = "",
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
    fun `flutter export defines every referenced widget and embeds a verifiable integrity hash`() = runTest {
        val blueprint = com.example.engine.AppBlueprint(
            appTitle = "Export Completeness Check",
            subtitle = "Covers every block type",
            blocks = listOf(
                com.example.engine.UiBlock("b1", com.example.engine.UiBlockType.HERO, "Welcome", "Intro text"),
                com.example.engine.UiBlock("b2", com.example.engine.UiBlockType.METRIC_ROW, "Stats", "3 items"),
                com.example.engine.UiBlock("b3", com.example.engine.UiBlockType.SQL_FORM, "Add Entry", "form", boundTable = "tasks"),
                com.example.engine.UiBlock("b4", com.example.engine.UiBlockType.SQL_LIST, "Entries", "list", boundTable = "tasks"),
                com.example.engine.UiBlock("b5", com.example.engine.UiBlockType.LOCAL_AI_PANEL, "Ask", "rag", boundCollection = "notes"),
                com.example.engine.UiBlock("b6", com.example.engine.UiBlockType.PQC_ZKP_BADGE, "Seal", "security"),
                com.example.engine.UiBlock("b7", com.example.engine.UiBlockType.NOTE_CARD, "Note", "body")
            )
        )
        val entity = com.example.data.local.AppProjectEntity(
            name = "Export Completeness Check",
            description = "test",
            targetStack = "Flutter",
            blueprintJson = com.example.engine.BlueprintCodec.toJson(blueprint),
            primaryModelId = "litert_gemma4_e2b",
            coderModelId = "litert_qwen3_0_6b",
            embedModelId = "",
            ragCollection = "notes"
        )
        val files = com.example.engine.FlutterCodeGenerator().generateFullStackProject(
            project = entity,
            blueprint = blueprint,
            architectModelName = "Gemma 4 E2B",
            coderModelName = "Qwen3 0.6B",
            embedModelName = ""
        )

        val mainDart = files.getValue("lib/main.dart")
        val widgetsDart = files.getValue("lib/ui/generated_widgets.dart")
        val referencedWidgets = listOf(
            "HeroCard", "MetricStrip", "SqlEntryForm", "SqlLiveTable",
            "OfflineRagAgentCard", "SecuritySealCard", "InfoBlock"
        )
        for (widget in referencedWidgets) {
            assertTrue("main.dart should use $widget", mainDart.contains("$widget("))
            assertTrue(
                "generated_widgets.dart must define class $widget so the export compiles",
                widgetsDart.contains("class $widget extends")
            )
        }

        // Every relative import in main.dart must resolve to a generated file.
        val importRegex = Regex("import '([^']+)';")
        for (match in importRegex.findAll(mainDart)) {
            val path = match.groupValues[1]
            if (path.startsWith("package:")) continue
            assertTrue("Import '$path' in main.dart has no generated file", files.containsKey("lib/$path"))
        }

        // The integrity guard must embed a payload whose real SHA-256 matches the embedded hash.
        val guard = files.getValue("lib/security/build_integrity_guard.dart")
        val hash = Regex("embeddedBlueprintSha256 = '([0-9a-f]+)'").find(guard)!!.groupValues[1]
        val payloadB64 = Regex("embeddedPayloadBase64 = '([^']+)'").find(guard)!!.groupValues[1]
        val decoded = android.util.Base64.decode(payloadB64, android.util.Base64.NO_WRAP)
        val actual = java.security.MessageDigest.getInstance("SHA-256").digest(decoded)
            .joinToString("") { "%02x".format(it) }
        assertEquals("Embedded integrity hash must match the embedded payload", hash, actual)
        assertEquals(com.example.engine.BlueprintCodec.toJson(blueprint), String(decoded, Charsets.UTF_8))
        assertTrue(guard.contains("Sha256().hash"))
        assertFalse("Guard must not pretend to be a signature", guard.contains("verifyIntegrity() {\n    return buildSignature.isNotEmpty"))
    }

    @Test
    fun `playable games calculator html extraction and zip export work offline`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fileManager = LocalWorkspaceFileManager(context)
        val orchestrator = OfflineAiOrchestrator(VectorRagEngine(), KeystoreCryptoEngine(ephemeralForTests = true))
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
                primaryModelId = "litert_gemma4_e2b",
                coderModelId = "litert_qwen3_0_6b",
                embedModelId = "",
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

    @Test
    fun regenerationKeepsEditsAndOffersSeparateProposals() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = LocalWorkspaceFileManager(context)
        val id = 735L
        manager.deleteProjectDir(id)
        try {
            val html = "app/index.html"
            val dart = "lib/main.dart"
            manager.writeProjectFiles(id, mapOf(html to "initial", dart to "initial"))
            manager.writeSingleFile(id, html, "hand edited")
            manager.writeProjectFiles(id, mapOf(html to "new", dart to "new"))
            val reopened = LocalWorkspaceFileManager(context)
            assertEquals("hand edited", reopened.readSingleFile(id, html))
            assertEquals("new", reopened.readSingleFile(id, "proposals/$html"))
            assertEquals("new", reopened.readSingleFile(id, dart))
            // Phase 4 finding: proposals are user-relevant files and must be preserved in
            // backup and export — never silently excluded.
            assertTrue(reopened.snapshotForExport(id).containsKey("proposals/$html"))
            assertTrue(reopened.restorePrevious(id, html))
            assertEquals("initial", reopened.readSingleFile(id, html))
            assertTrue(reopened.restorePrevious(id, html, redo = true))
            assertEquals("hand edited", reopened.readSingleFile(id, html))
            reopened.writeSingleFile(id, "db/schema.sql", "pre-upgrade")
            reopened.writeProjectFiles(id, mapOf("db/schema.sql" to "generated"))
            assertEquals("pre-upgrade", reopened.readSingleFile(id, "db/schema.sql"))
        } finally {
            manager.deleteProjectDir(id)
        }
        Unit
    }

    @Test
    fun identicalTableNamesRemainPrivateAcrossProjects() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val a = UserSqlEngine(context, projectId = 111, allowPlainForTests = true)
        val b = UserSqlEngine(context, projectId = 222, allowPlainForTests = true)
        try {
            val row = a.insertAppRecordSync("tasks", "Only A")
            assertTrue(row > 0)
            assertEquals("[]", b.queryTableRecordsJsonSync("tasks"))
            b.deleteRecordByIdSync("tasks", row)
            assertTrue(a.queryTableRecordsJsonSync("tasks").contains("Only A"))
        } finally {
            a.close()
            b.close()
            context.deleteDatabase("preview_111.db")
            context.deleteDatabase("preview_222.db")
        }
    }

    @Test
    fun exportUsesDistinctRoutesAndEscapesInput() {
        val labels = listOf("reading list", "order", "2027plans", "Équipe")
        val spec = com.example.engine.AppBlueprint("2027 \$food", "Test",
            blocks = labels.flatMapIndexed { i, label ->
                listOf(
                    com.example.engine.UiBlock("f$i", com.example.engine.UiBlockType.SQL_FORM, "Add", "", label),
                    com.example.engine.UiBlock("l$i", com.example.engine.UiBlockType.SQL_LIST, "Read", "", label)
                )
            })
        val project = com.example.data.local.AppProjectEntity(
            name = spec.appTitle, description = "line 1\nline 2", targetStack = "Flutter",
            blueprintJson = com.example.engine.BlueprintCodec.toJson(spec),
            primaryModelId = "", coderModelId = "", embedModelId = "", ragCollection = ""
        )
        val files = com.example.engine.FlutterCodeGenerator().generateFullStackProject(
            project, spec, "A", "B", "C")
        val main = files.getValue("lib/main.dart")
        assertTrue(main.contains("2027 \\\$food"))
        assertTrue(files.getValue("pubspec.yaml").startsWith("name: forge_"))
        val identifiers = Regex("CREATE TABLE IF NOT EXISTS ([a-z0-9_]+) ")
            .findAll(files.getValue("db/schema.sql")).map { it.groupValues[1] }.toSet()
        assertEquals(labels.size, identifiers.size)
        identifiers.forEach { table ->
            assertTrue(main.contains("_insertRecord('$table', title, tag)"))
            assertTrue(main.contains("_records['$table']"))
        }
        System.getenv("FORGE_FIXTURE_DIR")?.let { root ->
            val saved = files.getValue("app/index.html") + "<!-- user change -->"
            val runner = com.example.engine.FlutterCodeGenerator().htmlRunner(saved)
            assertEquals(saved, runner["assets/index.html"])
            (files + runner.mapKeys { "html_runner/" + it.key }).forEach { (path, content) ->
                val output = java.io.File(root, path)
                output.parentFile?.mkdirs()
                output.writeText(content)
            }
        }
    }
}
