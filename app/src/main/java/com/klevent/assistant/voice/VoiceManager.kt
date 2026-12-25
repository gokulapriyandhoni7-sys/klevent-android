package com.klevent.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceManager(
    private val context: Context,
    private val events: VoiceEvents
) : TextToSpeech.OnInitListener {

    interface VoiceEvents {
        fun onListeningChanged(listening: Boolean)
        fun onPartialSpeech(text: String)
        fun onFinalSpeech(text: String)
        fun onAudioLevel(normalized: Float)
        fun onSpeechError(message: String)
    }

    private val mainLooper = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isListening = false

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val langResult = tts?.setLanguage(Locale.getDefault())
            ttsReady = langResult != TextToSpeech.LANG_MISSING_DATA &&
                langResult != TextToSpeech.LANG_NOT_SUPPORTED
            tts?.setSpeechRate(1.03f)
        }
    }

    fun startListening() {
        mainLooper.post {
            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                events.onSpeechError("Speech recognition is not available on this device.")
                return@post
            }
            stopListeningInternal()
            val sr = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    isListening = true
                    events.onListeningChanged(true)
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    events.onAudioLevel(norm)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    events.onAudioLevel(0f)
                }

                override fun onError(error: Int) {
                    isListening = false
                    events.onAudioLevel(0f)
                    events.onListeningChanged(false)
                    if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_CLIENT
                    ) {
                        events.onSpeechError(mapError(error))
                    } else if (error == SpeechRecognizer.ERROR_NO_MATCH) {
                        events.onSpeechError("Didn't catch that. Tap the orb to try again.")
                    }
                }

                override fun onResults(results: Bundle?) {
                    isListening = false
                    events.onAudioLevel(0f)
                    events.onListeningChanged(false)
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val top = list?.firstOrNull()?.trim().orEmpty()
                    if (top.isNotEmpty()) {
                        events.onFinalSpeech(top)
                    } else {
                        events.onSpeechError("No speech detected.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val list = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val top = list?.firstOrNull()?.trim().orEmpty()
                    if (top.isNotEmpty()) events.onPartialSpeech(top)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            }
            sr.startListening(intent)
        }
    }

    fun stopListening() {
        mainLooper.post {
            stopListeningInternal()
            events.onAudioLevel(0f)
            events.onListeningChanged(false)
        }
    }

    fun toggleListening(): Boolean {
        return if (isListening) {
            stopListening()
            false
        } else {
            startListening()
            true
        }
    }

    fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        mainLooper.post {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "klevent_utt_${System.currentTimeMillis()}")
        }
    }

    fun silence() {
        tts?.stop()
    }

    private fun stopListeningInternal() {
        isListening = false
        runCatching { recognizer?.stopListening() }
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun mapError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Grant Microphone permission to use voice."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "Network issue during speech recognition."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech engine is busy. Try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard before timeout."
        else -> "Voice input error ($code)."
    }

    fun destroy() {
        mainLooper.post {
            stopListeningInternal()
            tts?.stop()
            tts?.shutdown()
            tts = null
        }
    }
}
