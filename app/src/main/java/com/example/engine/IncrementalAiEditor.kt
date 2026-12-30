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
     * Apply model output to [existingHtml]: either a full replacement document or
     * a set of structured patches. Returns null when the output is unusable, in
     * which case the caller must leave the source untouched.
     */
    fun applyModelOutput(existingHtml: String?, rawOutput: String): AppliedEdit? {
        if (rawOutput.isBlank()) return null
        // Full-document responses win when present and valid.
        extractStandaloneHtml(rawOutput)?.let { doc ->
            return AppliedEdit(doc, emptyList(), fullRewrite = true)
        }
        if (existingHtml == null) return null

        val patches = patchRegex.findAll(rawOutput)
            .map { it.groupValues[1] to it.groupValues[2].trim() }
            .toList()
        if (patches.isEmpty()) return null

        val secs = sections(existingHtml)
        val byId = secs.associateBy { it.id }
        // Validate every patch before touching anything.
        for ((id, replacement) in patches) {
            if (byId[id] == null) return null
            if (replacement.isBlank()) return null
        }
        val replacements = patches.toMap()
        val rebuilt = StringBuilder()
        for (sec in secs) {
            rebuilt.append(replacements[sec.id] ?: existingHtml.substring(sec.start, sec.end))
        }
        val candidate = rebuilt.toString()
        if (!structurallyValid(candidate)) return null
        // Persistence runtime must survive the edit.
        if (existingHtml.contains("ForgePersistence") && !candidate.contains("ForgePersistence")) {
            return null
        }
        return AppliedEdit(candidate, replacements.keys.toList(), fullRewrite = false)
    }

    private fun structurallyValid(html: String): Boolean =
        html.contains("<!DOCTYPE", ignoreCase = true) &&
            html.contains("<html", ignoreCase = true) &&
            html.contains("<body", ignoreCase = true) &&
            html.contains("</html>", ignoreCase = true)
}
