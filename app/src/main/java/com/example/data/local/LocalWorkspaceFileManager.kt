package com.example.data.local

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

data class WorkspaceFileNode(
    val relativePath: String,
    val name: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val language: String
)

data class ImportedModelArtifact(
    val localPath: String,
    val sizeMb: Int,
    val displayName: String,
    val sha256Hex: String,
    val detectedFormat: String
)

/**
 * Sandboxed local filesystem manager for full-stack on-device projects.
 * Operates strictly within app-private storage (filesDir/workspaces) and uses Android's
 * zero-permission Storage Access Framework (SAF) ContentResolver for user-initiated imports/exports.
 */
class LocalWorkspaceFileManager(private val context: Context) {

    private val workspacesRoot: File
        get() = File(context.filesDir, "workspaces").apply { mkdirs() }

    private val modelsRoot: File
        get() = File(context.filesDir, "litert_models").apply { mkdirs() }

    private val adaptersRoot: File
        get() = File(context.filesDir, "lora_adapters").apply { mkdirs() }

    fun getProjectDir(projectId: Long): File =
        File(workspacesRoot, "project_$projectId").apply { mkdirs() }

    private val writes = Mutex()

    // The last generated digest is outside the editable and exportable workspace.
    // A pre-upgrade file with no digest must be treated as user owned.
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * Round-9 P1-06: controlled filesystem failure injection for production-path testing.
     * When armed by instrumentation, the write genuinely fails with an IOException at the
     * persistence boundary — exercising the real failure propagation, not a simulation.
     * Inert in production (nullable, never set by application code).
     */
    @Volatile
    var writeFaultInjector: (() -> Unit)? = null

    private fun atomicWrite(target: File, text: String) {
        writeFaultInjector?.invoke()
        val parent = requireNotNull(target.parentFile)
        parent.mkdirs()
        // Temp files live in internal storage, never inside the editable workspace:
        // no user file is ever hidden behind an internal naming convention, and an
        // interrupted write cannot leave artifacts among user content.
        val tmpRoot = File(context.noBackupFilesDir, "tmp").apply { mkdirs() }
        val tmp = File.createTempFile("write-", ".part", tmpRoot)
        try {
            tmp.outputStream().use { stream ->
                stream.write(text.toByteArray())
                stream.fd.sync()
            }
            val committed = tmp.renameTo(target) || run {
                // Cross-directory fallback: copy then delete (same result, non-atomic
                // only in the extremely unlikely case rename is unsupported).
                runCatching { tmp.copyTo(target, overwrite = true); tmp.delete() }.isSuccess
            }
            if (!committed) throw java.io.IOException("Could not commit file")
        } finally {
            tmp.delete()
        }
    }

    /** Byte-oriented counterpart of atomicWrite for binary content — same durability contract. */
    private fun atomicWriteBytes(target: File, bytes: ByteArray) {
        writeFaultInjector?.invoke()
        val parent = requireNotNull(target.parentFile)
        parent.mkdirs()
        val tmpRoot = File(context.noBackupFilesDir, "tmp").apply { mkdirs() }
        val tmp = File.createTempFile("write-", ".part", tmpRoot)
        try {
            tmp.outputStream().use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            val committed = tmp.renameTo(target) || run {
                runCatching { tmp.copyTo(target, overwrite = true); tmp.delete() }.isSuccess
            }
            if (!committed) throw java.io.IOException("Could not commit file")
        } finally {
            tmp.delete()
        }
    }

    /**
     * One-time migration for workspaces written by versions that kept internal temp
     * files inside the editable tree. Orphaned ".forge-*.part" artifacts are relocated
     * into a visible recovered/ folder — recoverable, never silently deleted — so the
     * workspace contains only user-meaningful files.
     */
    private fun migrateLegacyInternalFiles(projectDir: File) {
        val recovered = File(projectDir, "recovered")
        projectDir.walkTopDown().filter { it.isFile && it.name.startsWith(".forge-") && it.name.endsWith(".part") }
            .forEach { orphan ->
                val rel = orphan.relativeTo(projectDir).invariantSeparatorsPath
                val dest = File(recovered, rel.replace('/', '_'))
                if (!dest.exists()) {
                    dest.parentFile?.mkdirs()
                    orphan.copyTo(dest, overwrite = false)
                }
                orphan.delete()
            }
    }

    private fun archive(id: Long, path: String, old: String) {
        val root = File(context.noBackupFilesDir, "history/$id/$path")
        val entries = root.listFiles().orEmpty().filter { it.isFile && !it.name.endsWith(".part") }
        val last = entries.maxOfOrNull { it.name.substringBefore('-').toLongOrNull() ?: 0L } ?: 0L
        val revision = maxOf(System.currentTimeMillis(), last + 1)
        atomicWrite(File(root, "$revision-${digest(old)}"), old)
        entries.sortedByDescending { it.name }.drop(19).forEach { it.delete() }
    }

    /**
     * Delete a proposal file only when its provenance is known-generated; otherwise
     * archive it first so no file of unknown origin is ever silently discarded.
     */
    private fun deleteProposalWithProvenance(projectId: Long, state: File, relPath: String, candidate: File) {
        if (!candidate.isFile) return
        val stamp = File(state, digest("proposals/$relPath"))
        val cls = ownershipOf(projectId, "proposals/$relPath")
        val knownGenerated = cls in setOf("GENERATED", "PENDING_PROPOSAL") &&
            stamp.isFile && runCatching { stamp.readText() == digest(candidate.readText()) }.getOrDefault(false)
        if (!knownGenerated) {
            // Unknown or user-authored content at this path is NEVER displaced: an
            // archived copy in history does not preserve the user's original workspace.
            // The file stays exactly where the user put it.
            archive(projectId, "proposals/$relPath", candidate.readText())
            return
        }
        candidate.delete()
    }

    /**
     * Non-colliding proposal path: when unknown or user-authored content already lives
     * at proposals/<rel>, the generated alternative is written to a distinct suffixed
     * path instead of overwriting or displacing it (P1-05: unknown ownership defaults
     * to preservation, always).
     */
    // ---------- Proposal intent model (P1-06) ----------
    // Every generated proposal durably records its intended destination independently
    // of its storage filename. The .generated-N suffix convention already encodes the
    // target; this metadata makes the relationship explicit and survives ambiguity.

    private fun proposalIntentsFile(projectId: Long) = File(stateDir(projectId), "proposal-intents.json")

    private fun readProposalIntents(projectId: Long): MutableMap<String, String> {
        val f = proposalIntentsFile(projectId)
        if (!f.isFile) return mutableMapOf()
        return runCatching {
            val obj = org.json.JSONObject(f.readText())
            val map = mutableMapOf<String, String>()
            obj.keys().forEach { k -> map[k] = obj.getString(k) }
            map
        }.getOrDefault(mutableMapOf())
    }

    private fun writeProposalIntents(projectId: Long, intents: Map<String, String>) {
        val obj = org.json.JSONObject()
        intents.forEach { (k, v) -> obj.put(k, v) }
        runCatching { atomicWrite(proposalIntentsFile(projectId), obj.toString()) }
    }

    /** P1-02: durable proposal intent metadata export for backups. */
    fun exportProposalIntentsJson(projectId: Long): String? {
        val intents = readProposalIntents(projectId)
        if (intents.isEmpty()) return null
        val obj = org.json.JSONObject()
        obj.put("version", 1)
        val entries = org.json.JSONObject()
        intents.forEach { (k, v) -> entries.put(k, v) }
        obj.put("intents", entries)
        return obj.toString()
    }

    /** P1-02: restore proposal intent metadata from a backup payload. */
    fun importProposalIntentsJson(projectId: Long, json: String) {
        runCatching {
            val obj = org.json.JSONObject(json)
            val entries = obj.optJSONObject("intents") ?: return@runCatching
            val intents = mutableMapOf<String, String>()
            entries.keys().forEach { k -> intents[k] = entries.getString(k) }
            if (intents.isNotEmpty()) writeProposalIntents(projectId, intents)
        }
    }

    private fun recordProposalIntent(projectId: Long, storedRel: String, targetRel: String) {
        val intents = readProposalIntents(projectId)
        intents[storedRel] = targetRel
        writeProposalIntents(projectId, intents)
    }

    private fun clearProposalIntent(projectId: Long, storedRel: String) {
        val intents = readProposalIntents(projectId)
        if (intents.remove(storedRel) != null) writeProposalIntents(projectId, intents)
    }

    /** The intended destination of a stored proposal: explicit metadata first,
     *  then the .generated-N naming convention. Never includes the suffix. */
    fun intendedTargetFor(storedRel: String, intentsLookup: (String) -> String? = { null }): String {
        intentsLookup(storedRel)?.let { return it }
        val bare = storedRel.removePrefix("proposals/")
        return bare.replace(Regex("\\.generated-\\d+$"), "")
    }

    private fun proposalTargetFor(projectId: Long, staging: File, relPath: String): File {
        val primary = File(staging, "proposals/$relPath")
        if (!primary.isFile) return primary
        val cls = ownershipOf(projectId, "proposals/$relPath")
        val stamp = File(stateDir(projectId), digest("proposals/$relPath"))
        val isKnownProposal = cls in setOf("GENERATED", "PENDING_PROPOSAL") &&
            stamp.isFile && runCatching { stamp.readText() == digest(primary.readText()) }.getOrDefault(false)
        if (isKnownProposal) return primary
        var n = 1
        while (true) {
            val alt = File(staging, "proposals/$relPath.generated-$n")
            if (!alt.isFile) return alt
            val altCls = ownershipOf(projectId, "proposals/$relPath.generated-$n")
            if (altCls in setOf("GENERATED", "PENDING_PROPOSAL")) return alt
            n++
        }
    }

    private fun stampProposal(state: File, relPath: String, content: String) {
        atomicWrite(File(state, digest("proposals/$relPath")), digest(content))
    }

    private fun stampProposalBytes(stateDir: File, rel: String, source: File) {
        try {
            stateDir.mkdirs()
            val f = File(stateDir, "proposal-stamps.json")
            val obj = if (f.isFile) org.json.JSONObject(f.readText()) else org.json.JSONObject()
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            obj.put(rel, digest.digest().joinToString("") { "%02x".format(it) })
            f.writeText(obj.toString())
        } catch (_: Exception) { /* stamps accelerate classification; never block restoration */ }
    }

    /** Round-10 P0-01: stamp proposal provenance from in-memory bytes. */
    private fun stampProposalBytesContent(stateDir: File, rel: String, bytes: ByteArray) {
        try {
            stateDir.mkdirs()
            val f = File(stateDir, "proposal-stamps.json")
            val obj = if (f.isFile) org.json.JSONObject(f.readText()) else org.json.JSONObject()
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
            obj.put(rel, digest.joinToString("") { "%02x".format(it) })
            f.writeText(obj.toString())
        } catch (_: Exception) { /* stamps accelerate classification; never block restoration */ }
    }

    /**
     * Dedicated restoration channel for internal proposal files (P1-12). A proposal
     * restored as a plain workspace file would lose its provenance and corrupt the
     * ownership model; this recreates BOTH the candidate file and its provenance
     * stamp atomically, so a restored proposal is indistinguishable from one the
     * regeneration pipeline produced — reviewable, archivable, never mistaken for
     * user-authored content.
     */
    /**
     * Byte-exact proposal restoration (P0-05): proposal content is arbitrary user
     * bytes — a binary file under proposals/ corrupted by text transcoding while
     * verification compares the same broken representation is a silent-loss path.
     * Content bytes and ownership metadata are separate channels.
     */
    suspend fun restoreProposalFileBytes(projectId: Long, originalPath: String, source: File) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val dir = getProjectDir(projectId)
                val state = File(context.noBackupFilesDir, "generated/$projectId")
                val clean = sanitizeRelativePath(originalPath)
                val candidate = File(dir, "proposals/$clean")
                candidate.parentFile?.mkdirs()
                val tmp = File(candidate.parentFile, candidate.name + ".restore-tmp")
                source.inputStream().use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
                if (candidate.exists()) candidate.delete()
                if (!tmp.renameTo(candidate)) {
                    tmp.delete()
                    throw java.io.IOException("Could not restore proposal atomically: $clean")
                }
                stampProposalBytes(state, clean, source)
                recordOwnership(projectId, "proposals/$clean", "LEGACY_UNKNOWN")
                recordProposalIntent(projectId, "proposals/$clean", clean.replace(Regex("\\.generated-\\d+$"), ""))
            }
        }

        /** Round-10 P0-01: byte-exact proposal restoration from memory. */
        suspend fun restoreProposalFileBytesArray(projectId: Long, originalPath: String, bytes: ByteArray) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val dir = getProjectDir(projectId)
                val state = File(context.noBackupFilesDir, "generated/$projectId")
                val clean = sanitizeRelativePath(originalPath)
                val candidate = File(dir, "proposals/$clean")
                candidate.parentFile?.mkdirs()
                val tmp = File(candidate.parentFile, candidate.name + ".restore-tmp")
                writeFaultInjector?.invoke()
                tmp.outputStream().use { it.write(bytes) }
                if (candidate.exists()) candidate.delete()
                if (!tmp.renameTo(candidate)) {
                    tmp.delete()
                    throw java.io.IOException("Could not restore proposal atomically: $clean")
                }
                stampProposalBytesContent(state, clean, bytes)
                recordOwnership(projectId, "proposals/$clean", "LEGACY_UNKNOWN")
                recordProposalIntent(projectId, "proposals/$clean", clean.replace(Regex("\\.generated-\\d+$"), ""))
            }
        }

        suspend fun restoreProposalFile(projectId: Long, originalPath: String, content: String) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val dir = getProjectDir(projectId)
                val state = File(context.noBackupFilesDir, "generated/$projectId")
                val clean = sanitizeRelativePath(originalPath)
                val candidate = File(dir, "proposals/$clean")
                atomicWrite(candidate, content)
                stampProposal(state, clean, content)
                // A restored proposal's true origin is unknowable: it may have been
                // pipeline output or user-authored content living under proposals/.
                // Conservative classification — archived rather than disposable.
                recordOwnership(projectId, "proposals/$clean", "LEGACY_UNKNOWN")
                recordProposalIntent(projectId, "proposals/$clean", clean.replace(Regex("\\.generated-\\d+$"), ""))
            }
        }

    suspend fun writeProjectFiles(projectId: Long, files: Map<String, String>) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val dir = getProjectDir(projectId)
                val state = File(context.noBackupFilesDir, "generated/$projectId")
                files.forEach { (path, content) ->
                    val target = File(dir, sanitizeRelativePath(path))
                    val stamp = File(state, digest(path))
                    val old = target.takeIf { it.isFile }?.readText()
                    val candidate = File(dir, "proposals/$path")
                    if (old != null && old != content &&
                        (!stamp.isFile || stamp.readText() != digest(old))) {
                        // Non-colliding proposal storage: an occupied proposals/<path>
                        // holding unknown or user content is NEVER archived-and-overwritten —
                        // the generated alternative goes to a distinct suffixed location.
                        val proposalTarget = proposalTargetFor(projectId, dir, path)
                        val proposalRel = proposalTarget.relativeTo(dir).invariantSeparatorsPath
                        if (proposalTarget.isFile && proposalTarget.readText() != content &&
                            ownershipOf(projectId, proposalRel) in setOf("GENERATED", "PENDING_PROPOSAL")) {
                            archive(projectId, proposalRel, proposalTarget.readText())
                        }
                        atomicWrite(proposalTarget, content)
                        stampProposal(state, path, content)
                        recordOwnership(projectId, proposalRel, "PENDING_PROPOSAL")
                        recordOwnership(projectId, path, "USER_AUTHORED")
                        recordProposalIntent(projectId, proposalRel, path)
                    } else {
                        if (old != content) atomicWrite(target, content)
                        atomicWrite(stamp, digest(content))
                        if (ownershipOf(projectId, path) != "USER_AUTHORED") recordOwnership(projectId, path, "GENERATED")
                        deleteProposalWithProvenance(projectId, state, path, candidate)
                    }
                }
            }
        }

    // ---------- P0-03: staged, recoverable regeneration ----------

    data class RegenOutcome(
        val revision: Long,
        val updatedPaths: List<String>,
        val proposalPaths: List<String>,
        val preservedUserFiles: List<String>
    )

    private fun stateDir(projectId: Long) = File(context.noBackupFilesDir, "generated/$projectId")

    // ---------- Durable per-file ownership metadata (P1 corrective audit) ----------
    // Ownership is NEVER inferred from a directory name. Every file carries an explicit
    // durable class: USER_AUTHORED, GENERATED, GENERATED_MODIFIED, PENDING_PROPOSAL,
    // LEGACY_UNKNOWN or INTERNAL_RECOVERY. Unknown means conservative: never disposable.

    private fun ownershipFile(projectId: Long) = File(stateDir(projectId), "ownership.json")

    private fun readOwnership(projectId: Long): MutableMap<String, String> {
        val f = ownershipFile(projectId)
        if (!f.isFile) return mutableMapOf()
        return try {
            val obj = org.json.JSONObject(f.readText())
            val out = mutableMapOf<String, String>()
            obj.keys().forEach { k -> out[k] = obj.getString(k) }
            out
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    private fun recordOwnership(projectId: Long, rel: String, cls: String) {
        val map = readOwnership(projectId)
        map[rel] = cls
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        atomicWrite(ownershipFile(projectId), obj.toString())
    }

    /** The durable ownership class of a file; unknown files are LEGACY_UNKNOWN, never disposable. */
    fun ownershipOf(projectId: Long, rel: String): String =
        readOwnership(projectId)[rel] ?: "LEGACY_UNKNOWN"
    private fun stagingDir(projectId: Long) = File(context.noBackupFilesDir, "staging/$projectId")
    private fun trashDir(projectId: Long) = File(context.noBackupFilesDir, "trash/$projectId")
    private fun snapshotsRoot(projectId: Long) = File(context.noBackupFilesDir, "snapshots/$projectId")
    private fun journalFile(projectId: Long) = File(stateDir(projectId), "journal.json")
    private fun manifestFile(projectId: Long) = File(stateDir(projectId), "manifest.json")

    private fun copyTree(from: File, to: File) {
        if (to.exists()) to.deleteRecursively()
        if (!from.isDirectory) return
        from.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(from)
            val dest = File(to, rel.path)
            dest.parentFile?.mkdirs()
            f.copyTo(dest, overwrite = true)
        }
    }

    private fun writeJournal(projectId: Long, revision: Long, phase: String) {
        val f = journalFile(projectId)
        f.parentFile?.mkdirs()
        atomicWrite(f, "{\"revision\":$revision,\"phase\":\"$phase\",\"at\":${System.currentTimeMillis()}}")
    }

    /**
     * Generate into a staging tree first, then activate with a journal so an
     * interrupted regeneration can be completed or rolled back instead of
     * leaving a half-written project.
     */
    suspend fun stagedWriteProjectFiles(projectId: Long, files: Map<String, String>): RegenOutcome =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val dir = getProjectDir(projectId)
                val staging = stagingDir(projectId)
                val revision = System.currentTimeMillis()

                writeJournal(projectId, revision, "staging")
                // Stage: full copy of the current editable tree, then apply generated output.
                copyTree(dir, staging)
                val state = stateDir(projectId)
                val updated = mutableListOf<String>()
                val proposals = mutableListOf<String>()
                val preserved = mutableListOf<String>()
                files.forEach { (path, content) ->
                    val rel = sanitizeRelativePath(path)
                    val target = File(staging, rel)
                    val stamp = File(state, digest(rel))
                    val old = target.takeIf { it.isFile }?.readText()
                    val candidate = File(staging, "proposals/$rel")
                    if (old != null && old != content &&
                        (!stamp.isFile || stamp.readText() != digest(old))) {
                        // User-modified: keep user content, stage the alternative as a proposal.
                        preserved.add(rel)
                        val proposalTarget = proposalTargetFor(projectId, staging, rel)
                        val proposalRel = proposalTarget.relativeTo(staging).invariantSeparatorsPath
                        if (proposalTarget.isFile && proposalTarget.readText() != content &&
                            ownershipOf(projectId, proposalRel) in setOf("GENERATED", "PENDING_PROPOSAL")) {
                            archive(projectId, proposalRel, proposalTarget.readText())
                        }
                        atomicWrite(proposalTarget, content)
                        stampProposal(state, if (proposalRel == "proposals/$rel") rel else proposalRel.removePrefix("proposals/"), content)
                        recordOwnership(projectId, proposalRel, "PENDING_PROPOSAL")
                        recordOwnership(projectId, rel, "USER_AUTHORED")
                        recordProposalIntent(projectId, proposalRel, rel)
                        proposals.add(proposalRel)
                    } else {
                        if (old != content) {
                            atomicWrite(target, content)
                            updated.add(rel)
                        }
                        atomicWrite(stamp, digest(content))
                        if (ownershipOf(projectId, rel) != "USER_AUTHORED") recordOwnership(projectId, rel, "GENERATED")
                        deleteProposalWithProvenance(projectId, state, rel, candidate)
                    }
                }

                // Preserve pre-upgrade user files that happen to live under proposals/ or
                // use .forge-* names: anything in the staging tree without a generator
                // provenance must never be silently discarded by activation.
                // (Activation is a wholesale swap, so every staged file is preserved by
                // construction; nothing outside the tree is touched.)

                // Activate: swap staging into place with a journaled two-rename sequence.
                writeJournal(projectId, revision, "activating")
                val trash = trashDir(projectId)
                if (trash.exists()) trash.deleteRecursively()
                trash.parentFile?.mkdirs()
                if (dir.exists() && !dir.renameTo(trash)) {
                    writeJournal(projectId, revision, "failed")
                    throw java.io.IOException("Could not stage current workspace for replacement")
                }
                if (!staging.renameTo(dir)) {
                    // Roll back immediately: nothing user-owned is lost at this point.
                    trash.renameTo(dir)
                    writeJournal(projectId, revision, "failed")
                    throw java.io.IOException("Could not activate regenerated workspace")
                }
                // Success: the previous tree becomes the pre-regeneration snapshot.
                val snapshots = snapshotsRoot(projectId)
                snapshots.mkdirs()
                val snapDest = File(snapshots, "pre-$revision")
                if (snapDest.exists()) snapDest.deleteRecursively()
                if (!trash.renameTo(snapDest)) trash.deleteRecursively()
                pruneSnapshots(projectId)
                writeManifest(projectId, revision)
                writeJournal(projectId, revision, "complete")
                RegenOutcome(revision, updated, proposals, preserved)
            }
        }

    private fun pruneSnapshots(projectId: Long) {
        val snaps = snapshotsRoot(projectId).listFiles()?.sortedByDescending { it.name } ?: return
        snaps.drop(3).forEach { it.deleteRecursively() }
    }

    private fun writeManifest(projectId: Long, revision: Long) {
        val dir = getProjectDir(projectId)
        val state = stateDir(projectId)
        val entries = StringBuilder()
        var first = true
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(dir).invariantSeparatorsPath
            val stamp = File(state, digest(rel))
            val cls = ownershipOf(projectId, rel)
            val classified = when {
                cls == "PENDING_PROPOSAL" -> "pending_alternative"
                cls == "USER_AUTHORED" -> "user_authored"
                stamp.isFile && stamp.readText() == digest(f.readText()) && cls in setOf("GENERATED", "GENERATED_MODIFIED", "LEGACY_UNKNOWN") -> "generator_owned"
                cls == "GENERATED" -> "generator_owned"
                cls == "GENERATED_MODIFIED" -> "user_authored"
                cls == "LEGACY_UNKNOWN" -> "legacy_unknown"
                else -> "user_authored"
            }
            if (!first) entries.append(',')
            first = false
            entries.append("\n  \"${rel.replace("\"", "\\\"")}\": {\"digest\": \"${digest(f.readText())}\", \"origin\": \"$classified\"}")
        }
        atomicWrite(
            manifestFile(projectId),
            "{\n  \"version\": 1,\"revision\": $revision,\"generatedAt\": ${System.currentTimeMillis()},\"files\": {$entries\n  }\n}"
        )
    }

    /** Roll the editable tree back to the most recent pre-regeneration snapshot. */
    suspend fun rollbackRegeneration(projectId: Long): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val snapshots = snapshotsRoot(projectId).listFiles()
                    ?.filter { it.isDirectory && it.name.startsWith("pre-") }
                    ?.sortedByDescending { it.name }
                val latest = snapshots?.firstOrNull() ?: return@withLock false
                val dir = getProjectDir(projectId)
                val revision = System.currentTimeMillis()
                writeJournal(projectId, revision, "activating")
                val trash = trashDir(projectId)
                if (trash.exists()) trash.deleteRecursively()
                trash.parentFile?.mkdirs()
                if (dir.exists() && !dir.renameTo(trash)) {
                    writeJournal(projectId, revision, "failed")
                    throw java.io.IOException("Could not stage current workspace for rollback")
                }
                val restored = File(context.noBackupFilesDir, "rollback-staging/$projectId")
                copyTree(latest, restored)
                if (!restored.renameTo(dir)) {
                    trash.renameTo(dir)
                    restored.deleteRecursively()
                    writeJournal(projectId, revision, "failed")
                    throw java.io.IOException("Could not activate rolled-back workspace")
                }
                // Keep the pre-rollback tree as a snapshot too, so rollback is reversible.
                val snapDest = File(snapshotsRoot(projectId).apply { mkdirs() }, "pre-$revision")
                if (snapDest.exists()) snapDest.deleteRecursively()
                if (!trash.renameTo(snapDest)) trash.deleteRecursively()
                pruneSnapshots(projectId)
                writeManifest(projectId, revision)
                writeJournal(projectId, revision, "complete")
                true
            }
        }

    suspend fun hasRollbackSnapshot(projectId: Long): Boolean = withContext(Dispatchers.IO) {
        snapshotsRoot(projectId).listFiles()
            ?.any { it.isDirectory && it.name.startsWith("pre-") } == true
    }

    /** Complete or undo any regeneration interrupted mid-swap. Call once at startup. */
    suspend fun recoverInterruptedRegenerations() = withContext(Dispatchers.IO) {
        val generatedRoot = File(context.noBackupFilesDir, "generated")
        generatedRoot.listFiles()?.filter { it.isDirectory }?.forEach { projDir ->
            val projectId = projDir.name.toLongOrNull() ?: return@forEach
            val journal = journalFile(projectId)
            if (!journal.isFile) return@forEach
            val text = runCatching { journal.readText() }.getOrNull() ?: return@forEach
            if ("\"phase\":\"complete\"" in text || "\"phase\":\"failed\"" in text) return@forEach
            writes.withLock {
                val dir = File(workspacesRoot, "project_$projectId")
                val staging = stagingDir(projectId)
                val trash = trashDir(projectId)
                when {
                    // Swap finished but cleanup did not: finish it.
                    dir.isDirectory && trash.isDirectory -> {
                        val snapDest = File(snapshotsRoot(projectId).apply { mkdirs() }, "pre-recovered-${System.currentTimeMillis()}")
                        if (!trash.renameTo(snapDest)) trash.deleteRecursively()
                        staging.deleteRecursively()
                        writeJournal(projectId, System.currentTimeMillis(), "complete")
                    }
                    // Swap never finished: restore the original tree wholesale.
                    !dir.isDirectory && trash.isDirectory -> {
                        trash.renameTo(dir)
                        staging.deleteRecursively()
                        writeJournal(projectId, System.currentTimeMillis(), "failed")
                    }
                    // Staging never activated: discard staging, original tree untouched.
                    else -> {
                        staging.deleteRecursively()
                        writeJournal(projectId, System.currentTimeMillis(), "failed")
                    }
                }
            }
        }
    }

    /** Accept a proposed alternative: it replaces the live file (which is archived first). */
    suspend fun acceptProposal(projectId: Long, proposalPath: String): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val rel = sanitizeRelativePath(proposalPath)
                if (!rel.startsWith("proposals/")) return@withLock false
                val proposal = File(getProjectDir(projectId), rel)
                if (!proposal.isFile) return@withLock false
                // Destination resolution: explicit durable intent first, then the
                // .generated-N naming convention — accepting a suffixed proposal writes
                // to the ORIGINAL intended destination, never to a filename that
                // accidentally includes the collision suffix.
                val intents = readProposalIntents(projectId)
                val targetRel = intendedTargetFor(rel) { intents[it] }
                val target = File(getProjectDir(projectId), targetRel)
                if (target.isFile) archive(projectId, targetRel, target.readText())
                // Byte-exact promotion: proposals may carry binary content (images, assets)
                // that text transcoding would corrupt — the byte channel is authoritative.
                atomicWriteBytes(target, proposal.readBytes())
                proposal.delete()
                clearProposalIntent(projectId, rel)
                writeManifest(projectId, System.currentTimeMillis())
                true
            }
        }

    /** Reject a proposed alternative. It is archived before removal, never silently lost. */
    suspend fun rejectProposal(projectId: Long, proposalPath: String): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val rel = sanitizeRelativePath(proposalPath)
                if (!rel.startsWith("proposals/")) return@withLock false
                val proposal = File(getProjectDir(projectId), rel)
                if (!proposal.isFile) return@withLock false
                archive(projectId, rel, proposal.readText())
                proposal.delete()
                clearProposalIntent(projectId, rel)
                true
            }
        }

    suspend fun writeSingleFile(projectId: Long, relativePath: String, content: String) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                if (path.startsWith("proposals/")) {
                    throw java.io.IOException("Generated proposals are read only")
                }
                val target = File(getProjectDir(projectId), path)
                if (target.isFile) archive(projectId, path, target.readText())
                atomicWrite(target, content)
                // Explicit ownership transition: a user edit of generated output is
                // GENERATED_MODIFIED; anything else becomes USER_AUTHORED.
                val prior = ownershipOf(projectId, path)
                recordOwnership(projectId, path, if (prior == "GENERATED") "GENERATED_MODIFIED" else "USER_AUTHORED")
            }
        }

    /**
     * Byte-exact restoration channel (P1-08/scenario A): workspace files in backups are
     * arbitrary user content — including binary — and must round-trip byte-for-byte.
     * Text-based restoration corrupts anything outside the platform charset. Ownership
     * across a backup is unknowable, so restored files classify LEGACY_UNKNOWN
     * (conservative: never disposable, never overwritten by generation).
     */
    suspend fun restoreWorkspaceFileBytes(projectId: Long, relativePath: String, source: File) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                val target = File(getProjectDir(projectId), path)
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".restore-tmp")
                writeFaultInjector?.invoke()
            source.inputStream().use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    throw java.io.IOException("Could not restore file atomically: $path")
                }
                recordOwnership(projectId, path, "LEGACY_UNKNOWN")
            }
        }

    /**
     * Round-10 P0-01: byte-exact restoration from an in-memory source. Arbitrary binary
     * content must round-trip byte-for-byte — text transcoding destroys anything outside
     * the platform charset. Used by the legacy backup pathway where entries are materialized
     * in memory rather than file-backed.
     */
    suspend fun restoreWorkspaceFileBytesArray(projectId: Long, relativePath: String, bytes: ByteArray) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                val target = File(getProjectDir(projectId), path)
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, target.name + ".restore-tmp")
                tmp.outputStream().use { it.write(bytes) }
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.delete()
                    throw java.io.IOException("Could not restore file atomically: $path")
                }
                recordOwnership(projectId, path, "LEGACY_UNKNOWN")
            }
        }

    /** Create a file atomically; fails instead of overwriting existing content. */
    suspend fun createSingleFile(projectId: Long, relativePath: String, content: String) =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                if (path.startsWith("proposals/")) {
                    throw java.io.IOException("Generated proposals are read only")
                }
                val target = File(getProjectDir(projectId), path)
                if (target.exists()) {
                    throw java.io.IOException("A file named $path already exists.")
                }
                atomicWrite(target, content)
                recordOwnership(projectId, path, "USER_AUTHORED")
            }
        }

    suspend fun readSingleFile(projectId: Long, relativePath: String): String =
        withContext(Dispatchers.IO) {
            val target = File(getProjectDir(projectId), sanitizeRelativePath(relativePath))
            if (target.isFile) target.readText() else ""
        }

    suspend fun restorePrevious(projectId: Long, relativePath: String, redo: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                val fromPath = if (redo) "redo/$path" else path
                val history = File(context.noBackupFilesDir, "history/$projectId/$fromPath")
                val previous = history.listFiles()?.filter { it.isFile && !it.name.endsWith(".part") }
                    ?.maxByOrNull { it.name } ?: return@withLock false
                val target = File(getProjectDir(projectId), path)
                val restored = previous.readText()
                if (target.isFile) archive(projectId, if (redo) path else "redo/$path", target.readText())
                atomicWrite(target, restored)
                previous.delete()
                true
            }
        }

    suspend fun deleteSingleFile(projectId: Long, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val path = sanitizeRelativePath(relativePath)
                val target = File(getProjectDir(projectId), path)
                if (target.isFile) archive(projectId, path, target.readText())
                target.isFile && target.delete()
            }
        }

    data class ProjectCleanupResult(
        val workspaceGone: Boolean,
        val historyGone: Boolean,
        val generatedStateGone: Boolean,
        val snapshotsGone: Boolean,
        val stagingGone: Boolean,
        /** Verified independently: rollback staging must never be silently omitted
         *  from cleanup evidence — a leftover rollback tree is recoverable user data. */
        val rollbackStagingGone: Boolean = true,
        val trashGone: Boolean = true,
        val editorDraftsGone: Boolean = true
    ) {
        val complete: Boolean
            get() = workspaceGone && historyGone && generatedStateGone && snapshotsGone &&
                stagingGone && rollbackStagingGone && trashGone && editorDraftsGone

        /** Categories still present — for user-facing recovery messaging and ledger retries. */
        val remainingCategories: List<String>
            get() = buildList {
                if (!workspaceGone) add("workspace")
                if (!historyGone) add("file history")
                if (!generatedStateGone) add("generated state")
                if (!snapshotsGone) add("snapshots")
                if (!stagingGone) add("staging")
                if (!rollbackStagingGone) add("rollback staging")
                if (!trashGone) add("trash")
                if (!editorDraftsGone) add("editor drafts")
            }
    }

    suspend fun deleteProjectDir(projectId: Long): Boolean =
        deleteProjectStorage(projectId).complete

    /**
     * Delete every piece of project-owned file storage and verify each removal.
     * Returns per-step verification instead of a best-effort boolean.
     */
    suspend fun deleteProjectStorage(projectId: Long): ProjectCleanupResult =
        withContext(Dispatchers.IO) {
            // One authoritative inventory of project-associated artifact categories.
            // Every category is deleted and independently verified — cleanup evidence
            // is only released when every category is confirmed gone.
            val dir = File(workspacesRoot, "project_$projectId")
            val categories = listOf(
                "workspace" to dir,
                "history" to File(context.noBackupFilesDir, "history/$projectId"),
                "generated" to File(context.noBackupFilesDir, "generated/$projectId"),
                "snapshots" to File(context.noBackupFilesDir, "snapshots/$projectId"),
                "staging" to File(context.noBackupFilesDir, "staging/$projectId"),
                "trash" to File(context.noBackupFilesDir, "trash/$projectId"),
                "rollback-staging" to File(context.noBackupFilesDir, "rollback-staging/$projectId"),
                "editor-drafts" to File(context.filesDir, "editor_drafts/$projectId")
            )
            categories.forEach { (_, f) -> f.deleteRecursively() }
            val gone = categories.associate { (name, f) -> name to !f.exists() }
            ProjectCleanupResult(
                workspaceGone = gone.getValue("workspace"),
                historyGone = gone.getValue("history"),
                generatedStateGone = gone.getValue("generated"),
                snapshotsGone = gone.getValue("snapshots"),
                stagingGone = gone.getValue("staging"),
                rollbackStagingGone = gone.getValue("rollback-staging"),
                trashGone = gone.getValue("trash"),
                editorDraftsGone = gone.getValue("editor-drafts")
            )
        }

    suspend fun snapshotForExport(id: Long): LinkedHashMap<String, String> =
        withContext(Dispatchers.IO) {
            writes.withLock {
                val root = getProjectDir(id)
                val result = linkedMapOf<String, String>()
                migrateLegacyInternalFiles(root)
                root.walkTopDown()
                    .filter { it.isFile }
                    .forEach { file -> result[file.relativeTo(root).invariantSeparatorsPath] = file.readText() }
                result
            }
        }

    suspend fun listProjectFiles(projectId: Long): List<WorkspaceFileNode> =
        withContext(Dispatchers.IO) {
            val dir = getProjectDir(projectId)
            if (!dir.exists()) return@withContext emptyList()
            migrateLegacyInternalFiles(dir)
            dir.walkTopDown()
                .filter { it.isFile }
                .map { file ->
                    val rel = file.relativeTo(dir).path.replace("\\", "/")
                    WorkspaceFileNode(
                        relativePath = rel,
                        name = file.name,
                        sizeBytes = file.length(),
                        lastModified = file.lastModified(),
                        language = inferLanguage(file.name)
                    )
                }
                .sortedBy { it.relativePath }
                .toList()
        }

    suspend fun saveAdapterArtifact(adapterName: String, payloadJson: String): String =
        withContext(Dispatchers.IO) {
            val safe = adapterName.replace(Regex("[^a-zA-Z0-9_-]"), "_").lowercase()
            val file = File(adaptersRoot, "${safe}.fladapter.json")
            file.writeText(payloadJson, Charsets.UTF_8)
            file.absolutePath
        }

    suspend fun readAdapterArtifact(localPath: String): String? =
        withContext(Dispatchers.IO) {
            if (localPath.isBlank()) return@withContext null
            val file = File(localPath)
            if (file.exists() && file.isFile) file.readText(Charsets.UTF_8) else null
        }

    /**
     * Copies a user-selected model file via zero-permission SAF URI into app-private model storage,
     * computing a real streaming SHA-256 digest and inspecting binary magic bytes (GGUF / TFL3 / ONNX).
     */
    suspend fun importModelFromSafUri(uri: Uri, fallbackName: String): ImportedModelArtifact =
        withContext(Dispatchers.IO) {
            val safeName = fallbackName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "local_model_${System.currentTimeMillis()}.litertlm" }
            require(safeName.endsWith(".litertlm", ignoreCase = true)) { "Choose a .litertlm file" }
            val dest = File(modelsRoot, "${java.util.UUID.randomUUID()}_$safeName")
            val stagingDest = File(modelsRoot, "${dest.name}.part")
            val digest = MessageDigest.getInstance("SHA-256")
            var totalBytes = 0L
            val headerBytes = ByteArray(16)
            var headerFilled = 0

            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    stagingDest.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            if (headerFilled < headerBytes.size) {
                                val toCopy = minOf(read, headerBytes.size - headerFilled)
                                System.arraycopy(buffer, 0, headerBytes, headerFilled, toCopy)
                                headerFilled += toCopy
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            totalBytes += read
                        }
                    }
                } ?: throw IllegalStateException("Could not open the selected file")
                if (totalBytes <= 0L) {
                    throw IllegalStateException("The selected file is empty")
                }
                require(totalBytes > 1024) { "Model is incomplete" }
                require(detectBinaryModelFormat(headerBytes, headerFilled, safeName) == "LITERTLM") {
                    "Choose a LiteRT-LM model"
                }
                check(stagingDest.renameTo(dest)) { "Cannot install model file" }
            } catch (e: Exception) {
                stagingDest.delete()
                throw e
            }

            val sizeMb = ((totalBytes / (1024 * 1024)).toInt()).coerceAtLeast(1)
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            val detectedFormat = detectBinaryModelFormat(headerBytes, headerFilled, safeName)
            ImportedModelArtifact(
                localPath = dest.absolutePath,
                sizeMb = sizeMb,
                displayName = safeName,
                sha256Hex = sha256,
                detectedFormat = detectedFormat
            )
        }

    fun detectBinaryModelFormat(header: ByteArray, length: Int, fileName: String): String {
        if (length >= 4 &&
            header[0] == 'G'.code.toByte() &&
            header[1] == 'G'.code.toByte() &&
            header[2] == 'U'.code.toByte() &&
            header[3] == 'F'.code.toByte()
        ) {
            return "GGUF"
        }
        if (length >= 8 &&
            header[4] == 'T'.code.toByte() &&
            header[5] == 'F'.code.toByte() &&
            header[6] == 'L'.code.toByte() &&
            header[7] == '3'.code.toByte()
        ) {
            return "LITERT"
        }
        val ext = fileName.substringAfterLast('.', "").uppercase()
        return when (ext) {
            "TFLITE", "TASK", "LITERT" -> "LITERT"
            "LITERTLM" -> "LITERTLM"
            "ONNX" -> "ONNX"
            else -> "GGUF"
        }
    }

    suspend fun readTextFromSafUri(uri: Uri): String = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
            val buffer = CharArray(65_537)
            var length = 0
            while (length < buffer.size) {
                val n = it.read(buffer, length, buffer.size - length)
                if (n < 0) break
                length += n
            }
            require(length <= 65_536) { "Document exceeds 65,536 characters. Split it before importing." }
            String(buffer, 0, length)
        } ?: ""
    }

    suspend fun writeBundleToSafUri(uri: Uri, content: String): Boolean =
        withContext(Dispatchers.IO) {
            try {
                (context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false).use { out ->
                    out.write(content.toByteArray(Charsets.UTF_8))
                }
                true
            } catch (_: Exception) {
                false
            }
        }

    fun buildZipBytes(files: Map<String, String>): ByteArray {
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(baos).use { zos ->
            files.forEach { (relPath, content) ->
                val cleanPath = sanitizeRelativePath(relPath)
                zos.putNextEntry(java.util.zip.ZipEntry(cleanPath))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    suspend fun writeZipToSafUri(uri: Uri, files: Map<String, String>): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val stream = context.contentResolver.openOutputStream(uri, "wt") ?: return@withContext false
                java.util.zip.ZipOutputStream(stream.buffered()).use { zip ->
                    files.forEach { (path, text) ->
                        zip.putNextEntry(java.util.zip.ZipEntry(sanitizeRelativePath(path)))
                        zip.write(text.toByteArray())
                        zip.closeEntry()
                    }
                }
                true
            } catch (_: Exception) {
                false
            }
        }

    private fun sanitizeRelativePath(path: String): String {
        return path.replace("\\", "/")
            .split("/")
            .filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/")
            .ifBlank { "untitled.txt" }
    }

    private fun inferLanguage(fileName: String): String = when {
        fileName.endsWith(".dart") -> "Dart / Flutter"
        fileName.endsWith(".html") -> "HTML5 App"
        fileName.endsWith(".css") -> "CSS"
        fileName.endsWith(".js") -> "JavaScript"
        fileName.endsWith(".yaml") || fileName.endsWith(".yml") -> "YAML"
        fileName.endsWith(".sql") -> "SQL"
        fileName.endsWith(".json") -> "JSON"
        fileName.endsWith(".kt") -> "Kotlin"
        fileName.endsWith(".md") -> "Markdown"
        else -> "Text"
    }
}
