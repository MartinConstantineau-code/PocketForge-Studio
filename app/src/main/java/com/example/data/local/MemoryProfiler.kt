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

    private fun settleNativeHeap() {
        // Repetitions are independent operation measurements. Native crypto, database
        // and compression objects can release through asynchronous cleaners after a
        // previous unmeasured or measured export. Wait for that process-native cleanup
        // to become observably stable before the baseline; otherwise the next operation
        // can falsely include prior-repetition cleaner activity or fail to reuse native
        // memory still occupied by that repetition. Failure is evidence failure, not a
        // skipped gate.
        val deadline = System.currentTimeMillis() + 1_500L
        var last = nativeHeapBytes()
        var stableSince = System.currentTimeMillis()
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(20)
            val current = nativeHeapBytes()
            val now = System.currentTimeMillis()
            if (current != last) {
                last = current
                stableSince = now
            } else if (now - stableSince >= 60L) {
                return
            }
        }
        throw IllegalStateException("measurement native heap did not settle before baseline")
    }

    private fun quiesceFilesystemWrites() {
        // Prior benchmark setup often writes workspaces, databases and archives without
        // waiting for kernel writeback. Flush that unrelated I/O before measurement so a
        // repetition times the operation under test rather than the previous step's cache
        // flush. A failure is instrumentation failure, never a skipped or weakened gate.
        val process = try {
            ProcessBuilder("/system/bin/sync").redirectErrorStream(true).start()
        } catch (error: Exception) {
            throw IllegalStateException("measurement filesystem quiesce could not start", error)
        }
        val deadline = System.currentTimeMillis() + 10_000L
        var completed = false
        var exitValue = -1
        while (System.currentTimeMillis() < deadline) {
            try {
                exitValue = process.exitValue()
                completed = true
                break
            } catch (_: IllegalThreadStateException) {
                Thread.sleep(10)
            }
        }
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8).trim()
        if (!completed) {
            process.destroy()
            throw IllegalStateException("measurement filesystem quiesce timed out")
        }
        if (exitValue != 0) {
            throw IllegalStateException("measurement filesystem quiesce failed: $output")
        }
    }

    /**
     * Measure peak memory pressure of [block]. Managed occupancy uses ten-millisecond
     * sampling; native heap and RSS use one-millisecond sampling because their transient
     * streaming peaks can be shorter than a ten-millisecond scheduler window. The sampler
     * threads are initialized before the baseline so instrumentation memory is not
     * attributed to the measured operation. Kernel writeback from prior setup is quiesced
     * before timing begins so unrelated benchmark arrangement I/O is not measured as part
     * of the production operation. Process-native cleanup from prior repetitions is also
     * allowed to settle before the baseline so independent repetitions do not overlap.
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
        quiesceFilesystemWrites()
        settleGc()
        settleNativeHeap()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val measurementActive = java.util.concurrent.atomic.AtomicBoolean(false)
        val sampleLock = Any()
        val peakHeap = java.util.concurrent.atomic.AtomicLong(0L)
        val peakLiveHeap = java.util.concurrent.atomic.AtomicLong(0L)
        val peakNativeHeap = java.util.concurrent.atomic.AtomicLong(0L)
        val peakRss = java.util.concurrent.atomic.AtomicLong(0L)
        val occupancySamples = java.util.concurrent.atomic.AtomicInteger(0)
        val nativeRssSamples = java.util.concurrent.atomic.AtomicInteger(0)
        val gcRequested = java.util.concurrent.atomic.AtomicInteger(0)
        val gcConfirmed = java.util.concurrent.atomic.AtomicInteger(0)
        val startupLatch = java.util.concurrent.CountDownLatch(if (periodicManagedGc) 3 else 2)

        // Sampler threads are part of the instrumentation, not the measured operation.
        // Start and initialize them before the baseline so their stacks, thread-local
        // buffers and class initialization are included in the baseline instead of
        // being misattributed to the operation. They remain alive, but inactive, until
        // post-measurement values are captured so baseline and retention use the same
        // instrumentation memory context.
        val occupancySampler = Thread {
            heapBytes()
            startupLatch.countDown()
            while (running.get()) {
                if (measurementActive.get()) {
                    synchronized(sampleLock) {
                        peakHeap.updateAndGet { maxOf(it, heapBytes()) }
                    }
                    occupancySamples.incrementAndGet()
                }
                Thread.sleep(10)
            }
        }
        occupancySampler.isDaemon = true

        val nativeRssSampler = Thread {
            nativeHeapBytes()
            rssBytes()
            startupLatch.countDown()
            while (running.get()) {
                if (measurementActive.get()) {
                    synchronized(sampleLock) {
                        peakNativeHeap.updateAndGet { maxOf(it, nativeHeapBytes()) }
                        peakRss.updateAndGet { maxOf(it, rssBytes()) }
                    }
                    nativeRssSamples.incrementAndGet()
                }
                Thread.sleep(1)
            }
        }
        nativeRssSampler.isDaemon = true

        val gcSampler = if (periodicManagedGc) Thread {
            runtimeGcCount()
            startupLatch.countDown()
            var nextGcAt = 0L
            while (running.get()) {
                if (!measurementActive.get()) {
                    Thread.sleep(5)
                    continue
                }
                val now = System.currentTimeMillis()
                if (nextGcAt == 0L) nextGcAt = now
                if (now >= nextGcAt) {
                    gcRequested.incrementAndGet()
                    if (requestGcAndWait()) {
                        gcConfirmed.incrementAndGet()
                        val liveHeap = heapBytes()
                        synchronized(sampleLock) {
                            if (measurementActive.get()) {
                                peakLiveHeap.updateAndGet { maxOf(it, liveHeap) }
                                // A confirmed live-memory sample is also a direct heap-occupancy
                                // observation. Folding it into the occupancy peak keeps the two
                                // signals logically consistent when the independent ten-ms sampler
                                // happens to fall between short-lived allocation peaks.
                                peakHeap.updateAndGet { maxOf(it, liveHeap) }
                            }
                        }
                    }
                    nextGcAt = System.currentTimeMillis() + 100
                }
                Thread.sleep(5)
            }
        } else null
        gcSampler?.isDaemon = true

        occupancySampler.start()
        nativeRssSampler.start()
        gcSampler?.start()
        if (!startupLatch.await(1, java.util.concurrent.TimeUnit.SECONDS)) {
            running.set(false)
            occupancySampler.join(300)
            nativeRssSampler.join(300)
            gcSampler?.join(300)
            throw IllegalStateException("memory sampler threads did not initialize")
        }

        // Baseline memory is captured only after sampler initialization. The lock makes
        // reset atomic with respect to sampler updates so an earlier pre-baseline read
        // cannot be published after the baseline has been captured.
        settleGc()
        var baselineHeap = 0L
        var baselineNativeHeap = 0L
        var baselineRss = 0L
        synchronized(sampleLock) {
            baselineHeap = heapBytes()
            baselineNativeHeap = nativeHeapBytes()
            baselineRss = rssBytes()
            peakHeap.set(baselineHeap)
            peakLiveHeap.set(baselineHeap)
            peakNativeHeap.set(baselineNativeHeap)
            peakRss.set(baselineRss)
            measurementActive.set(true)
        }

        val start = System.currentTimeMillis()
        val result: T
        val duration: Long
        try {
            result = block()
            duration = System.currentTimeMillis() - start
        } finally {
            // Sample terminal occupancy/native/RSS before deactivating the samplers. The
            // periodic threads are necessarily discrete, so the state at the operation
            // boundary is an explicit measurement point rather than something the next
            // tick might miss.
            synchronized(sampleLock) {
                peakHeap.updateAndGet { maxOf(it, heapBytes()) }
                peakNativeHeap.updateAndGet { maxOf(it, nativeHeapBytes()) }
                peakRss.updateAndGet { maxOf(it, rssBytes()) }
            }
            measurementActive.set(false)
        }

        // Capture post-GC state while the initialized sampler threads are still alive.
        // That keeps baseline and retention comparable; the instrumentation's own memory
        // is present in both measurements instead of appearing as negative retention.
        val postGcConfirmed = settleGc()
        val postHeap = heapBytes()
        val postNativeHeap = nativeHeapBytes()
        val postRss = rssBytes()
        running.set(false)
        occupancySampler.join(300)
        nativeRssSampler.join(300)
        gcSampler?.join(300)
        return result to Measurement(
            baselineHeapBytes = baselineHeap,
            peakHeapBytes = peakHeap.get(),
            baselineRssBytes = baselineRss,
            peakRssBytes = peakRss.get(),
            durationMs = duration,
            postHeapBytes = postHeap,
            baselineNativeHeapBytes = baselineNativeHeap,
            peakNativeHeapBytes = peakNativeHeap.get(),
            postNativeHeapBytes = postNativeHeap,
            postRssBytes = postRss,
            peakLiveHeapBytes = peakLiveHeap.get(),
            occupancySampleCount = occupancySamples.get(),
            nativeRssSampleCount = nativeRssSamples.get(),
            gcSamplesRequested = gcRequested.get(),
            gcSamplesConfirmed = gcConfirmed.get(),
            postGcConfirmed = postGcConfirmed
        )
    }
}