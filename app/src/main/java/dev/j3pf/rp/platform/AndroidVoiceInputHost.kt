package dev.j3pf.rp.platform

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.j3pf.rp.data.ports.VoiceErrorCode
import dev.j3pf.rp.data.ports.VoiceInputHost
import dev.j3pf.rp.data.ports.VoiceListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidVoiceInputHost internal constructor(
    context: Context,
    private val recognitionAvailable: () -> Boolean,
    private val engineFactory: SpeechRecognizerEngineFactory,
) : VoiceInputHost {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        context = context,
        recognitionAvailable = { SpeechRecognizer.isRecognitionAvailable(context) },
        engineFactory = SpeechRecognizerEngineFactory { AndroidSpeechRecognizerEngine(context) },
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutableListening = MutableStateFlow(false)
    private val mutableAmplitude = MutableStateFlow(0f)
    private var activeListener: VoiceListener? = null
    private var engine: SpeechRecognizerEngine? = null
    private var generation = 0L

    override val listening: StateFlow<Boolean> = mutableListening.asStateFlow()
    override val amplitude: StateFlow<Float> = mutableAmplitude.asStateFlow()

    val isAvailable: Boolean
        get() = recognitionAvailable()

    override fun start(listener: VoiceListener) {
        runOnMainThread { startOnMain(listener) }
    }

    override fun stop() {
        runOnMainThread { stopOnMain() }
    }

    private fun startOnMain(listener: VoiceListener) {
        stopOnMain()
        if (!isAvailable) {
            listener.onError(VoiceErrorCode.NO_RECOGNIZER)
            return
        }

        val session = ++generation
        activeListener = listener
        val recognizer =
            try {
                engineFactory.create()
            } catch (failure: Exception) {
                failStart(session, failure)
                return
            }
        engine = recognizer
        mutableAmplitude.value = 0f
        mutableListening.value = true

        try {
            recognizer.start(
                object : SpeechRecognitionEvents {
                    override fun onPartial(text: String) {
                        runOnMainThread {
                            if (isCurrent(session)) activeListener?.onPartial(text)
                        }
                    }

                    override fun onFinal(text: String) {
                        runOnMainThread {
                            if (!isCurrent(session)) return@runOnMainThread
                            val callback = activeListener ?: return@runOnMainThread
                            activeListener = null
                            mutableAmplitude.value = 0f
                            mutableListening.value = false
                            val finishedEngine = engine
                            engine = null
                            try {
                                finishedEngine?.destroy()
                            } catch (_: Exception) {
                            }
                            callback.onFinal(text)
                        }
                    }

                    override fun onError(error: Int) {
                        runOnMainThread {
                            if (!isCurrent(session)) return@runOnMainThread
                            val callback = activeListener ?: return@runOnMainThread
                            activeListener = null
                            mutableAmplitude.value = 0f
                            mutableListening.value = false
                            val finishedEngine = engine
                            engine = null
                            try {
                                finishedEngine?.destroy()
                            } catch (_: Exception) {
                            }
                            callback.onError(mapSpeechError(error))
                        }
                    }

                    override fun onListeningChanged(listening: Boolean) {
                        runOnMainThread {
                            if (isCurrent(session) && activeListener != null) {
                                mutableListening.value = listening
                                if (!listening) mutableAmplitude.value = 0f
                            }
                        }
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        runOnMainThread {
                            if (isCurrent(session) && activeListener != null) {
                                mutableAmplitude.value = normalizeVoiceRmsDb(rmsdB)
                            }
                        }
                    }
                },
            )
        } catch (failure: Exception) {
            failStart(session, failure)
        }
    }

    private fun stopOnMain() {
        generation++
        activeListener = null
        mutableAmplitude.value = 0f
        mutableListening.value = false
        val previous = engine
        engine = null
        if (previous != null) {
            try {
                previous.stop()
            } catch (_: Exception) {
            }
            try {
                previous.destroy()
            } catch (_: Exception) {
            }
        }
    }

    private fun failStart(
        session: Long,
        failure: Exception,
    ) {
        if (session != generation) return
        val callback = activeListener
        activeListener = null
        mutableAmplitude.value = 0f
        mutableListening.value = false
        val failedEngine = engine
        engine = null
        try {
            failedEngine?.destroy()
        } catch (_: Exception) {
        }
        callback?.onError(
            if (failure is SecurityException) VoiceErrorCode.NO_PERMISSIONS else VoiceErrorCode.CLIENT,
        )
    }

    private fun isCurrent(session: Long): Boolean = session == generation

    private fun runOnMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun mapSpeechError(error: Int): Int =
        when (error) {
            SpeechRecognizer.ERROR_SERVER -> VoiceErrorCode.RECOGNIZER_BANNED
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_NETWORK -> VoiceErrorCode.NETWORK
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> VoiceErrorCode.BUSY
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceErrorCode.NO_PERMISSIONS
            else -> VoiceErrorCode.CLIENT
        }
}

internal fun normalizeVoiceRmsDb(rmsdB: Float): Float =
    if (!rmsdB.isFinite()) {
        0f
    } else {
        ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
    }

internal fun createAndroidRecognitionListener(events: SpeechRecognitionEvents): RecognitionListener =
    object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = events.onListeningChanged(true)

        override fun onBeginningOfSpeech() = events.onListeningChanged(true)

        override fun onRmsChanged(rmsdB: Float) = events.onRmsChanged(rmsdB)

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = events.onListeningChanged(false)

        override fun onError(error: Int) = events.onError(error)

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val first = matches?.firstOrNull()?.takeIf { it.isNotBlank() }
            if (first != null) {
                events.onFinal(first)
            } else {
                events.onError(SpeechRecognizer.ERROR_NO_MATCH)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            matches?.firstOrNull()?.let(events::onPartial)
        }

        override fun onEvent(
            eventType: Int,
            params: Bundle?,
        ) = Unit
    }

internal fun interface SpeechRecognizerEngineFactory {
    fun create(): SpeechRecognizerEngine
}

internal interface SpeechRecognizerEngine {
    fun start(events: SpeechRecognitionEvents)

    fun stop()

    fun destroy()
}

internal interface SpeechRecognitionEvents {
    fun onPartial(text: String)

    fun onFinal(text: String)

    fun onError(error: Int)

    fun onListeningChanged(listening: Boolean) {}

    fun onRmsChanged(rmsdB: Float) {}
}

private class AndroidSpeechRecognizerEngine(
    context: Context,
) : SpeechRecognizerEngine {
    private val recognizer = SpeechRecognizer.createSpeechRecognizer(context)

    override fun start(events: SpeechRecognitionEvents) {
        recognizer.setRecognitionListener(createAndroidRecognitionListener(events))
        recognizer.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            },
        )
    }

    override fun stop() = recognizer.stopListening()

    override fun destroy() = recognizer.destroy()
}
