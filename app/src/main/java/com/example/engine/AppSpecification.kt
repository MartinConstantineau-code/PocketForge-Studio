package com.example.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Versioned, platform-independent application specification.
 *
 * The blueprint is the editing-time model; the specification is the canonical,
 * exportable description derived from it. Both the in-studio preview and the
 * Flutter export are generated from the same underlying blueprint, and this
 * specification makes the shared contract explicit: same blocks, same tables,
 * same capabilities — plus a compatibility matrix describing what each target
 * platform renders natively, emulates, or cannot support.
 *
 * Nothing private belongs in a specification: no user records, no secrets,
 * no model files, no document content.
 */
object AppSpecification {

    const val SPEC_VERSION = 1

    enum class Platform(val id: String, val label: String) {
        STUDIO_PREVIEW("studio_preview", "In-studio live preview (Android WebView)"),
        FLUTTER_HTML_RUNNER("flutter_html_runner", "Exported Flutter HTML runner"),
        FLUTTER_NATIVE("flutter_native", "Exported native Flutter sources")
    }

    enum class Support(val label: String) {
        FULL("full"),
        EMULATED("emulated"),
        DEGRADED("degraded"),
        UNSUPPORTED("unsupported")
    }

    data class CapabilitySupport(
        val capability: String,
        val perPlatform: Map<Platform, Support>,
        val notes: String
    )

    /** The capability matrix: what each feature means on each platform. */
    val CAPABILITY_MATRIX: List<CapabilitySupport> = listOf(
        CapabilitySupport(
            capability = "offline_sql_records",
            perPlatform = mapOf(
                Platform.STUDIO_PREVIEW to Support.FULL,
                Platform.FLUTTER_HTML_RUNNER to Support.EMULATED,
                Platform.FLUTTER_NATIVE to Support.DEGRADED
            ),
            notes = "Preview uses the encrypted per-project native database. The HTML runner " +
                "falls back to browser storage inside the exported app — records do not travel " +
                "with the export and live only in the exported app's own storage. Native Flutter " +
                "sources include a generated sqflite persistence layer verified for CRUD, restart " +
                "persistence, multi-table isolation and error surfacing; support remains degraded " +
                "because exported application databases are plain SQLite rather than SQLCipher-encrypted."
        ),
        CapabilitySupport(
            capability = "verified_persistence_runtime",
            perPlatform = mapOf(
                Platform.STUDIO_PREVIEW to Support.FULL,
                Platform.FLUTTER_HTML_RUNNER to Support.FULL,
                Platform.FLUTTER_NATIVE to Support.UNSUPPORTED
            ),
            notes = "The ForgePersistence save/verify/retry layer ships inside the exported HTML " +
                "and works against browser storage in the runner. It is a WebView-bridge contract, " +
                "not applicable to native Flutter code."
        ),
        CapabilitySupport(
            capability = "local_rag_agent",
            perPlatform = mapOf(
                Platform.STUDIO_PREVIEW to Support.EMULATED,
                Platform.FLUTTER_HTML_RUNNER to Support.DEGRADED,
                Platform.FLUTTER_NATIVE to Support.DEGRADED
            ),
            notes = "The preview shows the RAG panel backed by the studio's vector index. Exported " +
                "apps render the panel with sample content only; no embeddings or documents travel."
        ),
        CapabilitySupport(
            capability = "pqc_zkp_badge",
            perPlatform = mapOf(
                Platform.STUDIO_PREVIEW to Support.EMULATED,
                Platform.FLUTTER_HTML_RUNNER to Support.EMULATED,
                Platform.FLUTTER_NATIVE to Support.EMULATED
            ),
            notes = "Blueprint checksum display is experimental everywhere (lab feature); exports " +
                "show the same informational badge."
        ),
        CapabilitySupport(
            capability = "hero_metrics_notes_ui",
            perPlatform = mapOf(
                Platform.STUDIO_PREVIEW to Support.FULL,
                Platform.FLUTTER_HTML_RUNNER to Support.FULL,
                Platform.FLUTTER_NATIVE to Support.FULL
            ),
            notes = "Purely presentational blocks render with parity everywhere."
        )
    )

    private fun capabilityFor(type: UiBlockType): String = when (type) {
        UiBlockType.SQL_FORM, UiBlockType.SQL_LIST, UiBlockType.METRIC_ROW -> "offline_sql_records"
        UiBlockType.LOCAL_AI_PANEL -> "local_rag_agent"
        UiBlockType.PQC_ZKP_BADGE -> "pqc_zkp_badge"
        UiBlockType.HERO, UiBlockType.NOTE_CARD -> "hero_metrics_notes_ui"
    }

    data class ExportWarning(
        val blockId: String,
        val blockTitle: String,
        val capability: String,
        val platform: Platform,
        val support: Support,
        val explanation: String
    )

    /**
     * Analyze what a blueprint loses or degrades on a target platform.
     * The caller MUST surface these to the user — nothing is silently dropped.
     */
    fun analyzeExport(blueprint: AppBlueprint, platform: Platform): List<ExportWarning> {
        return blueprint.blocks.mapNotNull { block ->
            val capability = capabilityFor(block.type)
            val entry = CAPABILITY_MATRIX.first { it.capability == capability }
            val support = entry.perPlatform.getValue(platform)
            if (support == Support.FULL) return@mapNotNull null
            ExportWarning(
                blockId = block.id,
                blockTitle = block.title,
                capability = capability,
                platform = platform,
                support = support,
                explanation = entry.notes
            )
        }
    }

    /** Serialize the canonical specification JSON for a blueprint. */
    fun toSpecJson(blueprint: AppBlueprint, appId: Long? = null): String {
        val root = JSONObject()
        root.put("specVersion", SPEC_VERSION)
        root.put("generator", "PocketForge Studio")
        val app = JSONObject()
        app.put("title", blueprint.appTitle)
        app.put("subtitle", blueprint.subtitle)
        app.put("accentTheme", blueprint.accentTheme)
        if (appId != null) app.put("projectId", appId)
        root.put("app", app)
        val platforms = JSONArray()
        blueprint.targetPlatforms.forEach { platforms.put(it) }
        root.put("targetPlatforms", platforms)
        val blocksArr = JSONArray()
        blueprint.blocks.forEach { block ->
            val obj = JSONObject()
            obj.put("id", block.id)
            obj.put("type", block.type.name)
            obj.put("title", block.title)
            obj.put("subtitle", block.subtitle)
            obj.put("boundTable", block.boundTable)
            obj.put("boundCollection", block.boundCollection)
            obj.put("capability", capabilityFor(block.type))
            blocksArr.put(obj)
        }
        root.put("blocks", blocksArr)
        val tables = JSONArray()
        blueprint.blocks.map { it.boundTable }.filter { it.isNotBlank() }.distinct().forEach {
            tables.put(it)
        }
        root.put("requiredTables", tables)
        return root.toString(2)
    }

    /** Human-readable compatibility report embedded in every export. */
    fun compatibilityReportMarkdown(blueprint: AppBlueprint): String {
        val sb = StringBuilder()
        sb.appendLine("# Export compatibility report — ${blueprint.appTitle}")
        sb.appendLine()
        sb.appendLine("Specification version: $SPEC_VERSION")
        sb.appendLine()
        sb.appendLine("| Capability | Studio preview | HTML runner | Native Flutter |")
        sb.appendLine("| --- | --- | --- | --- |")
        CAPABILITY_MATRIX.forEach { cap ->
            sb.appendLine(
                "| ${cap.capability} | ${cap.perPlatform.getValue(Platform.STUDIO_PREVIEW).label} | " +
                    "${cap.perPlatform.getValue(Platform.FLUTTER_HTML_RUNNER).label} | " +
                    "${cap.perPlatform.getValue(Platform.FLUTTER_NATIVE).label} |"
            )
        }
        sb.appendLine()
        val warnings = Platform.entries.flatMap { analyzeExport(blueprint, it) }
            .distinctBy { it.blockId to it.platform }
        if (warnings.isEmpty()) {
            sb.appendLine("All blocks render with full parity on every target platform.")
        } else {
            sb.appendLine("## Per-block notices")
            sb.appendLine()
            warnings.forEach { w ->
                sb.appendLine(
                    "- **${w.blockTitle}** on ${w.platform.label}: ${w.support.label}. ${w.explanation}"
                )
            }
        }
        sb.appendLine()
        sb.appendLine(
            "No user records, secrets, model files or document contents are included in this export."
        )
        return sb.toString()
    }
}
