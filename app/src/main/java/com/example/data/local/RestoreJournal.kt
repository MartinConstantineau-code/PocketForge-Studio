package com.example.data.local

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Durable restoration lifecycle journal (P0-5).
 *
 * Every restore operation records its state transitions on disk BEFORE mutating
 * anything. If the process dies mid-restore, the next startup finds unfinished
 * entries and finishes the rollback — an interrupted restoration can never present
 * a partial project as a successful import.
 *
 * States: restoring -> committed | rolled_back. Terminal entries are removed
 * immediately; the journal only ever holds in-flight operations.
 */
class RestoreJournal(context: Context) {

    private val file = File(context.noBackupFilesDir, "restore_journal.json")

    data class Entry(val projectId: Long, val name: String, val state: String, val startedAt: Long)

    @Volatile
    private var corrupt = false

    /** True when the journal file exists but could not be parsed — never silently empty. */
    fun isCorrupt(): Boolean = corrupt

    @Synchronized
    fun read(): List<Entry> {
        if (!file.isFile) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            corrupt = false
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(o.getLong("projectId"), o.getString("name"), o.getString("state"), o.getLong("startedAt"))
            }
        } catch (_: Exception) {
            // A corrupted journal is a recovery-required signal, not an empty one: the
            // caller must fall back to database-state inspection for rollback.
            corrupt = true
            emptyList()
        }
    }

    @Synchronized
    fun beginRestore(projectId: Long, name: String) {
        upsert(Entry(projectId, name, "restoring", System.currentTimeMillis()))
    }

    @Synchronized
    fun finish(projectId: Long) {
        val remaining = read().filterNot { it.projectId == projectId }
        writeAll(remaining)
    }

    /** Entries interrupted mid-restore: the project may be partial and must be rolled back. */
    fun interrupted(): List<Entry> = read().filter { it.state == "restoring" }

    private fun upsert(entry: Entry) {
        val all = read().filterNot { it.projectId == entry.projectId } + entry
        writeAll(all)
    }

    private fun writeAll(entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(JSONObject().apply {
                put("projectId", e.projectId)
                put("name", e.name)
                put("state", e.state)
                put("startedAt", e.startedAt)
            })
        }
        val tmp = File(file.parentFile, file.name + ".part")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
