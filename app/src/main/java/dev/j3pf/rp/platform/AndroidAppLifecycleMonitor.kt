package dev.j3pf.rp.platform

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.j3pf.rp.data.ports.AppLifecycleMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject

/** ProcessLifecycleOwner adapter for the shared foreground/background lifecycle port. */
class AndroidAppLifecycleMonitor private constructor(
    initialForeground: Boolean,
    attachProcessLifecycle: Boolean,
) : AppLifecycleMonitor {
    @Inject
    constructor() : this(
        initialForeground =
            ProcessLifecycleOwner
                .get()
                .lifecycle
                .currentState
                .isAtLeast(Lifecycle.State.STARTED),
        attachProcessLifecycle = true,
    )

    private data class Observer(
        val onForeground: () -> Unit,
        val onBackground: () -> Unit,
    )

    private val foreground = MutableStateFlow(initialForeground)
    private val observers = CopyOnWriteArrayList<Observer>()

    override val isForeground: StateFlow<Boolean> = foreground

    init {
        if (attachProcessLifecycle) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                object : DefaultLifecycleObserver {
                    override fun onStart(owner: LifecycleOwner) {
                        dispatchForeground()
                    }

                    override fun onStop(owner: LifecycleOwner) {
                        dispatchBackground()
                    }
                },
            )
        }
    }

    internal fun dispatchForeground() {
        foreground.value = true
        observers.forEach { it.onForeground() }
    }

    internal fun dispatchBackground() {
        foreground.value = false
        observers.forEach { it.onBackground() }
    }

    override fun observe(
        onForeground: () -> Unit,
        onBackground: () -> Unit,
    ) {
        observers.add(Observer(onForeground = onForeground, onBackground = onBackground))
    }

    internal companion object {
        fun forTest(initialForeground: Boolean = false): AndroidAppLifecycleMonitor =
            AndroidAppLifecycleMonitor(initialForeground = initialForeground, attachProcessLifecycle = false)
    }
}
