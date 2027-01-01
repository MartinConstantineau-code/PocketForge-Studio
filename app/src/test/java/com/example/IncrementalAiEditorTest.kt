package com.example

import com.example.engine.IncrementalAiEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-05 regression tests: AI editing must work incrementally at any document
 * size instead of failing past a fixed character limit. Sizes tested:
 * 5k, 10k, 30k and 100k characters.
 */
class IncrementalAiEditorTest {

    private fun docOfSize(targetChars: Int): String {
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html><head><style>body{margin:0}</style></head><body>")
        var i = 0
        while (sb.length < targetChars - 200) {
            sb.append("<div class=\"row item-$i\"><h3>Task section $i</h3>")
            sb.append("<button onclick=\"handler$i()\">Action $i</button>")
            sb.append("padding content to grow the document steadily. ")
            sb.append("</div>\n")
            i++
        }
        sb.append("<script>function boot(){console.log('boot')}</script>")
        sb.append("</body></html>")
        return sb.toString()
    }

    @Test
    fun `sections tile the document contiguously`() {
        val html = docOfSize(5000)
        val secs = IncrementalAiEditor.sections(html)
        assertTrue(secs.size > 2)
        assertEquals(0, secs.first().start)
        assertEquals(html.length, secs.last().end)
        val rebuilt = secs.joinToString("") { html.substring(it.start, it.end) }
        assertEquals("sections must rebuild the original document exactly", html, rebuilt)
    }

    @Test
    fun `small documents use the full rewrite prompt`() {
        val html = docOfSize(5000)
        val prompt = IncrementalAiEditor.buildEditPrompt("make it blue", "App", "tasks", html)
        assertTrue(prompt.contains("COMPLETE updated"))
        assertTrue(prompt.contains(html))
    }

    @Test
    fun `large documents use a bounded patch prompt`() {
        for (size in listOf(10_000, 30_000, 100_000)) {
            val html = docOfSize(size)
            val prompt = IncrementalAiEditor.buildEditPrompt(
                "change the boot script logging", "App", "tasks", html
            )
            assertTrue("size $size must use patch format", prompt.contains("FORGE-PATCH"))
            assertFalse("size $size must not embed the whole document", prompt.contains(html))
            val docTokens = IncrementalAiEditor.estimateTokens(html)
            val promptTokens = IncrementalAiEditor.estimateTokens(prompt)
            assertTrue(
                "size $size: prompt ($promptTokens tokens) should be far smaller than the document ($docTokens)",
                promptTokens < docTokens / 2 + 800
            )
        }
    }

    @Test
    fun `relevant sections are selected by keyword`() {
        val html = docOfSize(30_000)
        val secs = IncrementalAiEditor.sections(html)
        val chosen = IncrementalAiEditor.selectSections(html, secs, "fix the boot script console logging")
        assertTrue(chosen.isNotEmpty())
        val texts = chosen.joinToString("") { html.substring(it.start, it.end) }
        assertTrue("the script section should be selected", texts.contains("boot"))
    }

    @Test
    fun `valid patches apply atomically`() {
        val html = docOfSize(30_000)
        val secs = IncrementalAiEditor.sections(html)
        val scriptSec = secs.first { it.kind == "script" }
        val replacement = "<script>function boot(){console.log('improved')}</script>"
        val output = "<<<FORGE-PATCH section=\"${scriptSec.id}\">>>\n$replacement\n<<<FORGE-END>>>"
        val result = IncrementalAiEditor.applyModelOutput(html, output)
        assertNotNull(result)
        assertFalse(result!!.fullRewrite)
        assertTrue(result.html.contains("improved"))
        assertTrue("other sections unchanged", result.html.contains("Task section 3"))
        assertEquals(result.patchedSections, listOf(scriptSec.id))
    }

    @Test
    fun `unpatchable output returns null and never corrupts`() {
        val html = docOfSize(30_000)
        assertNull(IncrementalAiEditor.applyModelOutput(html, "sorry, I cannot help"))
        assertNull(IncrementalAiEditor.applyModelOutput(html, "<<<FORGE-PATCH section=\"sec-999\">>>x<<<FORGE-END>>>"))
        assertNull(IncrementalAiEditor.applyModelOutput(html, "<<<FORGE-PATCH section=\"sec-1\">>>   <<<FORGE-END>>>"))
    }

    @Test
    fun `patches that drop the persistence runtime are rejected`() {
        val base = docOfSize(5_000).replace("</body>", "<script>ForgePersistence.createRuntime({})</script></body>")
        val secs = IncrementalAiEditor.sections(base)
        val scriptSec = secs.firstOrNull { it.kind == "script" && base.substring(it.start, it.end).contains("ForgePersistence") }
        if (scriptSec != null) {
            val output = "<<<FORGE-PATCH section=\"${scriptSec.id}\">>>\n<script>/* emptied */</script>\n<<<FORGE-END>>>"
            assertNull(IncrementalAiEditor.applyModelOutput(base, output))
        }
    }

    @Test
    fun `full document responses still apply`() {
        val html = docOfSize(5_000)
        val newDoc = "<!DOCTYPE html><html><body><h1>rewritten</h1><p>" + "x".repeat(200) + "</p></body></html>"
        val result = IncrementalAiEditor.applyModelOutput(html, newDoc)
        assertNotNull(result)
        assertTrue(result!!.fullRewrite)
        assertEquals(newDoc, result.html)
    }

    @Test
    fun `round trip patch application preserves untouched sections`() {
        val html = docOfSize(100_000)
        val secs = IncrementalAiEditor.sections(html)
        // take a real section, patch it, verify splicing integrity
        val target = secs.first { it.kind == "markup" }
        val original = html.substring(target.start, target.end)
        val patched = original.replace("Action", "Verbessert")
        val output = "<<<FORGE-PATCH section=\"${target.id}\">>>\n$patched\n<<<FORGE-END>>>"
        val result = IncrementalAiEditor.applyModelOutput(html, output)!!
        // Everything except the target section must be byte-identical.
        val expectedLen = html.length - original.length + patched.length
        assertEquals(expectedLen, result.html.length)
        assertTrue(result.html.startsWith(html.substring(0, target.start)))
    }

    @Test
    fun `token estimation is monotonic`() {
        assertTrue(IncrementalAiEditor.estimateTokens("abcd") <= IncrementalAiEditor.estimateTokens("abcdefgh"))
    }

    // ---- Phase 4: AI editing integrity (unified validation) ----

    private fun contractDoc(): String {
        return "<!DOCTYPE html><html><head><style>x</style></head><body><div>app</div>" +
            "<script>const store = ForgePersistence.createRuntime({ table: \"tasks\", storageKey: \"app_tasks_v1\" });" +
            "if (window.ForgeLocal) { console.log('bridge') }</script></body></html>"
    }

    private fun fullDoc(inner: String): String =
        "<!DOCTYPE html><html><head><style>x</style></head><body>$inner<script>const store = ForgePersistence.createRuntime({ table: \"tasks\", storageKey: \"app_tasks_v1\" });if (window.ForgeLocal) { console.log('b') }</script></body></html>"

    @Test
    fun `valid full-document replacement passes validation`() {
        val existing = contractDoc()
        val rewrite = fullDoc("<div>rewritten</div>")
        val applied = IncrementalAiEditor.applyModelOutput(existing, rewrite)
        assertNotNull(applied)
        assertTrue(applied!!.fullRewrite)
    }

    @Test
    fun `full-document replacement that drops persistence is rejected`() {
        val existing = contractDoc()
        val malicious = "<!DOCTYPE html><html><head></head><body><div>no storage anymore</div></body></html>"
        val applied = IncrementalAiEditor.applyModelOutput(existing, malicious)
        assertNull("full rewrite bypassing persistence checks must be rejected", applied)
    }

    @Test
    fun `full-document replacement that renames storage identifiers is rejected`() {
        val existing = contractDoc()
        val rebound = fullDoc("<div>x</div>").replace("app_tasks_v1", "totally_new_key")
        val applied = IncrementalAiEditor.applyModelOutput(existing, rebound)
        assertNull("changing storage keys would orphan user data", applied)
    }

    @Test
    fun `truncated output never replaces a working application`() {
        val existing = contractDoc()
        val truncated = "<!DOCTYPE html><html><head><style>x</style></head><body><div>half"
        val applied = IncrementalAiEditor.applyModelOutput(existing, truncated)
        assertNull(applied)
    }

    @Test
    fun `duplicate section identifiers in patches are rejected`() {
        val html = docOfSize(5000)
        val secs = IncrementalAiEditor.sections(html)
        val victim = secs.first { it.length() > 50 }
        fun patchBlock(id: String, body: String) = "<<<FORGE-PATCH section=\"$id\">>>\n$body\n<<<FORGE-END>>>"
        val patch = patchBlock(victim.id, "replacement one") + "\n" + patchBlock(victim.id, "replacement two")
        val applied = IncrementalAiEditor.applyModelOutput(html, patch)
        assertNull("conflicting duplicate patches must be rejected", applied)
    }

    @Test
    fun `patch validation uses the same integrity rules as rewrites`() {
        // a patch that removes the persistence script section must be rejected exactly
        // like a full rewrite that does the same
        val html = contractDoc()
        val secs = IncrementalAiEditor.sections(html)
        val scriptSec = secs.firstOrNull { html.substring(it.start, it.end).contains("ForgePersistence") }
        if (scriptSec != null) {
            val patch = "<<<FORGE-PATCH section=\"${'$'}{scriptSec.id}\">>>\n<script>console.log('no persistence')</script>\n<<<FORGE-END>>>"
            val applied = IncrementalAiEditor.applyModelOutput(html, patch)
            assertNull("patch removing persistence must be rejected", applied)
        }
    }

    @Test
    fun `storage identifiers are extracted from real generated structure`() {
        val ids = IncrementalAiEditor.requiredStorageIdentifiers(contractDoc())
        assertTrue(ids.contains("tasks"))
        assertTrue(ids.contains("app_tasks_v1"))
    }
}
class Phase41StorageContractTest {
    private val editor = com.example.engine.IncrementalAiEditor

    @org.junit.Test
    fun constantIdentifiersArePinnedNotJustQuotedLiterals() {
        // The production templates use const TABLE = "..."; table: TABLE — extraction
        // relying on quoted literals only would miss the binding entirely (P1-11).
        val html = """
            <script>
              const TABLE = "expenses";
              const STORAGE_KEY = "forgelocal_fallback_" + TABLE;
              const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });
            </script>
        """.trimIndent()
        val ids = editor.requiredStorageIdentifiers(html)
        org.junit.Assert.assertTrue("constant table value pinned", ids.contains("expenses"))
    }

    @org.junit.Test
    fun structuredContractIsAuthoritativeWhenEmbedded() {
        val html = """
            <script>
              window.FORGE_STORAGE_CONTRACT = { tables: ["expenses"], storageKeys: ["forgelocal_fallback_expenses"] };
              const TABLE = "expenses";
              const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: TABLE });
            </script>
        """.trimIndent()
        val contract = editor.structuredStorageContract(html)
        org.junit.Assert.assertTrue(contract.contains("expenses"))
        org.junit.Assert.assertTrue(contract.contains("forgelocal_fallback_expenses"))
        val effective = editor.effectiveStorageIdentifiers(html)
        org.junit.Assert.assertTrue(effective.contains("expenses"))
    }

    @org.junit.Test
    fun rewriteThatRenamesConstantBoundTableIsRejected() {
        val existing = """
            <!DOCTYPE html><html><head></head><body>
            <script>
              ForgePersistence; ForgeLocal;
              window.FORGE_STORAGE_CONTRACT = { tables: ["expenses"], storageKeys: ["k"] };
              const TABLE = "expenses";
              const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: TABLE });
            </script>
            </body></html>
        """.trimIndent()
        val evil = existing.replace("\"expenses\"", "\"expenses_v2\"")
        val reason = editor.validateCandidateHtml(existing, evil)
        org.junit.Assert.assertNotNull("renamed storage binding must be rejected", reason)
    }

    @org.junit.Test
    fun rewritePreservingConstantBoundTableIsAccepted() {
        val existing = """
            <!DOCTYPE html><html><head></head><body>
            <script>
              ForgePersistence; ForgeLocal;
              const TABLE = "expenses";
              const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: TABLE });
            </script>
            </body></html>
        """.trimIndent()
        val harmless = existing.replace("<head></head>", "<head><title>x</title></head>")
        val reason = editor.validateCandidateHtml(existing, harmless)
        org.junit.Assert.assertNull("binding-preserving rewrite must be accepted, got: $reason", reason)
    }

    // ---------- Corrective round: semantic contract validation ----------

    @Test
    fun staleContractMetadataDoesNotMaskExecutableRebinding() {
        // The audit's exact reproduction: existing app binds forgelocal_notes_entries;
        // the rewrite keeps the stale contract text but rebinds the runtime to _v2.
        val existing = """<!DOCTYPE html><html><head></head><body><script>
            window.FORGE_STORAGE_CONTRACT = { tables: ["forgelocal_notes_entries"], storageKeys: ["notes-data"] };
            var rt = ForgePersistence.createRuntime({ table: "forgelocal_notes_entries", storageKey: "notes-data" });
            </script></body></html>"""
        val attack = """<!DOCTYPE html><html><head></head><body><script>
            window.FORGE_STORAGE_CONTRACT = { tables: ["forgelocal_notes_entries"], storageKeys: ["notes-data"] };
            var rt = ForgePersistence.createRuntime({ table: "forgelocal_notes_entries_v2", storageKey: "notes-data" });
            </script></body></html>"""
        val verdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, attack)
        org.junit.Assert.assertNotNull("rebinding behind stale metadata must be rejected", verdict)
    }

    @Test
    fun legitimateRewritePreservingBindingsPasses() {
        val existing = """<!DOCTYPE html><html><head></head><body><script>
            var rt = ForgePersistence.createRuntime({ table: "expenses", storageKey: "exp-data" });
            </script></body></html>"""
        val honest = """<!DOCTYPE html><html><head></head><body><script>
            // redesigned UI, same storage
            var rt = ForgePersistence.createRuntime({ table: "expenses", storageKey: "exp-data" });
            </script><div>new ui</div></body></html>"""
        val verdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, honest)
        org.junit.Assert.assertNull("honest rewrite passes: " + verdict, verdict)
    }

    @Test
    fun metadataRuntimeDisagreementWithinCandidateIsRejected() {
        val existing = """<!DOCTYPE html><html><head></head><body><script>
            var rt = ForgePersistence.createRuntime({ table: "expenses", storageKey: "exp-data" });
            </script></body></html>"""
        val inconsistent = """<!DOCTYPE html><html><head></head><body><script>
            window.FORGE_STORAGE_CONTRACT = { tables: ["expenses"], storageKeys: ["exp-data"] };
            var rt = ForgePersistence.createRuntime({ table: "expenses_archive", storageKey: "exp-data" });
            </script></body></html>"""
        val verdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, inconsistent)
        org.junit.Assert.assertNotNull("metadata/runtime disagreement must be rejected", verdict)
    }

}

/**
 * P1-07 regression tests: typed storage-binding validation. The validator must
 * compare structured table/key relationships — never flat strings — and reject
 * conservatively when bindings cannot be resolved.
 */
class IncrementalAiEditorStorageContractTest {

    private fun doc(body: String): String =
        "<!DOCTYPE html><html><head><title>t</title></head><body>$body</body></html>"

    private fun twoRuntimeSrc(tableA: String, keyA: String, tableB: String, keyB: String, varA: String = "tasksStore", varB: String = "notesStore"): String =
        "<script>var $varA = ForgePersistence.createRuntime({ table: '$tableA', storageKey: '$keyA' });" +
        "var $varB = ForgePersistence.createRuntime({ table: '$tableB', storageKey: '$keyB' });</script>"

    @org.junit.Test
    fun `role exchange across two runtimes is rejected`() {
        val existing = doc(twoRuntimeSrc("tasks", "tasks-key", "notes", "notes-key"))
        val exchanged = doc(twoRuntimeSrc("notes", "notes-key", "tasks", "tasks-key"))
        val reason = com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, exchanged)
        org.junit.Assert.assertTrue("expected reassignment rejection, got: $reason", reason != null && reason.contains("reassignment"))
    }

    @org.junit.Test
    fun `identical bindings in both pass validation`() {
        val existing = doc(twoRuntimeSrc("tasks", "tasks-key", "notes", "notes-key"))
        org.junit.Assert.assertNull(com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, existing))
    }

    @org.junit.Test
    fun `runtime reordering with same component names passes`() {
        val existing = doc(twoRuntimeSrc("tasks", "tasks-key", "notes", "notes-key"))
        val reordered = doc(twoRuntimeSrc("notes", "notes-key", "tasks", "tasks-key", varA = "notesStore", varB = "tasksStore"))
        // notesStore still binds notes, tasksStore still binds tasks — positions swapped, ownership unchanged
        org.junit.Assert.assertNull("reorder with stable component ownership must pass",
            com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, reordered))
    }

    @org.junit.Test
    fun `variable rename with same positions passes`() {
        val existing = doc(twoRuntimeSrc("tasks", "tasks-key", "notes", "notes-key"))
        val renamed = doc(twoRuntimeSrc("tasks", "tasks-key", "notes", "notes-key", varA = "taskList", varB = "noteList"))
        org.junit.Assert.assertNull("pure rename must pass",
            com.example.engine.IncrementalAiEditor.validateCandidateHtml(existing, renamed))
    }

    @org.junit.Test
    fun `removing one copy of an identical duplicate binding passes`() {
        val duplicated = doc(
            "<script>var a = ForgePersistence.createRuntime({ table: 'tasks', storageKey: 'tasks-key' });" +
            "var b = ForgePersistence.createRuntime({ table: 'tasks', storageKey: 'tasks-key' });</script>"
        )
        val single = doc("<script>var a = ForgePersistence.createRuntime({ table: 'tasks', storageKey: 'tasks-key' });</script>")
        org.junit.Assert.assertNull("collapsing an exact duplicate changes no data relationship",
            com.example.engine.IncrementalAiEditor.validateCandidateHtml(duplicated, single))
    }


    private fun appWithRuntime(tableExpr: String, keyExpr: String, extra: String = ""): String =
        """<!DOCTYPE html><html><head></head><body><div id="app"></div>
        <script src="forge_persistence.js"></script>
        <script>
        const TABLE = "notes_entries";
        const STORAGE_KEY = "notesapp";
        window.FORGE_STORAGE_CONTRACT = { tables: ["notes_entries"], storageKeys: ["notesapp"] };
        const store = ForgePersistence.createRuntime({ table: $tableExpr, storageKey: $keyExpr });
        store.onChange(function(rows){});
        $extra
        </script></body></html>"""

    private val base = appWithRuntime("TABLE", "STORAGE_KEY")

    @Test
    fun `valid visual-only modification passes validation`() {
        val candidate = base.replace("<div id=\"app\"></div>", "<div id=\"app\" class=\"prettier\"></div>")
        assertNull(IncrementalAiEditor.validateCandidateHtml(base, candidate))
    }

    @Test
    fun `constant renamed without changing value passes validation`() {
        val candidate = base.replace("const TABLE =", "const TABLE_RENAMED =").replace("table: TABLE", "table: TABLE_RENAMED")
        assertNull(IncrementalAiEditor.validateCandidateHtml(base, candidate))
    }

    @Test
    fun `table rebound to a different constant value is rejected`() {
        val attack = base.replace(
            "const TABLE = \"notes_entries\";",
            "const TABLE = \"notes_entries_v2\";"
        )
        val verdict = IncrementalAiEditor.validateCandidateHtml(base, attack)
        assertNotNull("rebinding table to _v2 must be rejected", verdict)
    }

    @Test
    fun `original identifier retained exclusively in a comment does not satisfy validation`() {
        // The createRuntime call is commented out and a runtime-free script remains:
        // the original binding exists ONLY inside the comment.
        val attack = base.replace(
            "const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });",
            "// const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });"
        )
        val verdict = IncrementalAiEditor.validateCandidateHtml(base, attack)
        assertNotNull("commented-out binding must not count as executable", verdict)
    }

    @Test
    fun `original identifier retained exclusively in an unused string does not satisfy validation`() {
        val attack = base.replace(
            "const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });",
            "const dead = \"notes_entries\"; const deadKey = \"notesapp\";"
        )
        val verdict = IncrementalAiEditor.validateCandidateHtml(base, attack)
        assertNotNull("dead strings must not satisfy validation", verdict)
    }

    @Test
    fun `table and storage key exchanged between two runtimes is rejected`() {
        // Two runtimes: entries table with keyA, archive table with keyB.
        val twoRuntime = base.replace(
            "const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });",
            """const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });
            const store2 = ForgePersistence.createRuntime({ table: "archive_entries", storageKey: "archiveapp" });"""
        ).replace(
            "window.FORGE_STORAGE_CONTRACT = { tables: [\"notes_entries\"], storageKeys: [\"notesapp\"] };",
            "window.FORGE_STORAGE_CONTRACT = { tables: [\"notes_entries\", \"archive_entries\"], storageKeys: [\"notesapp\", \"archiveapp\"] };"
        )
        // Attack: swap which key belongs with which table — same flat string set.
        val swapped = twoRuntime.replace(
            "const store2 = ForgePersistence.createRuntime({ table: \"archive_entries\", storageKey: \"archiveapp\" });",
            "const store2 = ForgePersistence.createRuntime({ table: \"archive_entries\", storageKey: \"notesapp\" });"
        ).replace(
            "const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });",
            "const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: \"archiveapp\" });"
        )
        val verdict = IncrementalAiEditor.validateCandidateHtml(twoRuntime, swapped)
        assertNotNull("exchanging table/key associations must be rejected even when the flat identifier set is unchanged", verdict)
    }

    @Test
    fun `stale metadata with changed runtime bindings is rejected`() {
        // Contract metadata preserved verbatim, runtime rebound: the classic attack.
        val attack = base.replace("table: TABLE", "table: \"notes_entries_v2\"")
        val verdict = IncrementalAiEditor.validateCandidateHtml(base, attack)
        assertNotNull("stale metadata + executable rebinding must be rejected", verdict)
    }

    @Test
    fun `dynamic unresolvable bindings are rejected conservatively`() {
        val dynamic = base.replace("table: TABLE", "table: userChosen + '_' + suffix")
        val verdict = IncrementalAiEditor.validateCandidateHtml(base, dynamic)
        assertNotNull("unverifiable dynamic bindings must reject conservatively", verdict)
    }

    @Test
    fun `computed storage keys from literals and constants resolve`() {
        val computed = base.replace("table: TABLE", "table: \"notes\" + \"_entries\"")
        assertNull("simple computed bindings that resolve to the same value should pass",
            IncrementalAiEditor.validateCandidateHtml(base, computed))
    }

    @Test
    fun `attempted removal of persistence integration is rejected`() {
        val attack = base.replace("ForgePersistence.createRuntime", "null && ForgePersistence.createRuntime")
        // Still structurally references it — instead truly remove the call:
        val gone = base.replace(
            "const store = ForgePersistence.createRuntime({ table: TABLE, storageKey: STORAGE_KEY });",
            "const store = { onChange: function(){} };"
        )
        assertNotNull(IncrementalAiEditor.validateCandidateHtml(base, gone))
    }

    @Test
    fun `comment stripping respects strings`() {
        val withUrl = base.replace(
            "store.onChange",
            "const u = \"http://example.com//not-a-comment\"; store.onChange"
        )
        assertTrue(IncrementalAiEditor.stripJsComments(withUrl).contains("http://example.com//not-a-comment"))
    }
    @Test
    fun positionPreservingReassignmentOfNamedComponentIsRejected() {
        val base = """
            <!DOCTYPE html><html><head></head><body>
            <script src="forge_persistence.js"></script>
            <script>
            var expensesRuntime = ForgePersistence.createRuntime({ table: "expenses", storageKey: "expenses" });
            var customersRuntime = ForgePersistence.createRuntime({ table: "customers", storageKey: "customers" });
            // ForgePersistence ForgeLocal
            </script></body></html>
        """.trimIndent()
        // The audit's rejection2 construction: positions preserved, but the name
        // expensesRuntime now holds the CUSTOMERS binding — mutations through the
        // expenses UI would silently write into the customers dataset.
        val reassigned = base.replace("expensesRuntime", "alphaRuntime").replace("customersRuntime", "expensesRuntime")
        val verdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, reassigned)
        org.junit.Assert.assertNotNull(
            "a named component persisting across the edit with a changed storage binding must be rejected",
            verdict
        )
    }

    @Test
    fun consistentRenameOfAllReferencesRemainsAccepted() {
        val base = """
            <!DOCTYPE html><html><head></head><body>
            <script src="forge_persistence.js"></script>
            <script>
            var expensesRuntime = ForgePersistence.createRuntime({ table: "expenses", storageKey: "expenses" });
            // ForgePersistence ForgeLocal
            </script></body></html>
        """.trimIndent()
        val renamed = base.replace("expensesRuntime", "expenseTracker")
        val verdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, renamed)
        org.junit.Assert.assertNull("consistent rename must be accepted: $verdict", verdict)
    }
    @Test
    fun embeddedRuntimeDeclarationNeverBlocksLegitimateEdits() {
        // Round-6 A-02 regression: the embedded production persistence runtime
        // contains `function createRuntime(config) {` — a DECLARATION, never a binding.
        // A candidate inlining the runtime with legitimate runtime initializations
        // plus a CSS-only modification must validate cleanly.
        val runtimeStub = """
            function createRuntime(config) {
              var TABLE = config.table;
              return { add: function() {}, list: function() {} };
            }
            global.ForgePersistence = { createRuntime: createRuntime, version: 4 };
        """.trimIndent()
        val base = """
            <!DOCTYPE html><html><head></head><body>
            <script>
            $runtimeStub
            var expensesRuntime = ForgePersistence.createRuntime({ table: "expenses", storageKey: "expenses" });
            // ForgePersistence ForgeLocal
            </script></body></html>
        """.trimIndent()
        // Positive control: unchanged application must be accepted.
        val unchanged = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, base)
        org.junit.Assert.assertNull("unchanged application must be accepted: $unchanged", unchanged)
        // CSS-only modification must be accepted.
        val cssOnly = base.replace("<body>", "<body class=" + 34.toChar() + "theme-calm" + 34.toChar() + ">")
        val verdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, cssOnly)
        org.junit.Assert.assertNull("CSS-only edit with embedded runtime must be accepted: $verdict", verdict)
        // Negative control: storage reassignment must still be rejected.
        val attack = base.replace("{ table: " + 34.toChar() + "expenses" + 34.toChar() + ", storageKey: " + 34.toChar() + "expenses" + 34.toChar() + " }",
            "{ table: " + 34.toChar() + "customers" + 34.toChar() + ", storageKey: " + 34.toChar() + "customers" + 34.toChar() + " }")
        val attackVerdict = com.example.engine.IncrementalAiEditor.validateCandidateHtml(base, attack)
        org.junit.Assert.assertNotNull("storage reassignment must still be rejected", attackVerdict)
    }
}

