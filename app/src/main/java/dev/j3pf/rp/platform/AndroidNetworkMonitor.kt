package dev.j3pf.rp.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.data.ports.NetworkMonitor
import dev.j3pf.rp.data.ports.NetworkObserver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject

/** Android ConnectivityManager adapter for the shared network-monitor port. */
class AndroidNetworkMonitor private constructor(
    private val callbackSource: NetworkCallbackSource,
) : NetworkMonitor {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(AndroidConnectivityCallbackSource(context))

    private val lock = Any()
    private val online = MutableStateFlow(false)
    private val observers = CopyOnWriteArraySet<NetworkObserver>()
    private var activeRegistrations = 0
    private var reconciling = false
    private var registered = false
    private var lastValidatedNetwork: Any? = null
    private var lastNetworkWasValidated = false

    override val isOnline: StateFlow<Boolean> = online

    override fun register(observer: NetworkObserver) {
        val shouldReconcile =
            synchronized(lock) {
                val added = observers.add(observer)
                if (added) {
                    activeRegistrations = observers.size
                }
                if (!reconciling && observers.isNotEmpty() && !registered) {
                    reconciling = true
                    true
                } else {
                    false
                }
            }
        if (shouldReconcile) reconcileRegistrationLoop()
    }

    override fun unregister(observer: NetworkObserver) {
        val shouldReconcile =
            synchronized(lock) {
                if (!observers.remove(observer)) {
                    return
                }
                activeRegistrations = observers.size
                if (observers.isEmpty()) {
                    lastValidatedNetwork = null
                    lastNetworkWasValidated = false
                    online.value = false
                }
                if (!reconciling && observers.isEmpty() && registered) {
                    reconciling = true
                    true
                } else {
                    false
                }
            }
        if (shouldReconcile) reconcileRegistrationLoop()
    }

    override fun unregister() {
        val shouldReconcile =
            synchronized(lock) {
                if (activeRegistrations > 1) {
                    activeRegistrations -= 1
                    observers.lastOrNull()?.let { observers.remove(it) }
                    false
                } else {
                    activeRegistrations = 0
                    observers.clear()
                    lastValidatedNetwork = null
                    lastNetworkWasValidated = false
                    online.value = false
                    if (!reconciling && registered) {
                        reconciling = true
                        true
                    } else {
                        false
                    }
                }
            }
        if (shouldReconcile) reconcileRegistrationLoop()
    }

    /**
     * Serializes all OS callback register/unregister transitions on a single owner at a time while
     * keeping [callbackSource] calls outside [lock]. Any observer additions or removals arriving
     * concurrently are reconciled in the next loop iteration so a stale unregister can never
     * clobber a newly registered observer.
     */
    private fun reconcileRegistrationLoop() {
        while (true) {
            val wantRegister =
                synchronized(lock) {
                    val want = observers.isNotEmpty()
                    if (want == registered) {
                        reconciling = false
                        return
                    }
                    want
                }
            if (wantRegister) {
                val didRegister =
                    try {
                        callbackSource.register(events)
                    } catch (t: Throwable) {
                        synchronized(lock) {
                            registered = false
                            observers.clear()
                            activeRegistrations = 0
                            lastValidatedNetwork = null
                            lastNetworkWasValidated = false
                            online.value = false
                            reconciling = false
                        }
                        throw t
                    }
                synchronized(lock) {
                    if (didRegister) {
                        registered = true
                    } else {
                        registered = false
                        observers.clear()
                        activeRegistrations = 0
                        lastValidatedNetwork = null
                        lastNetworkWasValidated = false
                        online.value = false
                        reconciling = false
                        return
                    }
                }
            } else {
                try {
                    callbackSource.unregister()
                } catch (t: Throwable) {
                    synchronized(lock) {
                        registered = false
                        reconciling = false
                    }
                    throw t
                }
                synchronized(lock) {
                    registered = false
                    if (observers.isEmpty()) {
                        lastValidatedNetwork = null
                        lastNetworkWasValidated = false
                        online.value = false
                    }
                }
            }
        }
    }

    private val events =
        object : NetworkCallbackSource.Events {
            override fun onAvailable(network: Any) {
                synchronized(lock) {
                    if (observers.isEmpty() || (!registered && !reconciling)) return
                    if (lastValidatedNetwork == null) {
                        lastValidatedNetwork = network
                        lastNetworkWasValidated = false
                    }
                }
                notifyAvailability(true)
            }

            override fun onCapabilitiesChanged(
                network: Any,
                validated: Boolean,
            ) {
                if (!validated) {
                    val lostValidation =
                        synchronized(lock) {
                            if (observers.isEmpty() || (!registered && !reconciling)) return
                            if (network == lastValidatedNetwork && lastNetworkWasValidated) {
                                lastNetworkWasValidated = false
                                online.value = false
                                true
                            } else {
                                false
                            }
                        }
                    if (lostValidation) {
                        observers.forEach { it.onAvailability(false) }
                    }
                    return
                }
                val identityChanged =
                    synchronized(lock) {
                        if (observers.isEmpty() || (!registered && !reconciling)) return
                        val previousNetwork = lastValidatedNetwork
                        if (previousNetwork == network && online.value) {
                            lastNetworkWasValidated = true
                            return
                        }
                        lastValidatedNetwork = network
                        lastNetworkWasValidated = true
                        online.value = true
                        previousNetwork != null && previousNetwork != network
                    }
                if (identityChanged) {
                    observers.forEach { it.onNetworkIdentityChange() }
                } else {
                    observers.forEach { it.onAvailability(true) }
                }
            }

            override fun onLost(
                network: Any,
                activeNetwork: Any?,
            ) {
                val shouldNotify =
                    synchronized(lock) {
                        if (network != lastValidatedNetwork && activeNetwork != null) {
                            false
                        } else {
                            if (network == lastValidatedNetwork) {
                                lastValidatedNetwork = null
                                lastNetworkWasValidated = false
                            }
                            true
                        }
                    }
                if (shouldNotify) notifyAvailability(false)
            }
        }

    private fun notifyAvailability(available: Boolean) {
        synchronized(lock) {
            if (observers.isEmpty() || (!registered && !reconciling)) return
            online.value = available
        }
        observers.forEach { it.onAvailability(available) }
    }

    companion object {
        /** Test seam for deterministic callback characterization without a live Android network. */
        internal fun withCallbackSource(callbackSource: NetworkCallbackSource): AndroidNetworkMonitor =
            AndroidNetworkMonitor(callbackSource)
    }
}

internal interface NetworkCallbackSource {
    fun register(events: Events): Boolean

    fun unregister()

    interface Events {
        fun onAvailable(network: Any)

        fun onCapabilitiesChanged(
            network: Any,
            validated: Boolean,
        )

        fun onLost(
            network: Any,
            activeNetwork: Any?,
        )
    }
}

private class AndroidConnectivityCallbackSource(
    @ApplicationContext context: Context,
) : NetworkCallbackSource {
    private val connectivityManager = context.getSystemService(ConnectivityManager::class.java)
    private val callbackLock = Any()
    private var callback: ConnectivityManager.NetworkCallback? = null

    override fun register(events: NetworkCallbackSource.Events): Boolean {
        val manager = connectivityManager ?: return false
        val networkCallback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    events.onAvailable(network)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    caps: NetworkCapabilities,
                ) {
                    events.onCapabilitiesChanged(
                        network,
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                    )
                }

                override fun onLost(network: Network) {
                    events.onLost(network, manager.activeNetwork)
                }
            }
        return runCatching {
            synchronized(callbackLock) {
                callback?.let { prev ->
                    runCatching { manager.unregisterNetworkCallback(prev) }
                }
                manager.registerDefaultNetworkCallback(networkCallback)
                callback = networkCallback
            }
            true
        }.getOrDefault(false)
    }

    override fun unregister() {
        val registeredCallback =
            synchronized(callbackLock) {
                callback.also { callback = null }
            } ?: return
        runCatching { connectivityManager?.unregisterNetworkCallback(registeredCallback) }
    }
}
