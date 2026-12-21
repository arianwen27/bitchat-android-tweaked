package com.bitchat.android.net

import android.app.Application
import info.guardianproject.arti.ArtiException
import info.guardianproject.arti.ArtiLogListener
import info.guardianproject.arti.ArtiProxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ArtiTorManagerRestartRobolectricTest {

    private val application: Application = mock()

    /** Records proxy calls; the first [failFirstStarts] starts throw a non-bind failure. */
    private class ProxyProbe(private var failFirstStarts: Int = 0) {
        var startCalls = 0
            private set
        var running = false
            private set

        val proxy: ArtiProxy = mock {
            doAnswer {
                startCalls++
                if (failFirstStarts > 0) {
                    failFirstStarts--
                    throw ArtiException("synthetic native failure")
                }
                running = true
                Unit
            }.on { start() }
            doAnswer {
                running = false
                Unit
            }.on { stop() }
        }
    }

    /** Arti's failure line for a lost stream: the Err branch of client.connect() in tools/arti-build. */
    private val circuitFailureLine =
        "Arti: ERROR: Failed to connect through Tor: Error { detail: StreamFailed { kind: " +
            "\"data\", cause: Protocol { action: \"begin stream\", peer: None, " +
            "error: EndReceived(EndReason(MISC)), unique_id: Some(UniqId { chan: 45, circ: 1 }) } } }"

    /** Monotonic clock the circuit-health policy consults, independent of the test scheduler. */
    private class FakeCircuitClock(var nowMs: Long = 500_000L) {
        fun advanceMs(ms: Long) {
            nowMs += ms
        }
    }

    @Test
    fun `failed start is retried and brings tor back up`() = withManager(
        probe = ProxyProbe(failFirstStarts = 1)
    ) { manager, probe ->
        manager.applyMode(application, TorMode.ON)

        advanceUntilIdle()

        assertEquals(2, probe.startCalls)
        assertTrue(probe.running)
        assertEquals(TorMode.ON, manager.statusFlow.value.mode)
        assertTrue(manager.statusFlow.value.running)
    }

    @Test
    fun `silent bootstrap restarts tor instead of leaving it stopped`() = withManager { manager, probe ->
        manager.applyMode(application, TorMode.ON)
        assertEquals(1, probe.startCalls)

        manager.makeBootstrapLookInactive()
        advanceUntilIdle()

        assertEquals(2, probe.startCalls)
        assertTrue(probe.running)
        assertEquals(TorMode.ON, manager.statusFlow.value.mode)
    }

    @Test
    fun `turning tor off during an automatic restart leaves tor stopped`() = withManager { manager, probe ->
        manager.applyMode(application, TorMode.ON)
        manager.makeBootstrapLookInactive()

        // Turn Tor off during the restart's backoff, after the stop wait and before Arti restarts.
        advanceTimeBy(MID_RESTART_BACKOFF_MS)
        runCurrent()
        assertFalse("restart should have stopped the proxy", probe.running)
        val off = launch { manager.applyMode(application, TorMode.OFF) }

        advanceUntilIdle()
        off.join()

        assertFalse(probe.running)
        assertEquals(TorMode.OFF, manager.statusFlow.value.mode)
        assertEquals(ArtiTorManager.TorState.OFF, manager.statusFlow.value.state)
        assertNull(manager.currentSocksAddress())
        assertFalse(manager.isProxyEnabled())
    }

    @Test
    fun `flaky circuits with successful connects never downgrade or restart`() = withManager { manager, probe ->
        // Steady state: Tor is up, bootstrapped, and reporting connected.
        val clock = FakeCircuitClock()
        manager.circuitFailureClock = { clock.nowMs }
        manager.markRunningAndBootstrapped()
        val listener = manager.artiLogListener()

        // The pattern from the disconnect report: some connects fail, others succeed
        // in between, for as long as anyone watches.
        repeat(6) {
            listener.onLogLine(circuitFailureLine)
            clock.advanceMs(2_000L)
            listener.onLogLine("Arti: Tor connection established to relay.example:443")
            clock.advanceMs(6_000L)
        }

        assertEquals(
            "interleaved successes must keep the session connected",
            ArtiTorManager.TorState.RUNNING,
            manager.statusFlow.value.state
        )
        assertEquals(100, manager.statusFlow.value.bootstrapPercent)
        assertEquals("no restart should have been scheduled", 0, probe.startCalls)
    }

    @Test
    fun `a sustained outage with no successful connects still downgrades`() = withManager { manager, probe ->
        val clock = FakeCircuitClock()
        manager.circuitFailureClock = { clock.nowMs }
        manager.markRunningAndBootstrapped()
        val listener = manager.artiLogListener()

        repeat(4) {
            listener.onLogLine(circuitFailureLine)
            clock.advanceMs(8_000L)
        }

        assertEquals(ArtiTorManager.TorState.BOOTSTRAPPING, manager.statusFlow.value.state)
        assertEquals(75, manager.statusFlow.value.bootstrapPercent)
        assertEquals("downgrade alone must not restart the proxy", 0, probe.startCalls)
    }

    private fun withManager(
        probe: ProxyProbe = ProxyProbe(),
        body: suspend TestScope.(ArtiTorManager, ProxyProbe) -> Unit
    ) = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try {
            body(newManager(probe.proxy, scope), probe)
        } finally {
            scope.cancel()
        }
    }

    private fun newManager(proxy: ArtiProxy, scope: CoroutineScope): ArtiTorManager {
        val manager = ArtiTorManager::class.java.getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()
        manager.setField("appScope", scope)
        manager.setField("artiProxy", proxy)
        manager.setField("currentApplication", application)
        return manager
    }

    /** Backdates Arti's last log line, because the watchdog compares it against the wall clock. */
    private fun ArtiTorManager.makeBootstrapLookInactive() {
        val field = ArtiTorManager::class.java.getDeclaredField("lastLogTime")
        field.isAccessible = true
        (field.get(this) as AtomicLong).set(0L)
    }

    private fun ArtiTorManager.setField(name: String, value: Any) {
        val field = ArtiTorManager::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(this, value)
    }

    /** Puts the manager into steady state: RUNNING lifecycle, bootstrapped, reporting connected. */
    private fun ArtiTorManager.markRunningAndBootstrapped() {
        val statusField = ArtiTorManager::class.java.getDeclaredField("_statusFlow")
        statusField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val status = statusField.get(this) as MutableStateFlow<ArtiTorManager.TorStatus>
        status.value = status.value.copy(
            state = ArtiTorManager.TorState.RUNNING,
            bootstrapPercent = 100,
            running = true,
            mode = TorMode.ON
        )
        // lifecycleState is a private nested enum; reach its RUNNING constant by name.
        val lifecycleClass = Class.forName("com.bitchat.android.net.ArtiTorManager\$LifecycleState")
        val runningState = lifecycleClass.getMethod("valueOf", String::class.java).invoke(null, "RUNNING")
        setField("lifecycleState", runningState)
    }

    private fun ArtiTorManager.artiLogListener(): ArtiLogListener {
        val field = ArtiTorManager::class.java.getDeclaredField("artiLogListener")
        field.isAccessible = true
        return field.get(this) as ArtiLogListener
    }

    private companion object {
        const val MID_RESTART_BACKOFF_MS =
            ArtiTorManager.INACTIVITY_TIMEOUT_MS +
                ArtiTorManager.STOP_TIMEOUT_MS +
                200L +
                ArtiTorManager.RESTART_DELAY_MS / 2
    }
}
