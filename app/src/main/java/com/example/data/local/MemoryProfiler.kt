package com.example.data.local

/**
 * Peak working-memory measurement for backup/restore benchmarks (P1-08).
 *
 * The sampler records three different signals because no single Android memory
 * value answers the streaming question:
 * - managed heap after a completed garbage collection when using [measureManagedLive],
 *   which approximates live managed memory rather than allocation churn;
 * - native heap allocated bytes, which exposes CursorWindow/native allocations;
 * - process VmRSS, which is noisy but captures total resident memory pressure.
 *
 * Peaks are sampled during the operation. Post-operation values are measured after
 * a GC/settle delay so callers can distinguish transient occupancy from retention.
 * The plain [measure] path reports managed occupancy as an upper bound. The managed-live
 * path waits for runtime GC completion before interpreting heap occupancy; native heap
 * and RSS remain corroborating evidence. No signal is hidden.
 */
object MemoryProfiler {

    data class Measurement(
        val baselineHeapBytes: Long,
        val peakHeapBytes: Long,
        val baselineRssBytes: Long,
        val peakRssBytes: Long,
        val durationMs: Long,
        val postHeapBytes: Long = 0L,
        val baselineNativeHeapBytes: Long = 0L,
        val peakNativeHeapBytes: Long = 0L,
        val postNativeHeapBytes: Long = 0L,
        val postRssBytes: Long = 0L
    ) {
        val heapIncreaseBytes: Long get() = peakHeapBytes - baselineHeapBytes
        val rssIncreaseBytes: Long get() = peakRssBytes - baselineRssBytes
        val nativeHeapIncreaseBytes: Long get() = peakNativeHeapBytes - baselineNativeHeapBytes
        val heapRetainedBytes: Long get() = postHeapBytes - baselineHeapBytes
        val nativeHeapRetainedBytes: Long get() = postNativeHeapBytes - baselineNativeHeapBytes
        val rssRetainedBytes: Long get() = postRssBytes - baselineRssBytes
        val heapIncreaseMb: Long get() = heapIncreaseBytes / (1024 * 1024)
        val rssIncreaseMb: Long get() = rssIncreaseBytes / (1024 * 1024)
        val nativeHeapIncreaseMb: Long get() = nativeHeapIncreaseBytes / (1024 * 1024)
    }

    // Reused by the sampler thread so /proc measurement does not itself become the
    // dominant managed allocation source inside the measured operation.
    private val rssBuffer = object : ThreadLocal<ByteArray>() {
        override fun initialValue(): ByteArray = ByteArray(4096)
    }

    private val rssMarker = byteArrayOf('V'.code.toByte(), 'm'.code.toByte(), 'R'.code.toByte(), 'S'.code.toByte(), 'S'.code.toByte(), ':'.code.toByte())

    private fun rssBytes(): Long = runCatching {
        val buf = rssBuffer.get()
        val n = java.io.RandomAccessFile("/proc/self/status", "r").use { it.read(buf) }
        if (n <= 0) return@runCatching 0L
        val marker = rssMarker
        var i = 0
        while (i + marker.size < n) {
            var matches = true
            for (j in marker.indices) if (buf[i + j] != marker[j]) { matches = false; break }
            if (matches) break
            i++
        }
        if (i + marker.size >= n) return@runCatching 0L
        i += marker.size
        while (i < n && (buf[i] == ' '.code.toByte() || buf[i] == '\t'.code.toByte())) i++
        var value = 0L
        var seen = false
        while (i < n && buf[i] >= '0'.code.toByte() && buf[i] <= '9'.code.toByte()) {
            value = value * 10 + (buf[i] - '0'.code.toByte())
            seen = true
            i++
        }
        if (seen) value * 1024 else 0L
    }.getOrDefault(0L)

    private fun heapBytes(): Long {
        val rt = Runtime.getRuntime()
        return rt.totalMemory() - rt.freeMemory()
    }

    private fun nativeHeapBytes(): Long = runCatching {
        android.os.Debug.getNativeHeapAllocatedSize()
    }.getOrDefault(0L)

    private fun runtimeGcCount(): Long? = runCatching {
        val stats = android.os.Debug.getRuntimeStats()
        val direct = stats["art.gc.gc-count"]
        val fallback = stats.entries.firstOrNull { (key, _) ->
            key.endsWith("gc-count") && !key.contains("blocking")
        }?.value
        (direct ?: fallback)?.toLongOrNull()
    }.getOrNull()

    private fun requestGcAndWait(timeoutMs: Long = 150L): Boolean {
        val before = runtimeGcCount()
        System.gc()
        if (before == null) {
            Thread.sleep(20)
            return false
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val after = runtimeGcCount()
            if (after != null && after > before) return true
            Thread.sleep(1)
        }
        return false
    }

    private fun settleGc() {
        repeat(2) {
            requestGcAndWait()
            Thread.sleep(25)
        }
    }

    /**
     * Measure peak memory pressure of [block]. Ten-millisecond sampling is a
     * reproducibility trade-off: fine enough to catch sustained streaming peaks,
     * coarse enough that /proc reads do not dominate the operation being measured.
     */
    suspend fun <T> measure(block: suspend () -> T): Pair<T, Measurement> =
        measureInternal(periodicManagedGc = false, block)

    /**
     * Measure with periodic managed GC during the operation. Android heap occupancy
     * otherwise mixes live objects with not-yet-collected garbage, making allocation
     * rate look like memory growth. This variant is used only by the backup streaming
     * benchmark where the managed-live/native distinction is part of the acceptance
     * methodology; existing benchmark callers retain the unmodified measurement path.
     */
    suspend fun <T> measureManagedLive(block: suspend () -> T): Pair<T, Measurement> =
        measureInternal(periodicManagedGc = true, block)

    private suspend fun <T> measureInternal(periodicManagedGc: Boolean, block: suspend () -> T): Pair<T, Measurement> {
        settleGc()
        val baselineHeap = heapBytes()
        val baselineNativeHeap = nativeHeapBytes()
        val baselineRss = rssBytes()
        val peakHeap = java.util.concurrent.atomic.AtomicLong(baselineHeap)
        val peakNativeHeap = java.util.concurrent.atomic.AtomicLong(baselineNativeHeap)
        val peakRss = java.util.concurrent.atomic.AtomicLong(baselineRss)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            var nextGcAt = System.currentTimeMillis() + 100
            while (running.get()) {
                var sampleManagedHeap = !periodicManagedGc
                if (periodicManagedGc && System.currentTimeMillis() >= nextGcAt) {
                    // Managed occupancy only answers the live-memory question immediately
                    // after a completed collection. Wait for the runtime GC counter rather
                    // than treating not-yet-collected garbage as workload memory. Objects
                    // still live at a later collection are retained there, so post-GC
                    // samples remain conservative for genuinely resident workload data.
                    requestGcAndWait()
                    sampleManagedHeap = true
                    nextGcAt = System.currentTimeMillis() + 100
                }
                if (sampleManagedHeap) {
                    peakHeap.updateAndGet { maxOf(it, heapBytes()) }
                }
                peakNativeHeap.updateAndGet { maxOf(it, nativeHeapBytes()) }
                peakRss.updateAndGet { maxOf(it, rssBytes()) }
                Thread.sleep(10)
            }
        }
        sampler.isDaemon = true
        val start = System.currentTimeMillis()
        sampler.start()
        val result: T
        val duration: Long
        try {
            result = block()
            duration = System.currentTimeMillis() - start
        } finally {
            running.set(false)
            sampler.join(300)
        }
        settleGc()
        return result to Measurement(
            baselineHeapBytes = baselineHeap,
            peakHeapBytes = peakHeap.get(),
            baselineRssBytes = baselineRss,
            peakRssBytes = peakRss.get(),
            durationMs = duration,
            postHeapBytes = heapBytes(),
            baselineNativeHeapBytes = baselineNativeHeap,
            peakNativeHeapBytes = peakNativeHeap.get(),
            postNativeHeapBytes = nativeHeapBytes(),
            postRssBytes = rssBytes()
        )
    }
}
