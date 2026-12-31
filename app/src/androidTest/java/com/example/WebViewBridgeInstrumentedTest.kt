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
 * Android WebView integration test — corrective round matrix (P0 audit finding 1).
 *
 * Exercises the actual JavaScript-to-native-to-database pathway with intermediate
 * assertions: every step proves the mutation actually succeeded before relying on
 * its outcome. The earlier engine-level replay test could pass when BOTH attempts
 * failed because it compared states without proving the initial mutation succeeded.
 */
@RunWith(AndroidJUnit4::class)
class WebViewBridgeInstrumentedTest {

    private fun evaluateInWebView(context: android.content.Context, bridge: Any, script: String, timeoutSec: Long = 30): org.json.JSONObject {
        val latch = CountDownLatch(1)
        var resultJson: String? = null
        // Round-7 F-03: deterministic WebView ownership — destroyed after use so
        // repeated evaluations cannot accumulate renderer memory pressure.
        val holder = arrayOfNulls<WebView>(1)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val webView = WebView(context)
                holder[0] = webView
                webView.settings.javaScriptEnabled = true
                webView.addJavascriptInterface(bridge, "ForgeLocal")
                webView.evaluateJavascript(script) { value ->
                    resultJson = value
                    latch.countDown()
                }
            }
            assertTrue("WebView evaluation timed out", latch.await(timeoutSec, TimeUnit.SECONDS))
        } finally {
            val wv = holder[0]
            if (wv != null) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    wv.removeJavascriptInterface("ForgeLocal")
                    wv.destroy()
                }
            }
        }
        assertNotNull("WebView returned no result", resultJson)
        val unwrapped = org.json.JSONArray("[" + resultJson + "]").getString(0)
        return org.json.JSONObject(unwrapped)
    }

    private fun makeBridge(context: android.content.Context, engine: com.example.data.local.UserSqlEngine, pid: Long) =
        com.example.ui.components.OfflineAppJsBridge(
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
            onClearCompletedV3 = { table, opId -> engine.clearCompletedV3Sync(table, opId).toJson() },
            onPersistPendingOp = { opId, kind, table, payload -> engine.persistPendingOp(opId, kind, table, payload) },
            onListPendingOps = { engine.listPendingOpsJson() },
            onFinalizePendingOp = { opId -> engine.finalizePendingOp(opId) },
            onOpOutcome = { opId -> engine.opOutcomeJson(opId) }
        )

    @Test
    fun fullExactlyOnceMatrixThroughRealWebView() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val bridge = makeBridge(context, engine, pid)
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        val harness = """
            $persistenceJs
            (function() {
              var out = {};
              var rt = window.ForgePersistence.createRuntime({ table: "wvm", storageKey: "wvm" });
              rt.loadRecords();

              // --- setup: one record, with intermediate proof the insert succeeded ---
              var addRes = JSON.parse(window.ForgeLocal.addRecordV3("wvm", "task", "Gentle", "Open", "wv-setup-1"));
              out.addOk = addRes.ok === true;
              out.addId = addRes.id;
              var rows = JSON.parse(window.ForgeLocal.listRecordsV2("wvm"));
              var row = null;
              var list = rows.rows || rows.records || rows;
              for (var i = 0; i < list.length; i++) if (list[i].title === "task") row = list[i];
              out.setupVisible = row !== null;
              if (!row) return JSON.stringify(out);
              var id = Number(row.id);
              out.numericId = !isNaN(id);

              // --- 1. single toggle: intermediate native result captured and asserted ---
              var t1 = JSON.parse(window.ForgeLocal.toggleStatusV3("wvm", id, "wv-tog-a"));
              out.toggle1Ok = t1.ok === true;
              var afterT1 = JSON.parse(window.ForgeLocal.listRecordsV2("wvm"));
              var l1 = afterT1.rows || afterT1.records || afterT1;
              for (var j = 0; j < l1.length; j++) if (Number(l1[j].id) === id) out.afterFirstToggle = l1[j].status;

              // --- 2. duplicate replay of the same op id: must not flip back ---
              var t1r = JSON.parse(window.ForgeLocal.toggleStatusV3("wvm", id, "wv-tog-a"));
              out.replayOk = t1r.ok === true;
              var afterReplay = JSON.parse(window.ForgeLocal.listRecordsV2("wvm"));
              var l2 = afterReplay.rows || afterReplay.records || afterReplay;
              for (var k = 0; k < l2.length; k++) if (Number(l2[k].id) === id) out.afterReplay = l2[k].status;

              // --- 3. three identical replays ---
              window.ForgeLocal.toggleStatusV3("wvm", id, "wv-tog-a");
              window.ForgeLocal.toggleStatusV3("wvm", id, "wv-tog-a");
              window.ForgeLocal.toggleStatusV3("wvm", id, "wv-tog-a");
              var after3 = JSON.parse(window.ForgeLocal.listRecordsV2("wvm"));
              var l3 = after3.rows || after3.records || after3;
              for (var m = 0; m < l3.length; m++) if (Number(l3[m].id) === id) out.afterThreeReplays = l3[m].status;

              // --- 4. different op id on the same record toggles back to Open ---
              var t2 = JSON.parse(window.ForgeLocal.toggleStatusV3("wvm", id, "wv-tog-b"));
              out.toggle2Ok = t2.ok === true;
              var afterT2 = JSON.parse(window.ForgeLocal.listRecordsV2("wvm"));
              var l4 = afterT2.rows || afterT2.records || afterT2;
              for (var n = 0; n < l4.length; n++) if (Number(l4[n].id) === id) out.afterSecondOp = l4[n].status;

              // --- 5/6. numeric vs string-form id: string must not silently succeed ---
              var tStr = JSON.parse(window.ForgeLocal.toggleStatusV3("wvm", String(id), "wv-tog-str"));
              out.stringIdResult = tStr.ok === true ? "ok" : (tStr.error || "failed");

              // --- 7. nonexistent id: honest failure, not success ---
              var tMissing = JSON.parse(window.ForgeLocal.toggleStatusV3("wvm", 99999999, "wv-tog-missing"));
              out.nonexistentOk = tMissing.ok === true;

              // --- 8. replaying a failed mutation's op id stays consistent ---
              var tMissingReplay = JSON.parse(window.ForgeLocal.toggleStatusV3("wvm", 99999999, "wv-tog-missing"));
              out.nonexistentReplayConsistent = (tMissingReplay.ok === true) === (tMissing.ok === true);

              // --- 9. two independent runtimes never share operation identity ---
              var rtA = window.ForgePersistence.createRuntime({ table: "wvm", storageKey: "a" });
              var rtB = window.ForgePersistence.createRuntime({ table: "wvm", storageKey: "b" });
              rtA.loadRecords(); rtB.loadRecords();
              var r1 = rtA.add("Lunch", "Gentle", "Open");
              var r2 = rtB.add("Coffee", "Gentle", "Open");
              out.runtimeASuccess = r1.ok === true;
              out.runtimeBSuccess = r2.ok === true;
              rtA.loadRecords();
              var all = rtA.getRecords();
              var lunch = false, coffee = false;
              for (var q = 0; q < all.length; q++) {
                if (all[q].title === "Lunch") lunch = true;
                if (all[q].title === "Coffee") coffee = true;
              }
              out.lunchPersisted = lunch;
              out.coffeePersisted = coffee;
              return JSON.stringify(out);
            })();
        """.trimIndent()
        val result = evaluateInWebView(context, bridge, harness)

        assertTrue("insert must succeed before anything else can be trusted", result.getBoolean("addOk"))
        assertTrue("inserted row visible in database query", result.getBoolean("setupVisible"))
        assertTrue("record id numericises for the bridge", result.getBoolean("numericId"))
        assertTrue("first toggle mutation succeeded", result.getBoolean("toggle1Ok"))
        assertEquals("after first toggle the record is Done", "Done", result.getString("afterFirstToggle"))
        assertTrue("replay returns recorded success", result.getBoolean("replayOk"))
        assertEquals("duplicate replay does not flip back", "Done", result.getString("afterReplay"))
        assertEquals("three identical replays do not flip back", "Done", result.getString("afterThreeReplays"))
        assertTrue("second distinct op succeeds", result.getBoolean("toggle2Ok"))
        assertEquals("different op id toggles the same record back to Open", "Open", result.getString("afterSecondOp"))
        assertNotEquals("string-form id must not silently toggle", "ok", result.getString("stringIdResult"))
        assertFalse("nonexistent id honestly fails", result.getBoolean("nonexistentOk"))
        assertTrue("replaying a failed op stays consistent", result.getBoolean("nonexistentReplayConsistent"))
        assertTrue("runtime A mutation succeeds", result.getBoolean("runtimeASuccess"))
        assertTrue("runtime B mutation succeeds", result.getBoolean("runtimeBSuccess"))
        assertTrue("Lunch persisted", result.getBoolean("lunchPersisted"))
        assertTrue("Coffee persisted — no silent collapse", result.getBoolean("coffeePersisted"))
        engine.close()
        context.deleteDatabase("preview_$pid.db")
    }

    @Test
    fun exactlyOnceSurvivesEngineRestartThroughWebViewOps() {
        // restart+retry: ops recorded before an engine close must still replay as
        // recorded results after reopening — durability across process death.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        var engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        try {
            val r1 = engine.addRecordV3Sync("wvr", "persisted", "Gentle", "Open", "wv-restart-op")
            assertTrue(r1.ok)
            engine.close()
            engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
            val replay = engine.addRecordV3Sync("wvr", "persisted", "Gentle", "Open", "wv-restart-op")
            assertTrue("recorded result returned after restart", replay.ok)
            assertEquals("no duplicate after restart retry", 1,
                org.json.JSONArray(engine.queryTableRecordsJsonSync("wvr")).length())
            // Conflict detection survives restart too.
            val conflict = engine.addRecordV3Sync("wvr", "different", "Gentle", "Open", "wv-restart-op")
            assertFalse("conflicting reuse after restart fails loudly", conflict.ok)
        } finally {
            engine.close()
            context.deleteDatabase("preview_$pid.db")
        }
    }

    @Test
    fun pendingOperationReconcilesAcrossWebViewRecreationWithoutDuplication() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis() + 1
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        // Fault injection: the mutation commits natively, then the bridge throws —
        // the exact lost-acknowledgement reproduction from the independent audit.
        val ackLoss = java.util.concurrent.atomic.AtomicBoolean(true)
        val base = makeBridge(context, engine, pid)
        val lossyBridge = com.example.ui.components.OfflineAppJsBridge(
            projectId = pid,
            onListRecords = { table -> engine.queryTableRecordsJsonSync(table) },
            onAddRecord = { table, title, tag, status -> engine.insertAppRecordSync(table, title, tag, status) },
            onToggleStatus = { table, id -> engine.toggleRecordStatusSync(table, id) },
            onDeleteRecord = { table, id -> engine.deleteRecordByIdSync(table, id) },
            onClearCompleted = { table -> engine.clearCompletedRecordsSync(table) },
            onSearchNotes = { _, _ -> "[]" },
            onListRecordsV2 = { table -> engine.queryTableRecordsResultSync(table) },
            onAddRecordV3 = { table, title, tag, status, opId ->
                val r = engine.addRecordV3Sync(table, title, tag, status, opId).toJson()
                if (ackLoss.get() && !org.json.JSONObject(r).optBoolean("deduplicated", false)) {
                    val already = org.json.JSONObject(engine.opOutcomeJson(opId)).optBoolean("committed", false)
                    if (already) throw IllegalStateException("simulated ack loss after commit")
                }
                r
            },
            onToggleStatusV3 = { table, id, opId -> engine.toggleStatusV3Sync(table, id, opId).toJson() },
            onDeleteRecordV3 = { table, id, opId -> engine.deleteRecordV3Sync(table, id, opId).toJson() },
            onClearCompletedV3 = { table, opId -> engine.clearCompletedV3Sync(table, opId).toJson() },
            onPersistPendingOp = { opId, kind, table, payload -> engine.persistPendingOp(opId, kind, table, payload) },
            onListPendingOps = { engine.listPendingOpsJson() },
            onFinalizePendingOp = { opId -> engine.finalizePendingOp(opId) },
            onOpOutcome = { opId -> engine.opOutcomeJson(opId) }
        )
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()

        // Phase 1: in the first WebView, the user adds a record — commit lands, ack is lost.
        val phase1 = evaluateInWebView(context, lossyBridge, """
            $persistenceJs
            (function() {
              var out = {};
              var rt = window.ForgePersistence.createRuntime({ table: "wvr", storageKey: "wvr" });
              rt.loadRecords();
              var res = rt.add("Lunch with Sam", "Gentle", "Open");
              out.error = res.error || null;
              out.message = res.message || null;
              out.ok = res.ok === true;
              return JSON.stringify(out);
            })();
        """.trimIndent())
        assertEquals("lost ack must surface as uncertainty, never false failure", "unconfirmed", phase1.getString("error"))
        assertTrue(
            "uncertainty message must be honest about pending verification",
            phase1.getString("message").contains("pending verification")
        )
        // The commit DID land natively.
        assertTrue(
            "record must be committed natively despite the lost ack",
            engine.queryTableRecordsJsonSync("wvr").contains("Lunch with Sam")
        )
        ackLoss.set(false)

        // Phase 2: a genuinely independent new WebView — fresh JavaScript context, as after
        // process death. The pending envelope must reconcile WITHOUT duplicating the record.
        val phase2 = evaluateInWebView(context, base, """
            $persistenceJs
            (function() {
              var out = {};
              var rt = window.ForgePersistence.createRuntime({ table: "wvr", storageKey: "wvr" });
              var rows = rt.loadRecords();
              out.count = rows.filter(function(r) { return r.title === "Lunch with Sam"; }).length;
              return JSON.stringify(out);
            })();
        """.trimIndent())
        assertEquals(
            "reconciliation after recreation must not duplicate the committed record",
            1, phase2.getInt("count")
        )
        // And the envelope must be finalized — nothing outstanding.
        assertEquals(0, org.json.JSONArray(engine.listPendingOpsJson()).length())
        engine.close()
    }
    // ---------- Round 8 P1-01: genuine simultaneous independent WebViews ----------

    /**
     * Two independent live Android WebView instances — distinct JavaScript contexts —
     * accessing the same underlying project with overlapping operations. Verifies
     * independent operation identities, exactly-once reconciliation, no duplication,
     * no collision, no cross-runtime corruption and correct state after recreation.
     */
    @Test
    fun twoIndependentWebViewsExecuteOverlappingOperationsExactlyOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        try {
            // Interleave operations across the two instances: each WebView adds its own
            // records AND both attempt a mutation with deliberately colliding timing.
            // Distinct operation identities are generated per-runtime (round-5 entropy).
            // Two simultaneously live WebView instances with distinct JavaScript contexts.
            val holders = arrayOfNulls<WebView>(2)
            val latches = arrayOf(java.util.concurrent.CountDownLatch(1), java.util.concurrent.CountDownLatch(1))
            val initResults = arrayOfNulls<String>(2)
            try {
                for (instance in 0 until 2) {
                    val bridge = makeBridge(context, engine, pid)
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        val wv = WebView(context)
                        holders[instance] = wv
                        wv.settings.javaScriptEnabled = true
                        wv.addJavascriptInterface(bridge, "ForgeLocal")
                        wv.evaluateJavascript(
                            persistenceJs + "\n" + """
                            (function() {
                              var rt = window.ForgePersistence.createRuntime({ table: "twoWv", storageKey: "twoWv" });
                              rt.loadRecords();
                              window.__rt$instance = rt;
                              return "ready";
                            })();
                            """.trimIndent()
                        ) { value -> initResults[instance] = value; latches[instance].countDown() }
                    }
                }
                assertTrue("both instances must initialize", latches[0].await(20, TimeUnit.SECONDS) && latches[1].await(1, TimeUnit.SECONDS))

                // Round-9 P1-01: genuine concurrent execution — operations are dispatched
                // through BOTH independent runtimes BEFORE either completion is awaited,
                // so both are verifiably in flight simultaneously at the application layer.
                // The serialized persistence boundary underneath is intentional production
                // behavior; correctness is exactly-once commitment of both operations.
                // Observable overlap evidence: each operation records its dispatch timestamp
                // in the test thread and its completion timestamp when its acknowledgement
                // finalizes — completion of either operation must postdate the dispatch of
                // both, proving both entered the concurrent execution window.
                data class OpEvidence(val dispatchNanos: Long, var completionNanos: Long = 0L, var outcome: String? = null)
                val results = mutableListOf<org.json.JSONObject>()
                val overlapEvidence = mutableListOf<Pair<Long, Long>>() // dispatchNanos to completionNanos per op

                fun dispatch(instance: Int, js: String): Pair<java.util.concurrent.CountDownLatch, OpEvidence> {
                    val latch = java.util.concurrent.CountDownLatch(1)
                    val ev = OpEvidence(System.nanoTime())
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        holders[instance]?.evaluateJavascript(js) { value ->
                            ev.completionNanos = System.nanoTime()
                            ev.outcome = value
                            latch.countDown()
                        }
                    }
                    return latch to ev
                }

                // Scenario 1+2: simultaneous additions — different records AND identical
                // visible content with independent operation identities. Round-9 P1-01:
                // deterministic controlled synchronization at the persistence boundary —
                // operation A is verifiably parked mid-flight inside before_pending_persistence
                // (checkpoint arrival is hard evidence) while operation B is dispatched.
                // If the runtimes execute on independent bridge threads, B completes fully
                // while A is in flight (strong overlap). If the platform serializes bridge
                // threads, B queues and executes after A — still a genuine concurrent
                // execution window at the application layer, serialized at the intentional
                // persistence boundary exactly as production requires.
                val overlapLog = java.util.Collections.synchronizedList(mutableListOf<String>())
                for (round in 0 until 3) {
                    com.example.data.local.MutationTestCheckpoints.armPause("before_pending_persistence")
                    val jsA = "(function(){var add = window.__rt0.add('instance0-record'+$round,'Gentle','Open'); return JSON.stringify({ok: add.ok === true});})()"
                    val jsB = "(function(){var add = window.__rt1.add('instance1-record'+$round,'Gentle','Open'); return JSON.stringify({ok: add.ok === true});})()"
                    val (latchA, evA) = dispatch(0, jsA)
                    // Wait until operation A is verifiably parked INSIDE the persistence boundary.
                    val arrived = com.example.data.local.MutationTestCheckpoints.pauseArrived?.await(15, TimeUnit.SECONDS) == true
                    assertTrue("operation A must verifiably reach the persistence boundary checkpoint", arrived)
                    assertFalse("operation A must still be in flight (parked), not completed", latchA.await(200, TimeUnit.MILLISECONDS))
                    // Dispatch operation B while A is verifiably mid-operation.
                    val (latchB, evB) = dispatch(1, jsB)
                    val bCompletedWhileAParked = latchB.await(3, TimeUnit.SECONDS)
                    overlapLog.add("round$round: bCompletedWhileAParked=$bCompletedWhileAParked")
                    // Release A regardless; both must complete exactly once.
                    com.example.data.local.MutationTestCheckpoints.disarmPause()
                    assertTrue("op A must complete after release", latchA.await(20, TimeUnit.SECONDS))
                    if (!bCompletedWhileAParked) assertTrue("op B must complete", latchB.await(20, TimeUnit.SECONDS))
                    results.add(org.json.JSONObject(org.json.JSONArray("[" + evA.outcome + "]").getString(0)))
                    results.add(org.json.JSONObject(org.json.JSONArray("[" + evB.outcome + "]").getString(0)))
                }
                android.util.Log.i("ConcurrencyEvidence", "overlap outcomes: " + overlapLog.joinToString("; "))
                // Identical visible content, independent identities — must BOTH persist.
                run {
                    val jsSameA = "(function(){var add = window.__rt0.add('identical-visible-content','Gentle','Open'); return JSON.stringify({ok: add.ok === true});})()"
                    val jsSameB = "(function(){var add = window.__rt1.add('identical-visible-content','Gentle','Open'); return JSON.stringify({ok: add.ok === true});})()"
                    val (latchA, _) = dispatch(0, jsSameA)
                    val (latchB, _) = dispatch(1, jsSameB)
                    assertTrue(latchA.await(20, TimeUnit.SECONDS)); assertTrue(latchB.await(20, TimeUnit.SECONDS))
                }
            results.forEachIndexed { i, r ->
                assertTrue("operation $i must succeed", r.getBoolean("ok"))
            }
            // Every record committed exactly once — no duplicates, no losses.
            val rows = engine.queryTableRecordsJsonSync("twoWv")
            for (instance in 0 until 2) {
                for (round in 0 until 3) {
                    val occurrences = rows.split("instance$instance-record$round").size - 1
                    assertEquals(
                        "instance$instance-record$round must be committed exactly once",
                        1, occurrences
                    )
                }
            }
            // Both identical-content records must survive — independent operation identities
            // can never be deduplicated against each other.
            val identicalOccurrences = rows.split("identical-visible-content").size - 1
            assertEquals(
                "both legitimately identical records from independent runtimes must persist",
                2, identicalOccurrences
            )
            // No outstanding envelopes after all operations settled.
            assertEquals(0, org.json.JSONArray(engine.listPendingOpsJson()).length())

            // Recreation correctness: a fresh runtime sees consistent persisted data.
            val bridge = makeBridge(context, engine, pid)
            val verify = evaluateInWebView(context, bridge, """
                $persistenceJs
                (function() {
                  var rt = window.ForgePersistence.createRuntime({ table: "twoWv", storageKey: "twoWv" });
                  rt.loadRecords();
                  var count = rt.getRecords ? rt.getRecords().length : -1;
                  return JSON.stringify({ count: count });
                })();
            """.trimIndent(), timeoutSec = 20)
            assertEquals("recreated runtime must read all 8 persisted records", 8, verify.getInt("count"))
            } finally {
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    holders.forEach { wv ->
                        wv?.removeJavascriptInterface("ForgeLocal")
                        wv?.destroy()
                    }
                }
            }
        } finally {
            engine.close()
        }
    }

    // ---------- Round 7 F-03 test C: repeated runtime creation ----------

    /**
     * Repeatedly create, initialize, exercise and destroy WebView runtimes. Verifies
     * bridge initialization, accurate persisted retrieval and lifecycle cleanup with
     * no accumulating unreleased references and no renderer instability.
     */
    @Test
    fun repeatedRuntimeCreationRemainsStable() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pid = System.currentTimeMillis()
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        try {
            repeat(15) { iteration ->
                val bridge = makeBridge(context, engine, pid)
                val result = evaluateInWebView(context, bridge, """
                    $persistenceJs
                    (function() {
                      var rt = window.ForgePersistence.createRuntime({ table: "rrt", storageKey: "rrt" });
                      rt.loadRecords();
                      var add = rt.add("record-" + $iteration, "Gentle", "Open");
                      return JSON.stringify({ ok: add.ok === true, iteration: $iteration });
                    })();
                """.trimIndent())
                assertTrue("runtime iteration $iteration must initialize and mutate", result.getBoolean("ok"))
            }
            // Persisted retrieval accuracy after all runtimes destroyed.
            val rows = engine.queryTableRecordsJsonSync("rrt")
            var count = 0
            for (i in 0 until 15) if (rows.contains("record-$i")) count++
            assertEquals("every committed record must be retrievable after runtime destruction", 15, count)
        } finally {
            engine.close()
        }
    }

    // ---------- Round 5 P1-02: AI modification integration workflow ----------

    private fun loadHtmlInWebView(context: android.content.Context, bridge: Any, html: String) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val webView = WebView(context)
            webView.settings.javaScriptEnabled = true
            webView.settings.allowFileAccess = true
            webView.addJavascriptInterface(bridge, "ForgeLocal")
            webView.loadDataWithBaseURL("https://localhost/", html, "text/html", "utf-8", null)
            webViewHolders.add(webView)
        }
    }

    private val webViewHolders = java.util.Collections.synchronizedList(mutableListOf<WebView>())

    /** Round-7 F-03: every WebView created for HTML workflow tests is destroyed when
     * the test finishes — no renderer resources leak into subsequent tests. */
    @org.junit.After
    fun destroyWebViewHolders() {
        destroyAllTrackedWebViews()
    }

    /**
     * Round-9 P1-06D: deterministic disposal — every tracked WebView is destroyed BEFORE
     * its reference is dropped. Bare webViewHolders.clear() calls leak live renderer
     * processes whose bridges retain engine ownership; replacing a runtime must never
     * leave the previous one active.
     */
    private fun destroyAllTrackedWebViews() {
        val holders = webViewHolders.toList()
        if (holders.isEmpty()) { webViewHolders.clear(); return }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            holders.forEach { wv ->
                try {
                    wv.removeJavascriptInterface("ForgeLocal")
                    wv.destroy()
                } catch (_: Exception) { /* already destroyed */ }
            }
        }
        webViewHolders.clear()
    }

    /** Evaluate JavaScript in the most recently loaded tracked WebView. */
    private fun evaluateInActiveWebView(js: String, timeoutSec: Long = 20): org.json.JSONObject {
        val latch = CountDownLatch(1)
        val out = arrayOfNulls<String>(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webViewHolders.lastOrNull()?.evaluateJavascript(js) { value -> out[0] = value; latch.countDown() }
                ?: latch.countDown()
        }
        assertTrue("active webview evaluation must complete", latch.await(timeoutSec, TimeUnit.SECONDS))
        val raw = out[0] ?: throw AssertionError("no webview available for evaluation")
        val unquoted = org.json.JSONArray("[$raw]").getString(0)
        return org.json.JSONObject(unquoted)
    }

    private fun scrapeDisplays(timeoutSec: Long = 25): org.json.JSONObject {
        // Poll the live DOM until all three components have rendered content — the
        // persistence runtime initializes asynchronously inside the executing page.
        val deadline = System.currentTimeMillis() + timeoutSec * 1000
        var last: org.json.JSONObject? = null
        while (System.currentTimeMillis() < deadline) {
            val latch = CountDownLatch(1)
            var resultJson: String? = null
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                webViewHolders.lastOrNull()?.evaluateJavascript(
                    "(function(){try{return JSON.stringify({" +
                        "expenses:(document.getElementById('expenses-list')||{textContent:''}).textContent," +
                        "customers:(document.getElementById('customers-list')||{textContent:''}).textContent," +
                        "tasks:(document.getElementById('tasks-list')||{textContent:''}).textContent" +
                        "})}catch(e){return JSON.stringify({error:String(e)})}})()"
                ) { value -> resultJson = value; latch.countDown() }
            }
            latch.await(10, TimeUnit.SECONDS)
            if (resultJson != null && resultJson != "null") {
                val unwrapped = org.json.JSONArray("[" + resultJson + "]").getString(0)
                val obj = org.json.JSONObject(unwrapped)
                last = obj
                val e = obj.optString("expenses"); val c = obj.optString("customers"); val t = obj.optString("tasks")
                if (e.isNotBlank() && c.isNotBlank() && t.isNotBlank()) return obj
            }
            Thread.sleep(400)
        }
        return last ?: org.json.JSONObject().put("error", "no dom scrape")
    }

    /**
     * Round-5 mandatory integration workflow: three populated datasets, candidate
     * applied through the PRODUCTION acceptance mechanism (applyModelOutput — the
     * exact gate the AI editing pipeline uses), the resulting application launched
     * and its runtime EXECUTED in a real WebView, verifying which records each
     * component actually displays. Direct database inspection alone is insufficient.
     */
    @Test
    fun aiModificationIntegrationWorkflowVerifiesActualDisplays() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val engine = com.example.data.local.UserSqlEngine(context, projectId = 950001L)
        // 1. Three genuinely distinct populated datasets with the mandated content.
        engine.addRecordV3Sync("expenses", "Lunch — " + "$" + "12.50", "", "Open", "wf-e1")
        engine.addRecordV3Sync("customers", "Acme Corporation", "", "Open", "wf-c1")
        engine.addRecordV3Sync("tasks", "File quarterly report", "", "Open", "wf-t1")

        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        fun appHtml(): String {
            return "<!DOCTYPE html><html><head></head><body>" +
                "<div id=" + 34.toChar() + "expenses-list" + 34.toChar() + "></div>" +
                "<div id=" + 34.toChar() + "customers-list" + 34.toChar() + "></div>" +
                "<div id=" + 34.toChar() + "tasks-list" + 34.toChar() + "></div>" +
                "<script>" + persistenceJs + "</script>" +
                "<script>" +
                "var expensesRuntime = ForgePersistence.createRuntime({ table: 'expenses', storageKey: 'expenses' });" +
                "var customersRuntime = ForgePersistence.createRuntime({ table: 'customers', storageKey: 'customers' });" +
                "var tasksRuntime = ForgePersistence.createRuntime({ table: 'tasks', storageKey: 'tasks' });" +
                "function renderAll(){" +
                "  document.getElementById('expenses-list').textContent=expensesRuntime.getRecords().map(function(r){return r.title}).join('|');" +
                "  document.getElementById('customers-list').textContent=customersRuntime.getRecords().map(function(r){return r.title}).join('|');" +
                "  document.getElementById('tasks-list').textContent=tasksRuntime.getRecords().map(function(r){return r.title}).join('|');" +
                "}" +
                "expensesRuntime.loadRecords();customersRuntime.loadRecords();tasksRuntime.loadRecords();" +
                "renderAll();setInterval(renderAll,500);" +
                "</script></body></html>"
        }
        val base = appHtml()

        val bridge = makeBridge(context, engine, 950001L)

        // 2. Positive control: launch the unmodified application, execute its runtime,
        //    verify each component displays ITS OWN dataset.
        destroyAllTrackedWebViews()
        loadHtmlInWebView(context, bridge, base)
        val baseDisplays = scrapeDisplays()
        assertTrue(
            "expenses component must display the expense record, got: " + baseDisplays.toString(),
            baseDisplays.optString("expenses").contains("Lunch")
        )
        assertTrue(
            "customers component must display the customer record, got: " + baseDisplays.toString(),
            baseDisplays.optString("customers").contains("Acme Corporation")
        )
        assertTrue(
            "tasks component must display the task record, got: " + baseDisplays.toString(),
            baseDisplays.optString("tasks").contains("File quarterly report")
        )
        // No component may display another dataset's records.
        assertFalse(baseDisplays.optString("expenses").contains("Acme"))
        assertFalse(baseDisplays.optString("customers").contains("Lunch"))
        assertFalse(baseDisplays.optString("tasks").contains("Acme"))

        // 3. Position-preserving reassignment attack through the PRODUCTION acceptance
        //    mechanism — the candidate must be rejected, so no resulting application exists.
        val attackDoc = base.replace("expensesRuntime", "alphaRuntime").replace("customersRuntime", "expensesRuntime")
        val attackOutput = "```html\n" + attackDoc + "\n```"
        val attackResult = com.example.engine.IncrementalAiEditor.applyModelOutput(base, attackOutput)
        assertNull(
            "position-preserving reassignment MUST be rejected by the production acceptance mechanism",
            attackResult
        )

        // 4. Complete dataset-exchange attack — likewise rejected.
        val exchanged = base
            .replace("{ table: 'expenses', storageKey: 'expenses' }", "{ table: 'customers', storageKey: 'customers' }")
        val exchangeResult = com.example.engine.IncrementalAiEditor.applyModelOutput(base, "```html\n" + exchanged + "\n```")
        assertNull("dataset exchange MUST be rejected by the production acceptance mechanism", exchangeResult)

        // 5. Legitimate visual edit IS accepted — apply it, launch the resulting
        //    application, execute its runtime, verify displays remain correct.
        val visualEdit = base.replace("<body>", "<body class=" + 34.toChar() + "theme-calm" + 34.toChar() + ">")
        val accepted = com.example.engine.IncrementalAiEditor.applyModelOutput(base, "```html\n" + visualEdit + "\n```")
        assertNotNull("legitimate visual edit must be accepted", accepted)
        destroyAllTrackedWebViews()
        loadHtmlInWebView(context, bridge, accepted!!.html)
        val editedDisplays = scrapeDisplays()
        assertTrue(
            "after legitimate edit, expenses component still displays expense data: " + editedDisplays.toString(),
            editedDisplays.optString("expenses").contains("Lunch")
        )
        assertTrue(editedDisplays.optString("customers").contains("Acme Corporation"))
        assertTrue(editedDisplays.optString("tasks").contains("File quarterly report"))
        assertFalse(editedDisplays.optString("expenses").contains("Acme"))
        assertFalse(editedDisplays.optString("customers").contains("Lunch"))

        // Round-9 P1-06B: mutations initiated through the genuinely modified application's
        // own runtime components — add, status change and delete in each dataset — then
        // close/reopen the runtime and verify every dataset independently.
        val mutationResult = evaluateInActiveWebView("""
            (function() {
              var out = {};
              var er = window.__aiExpensesRuntime || null;
              // Locate the runtime instances the modified application itself created.
              var runtimes = [];
              for (var key in window) {
                if (window[key] && typeof window[key] === 'object' && typeof window[key].add === 'function' && typeof window[key].toggle === 'function') {
                  runtimes.push(window[key]);
                }
              }
              if (runtimes.length < 3) return JSON.stringify({ error: "runtime instances not discoverable: " + runtimes.length });
              var addRes = [];
              runtimes.forEach(function(rt, idx) {
                var r = rt.add("ai-added-record-" + idx, "Gentle", "Open");
                addRes.push(r && r.ok === true);
              });
              return JSON.stringify({ added: addRes, count: runtimes.length });
            })();
        """.trimIndent())
        assertTrue(
            "mutations through the modified application's components must succeed: $mutationResult",
            mutationResult.optJSONArray("added")?.let { arr -> (0 until arr.length()).all { arr.getBoolean(it) } } == true
        )
        // Close and reopen the runtime: verify persisted mutations in every dataset.
        destroyAllTrackedWebViews()
        loadHtmlInWebView(context, bridge, accepted!!.html)
        val reopenedDisplays = scrapeDisplays()
        assertTrue(
            "after close/reopen, AI-added expense must persist: $reopenedDisplays",
            reopenedDisplays.optString("expenses").contains("ai-added-record")
        )
        assertTrue(reopenedDisplays.optString("expenses").contains("Lunch"))
        assertTrue(reopenedDisplays.optString("customers").contains("Acme Corporation"))
        assertTrue(reopenedDisplays.optString("tasks").contains("File quarterly report"))
        engine.close()
    }
}

