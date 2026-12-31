package com.example.data.local

/**
 * Peak working-memory measurement for backup/restore benchmarks (P1-08).
 *
 * Committed-heap snapshots (Runtime.totalMemory) under-report real pressure: they
 * miss native allocations and the moments between samples. This sampler polls both
 * the managed heap AND the process resident set size (VmRSS from /proc/self/status)
 * on a background thread for the duration of a measured operation, retaining the
 * peak of each. Benchmarks report baseline, peak increase and duration separately
 * for export, preview and restoration.
 */
object MemoryProfiler {

    data class Measurement(
        val baselineHeapBytes: Long,
        val peakHeapBytes: Long,
        val baselineRssBytes: Long,
        val peakRssBytes: Long,
        val durationMs: Long
    ) {
        val heapIncreaseBytes: Long get() = peakHeapBytes - baselineHeapBytes
        val rssIncreaseBytes: Long get() = peakRssBytes - baselineRssBytes
        val heapIncreaseMb: Long get() = heapIncreaseBytes / (1024 * 1024)
        val rssIncreaseMb: Long get() = rssIncreaseBytes / (1024 * 1024)
    }

    private fun rssBytes(): Long = runCatching {
        java.io.File("/proc/self/status").readLines()
            .firstOrNull { it.startsWith("VmRSS:") }
            ?.replace(Regex("[^0-9]"), "")?.toLong()?.times(1024) ?: 0L
    }.getOrDefault(0L)

    private fun heapBytes(): Long {
        val rt = Runtime.getRuntime()
        return rt.totalMemory() - rt.freeMemory()
    }

    /** Measure peak memory pressure of [block] with 25 ms sampling. */
    suspend fun <T> measure(block: suspend () -> T): Pair<T, Measurement> {
        System.gc()
        Thread.sleep(50)
        val baselineHeap = heapBytes()
        val baselineRss = rssBytes()
        val peakHeap = java.util.concurrent.atomic.AtomicLong(baselineHeap)
        val peakRss = java.util.concurrent.atomic.AtomicLong(baselineRss)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (running.get()) {
                peakHeap.updateAndGet { maxOf(it, heapBytes()) }
                peakRss.updateAndGet { maxOf(it, rssBytes()) }
                Thread.sleep(25)
            }
        }
        sampler.isDaemon = true
        val start = System.currentTimeMillis()
        sampler.start()
        try {
            val result = block()
            val duration = System.currentTimeMillis() - start
            return result to Measurement(
                baselineHeap, peakHeap.get(), baselineRss, peakRss.get(), duration
            )
        } finally {
            running.set(false)
            sampler.join(200)
        }
    }
}
