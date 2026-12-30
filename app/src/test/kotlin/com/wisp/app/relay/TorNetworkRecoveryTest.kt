package com.wisp.app.relay

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class TorNetworkRecoveryTest {

    private fun app(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun torManagerComputeStateTracksReconnectingAndNetworkDisabled() {
        // Bootstrapped + network enabled + port -> On
        assertEquals(
            TorManager.State.On(9050),
            TorManager.computeState(
                daemonOff = false,
                daemonStopping = false,
                daemonBootstrapped = true,
                bootstrapPercent = 100,
                netEnabled = true,
                port = 9050,
                isRecovering = false,
                previous = TorManager.State.Off
            )
        )

        // Bootstrapped + DisableNetwork=1 -> Starting(reconnecting = true), NOT On
        assertEquals(
            TorManager.State.Starting(100, reconnecting = true),
            TorManager.computeState(
                daemonOff = false,
                daemonStopping = false,
                daemonBootstrapped = true,
                bootstrapPercent = 100,
                netEnabled = false,
                port = 9050,
                isRecovering = false,
                previous = TorManager.State.On(9050)
            )
        )

        // Active network recovery -> stays Starting(reconnecting = true) until finished
        assertEquals(
            TorManager.State.Starting(100, reconnecting = true),
            TorManager.computeState(
                daemonOff = false,
                daemonStopping = false,
                daemonBootstrapped = true,
                bootstrapPercent = 100,
                netEnabled = true,
                port = 9050,
                isRecovering = true,
                previous = TorManager.State.On(9050)
            )
        )

        // Preserves Error when daemon settles Off outside recovery
        val err = TorManager.State.Error("stalled")
        assertEquals(
            err,
            TorManager.computeState(
                daemonOff = true,
                daemonStopping = false,
                daemonBootstrapped = false,
                bootstrapPercent = 0,
                netEnabled = false,
                port = null,
                isRecovering = false,
                previous = err
            )
        )
    }

    @Test
    fun httpClientFactorySyncTorSocksPortOnlyUpdatesWhenReadyAndChanged() {
        try {
            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
            val genOff = HttpClientFactory.clientGeneration.value
            HttpClientFactory.syncTorSocksPortIfReady(9150)
            assertFalse("sync must not activate Tor from Off", HttpClientFactory.isTorActive())
            assertEquals(genOff, HttpClientFactory.clientGeneration.value)

            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Pending)
            val genPending = HttpClientFactory.clientGeneration.value
            HttpClientFactory.syncTorSocksPortIfReady(9150)
            assertEquals("sync must not bypass Pending", genPending, HttpClientFactory.clientGeneration.value)

            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Ready(9050))
            val genReady1 = HttpClientFactory.clientGeneration.value
            HttpClientFactory.syncTorSocksPortIfReady(9050)
            assertEquals("same port must not rotate clients", genReady1, HttpClientFactory.clientGeneration.value)

            HttpClientFactory.syncTorSocksPortIfReady(9151)
            assertEquals("new port must rotate clients and bump generation", genReady1 + 1, HttpClientFactory.clientGeneration.value)
        } finally {
            HttpClientFactory.setTorSocks(HttpClientFactory.TorSocks.Off)
        }
    }

    @Test
    fun wifiToCellularHandoffTriggersTorRecoveryEvenInsideResumeWindow() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val flow = MutableSharedFlow<ConnectivityStatus>(extraBufferCapacity = 8)
        val pool = RelayPool()
        val prepareCalls = AtomicInteger(0)
        val reconnectCalls = AtomicInteger(0)

        val mgr = RelayLifecycleManager(
            context = app(),
            relayPool = pool,
            scope = scope,
            onReconnected = { force, _ ->
                if (force) reconnectCalls.incrementAndGet()
            },
            onPrepareNetworkChange = {
                prepareCalls.incrementAndGet()
                true
            },
            isTorEnabled = { true },
            isTorErrored = { false },
            connectivityFlowProvider = { flow }
        )

        try {
            mgr.start()
            // Initial Wi-Fi network
            flow.tryEmit(ConnectivityStatus.Active(networkId = 100L, isMobile = false))
            // Simulate pulling down Quick Settings (triggers onAppResume -> sets 10s suppression window)
            mgr.onAppResume(pausedMs = 2_000L)
            assertEquals("short resume without Tor error should not recover Tor", 0, prepareCalls.get())

            // Toggle Wi-Fi OFF -> Android hands off to 5G handle=200L right inside the resume window
            flow.tryEmit(ConnectivityStatus.Active(networkId = 200L, isMobile = true))
            delay(50)
            assertEquals("Wi-Fi -> 5G handoff must invoke Tor recovery immediately", 1, prepareCalls.get())
        } finally {
            mgr.stop()
            pool.disconnectAll()
            scope.cancel()
        }
    }

    @Test
    fun failedTorRecoveryStaysFailClosedAndSkipsRelayReconnect() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val flow = MutableSharedFlow<ConnectivityStatus>(extraBufferCapacity = 8)
        val pool = RelayPool()
        val prepareCalls = AtomicInteger(0)
        val reconnectCalls = AtomicInteger(0)

        val mgr = RelayLifecycleManager(
            context = app(),
            relayPool = pool,
            scope = scope,
            onReconnected = { _, _ -> reconnectCalls.incrementAndGet() },
            onPrepareNetworkChange = {
                prepareCalls.incrementAndGet()
                false  // Tor failed to recover -> fail closed
            },
            isTorEnabled = { true },
            isTorErrored = { false },
            connectivityFlowProvider = { flow }
        )

        try {
            mgr.start()
            flow.tryEmit(ConnectivityStatus.Active(networkId = 100L, isMobile = false))
            flow.tryEmit(ConnectivityStatus.Off)
            flow.tryEmit(ConnectivityStatus.Active(networkId = 200L, isMobile = true))
            delay(50)
            assertEquals(1, prepareCalls.get())
            assertEquals("must not trigger onReconnected when Tor recovery failed", 0, reconnectCalls.get())
        } finally {
            mgr.stop()
            pool.disconnectAll()
            scope.cancel()
        }
    }

    @Test
    fun resumeAutoRecoversWhenTorIsInErrorState() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val flow = MutableSharedFlow<ConnectivityStatus>(extraBufferCapacity = 8)
        val pool = RelayPool()
        val prepareCalls = AtomicInteger(0)

        val mgr = RelayLifecycleManager(
            context = app(),
            relayPool = pool,
            scope = scope,
            onReconnected = { _, _ -> },
            onPrepareNetworkChange = {
                prepareCalls.incrementAndGet()
                true
            },
            isTorEnabled = { true },
            isTorErrored = { true },
            connectivityFlowProvider = { flow }
        )

        try {
            mgr.start()
            mgr.onAppResume(pausedMs = 2_000L)
            delay(50)
            assertEquals("returning to app while Tor is errored must trigger recovery", 1, prepareCalls.get())
        } finally {
            mgr.stop()
            pool.disconnectAll()
            scope.cancel()
        }
    }
}
