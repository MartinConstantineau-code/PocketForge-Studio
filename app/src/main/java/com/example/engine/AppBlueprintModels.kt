package com.example.engine

import org.json.JSONArray
import org.json.JSONObject

enum class UiBlockType(val label: String, val shortTag: String) {
    HERO("Hero Banner", "UI"),
    METRIC_ROW("KPI Metrics", "DATA"),
    SQL_FORM("SQLite Input Form", "SQL"),
    SQL_LIST("SQLite Live Feed", "SQL"),
    LOCAL_AI_PANEL("On-Device RAG Agent", "AI"),
    PQC_ZKP_BADGE("PQC + ZKP Trust Seal", "CRYPTO"),
    NOTE_CARD("Markdown / Logic Card", "DOC")
}

data class UiBlock(
    val id: String,
    val type: UiBlockType,
    val title: String,
    val subtitle: String,
    val boundTable: String = "tasks",
    val boundCollection: String = "architecture"
)

data class AppBlueprint(
    val appTitle: String,
    val subtitle: String,
    val accentTheme: String = "CyanObsidian",
    val targetPlatforms: List<String> = listOf("Android", "iOS (Flutter)", "Desktop (Flutter)"),
    val blocks: List<UiBlock> = emptyList()
)

object BlueprintCodec {

    fun toJson(blueprint: AppBlueprint): String {
        val root = JSONObject()
        root.put("appTitle", blueprint.appTitle)
        root.put("subtitle", blueprint.subtitle)
        root.put("accentTheme", blueprint.accentTheme)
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
            blocksArr.put(obj)
        }
        root.put("blocks", blocksArr)
        return root.toString(2)
    }

    fun fromJson(json: String, fallbackTitle: String = "Untitled App"): AppBlueprint {
        return try {
            val root = JSONObject(json)
            val platformsArr = root.optJSONArray("targetPlatforms")
            val platforms = mutableListOf<String>()
            if (platformsArr != null) {
                for (i in 0 until platformsArr.length()) {
                    platforms.add(platformsArr.optString(i))
                }
            }
            val blocksArr = root.optJSONArray("blocks")
            val blocks = mutableListOf<UiBlock>()
            if (blocksArr != null) {
                for (i in 0 until blocksArr.length()) {
                    val obj = blocksArr.getJSONObject(i)
                    val typeName = obj.optString("type", UiBlockType.NOTE_CARD.name)
                    val type = UiBlockType.entries.find { it.name == typeName } ?: UiBlockType.NOTE_CARD
                    blocks.add(
                        UiBlock(
                            id = obj.optString("id", "blk_$i"),
                            type = type,
                            title = obj.optString("title", type.label),
                            subtitle = obj.optString("subtitle", ""),
                            boundTable = obj.optString("boundTable", "tasks"),
                            boundCollection = obj.optString("boundCollection", "architecture")
                        )
                    )
                }
            }
            AppBlueprint(
                appTitle = root.optString("appTitle", fallbackTitle),
                subtitle = root.optString("subtitle", "Offline Sovereign Mobile App"),
                accentTheme = root.optString("accentTheme", "CyanObsidian"),
                targetPlatforms = platforms.ifEmpty { listOf("Android", "iOS (Flutter)", "Desktop (Flutter)") },
                blocks = blocks
            )
        } catch (_: Exception) {
            AppBlueprint(
                appTitle = fallbackTitle,
                subtitle = "Offline Sovereign Mobile App",
                blocks = listOf(
                    UiBlock("blk_1", UiBlockType.HERO, fallbackTitle, "Built locally on-device with zero cloud reliance"),
                    UiBlock("blk_2", UiBlockType.SQL_FORM, "Add Local Record", "Writes directly to encrypted SQLite", boundTable = "tasks"),
                    UiBlock("blk_3", UiBlockType.SQL_LIST, "Live SQLite Records", "Reactive offline table query", boundTable = "tasks")
                )
            )
        }
    }
}
