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

    /**
     * Round-9 P1-01: pausable barrier for genuine concurrency verification. Unlike the
     * process-death suspension, this barrier parks only the FIRST thread reaching it and
     * is releasable by the test — establishing a deterministic window in which one
     * operation is verifiably in flight while a concurrent operation executes fully.
     * Only armable from instrumentation (volatile static state); ordinary production
     * content can never activate it.
     */
    @Volatile
    var pauseCheckpoint: String? = null

    @Volatile
    var pauseRelease: java.util.concurrent.CountDownLatch? = null

    @Volatile
    var pauseArrived: java.util.concurrent.CountDownLatch? = null

    fun armPause(checkpoint: String) {
        pauseArrived = java.util.concurrent.CountDownLatch(1)
        pauseRelease = java.util.concurrent.CountDownLatch(1)
        pauseCheckpoint = checkpoint
    }

    fun disarmPause() {
        pauseCheckpoint = null
        pauseRelease?.countDown()
        pauseRelease = null
        pauseArrived = null
    }

    fun hit(checkpoint: String) {
        if (pauseCheckpoint == checkpoint) {
            // Park the first arrival only; concurrent operations pass through — the parked
            // operation IS the in-flight evidence while the other completes.
            pauseCheckpoint = null
            pauseArrived?.countDown()
            try {
                pauseRelease?.await(30, java.util.concurrent.TimeUnit.SECONDS)
            } catch (_: InterruptedException) { /* test-controlled */ }
        }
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
