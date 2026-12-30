package com.example

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android WebView integration test (P0-9): exercises the actual JavaScript-to-native-to-database
 * pathway end to end — the real forge_persistence.js runtime, the real OfflineAppJsBridge,
 * the real encrypted SQLite engine.
 */
@RunWith(AndroidJUnit4::class)
class WebViewBridgeInstrumentedTest {

    @Test
    fun exactlyOnceFlowsThroughRealWebViewBridge() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        val pid = System.currentTimeMillis()
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val bridge = com.example.ui.components.OfflineAppJsBridge(
            projectId = pid,
            onListRecords = { table -> engine.queryTableRecordsJsonSync(table) },
            onAddRecord = { table, title, tag, status -> engine.insertAppRecordSync(table, title, tag, status) },
            onToggleStatus = { table, id -> engine.toggleRecordStatusSync(table, id) },
            onDeleteRecord = { table, id -> engine.deleteRecordByIdSync(table, id) },
            onClearCompleted = { table -> engine.clearCompletedRecordsSync(table) },
            onSearchNotes = { _, _ -> "[]" },
            onListRecordsV2 = { table -> engine.queryTableRecordsResultSync(table) },
            onAddRecordResult = { table, title, tag, status -> engine.insertAppRecordResultSync(table, title, tag, status).toJson() },
            onToggleStatusResult = { table, id -> engine.toggleRecordStatusResultSync(table, id).toJson() },
            onDeleteRecordResult = { table, id -> engine.deleteRecordResultSync(table, id).toJson() },
            onClearCompletedResult = { table -> engine.clearCompletedResultSync(table).toJson() },
            onAddRecordV3 = { table, title, tag, status, opId -> engine.addRecordV3Sync(table, title, tag, status, opId).toJson() },
            onToggleStatusV3 = { table, id, opId -> engine.toggleStatusV3Sync(table, id, opId).toJson() },
            onDeleteRecordV3 = { table, id, opId -> engine.deleteRecordV3Sync(table, id, opId).toJson() },
            onClearCompletedV3 = { table, opId -> engine.clearCompletedV3Sync(table, opId).toJson() }
        )
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        val latch = CountDownLatch(1)
        var resultJson: String? = null
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.addJavascriptInterface(bridge, "ForgeLocal")
            val harness = """
                $persistenceJs
                (function() {
                  var rt = window.ForgePersistence.createRuntime({ table: "wvtest", storageKey: "wv" });
                  rt.loadRecords();
                  var out = {};
                  // Two legitimate identical entries must remain independent.
                  rt.add("same", "Gentle", "Open");
                  rt.add("same", "Gentle", "Open");
                  out.identicalCount = rt.getRecords().filter(function(r){return r.title==="same";}).length;
                  // Exactly-once: replaying one operation id natively must not duplicate.
                  window.ForgeLocal.addRecordV3("wvtest", "once", "Gentle", "Open", "wv-op-1");
                  window.ForgeLocal.addRecordV3("wvtest", "once", "Gentle", "Open", "wv-op-1");
                  rt.loadRecords();
                  out.onceCount = rt.getRecords().filter(function(r){return r.title==="once";}).length;
                  out.state = rt.getState();
                  // Toggle replay through the native contract.
                  var rows = rt.getRecords();
                  var target = rows.filter(function(r){return r.title==="once";})[0];
                  if (target) {
                    // Record ids round-trip as JSON strings; the production runtime
                    // always numericises before crossing the bridge.
                    window.ForgeLocal.toggleStatusV3("wvtest", Number(target.id), "wv-tog-1");
                    window.ForgeLocal.toggleStatusV3("wvtest", Number(target.id), "wv-tog-1");
                    rt.loadRecords();
                    out.afterToggle = rt.getRecords().filter(function(r){return r.title==="once";})[0].status;
                  }
                  return JSON.stringify(out);
                })();
            """.trimIndent()
            webView.evaluateJavascript(harness) { value ->
                resultJson = value
                latch.countDown()
            }
        }
        assertTrue("WebView evaluation timed out", latch.await(30, TimeUnit.SECONDS))
        assertNotNull(resultJson)
        // evaluateJavascript returns a JSON-encoded string of the JS return value.
        val unwrapped = org.json.JSONArray("[" + resultJson + "]").getString(0)
        val result = org.json.JSONObject(unwrapped)
        assertEquals("two legitimate identical entries remain independent", 2, result.getInt("identicalCount"))
        assertEquals("replayed operation id does not duplicate", 1, result.getInt("onceCount"))
        assertEquals("replayed toggle flips exactly once", "Done", result.getString("afterToggle"))
        engine.close()
        context.deleteDatabase("preview_$pid.db")
    }
}
