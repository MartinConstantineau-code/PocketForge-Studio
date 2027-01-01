package com.example.data.local

/**
 * Release-only inert compatibility shim for the debug process-death harness.
 *
 * The active implementation lives in app/src/debug. Keeping the same API here lets the
 * production WebView bridge compile without exposing executable test suspension or
 * filesystem-write behavior in release builds. Do not add behavior to this object.
 */
object MutationTestCheckpoints {
    @Volatile
    var armedCheckpoint: String? = null

    @Volatile
    var readinessFile: java.io.File? = null

    @Volatile
    var pauseCheckpoint: String? = null

    @Volatile
    var pauseRelease: java.util.concurrent.CountDownLatch? = null

    @Volatile
    var pauseArrived: java.util.concurrent.CountDownLatch? = null

    fun armPause(checkpoint: String) = Unit

    fun disarmPause() = Unit

    fun hit(checkpoint: String) = Unit
}
