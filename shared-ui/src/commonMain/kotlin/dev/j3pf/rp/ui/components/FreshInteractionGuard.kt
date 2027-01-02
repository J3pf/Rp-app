package dev.j3pf.rp.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlin.time.TimeSource

private val FRESH_GUARD_MONOTONIC_EPOCH = TimeSource.Monotonic.markNow()

internal fun freshGuardMonotonicMs(): Long = FRESH_GUARD_MONOTONIC_EPOCH.elapsedNow().inWholeMilliseconds

/**
 * Reusable anti-misclick shield mirroring Gentle Shell's `fresh()` guard.
 *
 * Enforces a [armingWindowMs] (default 500 ms) arming window after an interactive target mounts
 * or changes identity, and rejects rapid consecutive taps (`< armingWindowMs`) across shifting
 * targets so a newly revealed button under the user's thumb cannot be accidentally triggered.
 */
class FreshInteractionGuard(
    val armingWindowMs: Long = DEFAULT_ARMING_WINDOW_MS,
    private val nowMs: () -> Long = ::freshGuardMonotonicMs,
) {
    private var currentTargetKey: Any? = UNSET
    private var armedSinceMs: Long = 0L
    private var lastAcceptedTapMs: Long = Long.MIN_VALUE / 2
    private var lastAcceptedTargetKey: Any? = UNSET

    /** Observes the current interactive target identity, restarting the arming window on shift. */
    fun observeTarget(targetKey: Any?) {
        if (currentTargetKey == UNSET || currentTargetKey != targetKey) {
            currentTargetKey = targetKey
            armedSinceMs = nowMs()
        }
    }

    /** Returns `true` when [targetKey] has finished arming and no shifting-target rapid tap is active. */
    fun isArmed(targetKey: Any? = currentTargetKey): Boolean {
        if (armingWindowMs <= 0L) return true
        if (currentTargetKey == UNSET || currentTargetKey != targetKey) return false
        val now = nowMs()
        if (now - armedSinceMs < armingWindowMs) return false
        if (lastAcceptedTargetKey != UNSET && lastAcceptedTargetKey != targetKey && now - lastAcceptedTapMs < armingWindowMs) {
            return false
        }
        return true
    }

    /** Remaining milliseconds until [targetKey] becomes armed (0 when already armed). */
    fun remainingCooldownMs(targetKey: Any? = currentTargetKey): Long {
        if (armingWindowMs <= 0L) return 0L
        if (currentTargetKey == UNSET || currentTargetKey != targetKey) return armingWindowMs
        val now = nowMs()
        val mountRemaining = (armingWindowMs - (now - armedSinceMs)).coerceAtLeast(0L)
        val shiftRemaining =
            if (lastAcceptedTargetKey != UNSET && lastAcceptedTargetKey != targetKey) {
                (armingWindowMs - (now - lastAcceptedTapMs)).coerceAtLeast(0L)
            } else {
                0L
            }
        return maxOf(mountRemaining, shiftRemaining)
    }

    /**
     * Executes [action] and returns `true` only if [targetKey] is armed; otherwise drops the tap
     * silently and returns `false`.
     */
    fun tryAccept(
        targetKey: Any? = currentTargetKey,
        action: () -> Unit,
    ): Boolean {
        if (currentTargetKey == UNSET || currentTargetKey != targetKey) {
            observeTarget(targetKey)
            if (armingWindowMs > 0L) return false
        }
        if (!isArmed(targetKey)) return false
        lastAcceptedTapMs = nowMs()
        lastAcceptedTargetKey = targetKey
        action()
        return true
    }

    companion object {
        const val DEFAULT_ARMING_WINDOW_MS = 500L
        private val UNSET = Any()
    }
}

/** Overrideable arming window (defaults to 500 ms in production). */
val LocalFreshInteractionArmingMs = compositionLocalOf { FreshInteractionGuard.DEFAULT_ARMING_WINDOW_MS }

/** Overrideable monotonic clock source for deterministic tests. */
val LocalFreshInteractionClock = compositionLocalOf<() -> Long> { ::freshGuardMonotonicMs }

@Composable
fun rememberFreshInteractionGuard(targetKey: Any?): FreshInteractionGuard {
    val armingWindowMs = LocalFreshInteractionArmingMs.current
    val latestClock by rememberUpdatedState(LocalFreshInteractionClock.current)
    val guard = remember(armingWindowMs) { FreshInteractionGuard(armingWindowMs) { latestClock() } }
    SideEffect {
        guard.observeTarget(targetKey)
    }
    return guard
}
