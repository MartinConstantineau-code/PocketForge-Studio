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
        val postRssBytes: Long = 0L,
        val peakLiveHeapBytes: Long = baselineHeapBytes,
        val occupancySampleCount: Int = 0,
        val nativeRssSampleCount: Int = 0,
        val gcSamplesRequested: Int = 0,
        val gcSamplesConfirmed: Int = 0,
        val postGcConfirmed: Boolean = false
    ) {
        val heapIncreaseBytes: Long get() = peakHeapBytes - baselineHeapBytes
        val liveHeapIncreaseBytes: Long get() = peakLiveHeapBytes - baselineHeapBytes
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

    private fun settleGc(): Boolean {
        var confirmed = false
        repeat(2) {
            confirmed = requestGcAndWait() || confirmed
            Thread.sleep(25)
        }
        return confirmed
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
        val peakLiveHeap = java.util.concurrent.atomic.AtomicLong(baselineHeap)
        val peakNativeHeap = java.util.concurrent.atomic.AtomicLong(baselineNativeHeap)
        val peakRss = java.util.concurrent.atomic.AtomicLong(baselineRss)
        val occupancySamples = java.util.concurrent.atomic.AtomicInteger(0)
        val nativeRssSamples = java.util.concurrent.atomic.AtomicInteger(0)
        val gcRequested = java.util.concurrent.atomic.AtomicInteger(0)
        val gcConfirmed = java.util.concurrent.atomic.AtomicInteger(0)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)

        // Managed occupancy is sampled continuously and independently of garbage collection.
        // This is the conservative peak-working-set signal required for regression detection.
        val occupancySampler = Thread {
            while (running.get()) {
                peakHeap.updateAndGet { maxOf(it, heapBytes()) }
                occupancySamples.incrementAndGet()
                Thread.sleep(10)
            }
        }
        occupancySampler.isDaemon = true

        // Native heap and RSS must never wait on managed-GC completion. They are sampled
        // continuously because a GC wait can otherwise hide their true transient peaks.
        val nativeRssSampler = Thread {
            while (running.get()) {
                peakNativeHeap.updateAndGet { maxOf(it, nativeHeapBytes()) }
                peakRss.updateAndGet { maxOf(it, rssBytes()) }
                nativeRssSamples.incrementAndGet()
                Thread.sleep(10)
            }
        }
        nativeRssSampler.isDaemon = true

        // Managed-live memory is a separate, explicitly labelled signal. A sample counts
        // only when the runtime GC counter proves that a collection completed; merely
        // requesting System.gc() is not evidence. Confirmation and sample counts are
        // recorded so validators can reject unsupported or unproven live-memory evidence.
        val gcSampler = if (periodicManagedGc) Thread {
            // Request an immediate confirmed live-memory sample as well as periodic samples.
            // Very short operations must still produce positive evidence of the measurement
            // method; silently returning zero requested samples would make the negative control
            // unable to distinguish a working sampler from an unsupported one.
            var nextGcAt = System.currentTimeMillis()
            while (running.get()) {
                val now = System.currentTimeMillis()
                if (now >= nextGcAt) {
                    gcRequested.incrementAndGet()
                    if (requestGcAndWait()) {
                        gcConfirmed.incrementAndGet()
                        val liveHeap = heapBytes()
                        peakLiveHeap.updateAndGet { maxOf(it, liveHeap) }
                        // A confirmed live-memory sample is also a direct heap-occupancy
                        // observation. Folding it into the occupancy peak keeps the two
                        // signals logically consistent when the independent ten-ms sampler
                        // happens to fall between short-lived allocation peaks.
                        peakHeap.updateAndGet { maxOf(it, liveHeap) }
                    }
                    nextGcAt = System.currentTimeMillis() + 100
                }
                Thread.sleep(5)
            }
        } else null
        gcSampler?.isDaemon = true

        val start = System.currentTimeMillis()
        occupancySampler.start()
        nativeRssSampler.start()
        gcSampler?.start()
        val result: T
        val duration: Long
        try {
            result = block()
            duration = System.currentTimeMillis() - start
        } finally {
            // Sample terminal occupancy/native/RSS before sampler shutdown. The periodic
            // threads are necessarily discrete, so the state at the operation boundary is
            // an explicit measurement point rather than something the next tick might miss.
            peakHeap.updateAndGet { maxOf(it, heapBytes()) }
            peakNativeHeap.updateAndGet { maxOf(it, nativeHeapBytes()) }
            peakRss.updateAndGet { maxOf(it, rssBytes()) }
            running.set(false)
            occupancySampler.join(300)
            nativeRssSampler.join(300)
            gcSampler?.join(300)
        }
        val postGcConfirmed = settleGc()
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
            postRssBytes = rssBytes(),
            peakLiveHeapBytes = peakLiveHeap.get(),
            occupancySampleCount = occupancySamples.get(),
            nativeRssSampleCount = nativeRssSamples.get(),
            gcSamplesRequested = gcRequested.get(),
            gcSamplesConfirmed = gcConfirmed.get(),
            postGcConfirmed = postGcConfirmed
        )
    }
}