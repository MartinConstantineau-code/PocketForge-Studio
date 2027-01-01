package com.pocketforge.studio_flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AndroidOperationRegistryTest {
    @Test
    fun lifecycleSupportsCompletionCancellationAndCleanup() {
        var now = 1_000L
        val registry = AndroidOperationRegistry(clock = { now })
        registry.begin("complete")
        assertEquals(NativeOperationState.RUNNING, registry.status("complete").state)
        assertTrue(registry.complete("complete"))
        assertEquals(NativeOperationState.COMPLETED, registry.status("complete").state)
        assertFalse(registry.cancel("complete"))
        assertEquals(1L, registry.cleanupFinished())
        assertEquals(NativeOperationState.MISSING, registry.status("complete").state)
    }

    @Test
    fun duplicateIdsPreCancellationAndRepeatedCancellationAreDeterministic() {
        val registry = AndroidOperationRegistry(clock = { 10L })
        registry.begin("duplicate")
        try {
            registry.begin("duplicate")
            fail("duplicate active operation must conflict")
        } catch (error: FlutterError) {
            assertEquals("operation_conflict", error.code)
        }
        assertTrue(registry.cancel("pre-cancelled"))
        assertTrue(registry.cancel("pre-cancelled"))
        try {
            registry.begin("pre-cancelled")
            fail("pre-cancelled operation must not start")
        } catch (error: FlutterError) {
            assertEquals("operation_cancelled", error.code)
        }
    }

    @Test
    fun expirationIsMonotonicAndDoesNotCompleteWork() {
        var now = 100L
        val registry = AndroidOperationRegistry(activeTtlMs = 5L, clock = { now })
        registry.begin("expires")
        now += 5L
        assertEquals(1L, registry.expireStale())
        assertEquals(NativeOperationState.EXPIRED, registry.status("expires").state)
        assertFalse(registry.complete("expires"))
        assertFalse(registry.cancel("expires"))
    }

    @Test
    fun terminalRetentionIsBounded() {
        val registry = AndroidOperationRegistry(clock = { 1L }, maxRetainedTerminal = 4)
        for (index in 0 until 8) {
            registry.cancel("terminal-$index")
        }
        assertEquals(4L, registry.cleanupFinished())
    }

    @Test
    fun shutdownExpiresActiveOperationsAndRejectsNewStarts() {
        val registry = AndroidOperationRegistry(clock = { 1L })
        registry.begin("active-at-shutdown")
        registry.shutdown()
        assertEquals(NativeOperationState.EXPIRED, registry.status("active-at-shutdown").state)
        try {
            registry.begin("after-shutdown")
            fail("shutdown registry must reject new operations")
        } catch (error: FlutterError) {
            assertEquals("engine_shutdown", error.code)
        }
    }

    @Test
    fun malformedIdsAreRejected() {
        val registry = AndroidOperationRegistry(clock = { 1L })
        try {
            registry.begin("")
            fail("empty operation id must be rejected")
        } catch (error: FlutterError) {
            assertEquals("invalid_input", error.code)
        }
    }

    @Test
    fun concurrentDuplicateStartsHaveExactlyOneWinner() {
        val registry = AndroidOperationRegistry(clock = { 1L })
        val ready = java.util.concurrent.CountDownLatch(2)
        val start = java.util.concurrent.CountDownLatch(1)
        val outcomes = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val workers = (0 until 2).map {
            Thread {
                ready.countDown()
                start.await()
                try {
                    registry.begin("same-id")
                    outcomes.add("started")
                } catch (error: FlutterError) {
                    outcomes.add(error.code)
                }
            }
        }
        workers.forEach(Thread::start)
        ready.await()
        start.countDown()
        workers.forEach { it.join(5_000) }
        assertEquals(listOf("operation_conflict", "started"), outcomes.sorted())
    }

    @Test
    fun repeatedOperationsAndRegistryRecreationAreExplicit() {
        val registry = AndroidOperationRegistry(clock = { 1L })
        registry.begin("repeatable")
        registry.complete("repeatable")
        assertEquals(1L, registry.cleanupFinished())
        registry.begin("repeatable")
        assertEquals(NativeOperationState.RUNNING, registry.status("repeatable").state)
        registry.shutdown()

        val recreated = AndroidOperationRegistry(clock = { 2L })
        recreated.begin("repeatable")
        assertEquals(NativeOperationState.RUNNING, recreated.status("repeatable").state)
    }
}
