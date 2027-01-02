package com.example.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted portable backup and restore.
 *
 * Container format (single file, portable across devices):
 *   magic "PFBK1" | saltLen(1) | salt | nonceLen(1) | nonce | AES-256-GCM(zip bytes)
 *
 * The zip holds a manifest.json (version, creation time, per-entry sha256) plus one
 * entry per project: project.json (blueprint + metadata, no secrets) and the project
 * files. Encryption key is derived from a user passphrase with PBKDF2 — the backup
 * never depends on the originating device, and nothing inside it is plaintext.
 *
 * Restore never overwrites existing projects: every restored project is inserted as
 * a new project row. Vault secrets, model files and user data records are excluded
 * by design — a backup is portable structure, not a clone of private data.
 */
private const val LEGACY_ENTRY_CAP_BYTES = 16L * 1024 * 1024 // documented per-entry cap for legacy backup materialization

class PortableBackupManager(private val context: Context) {

    data class BackupEntry(
        val name: String,
        val description: String,
        val blueprintJson: String,
        val targetStack: String,
        val files: Map<String, String>,
        // Round-10 P0-01: byte-exact workspace content for legacy in-memory entries.
        // The text map above is retained for metadata compatibility; restoration MUST
        // prefer this byte-exact representation whenever present — UTF-8 transcoding of
        // arbitrary binary content is irreversible corruption.
        val filesBytes: Map<String, ByteArray>? = null,
        // v2: exact backup-format JSON (schema + every row with original ids/types).
        val recordsJson: String? = null,
        // v2: [{"table","rowCount"}] inventory used for post-restore verification.
        val recordInventoryJson: String? = null,
        // v1 legacy backups: per-table rows-only JSON without schema. Never assumed
        // to be complete — restoration reports their limits honestly.
        val legacyRecords: Map<String, String> = emptyMap(),
        val isLegacyFormat: Boolean = false,
        // Build-time streaming hook: when present, record rows are written directly
        // into the ZIP entry through this callback (which returns the inventory JSON)
        // instead of ever materializing the complete records document in memory.
        val recordsWriter: ((java.io.Writer) -> String?)? = null,
        // Bounded-memory build hook: when present, workspace file bytes are streamed
        // directly from this directory into the archive in chunks — the workspace is
        // never assembled as an in-memory map (P1-08).
        val workspaceRoot: java.io.File? = null,
        // Bounded-memory parse hooks: populated by the streaming parser instead of the
        // in-memory fields. The records document and workspace file bytes stay on disk
        // in the extraction staging area; restoration streams them from there.
        val recordsJsonFile: java.io.File? = null,
        val workspaceFilesDir: java.io.File? = null,
        val workspaceFilePaths: List<String> = emptyList(),
        // P1-02: durable proposal destination metadata travels with the backup as an
        // explicit typed payload — filenames alone are ambiguous (a legitimate original
        // filename may itself end in .generated-N).
        val proposalIntentsJson: String? = null
    ) {
        /** Workspace file content regardless of backing (memory map or extraction staging). */
        fun workspaceFileContent(path: String): String? =
            if (workspaceFilesDir != null) {
                java.io.File(workspaceFilesDir, path).takeIf { it.isFile }?.readText()
            } else files[path]
    }

    enum class BackupResultCode {
        SUCCESS, CANCELLED, NO_PROJECTS, READ_FAILED, WRITE_FAILED,
        INSUFFICIENT_STORAGE, UNSUPPORTED_SCHEMA, VERIFICATION_FAILED,
        INVALID_BACKUP, WRONG_PASSPHRASE, RECOVERY_REQUIRED
    }

    data class RestoreReport(
        val restoredProjects: Int,
        val skippedEntries: Int,
        val errors: List<String>,
        /** Post-activation cleanup gaps or incomplete rollbacks — the projects are in a
         *  durable, recoverable state, but the user should know cleanup is pending. */
        val cleanupWarnings: List<String> = emptyList()
    )

    private val random = SecureRandom()

    private fun utf8PasswordBytes(passphrase: CharArray): ByteArray {
        // PBKDF2 password bytes are UTF-8. Encode directly so the immutable String
        // implementation does not retain a second unwipable copy of the passphrase.
        // Three bytes per UTF-16 unit is enough even for a supplementary pair (four
        // output bytes from two units). Isolated surrogates use U+FFFD, matching the
        // replacement behavior of normal UTF-8 string encoding.
        val encoded = ByteArray(passphrase.size * 3)
        var position = 0
        var index = 0
        while (index < passphrase.size) {
            val first = passphrase[index]
            var codePoint = first.code
            if (first in '\uD800'..'\uDBFF') {
                val nextIndex = index + 1
                if (nextIndex < passphrase.size && passphrase[nextIndex] in '\uDC00'..'\uDFFF') {
                    codePoint = 0x10000 + ((first.code - 0xD800) shl 10) + (passphrase[nextIndex].code - 0xDC00)
                    index = nextIndex
                } else {
                    codePoint = 0xFFFD
                }
            } else if (first in '\uDC00'..'\uDFFF') {
                codePoint = 0xFFFD
            }
            when {
                codePoint < 0x80 -> {
                    encoded[position++] = codePoint.toByte()
                }
                codePoint < 0x800 -> {
                    encoded[position++] = (0xC0 or (codePoint shr 6)).toByte()
                    encoded[position++] = (0x80 or (codePoint and 0x3F)).toByte()
                }
                codePoint < 0x10000 -> {
                    encoded[position++] = (0xE0 or (codePoint shr 12)).toByte()
                    encoded[position++] = (0x80 or ((codePoint shr 6) and 0x3F)).toByte()
                    encoded[position++] = (0x80 or (codePoint and 0x3F)).toByte()
                }
                else -> {
                    encoded[position++] = (0xF0 or (codePoint shr 18)).toByte()
                    encoded[position++] = (0x80 or ((codePoint shr 12) and 0x3F)).toByte()
                    encoded[position++] = (0x80 or ((codePoint shr 6) and 0x3F)).toByte()
                    encoded[position++] = (0x80 or (codePoint and 0x3F)).toByte()
                }
            }
            index++
        }
        return encoded.copyOf(position)
    }

    private fun pbkdf2HmacSha256Block(passwordBytes: ByteArray, salt: ByteArray, iterations: Int): ByteArray {
        // Standard PBKDF2-HMAC-SHA256 for the single 32-byte output block needed by
        // AES-256. The vetted platform HMAC primitive performs the cryptographic
        // primitive operations; this loop is the standard block construction and keeps
        // only a few fixed-size buffers so backup export does not allocate once per
        // iteration or add a broad cryptographic provider dependency.
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        // HMAC pads keys shorter than its 64-byte block with zero bytes. A zero-length
        // password is therefore exactly equivalent to a 64-byte zero key, which also
        // avoids the JCA SecretKeySpec empty-key rejection.
        val hmacKey = if (passwordBytes.isEmpty()) ByteArray(64) else passwordBytes
        mac.init(SecretKeySpec(hmacKey, "HmacSHA256"))
        val firstInput = ByteArray(salt.size + 4)
        salt.copyInto(firstInput)
        firstInput[firstInput.lastIndex] = 1 // block index 1, big-endian 32-bit
        var current = ByteArray(32)
        var next = ByteArray(32)
        val derived = ByteArray(32)
        try {
            mac.update(firstInput)
            mac.doFinal(current, 0)
            current.copyInto(derived)
            repeat(iterations - 1) {
                mac.update(current)
                mac.doFinal(next, 0)
                for (index in derived.indices) {
                    derived[index] = (derived[index].toInt() xor next[index].toInt()).toByte()
                }
                val swap = current
                current = next
                next = swap
            }
            return derived.copyOf()
        } finally {
            java.util.Arrays.fill(firstInput, 0)
            java.util.Arrays.fill(current, 0)
            java.util.Arrays.fill(next, 0)
            java.util.Arrays.fill(derived, 0)
            if (hmacKey !== passwordBytes) java.util.Arrays.fill(hmacKey, 0)
        }
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val passwordBytes = utf8PasswordBytes(passphrase)
        var derived: ByteArray? = null
        try {
            derived = pbkdf2HmacSha256Block(passwordBytes, salt, 120_000)
            // SecretKeySpec copies the key bytes it retains, so the temporary derived
            // block can always be wiped under production control.
            return SecretKeySpec(derived, "AES")
        } finally {
            java.util.Arrays.fill(passwordBytes, 0)
            derived?.let { java.util.Arrays.fill(it, 0) }
        }
    }

    fun encrypt(passphrase: CharArray, plaintext: ByteArray): ByteArray {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, nonce))
        val ciphertext = cipher.doFinal(plaintext)
        val out = ByteArrayOutputStream()
        out.write("PFBK1".toByteArray())
        out.write(salt.size)
        out.write(salt)
        out.write(nonce.size)
        out.write(nonce)
        out.write(ciphertext)
        return out.toByteArray()
    }

    fun decrypt(passphrase: CharArray, container: ByteArray): ByteArray {
        require(container.size > 5 && container.copyOfRange(0, 5).contentEquals("PFBK1".toByteArray())) {
            "Not a PocketForge backup file"
        }
        var pos = 5
        val saltLen = container[pos].toInt() and 0xFF; pos++
        val salt = container.copyOfRange(pos, pos + saltLen); pos += saltLen
        val nonceLen = container[pos].toInt() and 0xFF; pos++
        val nonce = container.copyOfRange(pos, pos + nonceLen); pos += nonceLen
        val ciphertext = container.copyOfRange(pos, container.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, nonce))
        return cipher.doFinal(ciphertext) // throws AEADBadTagException on wrong passphrase or corruption
    }

    /** Streaming encryption: plaintext flows through in chunks — peak memory is
     * bounded by chunk size, never by total backup size. */
    private fun encryptionStream(passphrase: CharArray, out: java.io.OutputStream): java.io.OutputStream {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, nonce))
        out.write("PFBK1".toByteArray())
        out.write(salt.size)
        out.write(salt)
        out.write(nonce.size)
        out.write(nonce)
        return object : java.io.FilterOutputStream(out) {
            // AES/GCM ciphertext length never exceeds plaintext plus authentication
            // state handled at finalization. Reusing one output buffer avoids allocating
            // a new byte array for every compressed archive chunk streamed through here.
            private val cipherBuffer = ByteArray(64 * 1024 + 32)
            private val singleByte = ByteArray(1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var offset = off
                var remaining = len
                while (remaining > 0) {
                    val chunk = minOf(remaining, cipherBuffer.size - 32)
                    val produced = cipher.update(b, offset, chunk, cipherBuffer)
                    out.write(cipherBuffer, 0, produced)
                    offset += chunk
                    remaining -= chunk
                }
            }
            override fun write(b: Int) {
                singleByte[0] = b.toByte()
                write(singleByte, 0, 1)
            }
            override fun close() {
                cipher.doFinal()?.let { out.write(it) }
                out.flush()
            }
        }
    }

    /** Streaming decryption to a caller-provided sink; verifies the GCM tag at the end. */
    private fun decryptToStream(passphrase: CharArray, container: java.io.InputStream, sink: java.io.OutputStream) {
        val magic = ByteArray(5)
        if (container.read(magic) != 5 || !magic.contentEquals("PFBK1".toByteArray())) {
            throw IllegalArgumentException("Not a PocketForge backup file")
        }
        val saltLen = container.read()
        val salt = ByteArray(saltLen).also { buf ->
            var off = 0
            while (off < saltLen) {
                val n = container.read(buf, off, saltLen - off)
                if (n < 0) throw IllegalArgumentException("Truncated backup header")
                off += n
            }
        }
        val nonceLen = container.read()
        val nonce = ByteArray(nonceLen).also { buf ->
            var off = 0
            while (off < nonceLen) {
                val n = container.read(buf, off, nonceLen - off)
                if (n < 0) throw IllegalArgumentException("Truncated backup header")
                off += n
            }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(passphrase, salt), GCMParameterSpec(128, nonce))
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = container.read(buf)
            if (n < 0) break
            cipher.update(buf, 0, n)?.let { sink.write(it) }
        }
        cipher.doFinal()?.let { sink.write(it) } // throws AEADBadTagException on wrong passphrase or corruption
        sink.flush()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * Build the encrypted backup container for the given projects (in-memory wrapper —
     * retained for small test fixtures; production export uses the streaming variant).
     */
    fun buildBackup(passphrase: CharArray, entries: List<BackupEntry>): ByteArray {
        val out = ByteArrayOutputStream()
        buildBackupStreaming(passphrase, entries, out)
        return out.toByteArray()
    }

    /**
     * Streaming backup build, format v3 (P0/P1 corrective audit).
     *
     * Memory: the ZIP is written directly into the streaming cipher — plaintext and
     * ciphertext of the complete backup are never resident at once. Records stream
     * row-by-row through `recordsWriter` straight into the archive. Peak memory is
     * bounded by the workspace file contents of the entries plus one chunk, NOT by
     * total backup size or record count.
     *
     * Archive layout v3 — typed, collision-proof identities. User workspace files live
     * under workspace/ verbatim; internal payloads under db/ and meta/. A user file
     * named records.json, project.json, manifest.json or a records/ directory can never
     * be mistaken for an internal payload because categories and canonical archive
     * paths are distinct by construction.
     */
    fun buildBackupStreaming(passphrase: CharArray, entries: List<BackupEntry>, out: java.io.OutputStream) {
        val cipherOut = encryptionStream(passphrase, out)
        val allLegacy = entries.isNotEmpty() && entries.all { it.isLegacyFormat }
        val manifest = JSONObject()
        manifest.put("backupVersion", if (allLegacy) 1 else 3)
        if (!allLegacy) {
            manifest.put("capabilities", org.json.JSONArray().apply {
                put("exact_rows")
                put("schema_preservation")
                put("original_ids")
                put("typed_values")
                put("typed_entries")
            })
        }
        manifest.put("createdAt", System.currentTimeMillis())
        manifest.put("projectCount", entries.size)
        val entriesArr = JSONArray()
        ZipOutputStream(java.io.BufferedOutputStream(cipherOut, 64 * 1024)).use { zip ->
            entries.forEachIndexed { index, entry ->
                val base = "project_$index"
                val itemsArr = JSONArray()
                fun addBytes(category: String, archivePath: String, data: ByteArray, workspacePath: String?, required: Boolean) {
                    zip.putNextEntry(ZipEntry(archivePath))
                    zip.write(data)
                    zip.closeEntry()
                    itemsArr.put(JSONObject().apply {
                        put("category", category)
                        put("archivePath", archivePath)
                        workspacePath?.let { put("workspacePath", it) }
                        put("sha256", sha256(data))
                        put("length", data.size)
                        put("required", required)
                    })
                }
                if (entry.isLegacyFormat) {
                    // v1-compatible layout retained for legacy round trips.
                    val projectJson = JSONObject().apply {
                        put("name", entry.name)
                        put("description", entry.description)
                        put("blueprintJson", entry.blueprintJson)
                        put("targetStack", entry.targetStack)
                    }.toString(2)
                    zip.putNextEntry(ZipEntry("$base/project.json"))
                    zip.write(projectJson.toByteArray())
                    zip.closeEntry()
                    val filesArr = JSONArray()
                    entry.files.forEach { (path, content) ->
                        val data = content.toByteArray()
                        zip.putNextEntry(ZipEntry("$base/files/$path"))
                        zip.write(data)
                        zip.closeEntry()
                        filesArr.put(JSONObject().apply {
                            put("path", path)
                            put("sha256", sha256(data))
                        })
                    }
                    entry.legacyRecords.forEach { (table, json) ->
                        val data = json.toByteArray()
                        zip.putNextEntry(ZipEntry("$base/records/$table.json"))
                        zip.write(data)
                        zip.closeEntry()
                        filesArr.put(JSONObject().apply {
                            put("path", "records/$table.json")
                            put("sha256", sha256(data))
                        })
                    }
                    entriesArr.put(JSONObject().apply {
                        put("name", entry.name)
                        put("files", filesArr)
                    })
                } else {
                    val projectJson = JSONObject().apply {
                        put("name", entry.name)
                        put("description", entry.description)
                        put("blueprintJson", entry.blueprintJson)
                        put("targetStack", entry.targetStack)
                    }.toString(2)
                    addBytes("project_metadata", "$base/meta/project.json", projectJson.toByteArray(), null, true)
                    if (entry.proposalIntentsJson != null) {
                        addBytes("proposal_intents", "$base/meta/proposal-intents.json", entry.proposalIntentsJson.toByteArray(), null, false)
                    }
                    if (entry.workspaceRoot != null) {
                        // Streamed workspace: enumerate on disk, copy in 64 KiB chunks,
                        // hash while writing. Peak memory per file is one chunk.
                        entry.workspaceRoot.walkTopDown().filter { it.isFile }.forEach { f ->
                            val path = f.relativeTo(entry.workspaceRoot).invariantSeparatorsPath
                            val category = if (path.startsWith("proposals/")) "proposal_file" else "workspace_file"
                            val digest = MessageDigest.getInstance("SHA-256")
                            var length = 0L
                            zip.putNextEntry(ZipEntry("$base/workspace/$path"))
                            f.inputStream().use { input ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    zip.write(buf, 0, n)
                                    digest.update(buf, 0, n)
                                    length += n
                                }
                            }
                            zip.closeEntry()
                            itemsArr.put(JSONObject().apply {
                                put("category", category)
                                put("archivePath", "$base/workspace/$path")
                                put("workspacePath", path)
                                put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
                                put("length", length)
                                put("required", true)
                            })
                        }
                    } else {
                        entry.files.forEach { (path, content) ->
                            val category = if (path.startsWith("proposals/")) "proposal_file" else "workspace_file"
                            addBytes(category, "$base/workspace/$path", content.toByteArray(), path, true)
                        }
                    }
                    // Records: streamed row-by-row directly into the archive entry when a
                    // writer is present — never assembled as one in-memory document.
                    var inventoryJson = entry.recordInventoryJson
                    if (entry.recordsWriter != null) {
                        val digest = MessageDigest.getInstance("SHA-256")
                        var length = 0L
                        zip.putNextEntry(ZipEntry("$base/db/records.json"))
                        val digestOut = java.security.DigestOutputStream(zipNonClosing(zip), digest)
                        val counting = object : java.io.FilterOutputStream(digestOut) {
                            override fun write(b: ByteArray, off: Int, len: Int) {
                                length += len
                                digestOut.write(b, off, len)
                            }
                            override fun write(b: Int) {
                                length += 1
                                digestOut.write(b)
                            }
                        }
                        // JsonWriter emits many small fragments. Buffering plaintext before the
                        // compression/encryption pipeline avoids per-fragment stream overhead while
                        // preserving one-pass streaming behavior; rows are never materialized together.
                        val writer = com.example.data.local.UserSqlEngine.Utf8BackupWriter(counting)
                        val producedInventory = entry.recordsWriter.invoke(writer)
                        writer.flush()
                        zip.closeEntry()
                        if (producedInventory != null) inventoryJson = producedInventory
                        itemsArr.put(JSONObject().apply {
                            put("category", "database_records")
                            put("archivePath", "$base/db/records.json")
                            put("sha256", digest.digest().joinToString("") { "%02x".format(it) })
                            put("length", length)
                            put("required", false)
                        })
                    } else {
                        entry.recordsJson?.let { recordsJson ->
                            addBytes("database_records", "$base/db/records.json", recordsJson.toByteArray(), null, false)
                        }
                    }
                    inventoryJson?.let { inv ->
                        addBytes("database_inventory", "$base/db/inventory.json", inv.toByteArray(), null, false)
                    }
                    entriesArr.put(JSONObject().apply {
                        put("name", entry.name)
                        put("index", index)
                        put("items", itemsArr)
                    })
                }
            }
            manifest.put("entries", entriesArr)
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
        }
        // ZipOutputStream.use has closed the chain, finalizing the cipher (GCM tag).
    }

    /** ZipOutputStream.closeEntry() does not close the underlying stream, but
     * DigestOutputStream/FilterOutputStream wrappers must not close the zip itself. */
    private fun zipNonClosing(zip: ZipOutputStream): java.io.OutputStream =
        object : java.io.FilterOutputStream(zip) {
            override fun close() { flush() }
            override fun write(b: ByteArray, off: Int, len: Int) { zip.write(b, off, len) }
        }

    data class ParsedBackup(
        val entries: List<BackupEntry>,
        val checksumErrors: List<String>,
        /** Temp extraction staging dir for file-backed entries — deleted by cleanup(). */
        val extractionDir: java.io.File? = null
    ) {
        fun cleanup() {
            extractionDir?.deleteRecursively()
        }
    }

    /** Sweep interrupted restoration staging older than one hour (crash leftovers).
     *  Covers both the extraction directories and the decrypted temporary ZIP files.
     *  The one-hour age guard ensures cleanup can never remove an artifact belonging
     *  to an active import or restoration operation. */
    fun sweepStaleExtractions() {
        val cutoff = System.currentTimeMillis() - 3600_000L
        context.cacheDir.listFiles { f -> f.isDirectory && f.name.startsWith("pf-extract-") }
            ?.filter { it.lastModified() < cutoff }
            ?.forEach { it.deleteRecursively() }
        context.cacheDir.listFiles { f -> f.isFile && f.name.startsWith("pf-restore") && f.name.endsWith(".zip") }
            ?.filter { it.lastModified() < cutoff }
            ?.forEach { it.delete() }
    }

    /**
     * Streaming parse: the container decrypts chunk-by-chunk to a temporary file —
     * the plaintext of the whole backup is never resident in memory. The temp file
     * is always deleted. Falls back to the in-memory path for small direct inputs.
     */
    fun parseBackupStreaming(passphrase: CharArray, containerStream: java.io.InputStream): ParsedBackup {
        sweepStaleExtractions()
        val tmp = File.createTempFile("pf-restore", ".zip", context.cacheDir)
        val extractDir = File(context.cacheDir, "pf-extract-" + System.nanoTime())
        extractDir.mkdirs()
        try {
            tmp.outputStream().use { sink -> decryptToStream(passphrase, containerStream, sink) }
            // Extraction pass: every archive entry streams to disk in 64 KiB chunks —
            // peak memory is one chunk regardless of archive size.
            ZipInputStream(tmp.inputStream().buffered(64 * 1024)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val target = File(extractDir, entry.name)
                        target.parentFile?.mkdirs()
                        target.outputStream().buffered(64 * 1024).use { sink ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                sink.write(buf, 0, n)
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            val manifestFile = File(extractDir, "manifest.json")
            if (!manifestFile.isFile) throw IllegalArgumentException("Backup has no manifest")
            val manifest = JSONObject(manifestFile.readText())
            val backupVersion = manifest.optInt("backupVersion")
            require(backupVersion in 1..3) { "Unsupported backup version $backupVersion" }
            if (backupVersion == 3) return parseV3Streaming(extractDir, manifest)
            // Legacy v1/v2 backups: small-format parse retained for compatibility.
            // Their records are capped per-table rows-only (v1) or single-document
            // exact rows (v2) — they are read file-by-file, never the whole archive.
            val files = mutableMapOf<String, ByteArray>()
            extractDir.walkTopDown().filter { it.isFile }.forEach { f ->
                // Documented resource limit for legacy materialization: legacy formats
                // predate large-dataset support, so a legitimate entry never exceeds
                // this cap. An oversized entry is rejected explicitly rather than
                // triggering uncontrolled memory growth or silent truncation.
                if (f.length() > LEGACY_ENTRY_CAP_BYTES) {
                    throw IllegalArgumentException(
                        "Legacy backup entry '${f.name}' exceeds the supported legacy size limit " +
                            "(${f.length() / (1024 * 1024)} MB > ${LEGACY_ENTRY_CAP_BYTES / (1024 * 1024)} MB). " +
                            "The backup is not imported — nothing was changed."
                    )
                }
                files[f.relativeTo(extractDir).invariantSeparatorsPath] = f.readBytes()
            }
            val parsed = parseZipFiles(files)
            return ParsedBackup(parsed.entries, parsed.checksumErrors, extractDir)
        } catch (e: Exception) {
            extractDir.deleteRecursively()
            throw e
        } finally {
            tmp.delete()
        }
    }

    /**
     * File-backed v3 parse: workspace payloads and records documents stay on disk in
     * the extraction area; only small metadata documents are materialized. Checksums
     * are verified by streaming each file in chunks. Memory is bounded regardless of
     * backup size (P1-08).
     */
    private fun parseV3Streaming(extractDir: File, manifest: JSONObject): ParsedBackup {
        val checksumErrors = mutableListOf<String>()
        val entriesArr = manifest.getJSONArray("entries")
        val declaredCount = manifest.optInt("projectCount", entriesArr.length())
        if (entriesArr.length() != declaredCount) {
            checksumErrors.add("manifest declares $declaredCount projects but lists ${entriesArr.length()}")
        }
        val entries = mutableListOf<BackupEntry>()
        val seenArchivePaths = mutableSetOf<String>()
        for (i in 0 until entriesArr.length()) {
            val e = entriesArr.getJSONObject(i)
            val items = e.optJSONArray("items")
            if (items == null) {
                checksumErrors.add("project entry $i has no typed items")
                continue
            }
            var projectJson: JSONObject? = null
            var proposalIntents: String? = null
            var recordsJsonFile: File? = null
            var inventoryJson: String? = null
            val workspacePaths = mutableListOf<String>()
            val workspaceRoot = File(extractDir, "project_$i/workspace")
            for (j in 0 until items.length()) {
                val item = items.getJSONObject(j)
                val archivePath = item.getString("archivePath")
                if (!seenArchivePaths.add(archivePath)) {
                    checksumErrors.add("duplicate archive path in manifest: $archivePath")
                    continue
                }
                val dataFile = File(extractDir, archivePath)
                if (!dataFile.isFile) {
                    if (item.optBoolean("required", false)) {
                        checksumErrors.add("$archivePath (required but missing)")
                    }
                    continue
                }
                // Streamed checksum + length verification — the file is never loaded whole.
                val digest = MessageDigest.getInstance("SHA-256")
                var length = 0L
                dataFile.inputStream().buffered(64 * 1024).use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                        length += n
                    }
                }
                val hex = digest.digest().joinToString("") { "%02x".format(it) }
                if (hex != item.getString("sha256")) {
                    checksumErrors.add("$archivePath (checksum mismatch)")
                    continue
                }
                if (item.optLong("length", length) != length) {
                    checksumErrors.add("$archivePath (length mismatch)")
                    continue
                }
                when (item.getString("category")) {
                    // Small metadata documents only — bounded by format, a few KB.
                    "project_metadata" -> projectJson = JSONObject(dataFile.readText())
                    "workspace_file", "proposal_file" -> {
                        val wp = item.optString("workspacePath", "")
                        if (wp.isBlank()) checksumErrors.add("$archivePath missing workspace path")
                        else workspacePaths.add(wp)
                    }
                    "database_records" -> recordsJsonFile = dataFile
                    "database_inventory" -> inventoryJson = dataFile.readText()
                    "proposal_intents" -> proposalIntents = dataFile.readText()
                }
            }
            if (projectJson == null) {
                checksumErrors.add("project entry $i missing required metadata")
                continue
            }
            entries.add(
                BackupEntry(
                    name = projectJson!!.getString("name"),
                    description = projectJson!!.optString("description", ""),
                    blueprintJson = projectJson!!.optString("blueprintJson", "{}"),
                    targetStack = projectJson!!.optString("targetStack", "Flutter"),
                    files = emptyMap(),
                    recordInventoryJson = inventoryJson,
                    recordsJsonFile = recordsJsonFile,
                    workspaceFilesDir = if (workspacePaths.isNotEmpty()) workspaceRoot else null,
                    workspaceFilePaths = workspacePaths,
                    proposalIntentsJson = proposalIntents
                )
            )
        }
        if (entries.size != declaredCount) {
            checksumErrors.add("expected $declaredCount restorable projects, found ${entries.size}")
        }
        return ParsedBackup(entries, checksumErrors, extractDir)
    }

    /** Decrypt and validate a backup container. Throws on wrong passphrase/corruption. */
    fun parseBackup(passphrase: CharArray, container: ByteArray): ParsedBackup {
        sweepStaleExtractions()
        val zipBytes = decrypt(passphrase, container)
        // v3 archives are extracted to disk and parsed through the streaming file-backed
        // path: workspace content is arbitrary user data including binary, and the
        // in-memory text channel corrupts it while verification compares the same broken
        // representation — hiding the loss (P0-05). The container itself is already in
        // memory by contract of this API; bounded-memory callers use parseBackupStreaming.
        val extractDir = File(context.cacheDir, "pf-extract-" + System.nanoTime())
        extractDir.mkdirs()
        try {
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val target = File(extractDir, entry.name)
                        target.parentFile?.mkdirs()
                        target.outputStream().buffered(64 * 1024).use { sink ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                sink.write(buf, 0, n)
                            }
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
            val manifestFile = File(extractDir, "manifest.json")
            if (!manifestFile.isFile) throw IllegalArgumentException("Backup has no manifest")
            val manifest = JSONObject(manifestFile.readText())
            val backupVersion = manifest.optInt("backupVersion")
            require(backupVersion in 1..3) { "Unsupported backup version $backupVersion" }
            if (backupVersion == 3) return parseV3Streaming(extractDir, manifest)
            val files = mutableMapOf<String, ByteArray>()
            extractDir.walkTopDown().filter { it.isFile }.forEach { f ->
                if (f.length() > LEGACY_ENTRY_CAP_BYTES) {
                    throw IllegalArgumentException(
                        "Legacy backup entry '${f.name}' exceeds the supported legacy size limit. " +
                            "The backup is not imported — nothing was changed."
                    )
                }
                files[f.relativeTo(extractDir).invariantSeparatorsPath] = f.readBytes()
            }
            val parsed = parseZipFiles(files)
            return ParsedBackup(parsed.entries, parsed.checksumErrors, extractDir)
        } catch (e: Exception) {
            extractDir.deleteRecursively()
            throw e
        }
    }

    private fun parseZipFiles(files: Map<String, ByteArray>): ParsedBackup {
        val manifestText = files["manifest.json"]?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("Backup has no manifest")
        val manifest = JSONObject(manifestText)
        val backupVersion = manifest.optInt("backupVersion")
        require(backupVersion in 1..3) { "Unsupported backup version $backupVersion" }
        if (backupVersion == 3) return parseV3(files, manifest)

        val checksumErrors = mutableListOf<String>()
        val checksums = mutableMapOf<Pair<Int, String>, String>()
        val entriesArr = manifest.getJSONArray("entries")
        for (i in 0 until entriesArr.length()) {
            val e = entriesArr.getJSONObject(i)
            val filesArr = e.optJSONArray("files") ?: continue
            for (j in 0 until filesArr.length()) {
                val f = filesArr.getJSONObject(j)
                checksums[i to f.getString("path")] = f.getString("sha256")
            }
        }

        val entries = mutableListOf<BackupEntry>()
        var index = 0
        while (true) {
            val projectText = files["project_$index/project.json"]?.toString(Charsets.UTF_8) ?: break
            val projectJson = JSONObject(projectText)
            val projectFiles = mutableMapOf<String, String>()
            // Round-10 P0-01: byte-exact workspace content is the authoritative restoration
            // representation — arbitrary binary content can never survive UTF-8 transcoding.
            val projectFilesBytes = mutableMapOf<String, ByteArray>()
            val prefix = "project_$index/files/"
            files.filterKeys { it.startsWith(prefix) }.forEach { (key, data) ->
                val rel = key.removePrefix(prefix)
                val expected = checksums[index to rel]
                if (expected != null && sha256(data) != expected) {
                    checksumErrors.add("$rel (checksum mismatch)")
                } else {
                    projectFilesBytes[rel] = data
                    // The text map is retained lossily only for legacy metadata inspection;
                    // restoration never consumes it when bytes are available.
                    projectFiles[rel] = data.toString(Charsets.UTF_8)
                }
            }
            // v2: single exact records.json; v1 legacy: per-table records/<table>.json
            var recordsJson: String? = null
            files["project_$index/records.json"]?.let { data ->
                val expected = checksums[index to "records.json"]
                if (expected != null && sha256(data) != expected) {
                    checksumErrors.add("records.json (checksum mismatch)")
                } else {
                    recordsJson = data.toString(Charsets.UTF_8)
                }
            }
            val inventoryJson = files["project_$index/record_inventory.json"]?.toString(Charsets.UTF_8)
            val recordPrefix = "project_$index/records/"
            val projectRecords = mutableMapOf<String, String>()
            files.filterKeys { it.startsWith(recordPrefix) }.forEach { (key, data) ->
                val rel = key.removePrefix(recordPrefix).removeSuffix(".json")
                val expected = checksums[index to "records/$rel.json"]
                if (expected != null && sha256(data) != expected) {
                    checksumErrors.add("records/$rel.json (checksum mismatch)")
                } else {
                    projectRecords[rel] = data.toString(Charsets.UTF_8)
                }
            }
            // Missing-file detection: everything declared in the manifest must be present.
            checksums.filter { it.key.first == index }.forEach { (key, _) ->
                val path = key.second
                val present = when {
                    path == "records.json" -> recordsJson != null
                    path.startsWith("records/") ->
                        projectRecords.containsKey(path.removePrefix("records/").removeSuffix(".json"))
                    else -> projectFiles.containsKey(path)
                }
                if (!present) checksumErrors.add("$path (declared in manifest but missing)")
            }
            entries.add(
                BackupEntry(
                    name = projectJson.getString("name"),
                    description = projectJson.optString("description", ""),
                    blueprintJson = projectJson.optString("blueprintJson", "{}"),
                    targetStack = projectJson.optString("targetStack", "Flutter"),
                    files = projectFiles,
                    filesBytes = projectFilesBytes,
                    recordsJson = recordsJson,
                    recordInventoryJson = inventoryJson,
                    legacyRecords = projectRecords,
                    isLegacyFormat = backupVersion == 1
                )
            )
            index++
        }
        return ParsedBackup(entries, checksumErrors)
    }

    /** v3 parse: typed items keyed by canonical archive path — collisions impossible. */
    private fun parseV3(files: Map<String, ByteArray>, manifest: JSONObject): ParsedBackup {
        val checksumErrors = mutableListOf<String>()
        val entriesArr = manifest.getJSONArray("entries")
        val declaredCount = manifest.optInt("projectCount", entriesArr.length())
        if (entriesArr.length() != declaredCount) {
            checksumErrors.add("manifest declares $declaredCount projects but lists ${entriesArr.length()}")
        }
        val entries = mutableListOf<BackupEntry>()
        val seenArchivePaths = mutableSetOf<String>()
        for (i in 0 until entriesArr.length()) {
            val e = entriesArr.getJSONObject(i)
            val items = e.optJSONArray("items")
            if (items == null) {
                checksumErrors.add("project entry $i has no typed items")
                continue
            }
            val projectFiles = mutableMapOf<String, String>()
            var projectJson: JSONObject? = null
            var recordsJson: String? = null
            var inventoryJson: String? = null
            for (j in 0 until items.length()) {
                val item = items.getJSONObject(j)
                val archivePath = item.getString("archivePath")
                if (!seenArchivePaths.add(archivePath)) {
                    checksumErrors.add("duplicate archive path in manifest: $archivePath")
                    continue
                }
                val data = files[archivePath]
                if (data == null) {
                    if (item.optBoolean("required", false)) {
                        checksumErrors.add("$archivePath (required but missing)")
                    }
                    continue
                }
                if (sha256(data) != item.getString("sha256")) {
                    checksumErrors.add("$archivePath (checksum mismatch)")
                    continue
                }
                if (item.optLong("length", data.size.toLong()) != data.size.toLong()) {
                    checksumErrors.add("$archivePath (length mismatch)")
                    continue
                }
                when (item.getString("category")) {
                    "project_metadata" -> projectJson = JSONObject(data.toString(Charsets.UTF_8))
                    "workspace_file", "proposal_file" -> {
                        val wp = item.optString("workspacePath", "")
                        if (wp.isBlank()) checksumErrors.add("$archivePath missing workspace path")
                        else projectFiles[wp] = data.toString(Charsets.UTF_8)
                    }
                    "database_records" -> recordsJson = data.toString(Charsets.UTF_8)
                    "database_inventory" -> inventoryJson = data.toString(Charsets.UTF_8)
                }
            }
            if (projectJson == null) {
                checksumErrors.add("project entry $i missing required metadata")
                continue
            }
            entries.add(
                BackupEntry(
                    name = projectJson!!.getString("name"),
                    description = projectJson!!.optString("description", ""),
                    blueprintJson = projectJson!!.optString("blueprintJson", "{}"),
                    targetStack = projectJson!!.optString("targetStack", "Flutter"),
                    files = projectFiles,
                    recordsJson = recordsJson,
                    recordInventoryJson = inventoryJson
                )
            )
        }
        if (entries.size != declaredCount) {
            checksumErrors.add("expected $declaredCount restorable projects, found ${entries.size}")
        }
        return ParsedBackup(entries, checksumErrors)
    }
}
