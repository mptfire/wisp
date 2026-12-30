package com.wisp.app.relay

import android.util.Log
import com.wisp.app.BuildConfig
import com.wisp.app.R
import com.wisp.app.repo.TorPreferences
import io.matthewnelson.kmp.tor.resource.exec.tor.ResourceLoaderTorExec
import io.matthewnelson.kmp.tor.runtime.Action.Companion.restartDaemonAsync
import io.matthewnelson.kmp.tor.runtime.Action.Companion.startDaemonAsync
import io.matthewnelson.kmp.tor.runtime.Action.Companion.stopDaemonAsync
import io.matthewnelson.kmp.tor.runtime.RuntimeEvent
import io.matthewnelson.kmp.tor.runtime.TorRuntime
import io.matthewnelson.kmp.tor.runtime.TorState
import io.matthewnelson.kmp.tor.runtime.core.OnEvent
import io.matthewnelson.kmp.tor.runtime.core.OnFailure
import io.matthewnelson.kmp.tor.runtime.core.OnSuccess
import io.matthewnelson.kmp.tor.runtime.core.TorEvent
import io.matthewnelson.kmp.tor.runtime.core.config.TorOption
import io.matthewnelson.kmp.tor.runtime.core.ctrl.TorCmd
import io.matthewnelson.kmp.tor.runtime.service.TorServiceConfig
import io.matthewnelson.kmp.tor.runtime.service.TorServiceUI
import io.matthewnelson.kmp.tor.runtime.service.ui.KmpTorServiceUI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Process-wide owner of the embedded Tor daemon (kmp-tor). Tor runs inside a
 * foreground TorService, so it survives Activity recreation and backgrounding.
 *
 * [state] is the single source of truth observed by the drawer toggle, the
 * pre-login corner button, and the toggle orchestration in StartupCoordinator.
 */
object TorManager {

    sealed interface State {
        data object Off : State
        data class Starting(val bootstrapPercent: Int, val reconnecting: Boolean = false) : State
        data class On(val socksPort: Int) : State
        data object Stopping : State
        data class Error(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var daemon: TorState.Daemon = TorState.Daemon.Off
    @Volatile private var networkEnabled: Boolean = true
    @Volatile private var socksPort: Int? = null
    @Volatile private var recovering: Boolean = false
    @Volatile private var activeRecoveryJob: Job? = null
    @Volatile private var runtime: TorRuntime? = null
    private val runtimeTick = MutableStateFlow(0L)

    @Synchronized
    fun init() {
        if (runtime != null) return

        val uiFactory = KmpTorServiceUI.Factory(
            iconReady = R.drawable.ic_onion,
            iconNotReady = R.drawable.ic_onion,
            info = TorServiceUI.NotificationInfo(
                notificationId = 4242.toShort(),
                channelId = "wisp_tor",
                channelName = R.string.tor_channel_name,
                channelDescription = R.string.tor_channel_description,
                channelShowBadge = false,
            ),
            block = {
                // No notification actions: the in-app toggle is the single control
                // point, so HttpClientFactory's proxy state can never drift from
                // the daemon state.
                defaultConfig {
                    enableActionRestart = false
                    enableActionStop = false
                }
            },
        )

        val serviceConfig = TorServiceConfig.Foreground.Builder(uiFactory) {
            // Keep tor alive across task removal — re-bootstrapping on every
            // app swipe takes tens of seconds.
            stopServiceOnTaskRemoved = false
        }

        val environment = serviceConfig.newEnvironment(ResourceLoaderTorExec::getOrCreate)
        environment.debug = BuildConfig.DEBUG

        runtime = TorRuntime.Builder(environment) {
            required(TorEvent.ERR)
            required(TorEvent.WARN)

            config {
                // Let tor pick a free port; RuntimeEvent.LISTENERS reports it.
                TorOption.__SocksPort.configure { auto() }
            }

            observerStatic(RuntimeEvent.STATE, OnEvent.Executor.Immediate) { torState ->
                daemon = torState.daemon
                networkEnabled = torState.network.isEnabled
                recompute()
            }
            observerStatic(RuntimeEvent.LISTENERS, OnEvent.Executor.Immediate) { listeners ->
                socksPort = listeners.socks.firstOrNull()?.port?.value
                recompute()
            }
            observerStatic(RuntimeEvent.ERROR, OnEvent.Executor.Immediate) { t ->
                Log.w("TorManager", "Tor runtime error", t)
            }
        }
    }

    internal fun computeState(
        daemonOff: Boolean,
        daemonStopping: Boolean,
        daemonBootstrapped: Boolean,
        bootstrapPercent: Int,
        netEnabled: Boolean,
        port: Int?,
        isRecovering: Boolean,
        previous: State
    ): State {
        // Don't clobber a surfaced Error with Off — the daemon settles to Off
        // after a failed start, but the user should keep seeing the error.
        if (previous is State.Error && daemonOff && !isRecovering) return previous
        return when {
            daemonOff -> State.Off
            daemonStopping -> State.Stopping
            isRecovering -> State.Starting(bootstrapPercent, reconnecting = true)
            daemonBootstrapped && netEnabled && port != null -> State.On(port)
            daemonBootstrapped && !netEnabled -> State.Starting(bootstrapPercent, reconnecting = true)
            else -> State.Starting(bootstrapPercent)
        }
    }

    private fun recompute() {
        val d = daemon
        val port = socksPort
        val next = computeState(
            daemonOff = d.isOff,
            daemonStopping = d.isStopping,
            daemonBootstrapped = d.isBootstrapped,
            bootstrapPercent = d.bootstrap.toInt(),
            netEnabled = networkEnabled,
            port = port,
            isRecovering = recovering,
            previous = _state.value
        )
        _state.value = next
        runtimeTick.value = runtimeTick.value + 1L
        // Keep HttpClientFactory synced if the daemon's SOCKS listener rotates unexpectedly
        // while Tor is enabled and already past Pending bootstrap.
        if (next is State.On && TorPreferences.isEnabled() && HttpClientFactory.isTorActive()) {
            HttpClientFactory.syncTorSocksPortIfReady(next.socksPort)
        }
    }

    /** Cancel any in-flight network-transition recovery (e.g. when user toggles Tor off). */
    fun cancelRecovery() {
        activeRecoveryJob?.cancel()
    }

    private suspend fun <T : Any> executeCmd(
        rt: TorRuntime,
        cmd: TorCmd.Unprivileged<T>,
        timeoutMs: Long = 5_000L
    ): Boolean {
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                val job = rt.enqueue(
                    cmd,
                    OnFailure { t ->
                        Log.w("TorManager", "TorCmd ${cmd.keyword} failed: ${t.message}")
                        if (cont.isActive) cont.resume(false)
                    },
                    OnSuccess {
                        if (cont.isActive) cont.resume(true)
                    }
                )
                cont.invokeOnCancellation { job.cancel(null) }
            }
        } ?: false
    }

    private suspend fun awaitDaemonReady(timeoutMs: Long): Int? {
        return withTimeoutOrNull(timeoutMs) {
            runtimeTick.first {
                daemon.isBootstrapped && networkEnabled && socksPort != null
            }
            socksPort
        }
    }

    /**
     * Rebuilds Tor circuits after an underlying Android network change (Wi-Fi <-> 5G or
     * offline -> online). First attempts a fast DisableNetwork 1->0 + ACTIVE + CLEARDNSCACHE
     * cycle (drops stale entry-guard TCP sockets without a full cold bootstrap); falls back
     * to a full daemon restart if the daemon is dead or stalled.
     *
     * Returns the live SOCKS port on success, or null on failure (caller stays fail-closed).
     */
    suspend fun recoverNetwork(timeoutMs: Long = 35_000L): Int? {
        if (!TorPreferences.isEnabled()) return null
        init()
        val rt = runtime ?: return null
        recovering = true
        _state.value = State.Starting(daemon.bootstrap.toInt(), reconnecting = true)
        var recoveredPort: Int? = null
        try {
            recoveredPort = coroutineScope {
                activeRecoveryJob = coroutineContext[Job]
                // Fast path: daemon is running — cycle DisableNetwork so Tor closes guard TCP
                // sockets bound to the dead interface and re-establishes circuits on the new route.
                if (daemon.isOn) {
                    Log.d("TorManager", "Network change: cycling DisableNetwork 1->0 + ACTIVE + CLEARDNSCACHE")
                    val disabled = executeCmd(
                        rt,
                        TorCmd.Config.Set(TorOption.DisableNetwork.asSetting(true)),
                        timeoutMs = 4_000L
                    )
                    delay(350L)
                    if (!TorPreferences.isEnabled()) return@coroutineScope null
                    val reenabled = if (disabled) {
                        executeCmd(
                            rt,
                            TorCmd.Config.Set(TorOption.DisableNetwork.asSetting(false)),
                            timeoutMs = 5_000L
                        )
                    } else false
                    if (reenabled) {
                        executeCmd(rt, TorCmd.Signal.Active, timeoutMs = 3_000L)
                        executeCmd(rt, TorCmd.Signal.ClearDnsCache, timeoutMs = 3_000L)
                        val fastPort = awaitDaemonReady(minOf(timeoutMs, 20_000L))
                        if (fastPort != null) {
                            Log.d("TorManager", "Tor fast network recovery succeeded on socksPort=$fastPort")
                            return@coroutineScope fastPort
                        }
                    }
                    Log.w("TorManager", "Tor fast network recovery timed out/failed — falling back to daemon restart")
                }

                if (!TorPreferences.isEnabled()) return@coroutineScope null

                // Fallback path: daemon was off/errored or fast cycle failed — restart cleanly.
                withTimeoutOrNull(timeoutMs) {
                    var attempt = 0
                    while (true) {
                        try {
                            rt.restartDaemonAsync()
                            break
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            if (++attempt >= 3) throw e
                            Log.w("TorManager", "Tor restart attempt $attempt failed, retrying", e)
                            delay(1_000L)
                        }
                    }
                    awaitDaemonReady(timeoutMs)
                }
            }
            if (recoveredPort == null && TorPreferences.isEnabled()) {
                runCatching { rt.stopDaemonAsync() }
                _state.value = State.Error("Tor stalled after network change. Tap to retry or turn off.")
            }
            return recoveredPort
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("TorManager", "Tor network recovery failed", e)
            if (TorPreferences.isEnabled()) {
                _state.value = State.Error(e.message ?: "Tor failed to reconnect")
            }
            return null
        } finally {
            activeRecoveryJob = null
            recovering = false
            if (_state.value !is State.Error) {
                recompute()
            }
        }
    }

    /**
     * Starts the daemon and waits for full bootstrap + SOCKS listener.
     * Returns the SOCKS port, or null on timeout/error (caller stays fail-closed).
     */
    suspend fun start(timeoutMs: Long = 120_000): Int? {
        init()
        val rt = runtime ?: return null
        _state.value = State.Starting(0)
        return try {
            val port = withTimeoutOrNull(timeoutMs) {
                // kmp-tor's service bind has a fixed 1s internal timeout, which a
                // busy main thread misses during cold app start — retry; by the
                // second or third attempt init has settled and the bind succeeds.
                var attempt = 0
                while (true) {
                    try {
                        rt.startDaemonAsync()
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (++attempt >= 5) throw e
                        Log.w("TorManager", "Tor start attempt $attempt failed, retrying", e)
                        delay(1_000)
                    }
                }
                (state.first { it is State.On } as State.On).socksPort
            }
            if (port == null) {
                // Stop stalled daemon cleanly so retrying picks fresh directory guards.
                runCatching { rt.stopDaemonAsync() }
                _state.value = State.Error("Tor stalled (VPN/firewall may block Tor guards). Tap to retry or turn off.")
            }
            port
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("TorManager", "Tor start failed", e)
            _state.value = State.Error(e.message ?: "Tor failed to start")
            null
        }
    }

    suspend fun stop() {
        cancelRecovery()
        socksPort = null
        val rt = runtime ?: return
        _state.value = State.Stopping
        try {
            rt.stopDaemonAsync()
        } catch (e: Exception) {
            Log.w("TorManager", "Tor stop failed", e)
        }
        _state.value = State.Off
    }

    /**
     * Gate for cold-start relay init: suspends until Tor is usable when the
     * pref is on, no-ops otherwise. Also unblocks if the user turns the pref
     * off mid-wait. Returns false on timeout (caller stays fail-closed).
     */
    suspend fun awaitOnIfEnabled(timeoutMs: Long = 120_000): Boolean {
        if (!TorPreferences.isEnabled()) return true
        return withTimeoutOrNull(timeoutMs) {
            combine(state, TorPreferences.enabled) { s, enabled -> s is State.On || !enabled }
                .first { it }
        } != null
    }
}
