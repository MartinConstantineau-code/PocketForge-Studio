package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.flow.first
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Genuine process-termination recovery verification (P0-03).
 *
 * These two phases execute in SEPARATE instrumentation invocations with an
 * externally orchestrated `am force-stop` between them — driven by
 * tools/process_death_test.sh on the host, which also verifies the application
 * process identifier changes. The test controller (the host shell) survives the
 * termination of the application under test.
 *
 * Phase 1 (setupLeavesVerifiablePendingOperation): a mutation commits natively
 * while its acknowledgement is interrupted; the durable pending envelope remains
 * outstanding. Only the PROJECT id is passed to phase 2 through a fixture file —
 * the operation identity is NEVER manually provided; phase 2 recovers it from
 * actual persisted application state (the _forge_pending ledger).
 *
 * Phase 2 (verifyRecoveryAfterProcessDeath): in the new process, the runtime is
 * recreated through the production WebView pathway; reconciliation must settle
 * the envelope without duplicating the committed record.
 */
@RunWith(AndroidJUnit4::class)
@org.junit.FixMethodOrder(org.junit.runners.MethodSorters.NAME_ASCENDING)
class ProcessDeathTest {

    private val projectName = "ProcessDeathProject"
    private val recordTitle = "ProcessDeathRecord-committed-before-kill"

    private fun fixtureFile() =
        java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "pd-test-state.json")

    private fun evaluateInWebView(context: android.content.Context, bridge: Any, script: String, timeoutSec: Long = 30): org.json.JSONObject {
        val latch = CountDownLatch(1)
        var resultJson: String? = null
        // Round-7 F-03: the WebView is owned by this evaluation and deterministically
        // destroyed afterward — unreleased WebViews accumulate renderer memory pressure
        // across the suite and were the structural cause of renderer termination.
        val holder = arrayOfNulls<android.webkit.WebView>(1)
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                val webView = android.webkit.WebView(context)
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

    private fun fullBridge(
        engine: com.example.data.local.UserSqlEngine,
        pid: Long,
        loseAckAfterCommit: Boolean
    ): com.example.ui.components.OfflineAppJsBridge {
        val ackLoss = java.util.concurrent.atomic.AtomicBoolean(loseAckAfterCommit)
        return object : com.example.ui.components.OfflineAppJsBridge(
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
            onAddRecordV3 = { table, title, tag, status, opId ->
                val r = engine.addRecordV3Sync(table, title, tag, status, opId).toJson()
                if (ackLoss.get()) {
                    val committed = org.json.JSONObject(engine.opOutcomeJson(opId)).optBoolean("committed", false)
                    val dedup = org.json.JSONObject(r).optBoolean("deduplicated", false)
                    if (committed && !dedup) throw IllegalStateException("simulated ack loss after commit")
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
        ) {
            @android.webkit.JavascriptInterface
            fun testCheckpointHit(checkpoint: String) {
                com.example.data.local.MutationTestCheckpoints.hit(checkpoint)
            }
        }
    }

    @Test
    fun setupLeavesVerifiablePendingOperation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            repo.projects.first().filter { it.name == projectName }.forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject(projectName, "process death test", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // The preview engine writes to the same durable database the recreated
            // runtime will use after process death.
            val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
            val bridge = fullBridge(engine, pid, loseAckAfterCommit = true)
            val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
            val result = evaluateInWebView(context, bridge, """
                $persistenceJs
                (function() {
                  var rt = window.ForgePersistence.createRuntime({ table: "pd", storageKey: "pd" });
                  rt.loadRecords();
                  var res = rt.add("$recordTitle", "Gentle", "Open");
                  return JSON.stringify({ error: res.error || null, ok: res.ok === true });
                })();
            """.trimIndent())
            assertEquals("ack loss must surface uncertainty", "unconfirmed", result.getString("error"))
            // The mutation committed natively even though the ack was interrupted.
            assertTrue(
                "record must be committed before the process dies",
                engine.queryTableRecordsJsonSync("pd").contains(recordTitle)
            )
            // The recovery envelope is durably outstanding.
            val pending = org.json.JSONArray(engine.listPendingOpsJson())
            assertEquals("exactly one pending envelope must survive", 1, pending.length())
            engine.close()
            // Fixture for phase 2: project identity ONLY — never the operation identity.
            fixtureFile().writeText(org.json.JSONObject().apply {
                put("projectId", pid)
                put("processId", android.os.Process.myPid())
            }.toString())
        }
    }

    @Test
    fun verifyRecoveryAfterProcessDeath() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue(
            "phase-1 fixture missing — orchestrated by process_death_test.sh or run after setup method",
            fixtureFile().isFile
        )
        val fixture = org.json.JSONObject(fixtureFile().readText())
        val pid = fixture.getLong("projectId")
        // Record phase 2's process identifier for the host orchestrator: the genuine
        // termination proof (pid change) is verified by the controller, which survives
        // termination — in-suite runs legitimately share one process.
        fixture.put("processIdPhase2", android.os.Process.myPid())
        fixtureFile().writeText(fixture.toString())
        // A fresh engine in the NEW process: everything in memory died with the old one.
        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)

        // The original pending operation identity is recovered from ACTUAL PERSISTED
        // APPLICATION STATE — never manually provided to the recovery pathway.
        val pendingBefore = org.json.JSONArray(engine.listPendingOpsJson())
        assertEquals(
            "the pending envelope must survive genuine process death",
            1, pendingBefore.length()
        )
        val recoveredOpId = pendingBefore.getJSONObject(0).getString("opId")
        assertTrue(recoveredOpId.isNotBlank())

        // Recreate the runtime through the production WebView pathway with a healthy bridge.
        val bridge = fullBridge(engine, pid, loseAckAfterCommit = false)
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        evaluateInWebView(context, bridge, """
            $persistenceJs
            (function() {
              var rt = window.ForgePersistence.createRuntime({ table: "pd", storageKey: "pd" });
              rt.loadRecords();
              return JSON.stringify({ loaded: true });
            })();
        """.trimIndent())

        // After process death and recreation: exactly one record, envelope settled.
        val rows = engine.queryTableRecordsJsonSync("pd")
        val occurrences = rows.split(recordTitle).size - 1
        assertEquals("committed record must survive exactly once — never duplicated", 1, occurrences)
        val pendingAfter = org.json.JSONArray(engine.listPendingOpsJson())
        assertEquals("reconciliation must settle the recovered envelope", 0, pendingAfter.length())
        engine.close()

        // Cleanup through the production deletion pathway.
        val container = com.example.di.AppContainer(context)
        kotlinx.coroutines.runBlocking {
            container.repository.projects.first().filter { it.name == projectName }.forEach {
                container.repository.deleteProject(it.id)
            }
        }
        // The fixture is intentionally left for the host orchestrator (process-identity
        // verification); phase 1 always rewrites it on the next run.
    }
    // ---------- externally orchestrated mid-operation interruption (round 5) ----------

    /**
     * Phase 1 in orchestrated mode: a REAL production-order mutation sequence is
     * executed and suspended INSIDE the operation at the checkpoint named by the
     * instrumentation argument. The engine is never closed, the operation never
     * returns — the process is genuinely mid-operation when the host kills it.
     */
    @Test
    fun phase1SuspendInsideOperation() {
        val args = InstrumentationRegistry.getArguments()
        val checkpoint = args.getString("checkpoint") ?: return // not orchestrated — in-suite no-op
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val container = com.example.di.AppContainer(context)
        val repo = container.repository
        kotlinx.coroutines.runBlocking {
            repo.projects.first().filter { it.name == projectName }.forEach { repo.deleteProject(it.id) }
            val pid = repo.createProject(projectName, "process death test", "Flutter", startBlank = true)
            repo.syncProjectFiles(pid)
            // Fixture: project identity + phase-1 process id — read by the host
            // controller and by phase 2. Never the operation identity.
            fixtureFile().writeText(org.json.JSONObject().apply {
                put("projectId", pid)
                put("processId", android.os.Process.myPid())
                put("checkpoint", checkpoint)
            }.toString())
            com.example.data.local.MutationTestCheckpoints.readinessFile =
                java.io.File(context.filesDir, "pd-checkpoint-ready.json")
            com.example.data.local.MutationTestCheckpoints.armedCheckpoint = checkpoint
            // Production mutation order: durable pending evidence FIRST, then the mutation.
            val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
            val opId = "orch-" + System.nanoTime()
            // Production payload shape: exactly what the JavaScript runtime persists —
            // explicit defaults included, never a stripped approximation (round-6 A-04).
            val payload = "{\"title\":\"$recordTitle\",\"tag\":\"Gentle\",\"status\":\"Open\"}"
            when (checkpoint) {
                "during_acknowledgement_handling" -> {
                    // Round-7 §10: the acknowledgement-processing window only exists inside
                    // the real JavaScript runtime — drive the mutation through the actual
                    // production runtime in a WebView. The runtime validates the ack, hits
                    // the checkpoint through the bridge and suspends genuinely mid-operation.
                    val bridge = fullBridge(engine, pid, loseAckAfterCommit = false)
                    val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
                    android.webkit.WebView.setWebContentsDebuggingEnabled(true)
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        val webView = android.webkit.WebView(context)
                        webView.settings.javaScriptEnabled = true
                        webView.addJavascriptInterface(bridge, "ForgeLocal")
                        webView.evaluateJavascript(
                            persistenceJs + "\n" + """
                            (function() {
                              var rt = window.ForgePersistence.createRuntime({ table: "pd", storageKey: "pd" });
                              rt.loadRecords();
                              rt.add("$recordTitle", "Gentle", "Open");
                              return "completed";
                            })();
                            """.trimIndent()
                        ) { }
                    }
                    // The JS executes on the main thread — if the checkpoint fired the
                    // main thread itself is suspended inside the operation. Parking this
                    // thread keeps the process genuinely mid-operation until the host kill.
                    while (true) Thread.sleep(3_600_000)
                }
                "before_pending_finalization" -> {
                    // Production order: persist, commit, then finalization begins — the
                    // process dies inside finalization before evidence removal.
                    engine.persistPendingOp(opId, "add", "pd", payload)
                    engine.addRecordV3Sync("pd", recordTitle, "Gentle", "Open", opId)
                    engine.finalizePendingOp(opId)
                    org.junit.Assert.fail("checkpoint '$checkpoint' was never hit — finalization completed normally")
                }
                "during_reconciliation" -> {
                    // Simulate the recovered-runtime reconciliation act itself: committed
                    // mutation with outstanding envelope, then death inside the outcome
                    // lookup that reconciliation performs.
                    engine.persistPendingOp(opId, "add", "pd", payload)
                    engine.addRecordV3Sync("pd", recordTitle, "Gentle", "Open", opId)
                    engine.opOutcomeJson(opId)
                    org.junit.Assert.fail("checkpoint '$checkpoint' was never hit — reconciliation lookup completed normally")
                }
                else -> {
                    engine.persistPendingOp(opId, "add", "pd", payload)
                    engine.addRecordV3Sync("pd", recordTitle, "Gentle", "Open", opId)
                    // If the checkpoint fired, execution never reaches here. Reaching here means
                    // the checkpoint ordering did not cover the path — fail loudly.
                    org.junit.Assert.fail("checkpoint '$checkpoint' was never hit — the operation completed normally")
                }
            }
        }
    }

    /**
     * Phase 2 in orchestrated mode: recover from actual persisted state and verify the
     * checkpoint-appropriate outcome through the production reconciliation pathway.
     */
    @Test
    fun phase2VerifyMidOperationRecovery() {
        val args = InstrumentationRegistry.getArguments()
        val checkpoint = args.getString("checkpoint") ?: return
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        org.junit.Assume.assumeTrue("phase-1 fixture missing", fixtureFile().isFile)
        val fixture = org.json.JSONObject(fixtureFile().readText())
        val pid = fixture.getLong("projectId")
        fixture.put("processIdPhase2", android.os.Process.myPid())
        fixtureFile().writeText(fixture.toString())

        val engine = com.example.data.local.UserSqlEngine(context, projectId = pid)
        val pendingBefore = org.json.JSONArray(engine.listPendingOpsJson())
        val rowsBefore = engine.queryTableRecordsJsonSync("pd")
        val committedBefore = rowsBefore.split(recordTitle).size - 1

        when (checkpoint) {
            "before_pending_persistence" -> {
                assertEquals("killed before the envelope write: no pending evidence may exist", 0, pendingBefore.length())
                assertEquals("killed before the envelope write: no mutation may have committed", 0, committedBefore)
            }
            "after_pending_persistence", "before_mutation", "during_transaction" -> {
                assertEquals("the durable envelope must survive process death", 1, pendingBefore.length())
                assertEquals("an uncommitted mutation must not exist (atomic transaction)", 0, committedBefore)
            }
            "after_commit_before_ack" -> {
                assertEquals("the committed record must survive", 1, committedBefore)
            }
        }

        // Recover the operation identity from actual persisted state and reconcile
        // through the production WebView pathway.
        val bridge = fullBridge(engine, pid, loseAckAfterCommit = false)
        val persistenceJs = context.assets.open("forge/forge_persistence.js").bufferedReader().readText()
        evaluateInWebView(context, bridge, """
            $persistenceJs
            (function() {
              var rt = window.ForgePersistence.createRuntime({ table: "pd", storageKey: "pd" });
              rt.loadRecords();
              return JSON.stringify({ loaded: true });
            })();
        """.trimIndent())

        val rowsAfter = engine.queryTableRecordsJsonSync("pd")
        val occurrencesAfter = rowsAfter.split(recordTitle).size - 1
        val pendingAfter = org.json.JSONArray(engine.listPendingOpsJson())
        when (checkpoint) {
            "before_pending_persistence", "during_pending_persistence" -> {
                // Death before or inside the envelope-write transaction: the write rolled
                // back atomically — no evidence, no mutation, nothing to reconcile.
                assertEquals("nothing to reconcile: still no record", 0, occurrencesAfter)
            }
            else -> {
                assertEquals(
                    "exactly one record after reconciliation — never zero, never duplicated",
                    1, occurrencesAfter
                )
                assertEquals("reconciliation must settle the envelope", 0, pendingAfter.length())
            }
        }
        engine.close()
        val container = com.example.di.AppContainer(context)
        kotlinx.coroutines.runBlocking {
            container.repository.projects.first().filter { it.name == projectName }.forEach {
                container.repository.deleteProject(it.id)
            }
        }
    }
}

