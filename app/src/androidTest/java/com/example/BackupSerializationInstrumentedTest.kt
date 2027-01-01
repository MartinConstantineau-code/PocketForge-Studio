package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.data.local.SqlDialect
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupSerializationInstrumentedTest {
    @Test
    fun typedValuesAndEscapesSurviveStreamingBackupSerialization() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.nanoTime()
        val pid2 = pid + 1
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val restoredEngine = com.example.data.local.UserSqlEngine(context, projectId = pid2)
        try {
            fun sqlite(sql: String) {
                val result = kotlinx.coroutines.runBlocking {
                    engine.executeSql(sql, SqlDialect.SQLITE)
                }
                assertFalse("SQL failed: $sql -> ${result.affectedMessage}", result.isError)
            }
            sqlite(
                "CREATE TABLE type_roundtrip (" +
                    "id INTEGER PRIMARY KEY, int_value INTEGER, real_value REAL, " +
                    "text_value TEXT, blob_value BLOB, null_value TEXT)"
            )
            sqlite(
                "INSERT INTO type_roundtrip VALUES (" +
                    "1, 9223372036854775807, 1.5, " +
                    "'quote \" backslash ' || char(92) || char(10) || char(1) || ' café 🚀' || char(8232), " +
                    "X'000102ff', NULL)"
            )
            sqlite(
                "INSERT INTO type_roundtrip VALUES (" +
                    "2, -9223372036854775807 - 1, -0.25, '', X'', NULL)"
            )

            val out = java.io.StringWriter()
            engine.writeBackupJsonBlocking(out)
            val document = JSONObject(out.toString())
            val tables = document.getJSONArray("tables")
            var rows: org.json.JSONArray? = null
            for (index in 0 until tables.length()) {
                val table = tables.getJSONObject(index)
                if (table.getString("name") == "type_roundtrip") rows = table.getJSONArray("rows")
            }
            val typedRows = rows ?: throw AssertionError("type_roundtrip missing from streamed backup JSON")
            assertEquals(2, typedRows.length())
            val expectedText = "quote \" backslash \\\n" + 1.toChar() + " café 🚀" + 8232.toChar()
            val first = typedRows.getJSONArray(0)
            assertEquals(1L, first.getLong(0))
            assertEquals(Long.MAX_VALUE, first.getLong(1))
            assertEquals(1.5, first.getDouble(2), 0.0)
            assertEquals(expectedText, first.getString(3))
            assertEquals("AAEC/w==", first.getJSONObject(4).getString("\$blob"))
            assertTrue(first.isNull(5))
            val second = typedRows.getJSONArray(1)
            assertEquals(Long.MIN_VALUE, second.getLong(1))
            assertEquals(-0.25, second.getDouble(2), 0.0)
            assertEquals("", second.getString(3))
            assertEquals("", second.getJSONObject(4).getString("\$blob"))

            restoredEngine.restoreBackupJson(java.io.StringReader(out.toString()))
            val verify = restoredEngine.executeSql(
                "SELECT hex(blob_value), int_value, real_value, text_value, null_value IS NULL " +
                    "FROM type_roundtrip ORDER BY id",
                SqlDialect.SQLITE
            )
            assertFalse(verify.affectedMessage, verify.isError)
            assertEquals(2, verify.rows.size)
            assertEquals("000102FF", verify.rows[0][0])
            assertEquals(Long.MAX_VALUE.toString(), verify.rows[0][1])
            assertEquals("1.5", verify.rows[0][2])
            assertEquals(expectedText, verify.rows[0][3])
            assertEquals("1", verify.rows[0][4])
            assertEquals("", verify.rows[1][0])
            assertEquals(Long.MIN_VALUE.toString(), verify.rows[1][1])
        } finally {
            engine.close()
            restoredEngine.close()
            context.deleteDatabase("preview_$pid.db")
            context.deleteDatabase("preview_$pid2.db")
        }
    }
    @Test
    fun nonFiniteRealValuesAreRejectedInsteadOfWritingInvalidJson() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.nanoTime()
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        try {
            for (sql in listOf(
                "CREATE TABLE nonfinite_real (id INTEGER PRIMARY KEY, real_value REAL)",
                "INSERT INTO nonfinite_real VALUES (1, 1e999)"
            )) {
                val result = engine.executeSql(sql, SqlDialect.SQLITE)
                assertFalse("SQL failed: $sql -> ${result.affectedMessage}", result.isError)
            }
            var rejected = false
            try {
                engine.writeBackupJsonBlocking(java.io.StringWriter())
            } catch (_: com.example.data.local.UserSqlEngine.BackupReadException) {
                rejected = true
            }
            assertTrue("non-finite REAL values must not be serialized as invalid JSON", rejected)
        } finally {
            engine.close()
            context.deleteDatabase("preview_$pid.db")
        }
    }

}
