package com.example.data.local

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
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
class PortableBackupManager(private val context: Context) {

    data class BackupEntry(
        val name: String,
        val description: String,
        val blueprintJson: String,
        val targetStack: String,
        val files: Map<String, String>,
        // v2: exact backup-format JSON (schema + every row with original ids/types).
        val recordsJson: String? = null,
        // v2: [{"table","rowCount"}] inventory used for post-restore verification.
        val recordInventoryJson: String? = null,
        // v1 legacy backups: per-table rows-only JSON without schema. Never assumed
        // to be complete — restoration reports their limits honestly.
        val legacyRecords: Map<String, String> = emptyMap(),
        val isLegacyFormat: Boolean = false
    )

    data class RestoreReport(
        val restoredProjects: Int,
        val skippedEntries: Int,
        val errors: List<String>
    )

    private val random = SecureRandom()

    private fun deriveKey(passphrase: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, 120_000, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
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

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Build the encrypted backup container for the given projects. */
    fun buildBackup(passphrase: CharArray, entries: List<BackupEntry>): ByteArray {
        val zipBytes = ByteArrayOutputStream()
        ZipOutputStream(zipBytes).use { zip ->
            val manifest = JSONObject()
            // Entries explicitly marked legacy round-trip in the v1 rows-only layout
            // so the legacy parse/restore path stays end-to-end testable and honest.
            val allLegacy = entries.isNotEmpty() && entries.all { it.isLegacyFormat }
            manifest.put("backupVersion", if (allLegacy) 1 else 2)
            if (!allLegacy) {
                manifest.put("capabilities", org.json.JSONArray().apply {
                    put("exact_rows")
                    put("schema_preservation")
                    put("original_ids")
                    put("typed_values")
                })
            }
            manifest.put("createdAt", System.currentTimeMillis())
            manifest.put("projectCount", entries.size)
            val entriesArr = JSONArray()
            entries.forEachIndexed { index, entry ->
                val base = "project_$index"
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
                if (entry.isLegacyFormat) {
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
                }
                entry.recordsJson?.let { recordsJson ->
                    val data = recordsJson.toByteArray()
                    zip.putNextEntry(ZipEntry("$base/records.json"))
                    zip.write(data)
                    zip.closeEntry()
                    filesArr.put(JSONObject().apply {
                        put("path", "records.json")
                        put("sha256", sha256(data))
                    })
                }
                entry.recordInventoryJson?.let { inv ->
                    zip.putNextEntry(ZipEntry("$base/record_inventory.json"))
                    zip.write(inv.toByteArray())
                    zip.closeEntry()
                }
                entriesArr.put(JSONObject().apply {
                    put("name", entry.name)
                    put("files", filesArr)
                })
            }
            manifest.put("entries", entriesArr)
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString(2).toByteArray())
            zip.closeEntry()
        }
        return encrypt(passphrase, zipBytes.toByteArray())
    }

    data class ParsedBackup(val entries: List<BackupEntry>, val checksumErrors: List<String>)

    /** Decrypt and validate a backup container. Throws on wrong passphrase/corruption. */
    fun parseBackup(passphrase: CharArray, container: ByteArray): ParsedBackup {
        val zipBytes = decrypt(passphrase, container)
        val files = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) files[entry.name] = zip.readBytes()
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        val manifestText = files["manifest.json"]?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("Backup has no manifest")
        val manifest = JSONObject(manifestText)
        val backupVersion = manifest.optInt("backupVersion")
        require(backupVersion == 1 || backupVersion == 2) { "Unsupported backup version $backupVersion" }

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
            val prefix = "project_$index/files/"
            files.filterKeys { it.startsWith(prefix) }.forEach { (key, data) ->
                val rel = key.removePrefix(prefix)
                val expected = checksums[index to rel]
                if (expected != null && sha256(data) != expected) {
                    checksumErrors.add("$rel (checksum mismatch)")
                } else {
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
}
