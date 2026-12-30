package com.example.engine

/**
 * Context-aware incremental AI editing for generated HTML applications.
 *
 * Instead of failing (or truncating) when a document grows past a fixed character
 * limit, the document is split into structural sections, the sections relevant to
 * the user's request are selected within a token budget, and the model is asked
 * for structured patches. Patches are validated before being applied atomically;
 * failures leave the source untouched.
 */
object IncrementalAiEditor {

    /** Rough token estimate: ~4 characters per token for HTML/English. */
    fun estimateTokens(text: String): Int = (text.length + 3) / 4

    /** Tokens available for document content inside one edit prompt. */
    const val DEFAULT_TOKEN_BUDGET = 2000

    data class Section(
        val id: String,
        val kind: String,
        val start: Int,
        val end: Int,
        val summary: String
    ) {
        fun length() = end - start
    }

    private val scriptStyleRegex = Regex(
        "<(script|style)\\b[^>]*>[\\s\\S]*?</\\1>",
        RegexOption.IGNORE_CASE
    )
    private val tagRegex = Regex("<(/?)([a-zA-Z][a-zA-Z0-9]*)[^>]*?/?>")
    private val voidTags = setOf(
        "br", "hr", "img", "input", "meta", "link", "area", "base",
        "col", "embed", "source", "track", "wbr", "path", "circle", "rect"
    )

    /**
     * Split a document into contiguous sections tiling [html] from start to end.
     * Section ids are stable within one editing session: sec-0 is the document
     * head (everything up to and including the opening <body> tag), the final
     * section is the closing </body></html>, and everything in between is a
     * top-level body element or an atomic script/style block.
     */
    fun sections(html: String): List<Section> {
        val bodyOpen = Regex("<body[^>]*>", RegexOption.IGNORE_CASE).find(html)
            ?: return listOf(wholeDocumentSection(html))
        val bodyClose = html.lastIndexOf("</body>", ignoreCase = true)
            .takeIf { it > bodyOpen.range.last } ?: return listOf(wholeDocumentSection(html))

        val result = mutableListOf<Section>()
        result.add(
            Section(
                id = "sec-0",
                kind = "head",
                start = 0,
                end = bodyOpen.range.last + 1,
                summary = "document head, styles and opening body tag"
            )
        )

        val bodyStart = bodyOpen.range.last + 1
        // Atomic spans: script/style blocks inside the body region.
        val atomic = scriptStyleRegex.findAll(html)
            .filter { it.range.first >= bodyStart && it.range.last < bodyClose }
            .map { it.range }
            .toList()

        var pos = bodyStart
        var index = 1
        var depth = 0
        var chunkStart = bodyStart

        fun isInAtomic(p: Int) = atomic.any { p in it }

        fun emitChunk(end: Int) {
            if (end <= chunkStart) return
            val text = html.substring(chunkStart, end)
            if (text.isBlank()) {
                // Pure whitespace stays attached to the following chunk: leave
                // chunkStart unchanged so it is never dropped from the document.
                return
            }
            val trimmed = text.trim()
            val kind = when {
                trimmed.startsWith("<script", ignoreCase = true) -> "script"
                trimmed.startsWith("<style", ignoreCase = true) -> "style"
                else -> "markup"
            }
            val tagName = Regex("<([a-zA-Z][a-zA-Z0-9]*)").find(trimmed)?.groupValues?.get(1) ?: "text"
            result.add(
                Section(
                    id = "sec-$index",
                    kind = kind,
                    start = chunkStart,
                    end = end,
                    summary = "$kind <$tagName> ${trimmed.take(60).replace("\n", " ")}"
                )
            )
            index++
            chunkStart = end
        }

        val tagMatches = tagRegex.findAll(html, bodyStart)
            .filter { it.range.first < bodyClose }
            .toList()
        var lastEnd = bodyStart
        for (m in tagMatches) {
            pos = m.range.first
            val closing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            val selfClosing = m.value.endsWith("/>") || tag in voidTags
            val atomicSpan = atomic.firstOrNull { pos in it }

            if (atomicSpan != null) {
                if (m.range.first == atomicSpan.first) {
                    // Start of an atomic script/style: close any open markup chunk before it.
                    if (depth == 0 && atomicSpan.first > chunkStart) emitChunk(atomicSpan.first)
                    if (depth == 0) emitChunk(atomicSpan.last + 1)
                    lastEnd = atomicSpan.last + 1
                }
                continue
            }
            if (isInAtomic(pos)) continue

            if (!closing && !selfClosing) {
                if (depth == 0 && pos > chunkStart && html.substring(chunkStart, pos).isNotBlank()) {
                    // New top-level element begins: close the previous chunk at this boundary.
                    emitChunk(pos)
                }
                depth++
            } else if (closing) {
                depth = (depth - 1).coerceAtLeast(0)
                if (depth == 0) emitChunk(m.range.last + 1)
            } else if (selfClosing && depth == 0) {
                emitChunk(m.range.last + 1)
            }
            lastEnd = m.range.last + 1
        }
        emitChunk(bodyClose) // trailing text at depth 0

        result.add(
            Section(
                id = "sec-end",
                kind = "tail",
                start = bodyClose,
                end = html.length,
                summary = "closing body and html tags"
            )
        )
        // Guarantee contiguity: if anything fell through the cracks, fall back.
        val contiguous = result.zipWithNext().all { (a, b) -> a.end >= b.start - 1 } &&
            result.first().start == 0 && result.last().end == html.length
        return if (contiguous) result else listOf(wholeDocumentSection(html))
    }

    private fun wholeDocumentSection(html: String) =
        Section("sec-0", "document", 0, html.length, "whole document")

    /** Select the sections relevant to [prompt] that fit within [tokenBudget]. */
    fun selectSections(
        html: String,
        sections: List<Section>,
        prompt: String,
        tokenBudget: Int = DEFAULT_TOKEN_BUDGET
    ): List<Section> {
        if (estimateTokens(html) <= tokenBudget) return sections
        val keywords = prompt.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 4 }
            .toSet()
        val scored = sections
            .filter { it.kind != "tail" }
            .map { sec ->
                val text = html.substring(sec.start, sec.end).lowercase()
                val score = keywords.count { text.contains(it) }
                sec to score
            }
        // Always include the head when it fits (styles matter for visual edits).
        val chosen = mutableListOf<Section>()
        var budgetLeft = tokenBudget
        val head = scored.firstOrNull { it.first.kind == "head" }?.first
        if (head != null && estimateTokens(html.substring(head.start, head.end)) < tokenBudget / 2) {
            chosen.add(head)
            budgetLeft -= estimateTokens(html.substring(head.start, head.end))
        }
        scored.filter { it.first != head && it.second > 0 }
            .sortedByDescending { it.second }
            .forEach { (sec, _) ->
                val cost = estimateTokens(html.substring(sec.start, sec.end))
                if (cost <= budgetLeft) {
                    chosen.add(sec)
                    budgetLeft -= cost
                }
            }
        if (chosen.isEmpty() && head == null) {
            // Nothing matched: include the largest single section that fits,
            // so the model at least sees representative structure.
            sections.filter { it.kind != "tail" }
                .sortedBy { it.length() }
                .firstOrNull { estimateTokens(html.substring(it.start, it.end)) <= tokenBudget }
                ?.let { chosen.add(it) }
        }
        return chosen.sortedBy { it.start }
    }

    /**
     * Build the edit prompt. Small documents are sent whole with a full-rewrite
     * instruction (unchanged behaviour); large documents send a structural map
     * plus relevant sections and require structured patches in return.
     */
    fun buildEditPrompt(
        userPrompt: String,
        appName: String,
        tableName: String,
        existingHtml: String,
        tokenBudget: Int = DEFAULT_TOKEN_BUDGET
    ): String {
        if (estimateTokens(existingHtml) <= tokenBudget) {
            return """
            Update the existing offline mobile app "$appName" with this user change request:
            $userPrompt

            Existing HTML (update and return the COMPLETE updated <!DOCTYPE html>...</html> file):
            $existingHtml
            """.trimIndent()
        }

        val secs = sections(existingHtml)
        val chosen = selectSections(existingHtml, secs, userPrompt, tokenBudget)
        val map = buildString {
            var count = 0
            for (sec in secs) {
                val line = "- ${sec.id} (${sec.kind}, ${sec.length()} chars): ${sec.summary.take(48)}"
                if (length + line.length > 1600) {
                    append("\n- ... and ${secs.size - count} more sections")
                    break
                }
                if (isNotEmpty()) append('\n')
                append(line)
                count++
            }
        }
        val content = chosen.joinToString("\n\n") { sec ->
            "@@@ ${sec.id} @@@\n${existingHtml.substring(sec.start, sec.end)}"
        }
        return """
        Update the existing offline mobile app "$appName" with this user change request:
        $userPrompt

        The app is large, so you are editing it section by section. Here is the document map:
        $map

        Here are the sections relevant to the request:
        $content

        Respond ONLY with patches for the sections that must change, using exactly this format:
        <<<FORGE-PATCH section="sec-N">>>
        complete replacement content for that section
        <<<FORGE-END>>>

        Rules: one patch per changed section; each patch must contain the section's complete
        replacement (not a diff); keep all existing save/persistence logic (ForgePersistence)
        intact; do not output the whole document; do not add commentary.
        """.trimIndent()
    }

    private val patchRegex = Regex(
        "<<<FORGE-PATCH\\s+section=\"([^\"]+)\">>>\\s*([\\s\\S]*?)<<<FORGE-END>>>"
    )

    data class AppliedEdit(
        val html: String,
        val patchedSections: List<String>,
        val fullRewrite: Boolean
    )

    /**
     * Unified integrity validation applied to EVERY AI-produced candidate document,
     * whether it came from structured patches or a full-document rewrite. Returns a
     * human-readable rejection reason, or null when the candidate is safe to apply.
     *
     * The rules protect the application data contract:
     * - structural completeness (not truncated, well-formed document skeleton);
     * - the persistence runtime must survive when the source app had one;
     * - existing storage identifiers (table names, storage keys) must survive, so a
     *   rewrite cannot silently orphan the user's saved records;
     * - required runtime functionality present in the source (the offline bridge
     *   integration) must not be dropped.
     */
    fun validateCandidateHtml(existingHtml: String?, candidate: String): String? {
        if (!structurallyValid(candidate)) return "incomplete or malformed document"
        if (truncationSuspected(candidate)) return "output appears truncated"
        if (existingHtml != null) {
            if (existingHtml.contains("ForgePersistence") && !candidate.contains("ForgePersistence")) {
                return "persistence runtime removed"
            }
            if (existingHtml.contains("ForgeLocal") && !candidate.contains("ForgeLocal")) {
                return "offline bridge integration removed"
            }
            // Semantic validation compares effective RUNTIME bindings, never metadata
            // text: a rewrite that keeps a stale FORGE_STORAGE_CONTRACT while rebinding
            // the runtime elsewhere must be rejected.
            val existingRuntime = executableStorageBindings(existingHtml)
            val candidateRuntime = executableStorageBindings(candidate)
            val missingRuntime = existingRuntime.filter { it !in candidateRuntime }
            if (missingRuntime.isNotEmpty()) {
                return "storage binding removed: ${missingRuntime.joinToString()}"
            }
            // Defense-in-depth for legacy apps whose bindings extraction is indirect.
            val missing = effectiveStorageIdentifiers(existingHtml).filter { !containsStorageIdentifier(candidate, it) }
            if (missing.isNotEmpty()) {
                return "storage binding removed: ${missing.joinToString()}"
            }
            // Metadata/runtime disagreement inside the candidate itself: the embedded
            // contract must reflect the runtime it ships with, or recovery tooling
            // would trust lies.
            val candidateContract = structuredStorageContract(candidate)
            if (candidateContract.isNotEmpty() && candidateRuntime.isNotEmpty()) {
                val disagreement = candidateContract.filter { it !in candidateRuntime } +
                    candidateRuntime.filter { it !in candidateContract }
                if (disagreement.isNotEmpty()) {
                    return "storage contract metadata disagrees with runtime bindings: ${disagreement.joinToString()}"
                }
            }
        }
        return null
    }

    /**
     * Extract the storage identifiers an application persists under: the table names
     * and storage keys passed to ForgePersistence.createRuntime. These pin the user's
     * saved data; an AI rewrite that drops or renames them would orphan that data.
     */
    fun requiredStorageIdentifiers(html: String): List<String> {
        val ids = mutableListOf<String>()
        // Direct quoted literals: table: "expenses", storageKey: "my-app-data".
        val tableRe = Regex("table:\\s*[\"']([A-Za-z0-9_]+)[\"']")
        val keyRe = Regex("storageKey:\\s*[\"']([A-Za-z0-9_.\\-]+)[\"']")
        tableRe.findAll(html).forEach { ids.add(it.groupValues[1]) }
        keyRe.findAll(html).forEach { ids.add(it.groupValues[1]) }
        // Constant/computed identifiers: const TABLE = "expenses"; table: TABLE.
        // The quoted-literal assumption alone misses these and would let an AI
        // rewrite silently orphan existing application data (P1-11).
        val constRe = Regex("(?:const|let|var)\\s+([A-Za-z0-9_]*(?:TABLE|STORAGE|STORE|KEY)[A-Za-z0-9_]*)\\s*=\\s*[\"']([A-Za-z0-9_.\\-]+)[\"']")
        val constants = mutableMapOf<String, String>()
        constRe.findAll(html).forEach { m -> constants[m.groupValues[1]] = m.groupValues[2] }
        // Every storage constant value pins user data regardless of how it is referenced.
        ids.addAll(constants.values)
        // Identifiers referenced inside createRuntime resolve through the constant map;
        // an unresolvable reference still pins the identifier name itself.
        val refRe = Regex("(?:table|storageKey):\\s*([A-Za-z0-9_]+)")
        refRe.findAll(html).forEach { m ->
            val name = m.groupValues[1]
            if (!name.startsWith("\"") && constants.containsKey(name)) {
                ids.add(constants.getValue(name))
            }
        }
        return ids.distinct()
    }

    /**
     * Word-boundary containment for storage identifiers: a plain substring check is
     * unsound because "expenses" is a substring of "expenses_v2" — a renamed binding
     * would pass validation while orphaning the user's data.
     */
    private fun containsStorageIdentifier(candidate: String, identifier: String): Boolean {
        val re = Regex("(?<![A-Za-z0-9_])" + Regex.escape(identifier) + "(?![A-Za-z0-9_])")
        return re.containsMatchIn(candidate)
    }

    /**
     * Authoritative structured storage contract (P1-11): applications generated by
     * current templates embed window.FORGE_STORAGE_CONTRACT with exact table names
     * and storage keys. When present this metadata supersedes regex extraction —
     * it survives constant indirection, computed names and template evolution.
     */
    fun structuredStorageContract(html: String): List<String> {
        val marker = "FORGE_STORAGE_CONTRACT"
        val idx = html.indexOf(marker)
        if (idx < 0) return emptyList()
        val objStart = html.indexOf('{', idx)
        if (objStart < 0) return emptyList()
        var depth = 0
        var end = -1
        for (i in objStart until html.length) {
            when (html[i]) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) { end = i; break } }
            }
        }
        if (end < 0) return emptyList()
        val jsonText = html.substring(objStart, end + 1)
        val out = mutableListOf<String>()
        // JS object literals are not strict JSON (unquoted keys, single quotes):
        // extract array members tolerantly rather than depending on one parser.
        listOf("tables", "storageKeys").forEach { key ->
            val arrRe = Regex("[\"']?" + key + "[\"']?\\s*:\\s*\\[([^\\]]*)\\]")
            arrRe.find(jsonText)?.let { m ->
                Regex("[\"']([A-Za-z0-9_.\\-]+)[\"']").findAll(m.groupValues[1]).forEach { v ->
                    out.add(v.groupValues[1])
                }
            }
        }
        return out
    }

    /**
     * The effective storage identifiers that must survive an AI rewrite: the
     * authoritative structured contract when embedded, plus regex extraction as
     * a defense-in-depth net for older applications.
     */
    fun effectiveStorageIdentifiers(html: String): List<String> {
        val structured = structuredStorageContract(html)
        val extracted = requiredStorageIdentifiers(html)
        return (structured + extracted).distinct()
    }

    /**
     * The EXECUTABLE runtime storage bindings: what ForgePersistence.createRuntime is
     * actually invoked with, resolved through constant indirection. This is the runtime
     * truth — comments, dead strings, and stale FORGE_STORAGE_CONTRACT metadata never
     * count. Semantic validation compares these bindings, not metadata text (P1
     * corrective audit: a rewrite preserving stale metadata while rebinding the runtime
     * to a new table was previously accepted, orphaning user data).
     */
    fun executableStorageBindings(html: String): List<String> {
        val constRe = Regex("(?:const|let|var)\\s+([A-Za-z0-9_]+)\\s*=\\s*[\"']([A-Za-z0-9_.\\-]+)[\"']")
        val constants = mutableMapOf<String, String>()
        constRe.findAll(html).forEach { m -> constants[m.groupValues[1]] = m.groupValues[2] }
        val ids = mutableListOf<String>()
        val callRe = Regex("createRuntime\\s*\\(\\s*\\{([^}]*)\\}", RegexOption.DOT_MATCHES_ALL)
        callRe.findAll(html).forEach { call ->
            val args = call.groupValues[1]
            listOf("table", "storageKey").forEach { key ->
                Regex(key + "\\s*:\\s*[\"']([A-Za-z0-9_.\\-]+)[\"']").find(args)?.let {
                    ids.add(it.groupValues[1])
                }
                Regex(key + "\\s*:\\s*([A-Za-z0-9_]+)(?!\\s*:)").find(args)?.let { m ->
                    val ref = m.groupValues[1]
                    if (ref.first().isLetter() && ref != "true" && ref != "false") {
                        constants[ref]?.let { ids.add(it) }
                    }
                }
            }
        }
        return ids.distinct()
    }

    /**
     * Structural validation beyond substring presence: the document skeleton must be
     * ordered and balanced — one <html>, one <body>, properly closed, doctype first.
     */
    private fun structurallyValid(html: String): Boolean {
        val lower = html.lowercase()
        val doctype = lower.indexOf("<!doctype")
        val htmlOpen = lower.indexOf("<html")
        val htmlClose = lower.lastIndexOf("</html>")
        val bodyOpen = lower.indexOf("<body")
        val bodyClose = lower.lastIndexOf("</body>")
        if (doctype < 0 || htmlOpen < 0 || htmlClose < 0 || bodyOpen < 0 || bodyClose < 0) return false
        if (!(doctype < htmlOpen && htmlOpen < bodyOpen && bodyOpen < bodyClose && bodyClose < htmlClose)) return false
        if (Regex("<html[\\s>]").findAll(lower).count() != 1) return false
        if (Regex("</html>").findAll(lower).count() != 1) return false
        if (Regex("<body[\\s>]").findAll(lower).count() != 1) return false
        return true
    }

    /**
     * Truncation heuristic: a complete document ends after </html> (allowing trailing
     * whitespace); unbalanced script/style tags or an abrupt ending signal a cut-off
     * response that must never replace a working application.
     */
    private fun truncationSuspected(html: String): Boolean {
        val lower = html.lowercase()
        val tail = lower.substringAfterLast("</html>").trim()
        if (tail.isNotEmpty()) return true
        fun count(re: Regex) = re.findAll(lower).count()
        if (count(Regex("<script[\\s>]")) != count(Regex("</script>"))) return true
        if (count(Regex("<style[\\s>]")) != count(Regex("</style>"))) return true
        return false
    }

    /** A short, meaningful change summary for the user-facing status line. */
    fun diffSummary(existing: String, updated: String, patchedSections: List<String>, fullRewrite: Boolean): String {
        if (fullRewrite) {
            val delta = updated.length - existing.length
            val sign = if (delta >= 0) "+" else ""
            return "full rewrite ($sign$delta chars)"
        }
        return "updated sections: ${patchedSections.joinToString()}"
    }

    /**
     * Apply model output to [existingHtml]: either a full replacement document or
     * a set of structured patches. Both paths pass through the SAME validation
     * pipeline. Returns null when the output is unusable, in which case the caller
     * must leave the source untouched.
     */
    fun applyModelOutput(existingHtml: String?, rawOutput: String): AppliedEdit? {
        if (rawOutput.isBlank()) return null
        // Full-document responses win when present — and face the same integrity
        // rules as patches. Nothing bypasses validation.
        extractStandaloneHtml(rawOutput)?.let { doc ->
            if (validateCandidateHtml(existingHtml, doc) != null) return null
            return AppliedEdit(doc, emptyList(), fullRewrite = true)
        }
        if (existingHtml == null) return null

        val patches = patchRegex.findAll(rawOutput)
            .map { it.groupValues[1] to it.groupValues[2].trim() }
            .toList()
        if (patches.isEmpty()) return null

        val secs = sections(existingHtml)
        val byId = secs.associateBy { it.id }
        // Validate every patch before touching anything; duplicate or conflicting
        // section identifiers are rejected outright rather than silently merged.
        val seen = mutableSetOf<String>()
        for ((id, replacement) in patches) {
            if (!seen.add(id)) return null
            if (byId[id] == null) return null
            if (replacement.isBlank()) return null
        }
        val replacements = patches.toMap()
        val rebuilt = StringBuilder()
        for (sec in secs) {
            rebuilt.append(replacements[sec.id] ?: existingHtml.substring(sec.start, sec.end))
        }
        val candidate = rebuilt.toString()
        if (validateCandidateHtml(existingHtml, candidate) != null) return null
        return AppliedEdit(candidate, replacements.keys.toList(), fullRewrite = false)
    }
}
