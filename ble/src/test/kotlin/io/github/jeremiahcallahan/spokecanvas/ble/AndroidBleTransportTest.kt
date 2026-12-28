package io.github.jeremiahcallahan.spokecanvas.ble

import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBleTransportTest {

    /**
     * Deterministic regression test for the onCharacteristicWrite Binder-thread race:
     * When packet N's callback completes its deferred, the coroutine thread can immediately
     * start packet N+1 and install deferred N+1 BEFORE packet N's callback returns.
     * PendingGattOp MUST clear the slot atomically before calling complete(), otherwise
     * deferred N+1 gets wiped out and hangs until the 8-second GATT write timeout.
     */
    @Test
    fun `PendingGattOp re-entrant begin inside completion does not lose next callback`() = runBlocking {
        val op = PendingGattOp()
        val first = op.begin()
        var second: CompletableDeferred<Int>? = null

        first.invokeOnCompletion {
            // Runs synchronously inside first.complete() before op.complete() returns
            second = op.begin()
        }

        op.complete(0)
        assertTrue("First write should be completed", first.isCompleted)
        val next = requireNotNull(second) { "Re-entrant second write should have started" }
        assertFalse("Second write must remain pending until its own callback arrives", next.isCompleted)

        // Second packet's Binder callback arrives
        op.complete(0)
        assertTrue("Second write must receive its callback instead of timing out", next.isCompleted)
        assertEquals(0, next.await())
    }

    @Test
    fun `PendingGattOp survives 2000 rapid two-thread write-callback handoffs with zero timeouts`() = runBlocking {
        val op = PendingGattOp()
        val binderExecutor = Executors.newSingleThreadExecutor()
        try {
            for (packetIdx in 0 until 2_000) {
                val deferred = op.begin()
                binderExecutor.execute {
                    op.complete(0)
                }
                val status = withTimeout(2_000L) { deferred.await() }
                assertEquals("Packet #$packetIdx failed", 0, status)
            }
        } finally {
            binderExecutor.shutdownNow()
        }
    }

    @Test
    fun `PendingGattOp clear ignores stale deferred and cancel aborts active operation`() = runBlocking {
        val op = PendingGattOp()
        val first = op.begin()
        val second = op.begin()
        assertTrue("Starting a new op should cancel any orphaned prior op", first.isCancelled)

        // Clearing stale reference must NOT remove the newer active deferred
        op.clear(first)
        op.complete(133)
        assertTrue(second.isCompleted)
        assertEquals(133, second.await())

        // Cancel aborts in-flight op cleanly and leaves slot empty for next op
        val third = op.begin()
        op.cancel()
        assertTrue(third.isCancelled)

        // Completing when idle is a safe no-op
        op.complete(0)
        val fourth = op.begin()
        op.complete(0)
        assertEquals(0, fourth.await())
    }

    @Test
    fun `formatGattStatus translates known HCI and Android GATT error codes clearly`() {
        assertTrue("HCI 0" in AndroidBleTransport.formatGattStatus(0))
        assertTrue("HCI 8" in AndroidBleTransport.formatGattStatus(8))
        assertTrue("HCI 19" in AndroidBleTransport.formatGattStatus(19))
        assertTrue("HCI 22" in AndroidBleTransport.formatGattStatus(22))
        assertTrue("HCI 34" in AndroidBleTransport.formatGattStatus(34))
        assertTrue("HCI 62" in AndroidBleTransport.formatGattStatus(62))
        assertTrue("133" in AndroidBleTransport.formatGattStatus(133))
        assertTrue("257" in AndroidBleTransport.formatGattStatus(257))
        assertEquals("BLE status 42 (0x2A)", AndroidBleTransport.formatGattStatus(42))
    }
}
