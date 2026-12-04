package dev.j3pf.rp.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMaximumSpeechRate
import platform.AVFAudio.AVSpeechUtteranceMinimumSpeechRate
import platform.darwin.NSObject

private class IosPlatformTtsSpeaker : PlatformTtsSpeaker {
    private val speakingState = MutableStateFlow(false)
    private val synthesizer = AVSpeechSynthesizer()
    private var released = false
    private var activeOnDone: (() -> Unit)? = null
    private var activeUtterance: AVSpeechUtterance? = null

    private val delegate =
        object : NSObject(), AVSpeechSynthesizerDelegateProtocol {
            @ObjCSignatureOverride
            override fun speechSynthesizer(
                synthesizer: AVSpeechSynthesizer,
                didFinishSpeechUtterance: AVSpeechUtterance,
            ) {
                if (released || didFinishSpeechUtterance !== activeUtterance) return
                activeUtterance = null
                val cb = activeOnDone
                activeOnDone = null
                speakingState.value = false
                cb?.invoke()
            }

            @ObjCSignatureOverride
            override fun speechSynthesizer(
                synthesizer: AVSpeechSynthesizer,
                didCancelSpeechUtterance: AVSpeechUtterance,
            ) {
                if (released || didCancelSpeechUtterance !== activeUtterance) return
                activeUtterance = null
                activeOnDone = null
                speakingState.value = false
            }
        }

    init {
        synthesizer.delegate = delegate
    }

    override val isAvailable: Boolean = true
    override val isSpeaking: StateFlow<Boolean> = speakingState.asStateFlow()

    override fun speak(
        text: String,
        rate: Float,
        onDone: (() -> Unit)?,
    ) {
        if (released || text.isBlank()) return
        stop()
        val utterance = AVSpeechUtterance(string = text)
        val scaled = AVSpeechUtteranceDefaultSpeechRate * rate.coerceIn(0.75f, 1.75f)
        utterance.rate = scaled.coerceIn(AVSpeechUtteranceMinimumSpeechRate, AVSpeechUtteranceMaximumSpeechRate)
        activeUtterance = utterance
        activeOnDone = onDone
        speakingState.value = true
        synthesizer.speakUtterance(utterance)
    }

    override fun stop() {
        activeUtterance = null
        activeOnDone = null
        speakingState.value = false
        if (!released && synthesizer.speaking) {
            synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        }
    }

    override fun release() {
        if (released) return
        released = true
        activeUtterance = null
        activeOnDone = null
        speakingState.value = false
        synthesizer.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        synthesizer.delegate = null
    }
}

@Composable
actual fun rememberPlatformTtsSpeaker(): PlatformTtsSpeaker {
    val speaker = remember { IosPlatformTtsSpeaker() }
    DisposableEffect(speaker) {
        onDispose { speaker.release() }
    }
    return speaker
}
