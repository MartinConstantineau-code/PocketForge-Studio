package com.example.data.local

/**
 * Production-compatible fault-injection checkpoints for externally orchestrated
 * process-termination verification (P0-02 round 5).
 *
 * When armed, hitting the named checkpoint inside a REAL persistence or mutation
 * operation writes a readiness file (checkpoint name + process id) and then
 * suspends the calling thread inside the active operation — the operation never
 * returns, the engine is never closed, and the application stays genuinely
 * mid-operation until the host controller terminates the process.
 *
 * The checkpoints never replace or bypass the actual persistence or transaction
 * implementation: every real write/lookup/commit executes exactly as in
 * production up to the suspension point. When disarmed (the default in every
 * normal run), the hook is a single reference comparison.
 */
object MutationTestCheckpoints {
    @Volatile
    var armedCheckpoint: String? = null

    @Volatile
    var readinessFile: java.io.File? = null

    fun hit(checkpoint: String) {
        if (armedCheckpoint != checkpoint) return
        val f = readinessFile
        try {
            f?.writeText(
                org.json.JSONObject().apply {
                    put("checkpoint", checkpoint)
                    put("pid", android.os.Process.myPid())
                    put("at", System.currentTimeMillis())
                }.toString()
            )
        } catch (_: Exception) { /* readiness evidence is best-effort; the suspension is the point */ }
        // Suspend inside the active operation until the process is externally
        // terminated. There is no normal return path — that is the meaning of
        // "interrupted mid-operation".
        while (true) {
            try {
                Thread.sleep(3_600_000)
            } catch (_: InterruptedException) { /* remain suspended */ }
        }
    }
}
