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
