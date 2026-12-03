package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private object NoOpPlatformTtsSpeaker : PlatformTtsSpeaker {
    private val speaking = MutableStateFlow(false)
    override val isAvailable: Boolean = false
    override val isSpeaking: StateFlow<Boolean> = speaking.asStateFlow()

    override fun speak(
        text: String,
        rate: Float,
        onDone: (() -> Unit)?,
    ) = Unit

    override fun stop() = Unit

    override fun release() = Unit
}

@Composable
actual fun rememberPlatformTtsSpeaker(): PlatformTtsSpeaker = remember { NoOpPlatformTtsSpeaker }
