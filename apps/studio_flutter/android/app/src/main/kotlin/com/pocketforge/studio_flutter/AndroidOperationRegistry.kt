package com.pocketforge.studio_flutter

import android.os.SystemClock

private data class NativeOperationRecord(
    var state: NativeOperationState,
    val createdAtMs: Long,
    val sequence: Long,
)

/**
 * Deterministic bounded operation lifecycle for the Android host bridge.
 *
 * Operations are engine-local proof probes, not durable production workloads. Expiration is
 * monotonic-clock based, all state transitions are serialized, terminal retention is bounded,
 * and shutdown expires active work rather than silently losing it.
 */
class AndroidOperationRegistry(
    private val activeTtlMs: Long = 30_000L,
    private val maxActive: Int = 32,
    private val maxRetainedTerminal: Int = 64,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    private val lock = Any()
    private val records = LinkedHashMap<String, NativeOperationRecord>()
    private var nextSequence = 0L
    private var shutdown = false

    private fun validateId(operationId: String) {
        if (operationId.isEmpty() || operationId.toByteArray(Charsets.UTF_8).size > 128) {
            throw FlutterError(
                "invalid_input",
                "Operation id must contain 1..128 UTF-8 bytes.",
                operationId,
            )
        }
    }

    private fun terminal(state: NativeOperationState): Boolean =
        state != NativeOperationState.RUNNING

    private fun pruneTerminalLocked() {
        val terminalEntries = records.entries.filter { terminal(it.value.state) }
        val excess = terminalEntries.size - maxRetainedTerminal
        if (excess <= 0) return
        terminalEntries.sortedBy { it.value.sequence }.take(excess).forEach { records.remove(it.key) }
    }

    private fun expireStaleLocked(): Int {
        val now = clock()
        var expired = 0
        records.values.forEach { record ->
            if (record.state == NativeOperationState.RUNNING && now - record.createdAtMs >= activeTtlMs) {
                record.state = NativeOperationState.EXPIRED
                expired += 1
            }
        }
        if (expired > 0) pruneTerminalLocked()
        return expired
    }

    fun begin(operationId: String): String {
        validateId(operationId)
        synchronized(lock) {
            if (shutdown) {
                throw FlutterError("engine_shutdown", "The Android operation registry is shut down.", operationId)
            }
            expireStaleLocked()
            records[operationId]?.let { existing ->
                if (existing.state == NativeOperationState.CANCELLED_BEFORE_START) {
                    throw FlutterError("operation_cancelled", "Operation was cancelled before it started.", operationId)
                }
                throw FlutterError("operation_conflict", "Operation id is already active or retained.", operationId)
            }
            val active = records.values.count { it.state == NativeOperationState.RUNNING }
            if (active >= maxActive) {
                throw FlutterError("resource_exhausted", "Too many concurrent Android operations.", operationId)
            }
            nextSequence += 1
            records[operationId] = NativeOperationRecord(NativeOperationState.RUNNING, clock(), nextSequence)
            return operationId
        }
    }

    fun complete(operationId: String): Boolean {
        validateId(operationId)
        synchronized(lock) {
            expireStaleLocked()
            val record = records[operationId] ?: return false
            if (record.state != NativeOperationState.RUNNING) return false
            record.state = NativeOperationState.COMPLETED
            pruneTerminalLocked()
            return true
        }
    }

    fun cancel(operationId: String): Boolean {
        validateId(operationId)
        synchronized(lock) {
            expireStaleLocked()
            val record = records[operationId]
            if (record == null) {
                nextSequence += 1
                records[operationId] = NativeOperationRecord(
                    NativeOperationState.CANCELLED_BEFORE_START,
                    clock(),
                    nextSequence,
                )
                pruneTerminalLocked()
                return true
            }
            return when (record.state) {
                NativeOperationState.RUNNING -> {
                    record.state = NativeOperationState.CANCELLED
                    pruneTerminalLocked()
                    true
                }
                NativeOperationState.CANCELLED,
                NativeOperationState.CANCELLED_BEFORE_START,
                -> true
                NativeOperationState.COMPLETED,
                NativeOperationState.EXPIRED,
                -> false
                NativeOperationState.MISSING -> false
            }
        }
    }

    fun status(operationId: String): OperationStatus {
        validateId(operationId)
        synchronized(lock) {
            expireStaleLocked()
            val record = records[operationId]
            val state = record?.state ?: NativeOperationState.MISSING
            return OperationStatus(
                operationId = operationId,
                state = state,
                active = state == NativeOperationState.RUNNING,
                cancelled = state == NativeOperationState.CANCELLED || state == NativeOperationState.CANCELLED_BEFORE_START,
                retained = record != null && terminal(state),
            )
        }
    }

    fun cleanupFinished(): Long {
        synchronized(lock) {
            expireStaleLocked()
            val before = records.size
            val iterator = records.entries.iterator()
            while (iterator.hasNext()) {
                if (terminal(iterator.next().value.state)) iterator.remove()
            }
            return (before - records.size).toLong()
        }
    }

    fun expireStale(): Long = synchronized(lock) { expireStaleLocked().toLong() }

    fun shutdown() {
        synchronized(lock) {
            shutdown = true
            records.values.forEach { record ->
                if (record.state == NativeOperationState.RUNNING) {
                    record.state = NativeOperationState.EXPIRED
                }
            }
            pruneTerminalLocked()
        }
    }
}
