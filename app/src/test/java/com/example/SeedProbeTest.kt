package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PortableBackupManager
import com.example.data.local.UserSqlEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SeedProbeTest {
    @Test
    fun `seeded rows survive streaming backup build and parse`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val eng = UserSqlEngine(context, projectId = 987654321L, allowPlainForTests = true)
        eng.seedBenchmarkRows("tasks", 100)
        val mgr = PortableBackupManager(context)
        val writer: (java.io.Writer) -> String? = { w ->
            val inventory = eng.writeBackupJsonBlocking(w)
            org.json.JSONArray().apply {
                inventory.forEach { inv ->
                    put(org.json.JSONObject().apply {
                        put("table", inv.table); put("rowCount", inv.rowCount)
                    })
                }
            }.toString()
        }
        val entry = PortableBackupManager.BackupEntry(
            name = "Probe", description = "d", blueprintJson = "{}", targetStack = "Flutter",
            files = emptyMap(), workspaceRoot = null, recordsWriter = writer
        )
        val bytes = mgr.buildBackup("probe".toCharArray(), listOf(entry))
        val parsed = mgr.parseBackup("probe".toCharArray(), bytes)
        println("PROBE checksumErrors=" + parsed.checksumErrors)
        val pe = parsed.entries.first()
        println("PROBE inventory=" + pe.recordInventoryJson)
        println("PROBE recordsLen=" + (pe.recordsJson?.length ?: -1))
        eng.close()
        assertTrue("checksum errors: " + parsed.checksumErrors, parsed.checksumErrors.isEmpty())
        val inv = org.json.JSONArray(pe.recordInventoryJson ?: "[]")
        var declared = 0L
        for (i in 0 until inv.length()) {
            val o = inv.getJSONObject(i)
            if (!o.getString("table").startsWith("_forge_")) declared += o.getLong("rowCount")
        }
        assertEquals(100L, declared)
    }
}
