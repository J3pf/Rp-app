package dev.j3pf.rp.ui.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

private class AndroidPlatformTtsSpeaker(
    context: Context,
) : PlatformTtsSpeaker {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val speakingState = MutableStateFlow(false)
    private val counter = AtomicLong(0L)
    private var ready = false
    private var released = false
    private var pendingText: String? = null
    private var pendingOnDone: (() -> Unit)? = null
    private var activeUtteranceId: String? = null
    private var activeOnDone: (() -> Unit)? = null

    override val isAvailable: Boolean = true
    override val isSpeaking: StateFlow<Boolean> = speakingState.asStateFlow()

    private val tts: TextToSpeech =
        TextToSpeech(context.applicationContext) { status ->
            mainHandler.post {
                if (released) return@post
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    runCatching { tts.language = Locale.getDefault() }
                    val queued = pendingText
                    val queuedDone = pendingOnDone
                    pendingText = null
                    pendingOnDone = null
                    if (!queued.isNullOrBlank()) {
                        speakInternal(queued, queuedDone)
                    }
                } else {
                    pendingText = null
                    pendingOnDone = null
                }
            }
        }.apply {
            setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        mainHandler.post {
                            if (!released && utteranceId == activeUtteranceId) {
                                speakingState.value = true
                            }
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        mainHandler.post {
                            if (!released && utteranceId == activeUtteranceId) {
                                val callback = activeOnDone
                                activeUtteranceId = null
                                activeOnDone = null
                                speakingState.value = false
                                callback?.invoke()
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        clearOnError(utteranceId)
                    }

                    override fun onError(
                        utteranceId: String?,
                        errorCode: Int,
                    ) {
                        clearOnError(utteranceId)
                    }
                },
            )
        }

    private fun clearOnError(utteranceId: String?) {
        mainHandler.post {
            if (!released && utteranceId == activeUtteranceId) {
                activeUtteranceId = null
                activeOnDone = null
                speakingState.value = false
            }
        }
    }

    override fun speak(
        text: String,
        onDone: (() -> Unit)?,
    ) {
        if (released || text.isBlank()) return
        if (!ready) {
            pendingText = text
            pendingOnDone = onDone
            return
        }
        speakInternal(text, onDone)
    }

    private fun speakInternal(
        text: String,
        onDone: (() -> Unit)?,
    ) {
        val utteranceId = "rp-tts-${counter.incrementAndGet()}"
        activeUtteranceId = utteranceId
        activeOnDone = onDone
        val result = runCatching { tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) }.getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            activeUtteranceId = null
            activeOnDone = null
            speakingState.value = false
        }
    }

    override fun stop() {
        pendingText = null
        pendingOnDone = null
        activeUtteranceId = null
        activeOnDone = null
        speakingState.value = false
        if (!released) {
            runCatching { tts.stop() }
        }
    }

    override fun release() {
        if (released) return
        released = true
        stop()
        runCatching { tts.shutdown() }
    }
}

@Composable
actual fun rememberPlatformTtsSpeaker(): PlatformTtsSpeaker {
    val context = LocalContext.current
    val speaker = remember(context.applicationContext) { AndroidPlatformTtsSpeaker(context) }
    DisposableEffect(speaker) {
        onDispose { speaker.release() }
    }
    return speaker
}
