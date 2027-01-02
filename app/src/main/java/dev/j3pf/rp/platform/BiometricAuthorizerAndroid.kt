package dev.j3pf.rp.platform

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import dev.j3pf.rp.data.ports.BiometricAuthResult
import dev.j3pf.rp.data.ports.BiometricAuthorizer
import dev.j3pf.rp.util.AuthResult
import dev.j3pf.rp.util.BiometricGate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adapter from the frozen [BiometricAuthorizer] port to the platform-locked [BiometricGate]
 * (Risk: item 2 seam — O1 b5a5689/port overload + orchestrator ruling).
 *
 * Freshness (VALIDITY_MS 5-min), `recordAuthTimestamp`, `force` and failure semantics
 * are owned by [BiometricGate] and are NOT re-implemented here; the adapter resolves the
 * eligible foreground [FragmentActivity] (STARTED and not state-saved) so call sites routed via
 * the bound VM (`vm.gate`) keep their byte-identical literals.
 */
@Singleton
class BiometricAuthorizerAndroid
    @Inject
    constructor(
        private val gate: BiometricGate,
        private val application: Application,
    ) : BiometricAuthorizer,
        Application.ActivityLifecycleCallbacks {
        @Volatile private var foreground: FragmentActivity? = null

        init {
            application.registerActivityLifecycleCallbacks(this)
        }

        /** Single-arg port member: title falls back to the shared security-screen default. */
        override suspend fun authenticate(reason: String): BiometricAuthResult = authenticate("Confirma tu identidad", reason)

        /** Two-string member of the port (title + reason) — the exact literals path. */
        override suspend fun authenticate(
            title: String,
            reason: String,
        ): BiometricAuthResult {
            val activity = resolveEligibleActivity() ?: return BiometricAuthResult.UNAVAILABLE
            return mapResult(gate.authenticate(activity, title, reason))
        }

        /** Forces a fresh biometric check without reading or extending the global 5-min cache. */
        override suspend fun authenticateFresh(
            title: String,
            reason: String,
        ): BiometricAuthResult {
            val activity = resolveEligibleActivity() ?: return BiometricAuthResult.UNAVAILABLE
            return mapResult(
                gate.authenticate(
                    activity = activity,
                    title = title,
                    subtitle = reason,
                    force = true,
                    recordAuthTimestamp = false,
                ),
            )
        }

        override fun invalidate() {
            gate.invalidate()
        }

        private fun resolveEligibleActivity(): FragmentActivity? {
            val activity = foreground ?: return null
            if (
                activity.isFinishing ||
                activity.isDestroyed ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) ||
                activity.supportFragmentManager.isStateSaved
            ) {
                return null
            }
            return activity
        }

        private fun mapResult(result: AuthResult): BiometricAuthResult =
            when (result) {
                AuthResult.OK -> BiometricAuthResult.OK
                AuthResult.FAILED -> BiometricAuthResult.FAILED
                AuthResult.UNAVAILABLE -> BiometricAuthResult.UNAVAILABLE
            }

        // ─────────────── Application.ActivityLifecycleCallbacks (foreground tracker) ───────────────

        override fun onActivityStarted(activity: Activity) {
            if (activity is FragmentActivity && !activity.isFinishing && !activity.isDestroyed) {
                foreground = activity
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (activity === foreground) foreground = null
        }

        override fun onActivityResumed(activity: Activity) {
            if (activity is FragmentActivity && !activity.isFinishing && !activity.isDestroyed) {
                foreground = activity
            }
        }

        override fun onActivitySaveInstanceState(
            activity: Activity,
            outState: Bundle,
        ) {
            if (activity === foreground) foreground = null
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (activity === foreground) foreground = null
        }

        override fun onActivityCreated(
            activity: Activity,
            savedInstanceState: Bundle?,
        ) {
        }

        override fun onActivityPaused(activity: Activity) {
        }
    }
