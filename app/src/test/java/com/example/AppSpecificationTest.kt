package com.example

import com.example.engine.AppBlueprint
import com.example.engine.AppSpecification
import com.example.engine.UiBlock
import com.example.engine.UiBlockType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-06 regression tests: one versioned specification drives preview and export,
 * degraded functionality is never silently discarded, and no private data is exported.
 */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class AppSpecificationTest {

    private fun blueprint() = AppBlueprint(
        appTitle = "Tracker",
        subtitle = "sub",
        blocks = listOf(
            UiBlock("b1", UiBlockType.HERO, "Welcome", "hero"),
            UiBlock("b2", UiBlockType.SQL_FORM, "Add item", "form", boundTable = "items_entries"),
            UiBlock("b3", UiBlockType.LOCAL_AI_PANEL, "Assistant", "rag"),
            UiBlock("b4", UiBlockType.PQC_ZKP_BADGE, "Checksum", "badge")
        )
    )

    @Test
    fun `spec json is versioned and valid`() {
        val json = JSONObject(AppSpecification.toSpecJson(blueprint(), 5L))
        assertEquals(1, json.getInt("specVersion"))
        assertEquals("Tracker", json.getJSONObject("app").getString("title"))
        assertEquals(4, json.getJSONArray("blocks").length())
        val tables = json.getJSONArray("requiredTables")
        assertTrue((0 until tables.length()).any { tables.getString(it) == "items_entries" })
    }

    @Test
    fun `spec contains no private data`() {
        val spec = AppSpecification.toSpecJson(blueprint(), 5L)
        // capability ids like offline_sql_records are structural metadata, not user data
        assertFalse(spec.contains("userRecord"))
        assertFalse(spec.contains("secret"))
        assertFalse(spec.contains("apiKey"))
    }

    @Test
    fun `sql blocks degrade visibly on flutter native, never silently`() {
        val warnings = AppSpecification.analyzeExport(blueprint(), AppSpecification.Platform.FLUTTER_NATIVE)
        val sqlWarning = warnings.firstOrNull { it.blockId == "b2" }
        assertTrue("SQL form on native flutter must produce a warning", sqlWarning != null)
        assertEquals(AppSpecification.Support.DEGRADED, sqlWarning!!.support)
        assertTrue(sqlWarning.explanation.contains("generated sqflite persistence layer"))
        assertTrue(sqlWarning.explanation.contains("plain SQLite"))
        assertFalse(sqlWarning.explanation.contains("need the developer to wire sqflite"))
    }

    @Test
    fun `presentational blocks produce no warnings`() {
        val warnings = AppSpecification.analyzeExport(blueprint(), AppSpecification.Platform.FLUTTER_HTML_RUNNER)
        assertTrue(warnings.none { it.blockId == "b1" })
    }

    @Test
    fun `studio preview keeps sql at full support`() {
        val warnings = AppSpecification.analyzeExport(blueprint(), AppSpecification.Platform.STUDIO_PREVIEW)
        assertTrue(warnings.none { it.blockId == "b2" && it.capability == "offline_sql_records" })
    }

    @Test
    fun `compatibility report lists every block notice and the privacy statement`() {
        val report = AppSpecification.compatibilityReportMarkdown(blueprint())
        assertTrue(report.contains("| Capability |"))
        assertTrue(report.contains("offline_sql_records"))
        assertTrue(report.contains("Add item"))
        assertTrue(report.contains("No user records, secrets, model files or document contents"))
    }

    @Test
    fun `every matrix entry covers every platform`() {
        AppSpecification.CAPABILITY_MATRIX.forEach { cap ->
            AppSpecification.Platform.entries.forEach { platform ->
                assertTrue(
                    "${cap.capability} missing $platform",
                    cap.perPlatform.containsKey(platform)
                )
            }
        }
    }
}
