package dev.j3pf.rp.ui.onboarding

import androidx.compose.ui.graphics.Color
import dev.j3pf.rp.ui.theme.RpThemeChoice
import dev.j3pf.rp.ui.theme.paletteFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnboardingModelsTest {
    @Test
    fun pairUiStateDefaults() {
        val defaultState = PairUiState()
        assertFalse(defaultState.busy)
        assertNull(defaultState.error)
        assertFalse(defaultState.done)
        assertEquals(OnboardingStep.PAIR, defaultState.step)
    }

    @Test
    fun onboardingStepsFollowTheProductionFlowOrder() {
        assertEquals(
            listOf(
                OnboardingStep.WELCOME,
                OnboardingStep.SCAN_QR,
                OnboardingStep.PAIR,
                OnboardingStep.PERMISSIONS,
                OnboardingStep.PICK_PROJECT,
                OnboardingStep.FIRST_CHAT,
            ),
            OnboardingStep.ordered,
        )
        assertEquals(OnboardingStep.SCAN_QR, OnboardingStep.WELCOME.next())
        assertNull(OnboardingStep.FIRST_CHAT.next())
    }

    @Test
    fun onboardingPaletteTextPairsMeetWcagAaInLightAndDarkThemes() {
        RpThemeChoice.entries.forEach { choice ->
            listOf(false, true).forEach { darkTheme ->
                val palette = paletteFor(choice, darkTheme)
                listOf(
                    "body" to (palette.onSurface to palette.surface),
                    "welcome brand" to (palette.primary to palette.background),
                    "pairing action" to (palette.onPrimary to palette.primary),
                    "pairing error" to (palette.error to palette.background),
                ).forEach { (label, pair) ->
                    val ratio = contrastRatio(pair.first, pair.second)
                    assertTrue(
                        ratio >= 4.5,
                        "${choice.id} ${if (darkTheme) "dark" else "light"} $label contrast was $ratio",
                    )
                }
            }
        }
    }

    @Test
    fun pairUiStateCustomValues() {
        val busyState = PairUiState(busy = true)
        assertTrue(busyState.busy)

        val errorState = PairUiState(error = "Invalid pairing code")
        assertEquals("Invalid pairing code", errorState.error)

        val doneState = PairUiState(done = true)
        assertTrue(doneState.done)
    }

    private fun contrastRatio(
        first: Color,
        second: Color,
    ): Double {
        fun luminance(color: Color): Double {
            fun linearize(channel: Float): Double {
                val value = channel.toDouble()
                return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).let { it * it * it }
            }

            return (
                0.2126 * linearize(color.red) +
                    0.7152 * linearize(color.green) +
                    0.0722 * linearize(color.blue)
            )
        }

        val luminances = listOf(luminance(first), luminance(second)).sortedDescending()
        return (luminances[0] + 0.05) / (luminances[1] + 0.05)
    }
}
