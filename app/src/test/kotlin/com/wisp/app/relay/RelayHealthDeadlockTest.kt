package com.wisp.app.relay

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class RelayHealthDeadlockTest {

    @Test
    fun onServerErrorInvokesCallbackWithoutHoldingTrackerMonitor() {
        val app = RuntimeEnvironment.getApplication() as Application
        val tracker = RelayHealthTracker(app, null)
        val callbackCount = AtomicInteger(0)
        val heldLockInCallback = AtomicBoolean(false)
        val workerFinished = AtomicBoolean(false)

        tracker.onBadRelaysChanged = {
            callbackCount.incrementAndGet()
            heldLockInCallback.set(Thread.holdsLock(tracker))
            val worker = Thread {
                tracker.onBytesSent("wss://relay.example.com", 64)
                workerFinished.set(true)
            }
            worker.start()
            worker.join(2_000L)
            assertFalse("Worker deadlocked waiting on RelayHealthTracker", worker.isAlive)
        }

        tracker.onServerError("wss://bad.example.com", 503)

        assertEquals(1, callbackCount.get())
        assertFalse(heldLockInCallback.get())
        assertTrue(workerFinished.get())
    }
}
