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
            val existingTyped = executableStorageBindingsTyped(existingHtml)
            val candidateTyped = executableStorageBindingsTyped(candidate)
            // Conservative rejection: when either side has bindings that cannot be
            // fully resolved, compatibility is unprovable — reject rather than risk
            // silently disconnecting the app from its persisted user data.
            val unresolvable = candidateTyped.filter { it.unresolved && existingTyped.isNotEmpty() }
            if (unresolvable.isNotEmpty()) {
                return "storage binding cannot be verified (dynamic or computed): explicit migration review required"
            }
            // Semantic role preservation (P1-07): the table/key association must survive
            // PER COMPONENT, not merely as a flattened set. Two runtimes exchanging their
            // complete storage configurations keep the same pair set while connecting each
            // component to the wrong existing data. A binding is preserved when the candidate
            // contains the same pair under a compatible identity — same component name OR
            // same ordinal position — so legitimate renames and reorderings pass while
            // role exchanges are rejected. Exact duplicate bindings collapse first:
            // removing one copy of an identical binding changes no data relationship.
            fun dedupe(bs: List<StorageBinding>): List<StorageBinding> {
                val seen = mutableSetOf<Triple<String?, String?, String?>>()
                return bs.filter { seen.add(Triple(it.table, it.storageKey, it.component)) }
            }
            val existingRoles = dedupe(existingTyped)
            val candidateRoles = dedupe(candidateTyped)
            // Round-5 semantic identity: a component NAME that persists across the edit
            // is a durable identity — positional equivalence must never override it.
            // If the same variable name exists in both versions bound to DIFFERENT
            // storage, mutations through that component's UI would silently write into
            // the wrong dataset. This is reassignment, not renaming: a legitimate
            // rename retires the old name entirely.
            val existingByName = existingRoles.filter { it.component != null }
                .groupBy({ it.component!! }, { it.pair })
            val candidateByName = candidateRoles.filter { it.component != null }
                .groupBy({ it.component!! }, { it.pair })
            for ((name, existingPairs) in existingByName) {
                val candidatePairsForName = candidateByName[name] ?: continue
                if (candidatePairsForName.toSet() != existingPairs.toSet()) {
                    return "storage role reassignment suspected: component '$name' reassigned to different storage across the edit — semantic identity conflict"
                }
            }
            // Pairs shared by multiple components in the EXISTING document already route
            // all those components to the same underlying data — identity is meaningless
            // for them, so any surviving binding of that pair preserves every relationship.
            val sharedPairs = existingRoles.groupBy { it.pair }.filter { it.value.size > 1 }.keys
            val unassigned = existingRoles.filter { existing ->
                if (existing.pair in sharedPairs) {
                    candidateRoles.none { it.pair == existing.pair }
                } else {
                    candidateRoles.none { cand ->
                        // Pair equality means the same underlying data — positional
                        // equivalence can never misroute records. Semantic identity
                        // conflicts are caught by the shared-name reassignment check
                        // above (round 5, P1-02): a persisting name with a changed
                        // binding is hard-rejected before this matching ever runs.
                        cand.pair == existing.pair &&
                            (cand.component != null && cand.component == existing.component ||
                                cand.instanceIndex == existing.instanceIndex)
                    }
                }
            }
            if (unassigned.isNotEmpty()) {
                val candidatePairs = candidateRoles.map { it.pair }.toSet()
                val fullyMissing = unassigned.filter { it.pair !in candidatePairs }
                return if (fullyMissing.isNotEmpty()) {
                    "storage binding removed: ${fullyMissing.map { "${it.table}/${it.storageKey}" }.joinToString()}"
                } else {
                    "storage role reassignment suspected: a runtime would connect to different existing data — explicit migration review required"
                }
            }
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
    /**
     * A typed storage binding: the association between a runtime instance, its table
     * name and its storage key. Flattening these into independent strings loses the
     * relationship — a rewrite exchanging the table of one runtime with the storage
     * key of another would pass flat validation while corrupting data routing (P1-07).
     */
    data class StorageBinding(val table: String?, val storageKey: String?, val instanceIndex: Int, val component: String? = null) {
        val unresolved: Boolean get() = table == null || storageKey == null
        val pair: Pair<String?, String?> get() = table to storageKey
    }

    /**
     * Strip JavaScript comments while respecting string and template literals, so
     * createRuntime calls inside comments — and dead commented-out bindings — never
     * count as executable runtime truth.
     */
    fun stripJsComments(src: String): String {
        val out = StringBuilder()
        var i = 0
        var inString: Char? = null
        while (i < src.length) {
            val c = src[i]
            val next = if (i + 1 < src.length) src[i + 1] else '\u0000'
            when {
                inString != null -> {
                    out.append(c)
                    if (c == '\\' && i + 1 < src.length) {
                        out.append(src[i + 1]); i++
                    } else if (c == inString) inString = null
                }
                c == '"' || c == '\'' || c == '`' -> { inString = c; out.append(c) }
                c == '/' && next == '/' -> {
                    while (i < src.length && src[i] != '\n') i++
                    if (i < src.length) out.append(src[i])
                }
                c == '/' && next == '*' -> {
                    i += 2
                    while (i + 1 < src.length && !(src[i] == '*' && src[i + 1] == '/')) i++
                    i += 1
                }
                else -> out.append(c)
            }
            i++
        }
        return out.toString()
    }

    /** Extract balanced-brace object literal bodies of every createRuntime({...}) call. */
    private fun createRuntimeArgBodies(code: String): List<Pair<Int, String>> {
        val bodies = mutableListOf<Pair<Int, String>>()
        var searchFrom = 0
        while (true) {
            val idx = code.indexOf("createRuntime", searchFrom)
            if (idx < 0) break
            // Round-6 A-02: only actual initialization CALLS are bindings. Skip:
            //  - function DECLARATIONS (`function createRuntime(config) {`) — the
            //    embedded runtime implementation itself, whose body is not a binding;
            //  - property references (`createRuntime: createRuntime`) — no call at all.
            // A genuine call has its argument parentheses immediately after the name
            // (modulo whitespace), never a parameter list of a declaration.
            val prefixStart = maxOf(0, idx - 12)
            val prefix = code.substring(prefixStart, idx)
            if (Regex("function\\s*$").containsMatchIn(prefix)) {
                searchFrom = idx + 1
                continue
            }
            var cursor = idx + "createRuntime".length
            while (cursor < code.length && code[cursor].isWhitespace()) cursor++
            if (cursor >= code.length || code[cursor] != '(') {
                searchFrom = idx + 1
                continue
            }
            val openParen = cursor
            val openBrace = code.indexOf('{', openParen)
            if (openBrace < 0) { searchFrom = idx + 1; continue }
            var depth = 0
            var end = -1
            var inString: Char? = null
            var i = openBrace
            while (i < code.length) {
                val ch = code[i]
                if (inString != null) {
                    if (ch == '\\') i++
                    else if (ch == inString) inString = null
                } else when (ch) {
                    '"', '\'', '`' -> inString = ch
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) { end = i; break } }
                }
                i++
            }
            if (end > openBrace) bodies.add(idx to code.substring(openBrace + 1, end))
            searchFrom = if (end > 0) end else idx + 1
        }
        return bodies
    }

    /** The variable a createRuntime result is assigned to, when statically visible
     *  immediately before the call. Null for inline/unassigned runtimes. */
    private fun assignedComponentName(code: String, callPosition: Int): String? {
        val windowStart = maxOf(0, callPosition - 160)
        val window = code.substring(windowStart, callPosition).trimEnd()
        val m = Regex("(?:const|let|var)\\s+([A-Za-z0-9_]+)\\s*=\\s*(?:ForgePersistence\\s*\\.)?$")
            .find(window)
        return m?.groupValues?.get(1)
    }

    /**
     * Resolve a simple JavaScript binding expression to its literal value: quoted
     * literals, constants, and concatenations of the two. Anything else (function
     * calls, conditionals, template computation) is unresolvable — and unresolvable
     * means the validator cannot prove compatibility, so it must reject conservatively.
     */
    private fun resolveBindingExpression(expr: String, constants: Map<String, String>): String? {
        val trimmed = expr.trim().trimEnd(',')
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split('+').map { it.trim() }
        val resolved = StringBuilder()
        for (part in parts) {
            if (part.isEmpty()) return null
            val litMatch = Regex("^\\s*[\"']([A-Za-z0-9_.\\-]*)[\"']\\s*$").find(part)
            when {
                litMatch != null -> resolved.append(litMatch.groupValues[1])
                constants.containsKey(part) -> resolved.append(constants.getValue(part))
                else -> return null
            }
        }
        return resolved.toString().ifEmpty { null }
    }

    /**
     * The EXECUTABLE runtime storage bindings as typed relationships: what
     * ForgePersistence.createRuntime is actually invoked with, in instance order,
     * resolved through constants and simple computed expressions. Comments are
     * stripped first; dead strings and stale metadata never count. A binding that
     * cannot be fully resolved is preserved as unresolved so validation can reject
     * conservatively instead of guessing (P1-07).
     */
    fun executableStorageBindingsTyped(html: String): List<StorageBinding> {
        val code = stripJsComments(html)
        val constRe = Regex("(?:const|let|var)\\s+([A-Za-z0-9_]+)\\s*=\\s*[\"']([A-Za-z0-9_.\\-]*)[\"']")
        val constants = mutableMapOf<String, String>()
        constRe.findAll(code).forEach { m -> constants[m.groupValues[1]] = m.groupValues[2] }
        val bindings = mutableListOf<StorageBinding>()
        createRuntimeArgBodies(code).forEachIndexed { index, (position, args) ->
            val table = extractBindingValue(args, "table", constants)
            val key = extractBindingValue(args, "storageKey", constants)
            bindings.add(StorageBinding(table, key, index, assignedComponentName(code, position)))
        }
        return bindings
    }

    private fun extractBindingValue(args: String, key: String, constants: Map<String, String>): String? {
        val re = Regex(key + "\\s*:\\s*([^,}\n]+)")
        val m = re.find(args) ?: return null
        return resolveBindingExpression(m.groupValues[1], constants)
    }

    /** Legacy flat view retained for defense-in-depth identifier checks. */
    fun executableStorageBindings(html: String): List<String> =
        executableStorageBindingsTyped(html).flatMap { listOfNotNull(it.table, it.storageKey) }.distinct()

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
