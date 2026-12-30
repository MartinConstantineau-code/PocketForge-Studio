package com.example.engine

import android.content.Context
import java.io.File

/**
 * Loads the canonical generated-app persistence runtime (`forge_persistence.js`).
 * In production the text is read once from packaged assets via [fromAssets] and
 * injected into the generators; in JVM unit tests the same file is read from the
 * module working directory, so tests exercise the exact artifact that ships.
 */
object ForgePersistenceJs {
    const val ASSET_PATH = "forge/forge_persistence.js"

    @Volatile
    private var cached: String? = null

    fun fromAssets(context: Context): String {
        cached?.let { return it }
        val text = context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
        cached = text
        return text
    }

    /** Test/CI fallback chain used when no Android asset manager is available. */
    fun loadFromModulePaths(): String {
        cached?.let { return it }
        val candidates = listOf(
            "src/main/assets/$ASSET_PATH",
            "app/src/main/assets/$ASSET_PATH",
            "../app/src/main/assets/$ASSET_PATH"
        )
        for (path in candidates) {
            val f = File(path)
            if (f.exists()) {
                val text = f.readText()
                cached = text
                return text
            }
        }
        error("forge_persistence.js not found in any module path; run tests from the app module or inject assets")
    }
}
